package org.oncraft.render.bridge

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import org.junit.jupiter.api.Test
import org.oncraft.activity.engine.ActivityEngine
import org.oncraft.activity.engine.ItemChecker
import org.oncraft.activity.model.Activity
import org.oncraft.activity.model.ActivityKind
import org.oncraft.activity.model.ActivityRegistry
import org.oncraft.activity.model.ActivitySource
import org.oncraft.activity.model.Choice
import org.oncraft.activity.model.Condition
import org.oncraft.activity.model.ConditionType
import org.oncraft.activity.model.Reward
import org.oncraft.activity.model.Step
import org.oncraft.app.dialogue.PlayerDialogueActionApplier
import org.oncraft.app.slices.session.MarketSlices
import org.oncraft.app.slices.session.activity.ActivitySlices
import org.oncraft.app.slices.session.interaction.InteractionSession
import org.oncraft.app.slices.session.location.LocationTransitionService
import org.oncraft.app.system.SystemSession
import org.oncraft.dialogue.engine.DialogueEngine
import org.oncraft.dialogue.engine.DialogueRegistry
import org.oncraft.dialogue.model.Dialogue
import org.oncraft.dialogue.model.DialogueAction
import org.oncraft.dialogue.model.DialogueChoice
import org.oncraft.dialogue.model.DialogueNode
import org.oncraft.entity.model.Coordinates
import org.oncraft.event.engine.InMemoryEventBus
import org.oncraft.event.engine.InMemoryEventStore
import org.oncraft.event.model.ActivityCompletedEvent
import org.oncraft.event.model.ActivityStartedEvent
import org.oncraft.event.model.ActivityStepCompletedEvent
import org.oncraft.event.model.DialogueCompletedEvent
import org.oncraft.event.model.EventListener
import org.oncraft.event.model.FacilityEnteredEvent
import org.oncraft.event.model.FacilityLeftEvent
import org.oncraft.event.model.PlanetLandedEvent
import org.oncraft.event.model.PlanetTookOffEvent
import org.oncraft.galaxy.engine.GalaxyEngine
import org.oncraft.galaxy.model.Galaxy
import org.oncraft.inventory.model.Inventory
import org.oncraft.market.engine.MarketEngine
import org.oncraft.market.model.Market
import org.oncraft.market.model.MarketKind
import org.oncraft.market.model.MarketOffer
import org.oncraft.market.model.MarketTab
import org.oncraft.player.engine.PlayerEngine
import org.oncraft.player.model.PlayerState
import org.oncraft.render.api.CommandAck
import org.oncraft.render.api.RenderActivityStatus
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderCommandKind
import org.oncraft.render.api.RenderJson
import org.oncraft.render.api.RenderLocationKind
import org.oncraft.render.api.RenderProtocolError
import org.oncraft.render.api.RenderServerMessage
import org.oncraft.render.api.RenderSnapshot
import org.oncraft.render.api.RenderWorldPhase
import org.oncraft.ship.model.ShipInstance
import org.oncraft.space.model.Facility
import org.oncraft.space.model.FacilityType
import org.oncraft.space.model.Planet
import org.oncraft.space.model.StarSystem
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.SystemState
import org.oncraft.tick.model.GameTime
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.InetAddress
import java.net.Socket
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

