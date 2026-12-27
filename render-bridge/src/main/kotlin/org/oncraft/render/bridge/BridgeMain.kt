package org.oncraft.render.bridge

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.runBlocking
import org.oncraft.app.slices.root.RootSlices
import org.oncraft.core.errors.Result
import org.oncraft.app.slices.session.GameLoop
import org.oncraft.app.slices.session.engine.LiveGameEngine
import org.oncraft.galaxy.engine.GalaxyEngineAPI
import org.oncraft.galaxy.model.Galaxy
import org.oncraft.tick.model.TickConfig
import org.oncraft.world.model.InstanceLocation
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.random.Random

fun main() = runBlocking {
    val root = RootSlices.bootstrap(emptyArray())
    val galaxy = root.content.galaxySource.load().getOrThrow()
    val systemId = System.getProperty("oncraft.systemId") ?: galaxy.startSystemId
    val session = root.session.sessionLoader(systemId)
        ?: error("System not found: $systemId")
    val startClearance = System.getProperty("oncraft.render.startNearClearance")
        ?.toInt()
        ?.also { require(it >= 0) { "startNearClearance must be >= 0" } }
        ?: 0
    startNearLandingTarget(
        session,
        System.getProperty("oncraft.render.startNear"),
        startClearance,
    )
    prepareCombatStand(session, System.getProperty("oncraft.render.combatStand").toBoolean()) {
        val instance = root.session.instanceRegistry.all()
            .filter { inst ->
                inst.isAlive &&
                    (inst.location as? InstanceLocation.InHangar)?.hangar?.systemId == systemId
            }
            .minByOrNull { it.instanceId }
            ?: return@prepareCombatStand null
        val player = session.playerShip() ?: return@prepareCombatStand null
        val seed = root.config.gameSeed
            .xor(systemId.hashCode().toLong())
            .xor(instance.instanceId.hashCode().toLong())
        root.session.systemSpawner.rebuildShip(instance, player.coordinates, Random(seed))
    }
    val interactionBoundary = InteractionBoundary(
        interactions = root.session.interactions,
        quests = root.session.quests,
        activities = root.session.activitySlices,
        players = root.session.playerEngine,
        dialogues = root.domain.dialogueEngine,
        galaxy = root.domain.galaxyEngine,
        activityRegistry = root.registry.activity,
        markets = root.session.marketSlices,
        templateRegistry = root.registry.template,
        factionRegistry = root.registry.faction,
    )
    val hyperjumpBoundary = HyperjumpBoundary(
        initialSession = session,
        galaxy = root.domain.galaxyEngine,
        sessionLoader = root.session.sessionLoader,
        dematerializeSystem = root.session::dematerializeSystem,
    )
    val gate = CommandGate(
        locationTransitions = root.session.locationTransitions,
        interactionBoundary = interactionBoundary,
        hyperjumpBoundary = hyperjumpBoundary,
        uiActionBoundary = DispatchingUiActionBoundary.withDefaults(
            mapOf(
                "start-hub-dialogue" to { command ->
                    interactionBoundary.dispatch(
                        command.copy(kind = org.oncraft.render.api.RenderCommandKind.START_HUB_DIALOGUE),
                        tick = 0L,
                    )
                },
                "close-dialogue" to { command ->
                    val sessionId = command.uiActionPayload?.takeIf { it.isNotBlank() }
                    if (sessionId == null) {
                        org.oncraft.core.errors.Result.Failure(
                            org.oncraft.core.errors.OnCraftError.ValidationError("close-dialogue requires sessionId payload"),
                        )
                    } else {
                        interactionBoundary.dispatch(
                            command.copy(
                                kind = org.oncraft.render.api.RenderCommandKind.CLOSE_DIALOGUE,
                                sessionId = sessionId,
                            ),
                            tick = 0L,
                        )
                    }
                },
                "choose-dialogue" to { command ->
                    val payload = command.uiActionPayload.orEmpty()
                    val parts = payload.split('|', limit = 2)
                    val sessionId = parts.getOrNull(0)?.takeIf { it.isNotBlank() }
                    val choiceId = parts.getOrNull(1)?.takeIf { it.isNotBlank() }
                    if (sessionId == null || choiceId == null) {
                        org.oncraft.core.errors.Result.Failure(
                            org.oncraft.core.errors.OnCraftError.ValidationError("choose-dialogue requires 'sessionId|choiceId' payload"),
                        )
                    } else {
                        interactionBoundary.dispatch(
                            command.copy(
                                kind = org.oncraft.render.api.RenderCommandKind.CHOOSE_DIALOGUE,
                                sessionId = sessionId,
                                choiceId = choiceId,
                            ),
                            tick = 0L,
                        )
                    }
                },
                "refuel" to { command ->
                    interactionBoundary.dispatch(
                        command.copy(kind = org.oncraft.render.api.RenderCommandKind.REFUEL),
                        tick = 0L,
                    )
                },
                "accept-activity" to { command ->
                    val activityId = command.uiActionPayload?.takeIf { it.isNotBlank() }
                    if (activityId == null) {
                        org.oncraft.core.errors.Result.Failure(
                            org.oncraft.core.errors.OnCraftError.ValidationError("accept-activity requires activityId payload"),
                        )
                    } else {
                        interactionBoundary.dispatch(
                            command.copy(
                                kind = org.oncraft.render.api.RenderCommandKind.ACCEPT_ACTIVITY,
                                targetId = activityId,
                            ),
                            tick = 0L,
                        )
                    }
                },
            ),
        ),
    )
    val server = RenderTcpServer(
        port = System.getProperty("oncraft.render.port")?.toInt() ?: 4747,
        onCommand = gate::submit,
        disconnectedAckRetention = 256,
        protocolMode = RenderProtocolMode.parse(System.getProperty("oncraft.render.protocol")),
    )
    val benchmarkShipCount = BenchmarkScene.parseShipCount(System.getProperty("oncraft.render.shipCount"))
    val runtime = BridgeRuntime(
        session,
        SnapshotMapper(
            weaponResolver = root.session.moduleWeaponResolver,
            moduleDurabilitySnapshot = {
                val active = (runBlocking { root.session.playerEngine.current() } as?
                    org.oncraft.core.errors.Result.Success)
                    ?.value as? org.oncraft.player.model.PlayerState.Active
                { instanceId -> active?.inventory?.find(instanceId)?.durability }
            },
        ),
        gate,
        server,
        locationProvider = LocationSnapshotProvider(root.domain.galaxyEngine),
        interactionProvider = interactionBoundary,
        snapshotTransform = { BenchmarkScene.withShipCount(it, benchmarkShipCount) },
        locationTransitions = root.session.locationTransitions,
        hyperjumpBoundary = hyperjumpBoundary,
    )
    startBridgeGalaxy(galaxy, root.domain.galaxyEngine)
    server.start()
    runtime.initialize()

    val timeScale = configuredTimeScale()
    val enginePath = configuredEnginePath()
    val aggregateWorld: (org.oncraft.session.api.FlightSession, Long) -> Unit =
        { current, tick ->
            root.session.aggregateTicker.tick(tick)
            root.session.tickReputationDecay(current.gameTime.totalHours.toLong())
            Unit
        }
    val cleaned = AtomicBoolean(false)
    var stopLoop: () -> Unit = {}
    val cleanup = {
        if (cleaned.compareAndSet(false, true)) {
            stopLoop()
            server.close()
            root.session.close()
        }
    }
    Runtime.getRuntime().addShutdownHook(Thread(cleanup, "render-bridge-shutdown"))
    println("OnCraft headless bridge: system=$systemId, loopback port=${server.localPort}")
    try {
        when (enginePath) {
            EnginePath.ENGINE -> {
                val host = BridgeLiveHost(
                    tickSource = { hyperjumpBoundary.currentSession },
                    runtime = runtime,
                    isPaused = { false },
                    timeScale = { timeScale },
                    onWorldTick = aggregateWorld,
                )
                stopLoop = host::stop
                val engine = LiveGameEngine.create(host)
                try {
                    engine.start()
                    while (currentCoroutineContext().isActive) {
                        engine.runFrame()
                        delay(TickConfig.LOGIC_INTERVAL_MS)
                    }
                } finally {
                    engine.shutdown()
                }
            }

            EnginePath.LEGACY -> {
                val loop = GameLoop(
                    tickSource = { hyperjumpBoundary.currentSession },
                    isPaused = { false },
                    timeScale = { timeScale },
                    onTick = {},
                    onWorldTick = aggregateWorld,
                    onTickBatchDone = { ranTicks ->
                        publishSnapshotAfterBatch(ranTicks, runtime::publishSnapshot)
                    },
                )
                stopLoop = loop::stop
                while (currentCoroutineContext().isActive) {
                    runtime.drainCommands()
                    delay(TickConfig.LOGIC_INTERVAL_MS)
                    loop.runOnce()
                    runtime.completePendingLanding()
                }
            }
        }
    } finally {
        cleanup()
    }
}

