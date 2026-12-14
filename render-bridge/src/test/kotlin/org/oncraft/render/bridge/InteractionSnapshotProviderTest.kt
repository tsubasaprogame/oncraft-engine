package org.oncraft.render.bridge

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import org.junit.jupiter.api.Test
import org.oncraft.activity.engine.ActivityEngine
import org.oncraft.activity.engine.ItemChecker
import org.oncraft.activity.model.ActiveActivity
import org.oncraft.activity.model.Activity
import org.oncraft.activity.model.ActivityKind
import org.oncraft.activity.model.ActivityRegistry
import org.oncraft.activity.model.ActivitySource
import org.oncraft.activity.model.ActivityState
import org.oncraft.activity.model.Choice
import org.oncraft.activity.model.Condition
import org.oncraft.activity.model.ConditionType
import org.oncraft.activity.model.FinaleCondition
import org.oncraft.activity.model.ItemReward
import org.oncraft.activity.model.ObjectiveSpec
import org.oncraft.activity.model.ObjectiveType
import org.oncraft.activity.model.Reward
import org.oncraft.activity.model.Step
import org.oncraft.app.dialogue.PlayerDialogueActionApplier
import org.oncraft.app.slices.session.MarketSlices
import org.oncraft.app.slices.session.activity.ActivitySlices
import org.oncraft.app.slices.session.interaction.InteractionSession
import org.oncraft.core.errors.Result
import org.oncraft.dialogue.engine.DialogueEngine
import org.oncraft.dialogue.engine.DialogueRegistry
import org.oncraft.dialogue.model.Dialogue
import org.oncraft.dialogue.model.DialogueChoice
import org.oncraft.dialogue.model.DialogueNode
import org.oncraft.event.engine.InMemoryEventBus
import org.oncraft.event.model.DialogueCompletedEvent
import org.oncraft.faction.model.Faction
import org.oncraft.faction.model.FactionRegistry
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
import org.oncraft.render.api.RenderActivityStatus
import org.oncraft.render.api.RenderChoice
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderCommandKind
import org.oncraft.render.api.RenderItemReward
import org.oncraft.render.api.RenderMarketOffer
import org.oncraft.render.api.RenderRichText
import org.oncraft.render.api.RenderTextSegment
import org.oncraft.ship.model.ShipInstance
import org.oncraft.space.model.Facility
import org.oncraft.space.model.FacilityType
import org.oncraft.space.model.Planet
import org.oncraft.space.model.StarSystem
import org.oncraft.template.model.NpcTemplate
import org.oncraft.template.model.TemplateRegistry
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class InteractionSnapshotProviderTest {
    @Test
    fun `refresh projects current dialogue node choices and no NPC image`() = runBlocking {
        val dialogue = Dialogue(
            id = DIALOGUE_ID,
            title = "Портовый разговор",
            startNodeId = "start",
            nodes = mapOf(
                "start" to DialogueNode(
                    id = "start",
                    speaker = "Капитан",
                    text = "Что привело тебя сюда?",
                    choices = listOf(
                        DialogueChoice(id = "work", text = "Ищу работу", nextNodeId = "end"),
                        DialogueChoice(id = "leave", text = "Уйти"),
                    ),
                ),
                "end" to DialogueNode(id = "end", text = "Хорошо"),
            ),
        )
        val f = fixture(dialogues = listOf(dialogue))
        try {
            val provider = f.provider()
            provider.dispatch(
                org.oncraft.render.api.RenderCommand(
                    commandId = "start",
                    kind = org.oncraft.render.api.RenderCommandKind.START_HUB_DIALOGUE,
                ),
            ).getOrThrow()

            assertNull(provider.refresh())

            val projected = provider.current().dialogue
            val sessionId = kotlin.test.assertNotNull(projected?.sessionId)
            assertEquals(DIALOGUE_ID, projected?.dialogueId)
            assertEquals(NPC_ID, projected?.npcId)
            assertEquals("Портовый разговор", projected?.title)
            assertEquals("Капитан", projected?.speaker)
            assertEquals("Что привело тебя сюда?", projected?.body)
            assertNull(projected?.imageId)
            assertEquals(false, projected?.terminal)
            assertEquals(
                listOf(RenderChoice("work", "Ищу работу"), RenderChoice("leave", "Уйти")),
                projected?.choices,
            )

            provider.dispatch(
                org.oncraft.render.api.RenderCommand(
                    commandId = "close",
                    kind = org.oncraft.render.api.RenderCommandKind.CLOSE_DIALOGUE,
                    sessionId = sessionId,
                ),
            ).getOrThrow()
            assertNull(provider.refresh())
            assertNull(provider.current().dialogue)
            assertNull(provider.current().market)
        } finally {
            f.close()
        }
    }

    @Test
    fun `refresh projects only active and current giver membership with rewards and step image`() = runBlocking {
        val activities = listOf(
            activity(
                id = "offer",
                title = "Заказ",
                source = ActivitySource.STATION,
                giverFacilityId = HUB_FACILITY_ID,
                reward = Reward(
                    credits = 100,
                    items = listOf(ItemReward("medkit", 2)),
                    reputation = mapOf("rangers" to 5),
                    unlocks = listOf("station"),
                    nextActivities = listOf("next"),
                ),
            ),
            activity(id = "event", title = "Событие", source = ActivitySource.EVENT),
            activity(id = "remote", source = ActivitySource.STATION, giverFacilityId = OTHER_FACILITY_ID),
            activity(id = "hidden", source = ActivitySource.EVENT, hidden = true),
            activity(id = "once", source = ActivitySource.STATION, giverFacilityId = HUB_FACILITY_ID),
            activity(
                id = "repeat",
                source = ActivitySource.STATION,
                giverFacilityId = HUB_FACILITY_ID,
                repeatable = true,
            ),
        )
        val player = PlayerState.Active(
            playerId = PLAYER_ID,
            credits = 725,
            activities = ActivityState(
                active = mapOf(
                    "event" to ActiveActivity("event", "step", progress = 2),
                    "hidden" to ActiveActivity("hidden", "step"),
                ),
                completed = setOf("once", "repeat"),
            ),
        )
        val f = fixture(activities = activities, player = player)
        try {
            val provider = f.provider()

            assertNull(provider.refresh())

            val interaction = provider.current()
            assertEquals(725, interaction.credits)
            assertEquals(listOf("offer", "event", "repeat"), interaction.activities.map { it.activityId })
            val offer = interaction.activities[0]
            assertEquals(RenderActivityStatus.AVAILABLE, offer.status)
            assertTrue(offer.canAccept)
            assertFalse(offer.canTurnIn)
            assertNull(offer.currentStepId)
            assertNull(offer.imageId)
            assertEquals(100, offer.reward.credits)
            assertEquals(listOf(RenderItemReward("medkit", 2)), offer.reward.items)
            assertEquals(mapOf("rangers" to 5), offer.reward.reputation)
            assertEquals(listOf("station"), offer.reward.unlocks)
            assertEquals(listOf("next"), offer.reward.nextActivityIds)

            val event = interaction.activities[1]
            assertEquals(RenderActivityStatus.ACTIVE, event.status)
            assertEquals("step", event.currentStepId)
            assertEquals(2, event.progress)
            assertEquals("Выбрать действие", event.objective)
            assertEquals("event/step", event.imageId)

            val repeat = interaction.activities[2]
            assertEquals(RenderActivityStatus.AVAILABLE, repeat.status)
            assertTrue(repeat.canAccept)
        } finally {
            f.close()
        }
    }

    @Test
    fun `refresh awaits queued events and projects ready then completed membership`() = runBlocking {
        val f = fixture(activities = listOf(talkActivity()))
        try {
            val provider = f.provider()
            f.interactions.acceptActivity(ACTIVITY_ID).getOrThrow()
            f.activities.enqueue(dialogueCompleted())

            assertNull(provider.refresh())

            val ready = provider.current().activities.single()
            assertEquals(RenderActivityStatus.READY_TO_TURN_IN, ready.status)
            assertTrue(ready.readyToTurnIn)
            assertTrue(ready.canTurnIn)
            assertFalse(ready.canAccept)

            f.interactions.turnInActivity(ACTIVITY_ID).getOrThrow()
            assertNull(provider.refresh())
            assertTrue(provider.current().activities.isEmpty())
        } finally {
            f.close()
        }
    }

    @Test
    fun `refresh hides only unavailable choices and computes enabled with command equivalent providers`() = runBlocking {
        val step = Step(
            id = "choice",
            condition = Condition(ConditionType.CHOICE),
            choices = listOf(
                Choice(id = "always", text = "Всегда"),
                Choice(id = "allowed", text = "Разрешено", condition = FinaleCondition.FlagSet("allowed")),
                Choice(id = "denied", text = "Запрещено", condition = FinaleCondition.FlagSet("missing")),
                Choice(id = "item", text = "Предмет", condition = FinaleCondition.ItemHeld("key")),
                Choice(id = "hidden", text = "Скрыто", hideIfLocked = true),
                Choice(
                    id = "hiddenDenied",
                    text = "Скрыто и запрещено",
                    condition = FinaleCondition.FlagSet("missing"),
                    hideIfLocked = true,
                ),
            ),
        )
        val activity = activity(id = ACTIVITY_ID, source = ActivitySource.EVENT).copy(steps = listOf(step))
        val player = PlayerState.Active(
            playerId = PLAYER_ID,
            flags = setOf("allowed"),
            activities = ActivityState(active = mapOf(ACTIVITY_ID to ActiveActivity(ACTIVITY_ID, "choice"))),
        )
        val f = fixture(activities = listOf(activity), player = player)
        try {
            f.playerEngine.addItem("key", 1).getOrThrow()
            val provider = f.provider()

            assertNull(provider.refresh())

            assertEquals(
                listOf(
                    RenderChoice("always", "Всегда", enabled = true),
                    RenderChoice("allowed", "Разрешено", enabled = true),
                    RenderChoice("denied", "Запрещено", enabled = false),
                    RenderChoice("item", "Предмет", enabled = true),
                    RenderChoice("hidden", "Скрыто", enabled = true),
                ),
                provider.current().activities.single().choices,
            )
            assertTrue(
                provider.dispatch(
                    org.oncraft.render.api.RenderCommand(
                        commandId = "denied",
                        kind = org.oncraft.render.api.RenderCommandKind.CHOOSE_ACTIVITY,
                        targetId = ACTIVITY_ID,
                        choiceId = "denied",
                    ),
                ) is org.oncraft.core.errors.Result.Failure,
            )
            assertTrue(
                provider.dispatch(
                    org.oncraft.render.api.RenderCommand(
                        commandId = "item",
                        kind = org.oncraft.render.api.RenderCommandKind.CHOOSE_ACTIVITY,
                        targetId = ACTIVITY_ID,
                        choiceId = "item",
                    ),
                ) is org.oncraft.core.errors.Result.Success,
            )
        } finally {
            f.close()
        }
    }

    @Test
    fun `market projection and purchase use production slices and exact ownership`() = runBlocking {
        val player = PlayerState.Active(
            playerId = PLAYER_ID,
            credits = 500,
            ship = ShipInstance("player-ship", "scout", hullId = "hull_mk1"),
        )
        val f = fixture(player = player, initialFacilityId = MARKET_FACILITY_ID)
        try {
            val provider = f.provider()
            assertNull(provider.refresh())
            assertEquals(
                RenderMarketOffer("laser_mk1", "MODULE", 100, ownedCount = 0, canBuy = true, sellPrice = 50),
                provider.current().market?.offers?.single(),
            )

            val result = provider.dispatch(
                RenderCommand(
                    commandId = "buy-module",
                    kind = RenderCommandKind.BUY_MARKET_ITEM,
                    targetId = "laser_mk1",
                    quantity = 1,
                ),
            )

            assertIs<Result.Success<*>>(result)
            assertNull(provider.refresh())
            assertEquals(400, provider.current().credits)
            assertEquals(1, provider.current().market?.offers?.single()?.ownedCount)
            val updatedPlayer = f.playerEngine.current().getOrThrow() as PlayerState.Active
            assertEquals(1, updatedPlayer.inventory.totalCount("laser_mk1"))
        } finally {
            f.close()
        }
    }

    @Test
    fun `market purchase without credits is rejected without mutation`() = runBlocking {
        val player = PlayerState.Active(
            playerId = PLAYER_ID,
            credits = 0,
            ship = ShipInstance("player-ship", "scout", hullId = "hull_mk1"),
        )
        val f = fixture(player = player, initialFacilityId = MARKET_FACILITY_ID)
        try {
            val provider = f.provider()
            assertNull(provider.refresh())
            assertFalse(provider.current().market?.offers?.single()?.canBuy == true)

            val result = provider.dispatch(
                RenderCommand(
                    commandId = "buy-without-credits",
                    kind = RenderCommandKind.BUY_MARKET_ITEM,
                    targetId = "laser_mk1",
                    quantity = 1,
                ),
            )

            assertIs<Result.Failure>(result)
            assertTrue(result.error.message.orEmpty().contains("NotEnoughCredits"))
            assertNull(provider.refresh())
            assertEquals(0, provider.current().credits)
            assertEquals(0, provider.current().market?.offers?.single()?.ownedCount)
            val updatedPlayer = f.playerEngine.current().getOrThrow() as PlayerState.Active
            assertEquals(0, updatedPlayer.inventory.totalCount("laser_mk1"))
        } finally {
            f.close()
        }
    }

    @Test
    fun `refresh projects current player identity and reputation`() = runBlocking {
        val player = PlayerState.Active(
            playerId = PLAYER_ID,
            name = "Рейнджер",
            reputation = mapOf("rangers" to 25, "pirates" to -15),
        )
        val f = fixture(player = player)
        try {
            val provider = f.provider()

            assertNull(provider.refresh())

            val projected = provider.current().player
            assertEquals(PLAYER_ID, projected?.playerId)
            assertEquals("Рейнджер", projected?.name)
            assertEquals(mapOf("rangers" to 25, "pirates" to -15), projected?.reputation)
        } finally {
            f.close()
        }
    }

    @Test
    fun `refresh resolves placeholders into plain text and rich segments`() = runBlocking {
        val dialogue = Dialogue(
            id = DIALOGUE_ID,
            title = "Диалог {name:npc:$NPC_ID} {day}",
            startNodeId = "start",
            nodes = mapOf(
                "start" to DialogueNode(
                    id = "start",
                    speaker = "Капитан",
                    text = "Баланс {credits}",
                    choices = listOf(DialogueChoice(id = "go", text = "К {name:faction:rangers}")),
                ),
            ),
        )
        val step = Step(
            id = "choice",
            condition = Condition(ConditionType.CHOICE),
            day = 4,
            choices = listOf(Choice(id = "go", text = "Идти {name:npc:$NPC_ID}")),
            objective = ObjectiveSpec(ObjectiveType.NONE, text = "Собрать {stat:trust} / день {day}"),
        )
        val activity = Activity(
            id = ACTIVITY_ID,
            kind = ActivityKind.WORK,
            title = "Баланс {credits}",
            description = "{if flag:lied}лгал{/if}{if flag:missing}секрет{/if} " +
                "{rep:rangers} {rep:pirates} {item:ore} {stat:trust} {flag:lied}",
            source = ActivitySource.STATION,
            giverFacilityId = HUB_FACILITY_ID,
            steps = listOf(step),
        )
        val player = PlayerState.Active(
            playerId = PLAYER_ID,
            credits = 725,
            reputation = mapOf("rangers" to 25, "pirates" to -15),
            flags = setOf("lied"),
            activities = ActivityState(
                active = mapOf(
                    ACTIVITY_ID to ActiveActivity(
                        ACTIVITY_ID,
                        "choice",
                        questStats = mapOf("inv:ore" to 2, "trust" to 7),
                    ),
                ),
            ),
        )
        val templates = TemplateRegistry().apply {
            register(NpcTemplate(id = NPC_ID, name = "Капитан"))
        }
        val factions = FactionRegistry().apply {
            register(Faction(id = "rangers", name = "Рейнджеры"))
        }
        val f = fixture(activities = listOf(activity), dialogues = listOf(dialogue), player = player)
        try {
            val provider = f.provider(templateRegistry = templates, factionRegistry = factions)
            provider.dispatch(
                RenderCommand(commandId = "start", kind = RenderCommandKind.START_HUB_DIALOGUE),
            ).getOrThrow()
            assertNull(provider.refresh())

            val projectedDialogue = kotlin.test.assertNotNull(provider.current().dialogue)
            assertEquals("Диалог Капитан 1", projectedDialogue.title)
            assertEquals(
                RenderRichText(
                    listOf(
                        RenderTextSegment("Диалог ", token = "default"),
                        RenderTextSegment("Капитан", token = "name", bold = true),
                        RenderTextSegment(" ", token = "default"),
                        RenderTextSegment("1", token = "day"),
                    ),
                ),
                projectedDialogue.richTitle,
            )
            assertNull(projectedDialogue.richSpeaker)
            assertEquals("Баланс 725", projectedDialogue.body)
            assertEquals(
                RenderRichText(
                    listOf(
                        RenderTextSegment("Баланс ", token = "default"),
                        RenderTextSegment("725", token = "credits", bold = true),
                    ),
                ),
                projectedDialogue.richBody,
            )
            val dialogueChoice = projectedDialogue.choices.single()
            assertEquals("К Рейнджеры", dialogueChoice.text)
            assertEquals(
                RenderRichText(
                    listOf(
                        RenderTextSegment("К ", token = "default"),
                        RenderTextSegment("Рейнджеры", token = "name", bold = true),
                    ),
                ),
                dialogueChoice.richText,
            )

            val projectedActivity = provider.current().activities.single()
            assertEquals("Баланс 725", projectedActivity.title)
            assertEquals(
                RenderRichText(
                    listOf(
                        RenderTextSegment("Баланс ", token = "default"),
                        RenderTextSegment("725", token = "credits", bold = true),
                    ),
                ),
                projectedActivity.richTitle,
            )
            assertEquals("лгал +25 -15 есть 7 да", projectedActivity.body)
            assertEquals(
                RenderRichText(
                    listOf(
                        RenderTextSegment("лгал ", token = "default"),
                        RenderTextSegment("+25", token = "reputation", bold = true),
                        RenderTextSegment(" ", token = "default"),
                        RenderTextSegment("-15", token = "reputation_negative", bold = true),
                        RenderTextSegment(" ", token = "default"),
                        RenderTextSegment("есть", token = "item"),
                        RenderTextSegment(" ", token = "default"),
                        RenderTextSegment("7", token = "stat"),
                        RenderTextSegment(" ", token = "default"),
                        RenderTextSegment("да", token = "flag"),
                    ),
                ),
                projectedActivity.richBody,
            )
            assertEquals("Собрать 7 / день 4", projectedActivity.objective)
            assertEquals(
                RenderRichText(
                    listOf(
                        RenderTextSegment("Собрать ", token = "default"),
                        RenderTextSegment("7", token = "stat"),
                        RenderTextSegment(" / день ", token = "default"),
                        RenderTextSegment("4", token = "day"),
                    ),
                ),
                projectedActivity.richObjective,
            )
            val activityChoice = projectedActivity.choices.single()
            assertEquals("Идти Капитан", activityChoice.text)
            assertEquals(
                RenderRichText(
                    listOf(
                        RenderTextSegment("Идти ", token = "default"),
                        RenderTextSegment("Капитан", token = "name", bold = true),
                    ),
                ),
                activityChoice.richText,
            )
        } finally {
            f.close()
        }
    }

    @Test
    fun `refresh keeps unresolved placeholders as unknown rich tokens`() = runBlocking {
        val dialogue = Dialogue(
            id = DIALOGUE_ID,
            title = "Имя {name:npc:ghost}",
            startNodeId = "start",
            nodes = mapOf(
                "start" to DialogueNode(
                    id = "start",
                    speaker = "Капитан",
                    text = "Ты {credits}",
                    choices = listOf(DialogueChoice(id = "go", text = "Уйти")),
                ),
            ),
        )
        val player = PlayerState.Active(playerId = PLAYER_ID, credits = 500)
        val f = fixture(dialogues = listOf(dialogue), player = player)
        try {
            val provider = f.provider()
            provider.dispatch(
                RenderCommand(commandId = "start", kind = RenderCommandKind.START_HUB_DIALOGUE),
            ).getOrThrow()
            assertNull(provider.refresh())

            val projected = kotlin.test.assertNotNull(provider.current().dialogue)
            assertEquals("Имя {name:npc:ghost}", projected.title)
            assertEquals(
                RenderRichText(
                    listOf(
                        RenderTextSegment("Имя ", token = "default"),
                        RenderTextSegment("{name:npc:ghost}", token = "unknown"),
                    ),
                ),
                projected.richTitle,
            )
            assertEquals("Ты 500", projected.body)
            val choice = projected.choices.single()
            assertEquals("Уйти", choice.text)
            assertNull(choice.richText)
        } finally {
            f.close()
        }
    }

    private fun fixture(
        activities: List<Activity> = emptyList(),
        dialogues: List<Dialogue> = emptyList(),
        player: PlayerState.Active = PlayerState.Active(playerId = PLAYER_ID, inventory = Inventory.EMPTY),
        initialFacilityId: String = HUB_FACILITY_ID,
    ): Fixture {
        val activityRegistry = ActivityRegistry()
        activities.forEach(activityRegistry::register)
        val dialogueRegistry = DialogueRegistry()
        dialogues.forEach(dialogueRegistry::register)
        val eventBus = InMemoryEventBus()
        val galaxy = GalaxyEngine(eventBus)
        val system = StarSystem(
            id = SYSTEM_ID,
            name = "Sol",
            planets = listOf(
                Planet(
                    id = PLANET_ID,
                    name = "Earth",
                    facilities = listOf(
                        Facility(
                            id = HUB_FACILITY_ID,
                            name = "Hub",
                            type = FacilityType.SPACEPORT,
                            hubDialogueId = DIALOGUE_ID,
                            hubNpcId = NPC_ID,
                        ),
                        Facility(OTHER_FACILITY_ID, "Other", FacilityType.MARKET),
                        Facility(MARKET_FACILITY_ID, "Market", FacilityType.MARKET),
                    ),
                ),
            ),
        )
        runBlocking {
            galaxy.start(
                Galaxy(
                    id = "galaxy",
                    title = "Galaxy",
                    startSystemId = SYSTEM_ID,
                    systems = mapOf(SYSTEM_ID to system),
                    routes = emptyList(),
                ),
            ).getOrThrow()
            galaxy.land(PLANET_ID).getOrThrow()
            galaxy.enterFacility(initialFacilityId).getOrThrow()
        }
        val playerEngine = PlayerEngine(PLAYER_ID, player, eventBus)
        val activitySlices = ActivitySlices(
            engine = ActivityEngine(activityRegistry, emptyMap()),
            registry = activityRegistry,
            playerEngine = playerEngine,
            eventBus = eventBus,
            playerId = PLAYER_ID,
            itemChecker = ItemChecker { _, _ -> true },
            statConfigs = emptyMap(),
        )
        val dialogueEngine = DialogueEngine(dialogueRegistry, eventBus)
        val interactions = InteractionSession(
            dialogues = dialogueEngine,
            activities = activitySlices,
            actionApplier = PlayerDialogueActionApplier(playerEngine),
            players = playerEngine,
            galaxy = galaxy,
            activityRegistry = activityRegistry,
            localPlayerId = PLAYER_ID,
            transitionMutex = Mutex(),
        )
        val markets = MarketSlices(
            markets = mapOf(
                MARKET_FACILITY_ID to Market(
                    facilityId = MARKET_FACILITY_ID,
                    tabs = listOf(
                        MarketTab(
                            id = "modules",
                            labelKey = "Modules",
                            offers = listOf(MarketOffer(MarketKind.MODULE, "laser_mk1", price = 100)),
                        ),
                    ),
                ),
            ),
            engine = MarketEngine,
            playerEngine = playerEngine,
        )
        return Fixture(galaxy, dialogueEngine, activitySlices, interactions, playerEngine, activityRegistry, markets)
    }

    private fun dialogueCompleted() = DialogueCompletedEvent(
        eventId = "dialogue-complete",
        timestampMs = 1,
        playerId = PLAYER_ID,
        npcId = NPC_ID,
        dialogueId = DIALOGUE_ID,
    )

    private data class Fixture(
        val galaxy: GalaxyEngine,
        val dialogues: DialogueEngine,
        val activities: ActivitySlices,
        val interactions: InteractionSession,
        val playerEngine: PlayerEngine,
        val activityRegistry: ActivityRegistry,
        val markets: MarketSlices,
    ) {
        fun provider(
            templateRegistry: TemplateRegistry? = null,
            factionRegistry: FactionRegistry? = null,
        ) = InteractionBoundary(
            interactions = interactions,
            quests = org.oncraft.app.slices.session.quest.QuestSessionImpl(
                activities = activities,
                activityEngine = ActivityEngine(activityRegistry, emptyMap()),
                registry = activityRegistry,
                playerEngine = playerEngine,
                playerId = PLAYER_ID,
                itemChecker = ItemChecker { _, _ -> true },
            ),
            activities = activities,
            players = playerEngine,
            dialogues = dialogues,
            galaxy = galaxy,
            activityRegistry = activityRegistry,
            markets = markets,
            templateRegistry = templateRegistry,
            factionRegistry = factionRegistry,
        )

        fun close() = activities.close()
    }

    private companion object {
        const val PLAYER_ID = "player"
        const val SYSTEM_ID = "sol"
        const val PLANET_ID = "earth"
        const val HUB_FACILITY_ID = "hub"
        const val OTHER_FACILITY_ID = "other"
        const val MARKET_FACILITY_ID = "earth_market"
        const val DIALOGUE_ID = "hub-dialogue"
        const val NPC_ID = "hub-npc"
        const val ACTIVITY_ID = "quest"

        fun activity(
            id: String,
            title: String = id,
            source: ActivitySource,
            giverFacilityId: String? = null,
            repeatable: Boolean = false,
            hidden: Boolean = false,
            reward: Reward = Reward.EMPTY,
        ) = Activity(
            id = id,
            kind = ActivityKind.WORK,
            title = title,
            description = "Описание $id",
            source = source,
            giverFacilityId = giverFacilityId,
            repeatable = repeatable,
            hidden = hidden,
            reward = reward,
            steps = listOf(
                Step(
                    id = "step",
                    condition = Condition(ConditionType.WAIT),
                    sceneText = "Сцена $id",
                    imageId = "$id/step",
                    objective = ObjectiveSpec(ObjectiveType.NONE, text = "Выбрать действие"),
                ),
            ),
        )

        fun talkActivity() = Activity(
            id = ACTIVITY_ID,
            kind = ActivityKind.WORK,
            title = "Talk",
            source = ActivitySource.STATION,
            giverFacilityId = HUB_FACILITY_ID,
            returnToGiver = true,
            steps = listOf(
                Step(
                    id = "talk",
                    condition = Condition(ConditionType.TALK_TO, npcId = NPC_ID, dialogueId = DIALOGUE_ID),
                ),
            ),
        )
    }
}