class ExternalInteractionE2ETest {
    @Test
    fun `real TCP completes dialogue and activity loop without stale state`() = runBlocking {
        val fixture = Fixture()
        try {
            TestClient(fixture.server.localPort).use { client ->
                val initial = client.readSnapshot()
                assertEquals(RenderLocationKind.SPACE, initial.location.kind)
                assertEquals(0L, initial.interaction?.credits)

                val requested = fixture.command(
                    client,
                    RenderCommand(commandId = "request", kind = RenderCommandKind.REQUEST_LANDING, targetId = PLANET),
                )
                assertTrue(requested.ack.accepted)
                assertEquals(RenderWorldPhase.RESOLVING, requested.snapshot.worldPhase)
                fixture.session.tick(90).getOrThrow()
                fixture.runtime.publishSnapshot()
                assertEquals(RenderWorldPhase.PLANNING, client.readSnapshot().worldPhase)

                val landed = fixture.command(
                    client,
                    RenderCommand(commandId = "land", kind = RenderCommandKind.COMPLETE_LANDING, targetId = PLANET),
                )
                assertTrue(landed.ack.accepted)
                assertEquals(RenderLocationKind.PLANET, landed.snapshot.location.kind)

                val entered = fixture.command(
                    client,
                    RenderCommand(commandId = "enter", kind = RenderCommandKind.ENTER_FACILITY, targetId = FACILITY),
                )
                assertTrue(entered.ack.accepted)
                assertEquals(RenderLocationKind.FACILITY, entered.snapshot.location.kind)
                val offered = entered.snapshot.interaction?.activities?.single()
                assertEquals(QUEST, offered?.activityId)
                assertTrue(offered?.canAccept == true)

                val started = fixture.command(
                    client,
                    RenderCommand(commandId = "start-hub", kind = RenderCommandKind.START_HUB_DIALOGUE),
                )
                assertTrue(started.ack.accepted)
                val dialogue = assertNotNull(started.snapshot.interaction?.dialogue)
                val sessionId = dialogue.sessionId
                assertEquals("Start", dialogue.body)

                val advanced = fixture.command(
                    client,
                    RenderCommand(
                        commandId = "advance",
                        kind = RenderCommandKind.CHOOSE_DIALOGUE,
                        sessionId = sessionId,
                        choiceId = "advance",
                    ),
                )
                assertTrue(advanced.ack.accepted)
                assertEquals("After", advanced.snapshot.interaction?.dialogue?.body)

                val accepted = fixture.command(
                    client,
                    RenderCommand(commandId = "accept", kind = RenderCommandKind.ACCEPT_ACTIVITY, targetId = QUEST),
                )
                assertTrue(accepted.ack.accepted)
                val active = accepted.snapshot.interaction?.activities?.single()
                assertEquals(RenderActivityStatus.ACTIVE, active?.status)
                assertEquals("choose", active?.currentStepId)
                assertEquals(listOf("finish"), active?.choices?.map { it.id })

                val ready = fixture.command(
                    client,
                    RenderCommand(
                        commandId = "choose-activity",
                        kind = RenderCommandKind.CHOOSE_ACTIVITY,
                        targetId = QUEST,
                        choiceId = "finish",
                    ),
                )
                assertTrue(ready.ack.accepted)
                val readyActivity = ready.snapshot.interaction?.activities?.single()
                assertEquals(RenderActivityStatus.READY_TO_TURN_IN, readyActivity?.status)
                assertTrue(readyActivity?.readyToTurnIn == true)
                assertTrue(readyActivity?.canTurnIn == true)
                assertEquals(0L, ready.snapshot.interaction?.credits)

                val turnedIn = fixture.command(
                    client,
                    RenderCommand(commandId = "turn-in", kind = RenderCommandKind.TURN_IN_ACTIVITY, targetId = QUEST),
                )
                assertTrue(turnedIn.ack.accepted)
                assertEquals(100L, turnedIn.snapshot.interaction?.credits)
                assertTrue(turnedIn.snapshot.interaction?.activities.orEmpty().isEmpty())

                val repeated = fixture.commandWithoutSnapshot(
                    client,
                    RenderCommand(commandId = "turn-in-repeat", kind = RenderCommandKind.TURN_IN_ACTIVITY, targetId = QUEST),
                )
                assertFalse(repeated.accepted)
                assertEquals("DOMAIN_REJECTED", repeated.code)
                assertEquals(100L, fixture.player().credits)

                val rejected = fixture.command(
                    client,
                    RenderCommand(
                        commandId = "rejected-choice",
                        kind = RenderCommandKind.CHOOSE_DIALOGUE,
                        sessionId = sessionId,
                        choiceId = "fail",
                    ),
                )
                assertFalse(rejected.ack.accepted)
                assertEquals("DOMAIN_REJECTED", rejected.ack.code)
                assertEquals("Final", rejected.snapshot.interaction?.dialogue?.body)
                assertEquals(110L, rejected.snapshot.interaction?.credits)
            }

            TestClient(fixture.server.localPort).use { reconnected ->
                val restored = reconnected.readSnapshot()
                assertEquals(RenderLocationKind.FACILITY, restored.location.kind)
                assertEquals("Final", restored.interaction?.dialogue?.body)
                assertEquals(110L, restored.interaction?.credits)
                assertTrue(restored.interaction?.activities.orEmpty().isEmpty())

                val closed = fixture.command(
                    reconnected,
                    RenderCommand(
                        commandId = "close",
                        kind = RenderCommandKind.CLOSE_DIALOGUE,
                        sessionId = assertNotNull(restored.interaction?.dialogue).sessionId,
                    ),
                )
                assertTrue(closed.ack.accepted)
                assertNull(closed.snapshot.interaction?.dialogue)

                val left = fixture.command(
                    reconnected,
                    RenderCommand(commandId = "leave", kind = RenderCommandKind.LEAVE_FACILITY),
                )
                assertTrue(left.ack.accepted)
                assertEquals(RenderLocationKind.PLANET, left.snapshot.location.kind)
                assertNull(left.snapshot.interaction?.dialogue)

                val tookOff = fixture.command(
                    reconnected,
                    RenderCommand(commandId = "takeoff", kind = RenderCommandKind.TAKEOFF),
                )
                assertTrue(tookOff.ack.accepted)
                assertEquals(RenderLocationKind.SPACE, tookOff.snapshot.location.kind)
                assertNull(tookOff.snapshot.interaction?.dialogue)
            }

            val elapsedSeconds = (fixture.session.gameTime.tick - 7) * fixture.session.gameTime.secondsPerTick
            assertEquals(2.0 * GameTime.SECONDS_PER_HOUR, elapsedSeconds)
            assertEquals(110L, fixture.player().credits)
            assertTrue(fixture.player().activities.isCompleted(QUEST))
            fixture.interactionBoundary.refresh()
            assertNull(fixture.interactionBoundary.current().dialogue?.sessionId)
            assertTrue(fixture.dialogues.activeSessions().isEmpty())

            val events = fixture.events.all()
            assertEquals(1, events.filterIsInstance<PlanetLandedEvent>().size)
            assertEquals(1, events.filterIsInstance<FacilityEnteredEvent>().size)
            assertEquals(1, events.filterIsInstance<DialogueCompletedEvent>().size)
            assertEquals(1, events.filterIsInstance<ActivityStartedEvent>().size)
            assertEquals(1, events.filterIsInstance<ActivityStepCompletedEvent>().size)
            val completed = events.filterIsInstance<ActivityCompletedEvent>()
            assertEquals(1, completed.size)
            assertEquals(100L, completed.single().creditsReward)
            assertEquals(1, events.filterIsInstance<FacilityLeftEvent>().size)
            assertEquals(1, events.filterIsInstance<PlanetTookOffEvent>().size)
        } finally {
            fixture.close()
        }
    }