internal enum class EnginePath {
    /** EngineApp/Schedule drives the existing loop steps (default). */
    ENGINE,

    /** Pre-engine manual bridge loop; kept until parity is proven in the field. */
    LEGACY,
}

internal fun configuredEnginePath(
    raw: String? = System.getProperty("oncraft.engine.path"),
): EnginePath {
    if (raw == null) return EnginePath.ENGINE
    return when (val value = raw.trim().lowercase()) {
        "", "engine", "live" -> EnginePath.ENGINE
        "legacy", "manual" -> EnginePath.LEGACY
        else -> throw IllegalArgumentException(
            "oncraft.engine.path must be 'engine' or 'legacy', got '$raw'",
        )
    }
}


internal fun publishSnapshotAfterBatch(ranTicks: Boolean, publishSnapshot: () -> Unit) {
    if (ranTicks) publishSnapshot()
}

internal fun configuredTimeScale(): Double {
    val property = "oncraft.render.timeScale"
    val raw = System.getProperty(property) ?: return 1.0
    val value = raw.trim().toDoubleOrNull()
    require(value != null && value in 0.5..5.0) {
        "$property must be a finite number in 0.5..5.0, got '$raw'"
    }
    return value
}

internal suspend fun startBridgeGalaxy(galaxy: Galaxy, galaxyEngine: GalaxyEngineAPI) {
    galaxyEngine.start(galaxy).getOrThrow()
}
