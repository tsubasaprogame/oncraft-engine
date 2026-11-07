package org.oncraft.render.bridge

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.runBlocking
import org.oncraft.app.slices.root.RootSlices
import org.oncraft.app.slices.session.GameLoop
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
    startNearLandingTarget(session, System.getProperty("oncraft.render.startNear"))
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
    val connectedPlayers = ConnectedPlayerRegistry()
    val itemTransferBoundary = ItemTransferBoundary(
        root.session.playerEngine,
        players = connectedPlayers,
    )
    val interactionBoundary = InteractionBoundary(
        interactions = root.session.interactions,
        quests = root.session.quests,
        activities = root.session.activitySlices,
        players = root.session.playerEngine,
        dialogues = root.domain.dialogueEngine,
        galaxy = root.domain.galaxyEngine,
        activityRegistry = root.registry.activity,
        markets = root.session.marketSlices,
        itemTransfers = itemTransferBoundary,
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
        itemTransferBoundary = itemTransferBoundary,
        hyperjumpBoundary = hyperjumpBoundary,
    )
    val clientSessions = ClientSessionRegistry(
        rootPlayer = root.session.playerEngine,
        rootGate = gate,
        connectedPlayers = connectedPlayers,
        rootInteraction = interactionBoundary,
    )
    val server = RenderTcpServer(
        port = System.getProperty("oncraft.render.port")?.toInt() ?: 4747,
        onCommand = gate::submit,
        multiClient = true,
        onClientCommand = clientSessions::submit,
        onClientConnected = clientSessions::connect,
        onClientDisconnected = clientSessions::disconnect,
        snapshotForClient = clientSessions::snapshotForClient,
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
        hyperjumpBoundary = hyperjumpBoundary,
    )
    startBridgeGalaxy(galaxy, root.domain.galaxyEngine)
    server.start()
    runtime.initialize()

    val timeScale = configuredTimeScale()
    val loop = GameLoop(
        tickSource = { hyperjumpBoundary.currentSession },
        isPaused = { false },
        timeScale = { timeScale },
        onTick = {},
        onWorldTick = { current, tick ->
            root.session.aggregateTicker.tick(tick)
            root.session.tickReputationDecay(current.gameTime.totalHours.toLong())
        },
        onTickBatchDone = { ranTicks ->
            publishSnapshotAfterBatch(ranTicks, runtime::publishSnapshot)
        },
    )
    val cleaned = AtomicBoolean(false)
    val cleanup = {
        if (cleaned.compareAndSet(false, true)) {
            loop.stop()
            server.close()
            root.session.close()
        }
    }
    Runtime.getRuntime().addShutdownHook(Thread(cleanup, "render-bridge-shutdown"))
    println("OnCraft headless bridge: system=$systemId, loopback port=${server.localPort}")
    try {
        while (currentCoroutineContext().isActive) {
            runtime.drainCommands()
            clientSessions.drainSecondary(hyperjumpBoundary.currentSession, server)
            clientSessions.refreshAndPublish(server)
            delay(TickConfig.LOGIC_INTERVAL_MS)
            loop.runOnce()
        }
    } finally {
        cleanup()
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