    @Test
    fun `real TCP buys and sells one module at earth market and rejects locked module`() = runBlocking {
        val fixture = Fixture(initialCredits = 500)
        try {
            TestClient(fixture.server.localPort).use { client ->
                client.readSnapshot()
                val requested = fixture.command(
                    client,
                    RenderCommand(commandId = "market-request", kind = RenderCommandKind.REQUEST_LANDING, targetId = PLANET),
                )
                assertTrue(requested.ack.accepted)
                fixture.session.tick(90).getOrThrow()
                fixture.runtime.publishSnapshot()
                client.readSnapshot()
                assertTrue(
                    fixture.command(
                        client,
                        RenderCommand(commandId = "market-land", kind = RenderCommandKind.COMPLETE_LANDING, targetId = PLANET),
                    ).ack.accepted,
                )
                val entered = fixture.command(
                    client,
                    RenderCommand(commandId = "market-enter", kind = RenderCommandKind.ENTER_FACILITY, targetId = EARTH_MARKET),
                )
                assertEquals(EARTH_MARKET, entered.snapshot.location.facilityId)
                assertEquals(0, entered.snapshot.interaction?.market?.offers?.first()?.ownedCount)

                val bought = fixture.command(
                    client,
                    RenderCommand(
                        commandId = "market-buy",
                        kind = RenderCommandKind.BUY_MARKET_ITEM,
                        targetId = "laser_mk1",
                        quantity = 1,
                    ),
                )
                assertTrue(bought.ack.accepted)
                assertEquals(400, bought.snapshot.interaction?.credits)
                assertEquals(1, bought.snapshot.interaction?.market?.offers?.first()?.ownedCount)
                assertEquals(1, fixture.player().inventory.totalCount("laser_mk1"))
                val boughtOffer = bought.snapshot.interaction?.market?.offers?.first()
                assertEquals(2, boughtOffer?.stock)
                val instanceId = boughtOffer?.sellableInstanceIds?.single().orEmpty()
                assertTrue(instanceId.isNotBlank())
                assertEquals(50, boughtOffer?.sellPrice)

                val sold = fixture.command(
                    client,
                    RenderCommand(
                        commandId = "market-sell",
                        kind = RenderCommandKind.SELL_MARKET_ITEM,
                        targetId = instanceId,
                        quantity = 1,
                    ),
                )
                assertTrue(sold.ack.accepted)
                assertEquals(450, sold.snapshot.interaction?.credits)
                assertEquals(0, sold.snapshot.interaction?.market?.offers?.first()?.ownedCount)
                assertEquals(3, sold.snapshot.interaction?.market?.offers?.first()?.stock)

                val repeated = fixture.commandWithoutSnapshot(
                    client,
                    RenderCommand(
                        commandId = "market-sell",
                        kind = RenderCommandKind.SELL_MARKET_ITEM,
                        targetId = instanceId,
                        quantity = 1,
                    ),
                )
                assertTrue(repeated.accepted)
                assertEquals(450, fixture.player().credits)
                assertEquals(0, fixture.player().inventory.totalCount("laser_mk1"))

                val rejected = fixture.commandWithoutSnapshot(
                    client,
                    RenderCommand(
                        commandId = "market-buy-locked",
                        kind = RenderCommandKind.BUY_MARKET_ITEM,
                        targetId = "laser_mk2",
                        quantity = 1,
                    ),
                )
                assertFalse(rejected.accepted)
                assertEquals("DOMAIN_REJECTED", rejected.code)
                assertTrue(rejected.message.orEmpty().contains("Locked"))
                fixture.runtime.publishSnapshot()
                assertEquals(450, client.readSnapshot().interaction?.credits)
            }
        } finally {
            fixture.close()
        }
    }

    private data class Exchange(val ack: CommandAck, val snapshot: RenderSnapshot)

    private class Fixture(initialCredits: Long = 0) {
        val events = InMemoryEventStore()
        private val eventBus = InMemoryEventBus(events)
        val session: SystemSession
        val dialogues: DialogueEngine
        private val activities: ActivitySlices
        private val playerEngine: PlayerEngine
        lateinit var interactionBoundary: InteractionBoundary
        val gate: CommandGate
        val runtime: BridgeRuntime
        val server: RenderTcpServer
        private val submitted = LinkedBlockingQueue<String>()

        init {
            val activityRegistry = ActivityRegistry()
            activityRegistry.register(
                Activity(
                    id = QUEST,
                    kind = ActivityKind.WORK,
                    title = "Choice quest",
                    source = ActivitySource.STATION,
                    giverFacilityId = FACILITY,
                    returnToGiver = true,
                    reward = Reward(credits = 100),
                    steps = listOf(
                        Step(
                            id = "choose",
                            condition = Condition(ConditionType.CHOICE),
                            choices = listOf(Choice(id = "finish", text = "Finish")),
                        ),
                    ),
                ),
            )
            val dialogueRegistry = DialogueRegistry()
            dialogueRegistry.register(
                Dialogue(
                    id = DIALOGUE,
                    title = "Hub",
                    startNodeId = "start",
                    nodes = mapOf(
                        "start" to DialogueNode(
                            id = "start",
                            speaker = "Keeper",
                            text = "Start",
                            choices = listOf(DialogueChoice(id = "advance", text = "Advance", nextNodeId = "after")),
                        ),
                        "after" to DialogueNode(
                            id = "after",
                            speaker = "Keeper",
                            text = "After",
                            choices = listOf(
                                DialogueChoice(
                                    id = "fail",
                                    text = "Fail",
                                    nextNodeId = "final",
                                    actions = listOf(
                                        DialogueAction.GiveCredits(10),
                                        DialogueAction.TakeCredits(9_999),
                                    ),
                                ),
                            ),
                        ),
                        "final" to DialogueNode(id = "final", speaker = "Keeper", text = "Final"),
                    ),
                ),
            )
            val system = StarSystem(
                id = SYSTEM,
                name = "Sol",
                width = 1200,
                height = 1000,
                planets = listOf(
                    Planet(
                        id = PLANET,
                        name = "Earth",
                        coordinates = Coordinates(500, 500),
                        radius = 100,
                        facilities = listOf(
                            Facility(
                                id = FACILITY,
                                name = "Hub",
                                type = FacilityType.SPACEPORT,
                                hubDialogueId = DIALOGUE,
                                hubNpcId = NPC,
                            ),
                            Facility(EARTH_MARKET, "Market", FacilityType.MARKET),
                        ),
                    ),
                ),
            )
            val galaxy = GalaxyEngine(eventBus)
            runBlocking {
                galaxy.start(
                    Galaxy(
                        id = "galaxy",
                        title = "Galaxy",
                        startSystemId = SYSTEM,
                        startFuel = 20,
                        systems = mapOf(SYSTEM to system),
                        routes = emptyList(),
                    ),
                ).getOrThrow()
            }
            playerEngine = PlayerEngine(
                PLAYER,
                PlayerState.Active(
                    playerId = PLAYER,
                    credits = initialCredits,
                    inventory = Inventory.EMPTY,
                    ship = ShipInstance(PLAYER, "scout", hullId = "hull_mk1"),
                ),
                eventBus,
            )
            val markets = MarketSlices(
                markets = mapOf(
                    EARTH_MARKET to Market(
                        facilityId = EARTH_MARKET,
                        tabs = listOf(
                            MarketTab(
                                id = "modules",
                                labelKey = "Modules",
                                offers = listOf(
                                    MarketOffer(MarketKind.MODULE, "laser_mk1", price = 100, stock = 3),
                                    MarketOffer(MarketKind.MODULE, "laser_mk2", price = 200, minTier = "mk2"),
                                ),
                            ),
                        ),
                    ),
                ),
                engine = MarketEngine,
                playerEngine = playerEngine,
            )
            activities = ActivitySlices(
                engine = ActivityEngine(activityRegistry, emptyMap()),
                registry = activityRegistry,
                playerEngine = playerEngine,
                eventBus = eventBus,
                playerId = PLAYER,
                itemChecker = ItemChecker { _, _ -> true },
                statConfigs = emptyMap(),
            )
            eventBus.subscribe(EventListener { event -> activities.enqueue(event) })
            dialogues = DialogueEngine(dialogueRegistry, eventBus)
            val transitionMutex = Mutex()
            val interactions = InteractionSession(
                dialogues = dialogues,
                activities = activities,
                actionApplier = PlayerDialogueActionApplier(playerEngine),
                players = playerEngine,
                galaxy = galaxy,
                activityRegistry = activityRegistry,
                localPlayerId = PLAYER,
                transitionMutex = transitionMutex,
            )
            val ship = ShipInSpace(
                shipId = PLAYER,
                ship = ShipInstance(id = PLAYER, templateId = "scout", name = "Player"),
                coordinates = Coordinates(510, 500),
            )
            session = SystemSession(
                map = system,
                playerShipId = ship.shipId,
                initialState = SystemState(systemId = SYSTEM, ships = mapOf(ship.shipId to ship), tick = 17),
                time = GameTime(tick = 7),
                eventBus = eventBus,
            )
            interactionBoundary = InteractionBoundary(
                interactions = interactions,
                quests = org.oncraft.app.slices.session.quest.QuestSessionImpl(
                    activities = activities,
                    activityEngine = ActivityEngine(activityRegistry, emptyMap()),
                    registry = activityRegistry,
                    playerEngine = playerEngine,
                    playerId = PLAYER,
                    itemChecker = ItemChecker { _, _ -> true },
                ),
                activities = activities,
                players = playerEngine,
                dialogues = dialogues,
                galaxy = galaxy,
                activityRegistry = activityRegistry,
                markets = markets,
            )
            gate = CommandGate(
                locationTransitions = LocationTransitionService(galaxy, transitionMutex) { session },
                interactionBoundary = interactionBoundary,
            )
            server = RenderTcpServer(0) { command ->
                val ack = gate.submit(command)
                submitted.put(command.commandId)
                ack
            }
            runtime = BridgeRuntime(
                session = session,
                mapper = SnapshotMapper(),
                gate = gate,
                server = server,
                locationProvider = LocationSnapshotProvider(galaxy),
                interactionProvider = interactionBoundary,
            )
            server.start()
            runBlocking { runtime.initialize() }
        }

        suspend fun command(client: TestClient, command: RenderCommand): Exchange {
            submit(client, command)
            return Exchange(client.readAck(command.commandId), client.readSnapshot())
        }

        suspend fun commandWithoutSnapshot(client: TestClient, command: RenderCommand): CommandAck {
            submit(client, command)
            return client.readAck(command.commandId)
        }

        private suspend fun submit(client: TestClient, command: RenderCommand) {
            client.send(command)
            assertEquals(command.commandId, submitted.poll(5, TimeUnit.SECONDS))
            runtime.drainCommands()
        }

        suspend fun player(): PlayerState.Active = playerEngine.current().getOrThrow() as PlayerState.Active

        fun close() {
            server.close()
            activities.close()
        }
    }

    private class TestClient(port: Int) : AutoCloseable {
        private val socket = Socket(InetAddress.getLoopbackAddress(), port).apply { soTimeout = 5_000 }
        private val output: OutputStream = socket.getOutputStream()
        private val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
        private val buffered = mutableListOf<RenderServerMessage>()

        fun send(command: RenderCommand) {
            output.write((RenderJson.encode(command) + "\n").toByteArray(Charsets.UTF_8))
            output.flush()
        }

        fun readSnapshot(): RenderSnapshot = assertIs(readMatching { it is RenderSnapshot })

        fun readAck(commandId: String): CommandAck = assertIs(
            readMatching { it is CommandAck && it.commandId == commandId },
        )

        private fun readMatching(predicate: (RenderServerMessage) -> Boolean): RenderServerMessage {
            val bufferedIndex = buffered.indexOfFirst(predicate)
            if (bufferedIndex >= 0) return buffered.removeAt(bufferedIndex)
            while (true) {
                val line = reader.readLine() ?: fail("TCP connection closed while awaiting a message")
                val message = RenderJson.decodeServerMessage(line)
                if (message is RenderProtocolError) fail("Unexpected protocol error: $message")
                if (predicate(message)) return message
                buffered += message
            }
        }

        override fun close() = socket.close()
    }

    private companion object {
        const val PLAYER = "player"
        const val SYSTEM = "sol"
        const val PLANET = "earth"
        const val FACILITY = "hub"
        const val EARTH_MARKET = "earth_market"
        const val DIALOGUE = "hub-dialogue"
        const val NPC = "hub-npc"
        const val QUEST = "quest"
    }
}
