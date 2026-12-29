package org.oncraft.net.mode

import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result
import org.oncraft.net.Ack
import org.oncraft.net.InputFrame
import org.oncraft.net.NetAuth
import org.oncraft.net.NetCommand
import org.oncraft.net.NetErrorCode
import org.oncraft.net.NetEvent
import org.oncraft.net.NetProtocol
import org.oncraft.net.NetProtocolException
import org.oncraft.net.NetRole
import org.oncraft.net.NetSession
import org.oncraft.net.NetSessionState
import org.oncraft.net.Snapshot
import org.oncraft.uicontrol.AuditEntry
import org.oncraft.uicontrol.Effect
import org.oncraft.uicontrol.EffectDecision
import org.oncraft.uicontrol.Principal
import java.net.InetAddress
import java.util.ArrayDeque
import java.lang.ref.WeakReference
import java.util.TreeMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean

/** A protocol error observed by the host. Duplicate/out-of-order inputs are recoverable. */
data class HostRejection(
    val code: NetErrorCode,
    val playerId: String?,
    val sessionId: String?,
    val message: String,
)

/** Result of one host tick. */
data class HostTick(
    val tick: Long,
    val checksum: String,
    val stateChecksum: String,
    val players: List<PlayerSnapshot>,
    val acceptedInputs: Int,
    val snapshot: WorldSnapshot,
)

/**
 * Host-authoritative network mode over framed TCP.
 *
 * Lifecycle:
 * 1. [bind] creates a [TcpServer] on `bindAddress` (loopback by default, port `0` means
 *    ephemeral) and starts one daemon accept thread. Accepted sockets are placed on a
 *    thread-safe queue.
 * 2. [poll] drains accepted sockets, creates one server [NetSession] per connection (with a unique
 *    deterministic session-id prefix), and processes all queued envelopes. Handshake, sequence
 *    checks and session-id checks belong to `:net-protocol`.
 * 3. [tick] applies accepted input frames to the [NetworkWorld] in stable `playerId` order,
 *    advances the world by one fixed step, acknowledges accepted sequences and broadcasts a
 *    [Snapshot] to every connected client.
 *
 * The simulation is strictly single-threaded: only the caller of [poll], [tick], [worldSnapshot]
 * and [close] touches world or session state. Socket I/O runs on daemon threads owned by
 * [TcpNetTransport]. Ticks are caller-driven at a fixed rate; the host never sleeps or reads a
 * clock.
 */
class NetworkHost private constructor(
    private val hostId: String,
    private val server: FramedServer,
    private val defaultWorld: NetworkWorld,
    private val protocolVersion: Int,
    private val seed: Long,
    private val authToken: String?,
    private val reconnectGraceTicks: Int,
    private val heartbeatTimeoutTicks: Int,
    private val rateLimiterFactory: InboundRateLimiterFactory,
    private val director: DirectorControl? = null,
    restored: RestoredHostState? = null,
) : AutoCloseable {

    private data class RestoredHostState(
        val hostTick: Long,
        val locations: PlayerLocationRegistry,
        val pocketWorlds: LinkedHashMap<String, NetworkWorld>,
        val pocketPolicies: LinkedHashMap<String, PocketTimePolicy>,
        val pocketPolicyGenerations: LinkedHashMap<String, Long>,
        val eventJournal: PocketEventJournal,
        val reservedSavedPlayerIds: Set<String>,
        val pocketRuntimes: LinkedHashMap<String, PocketRuntime> = linkedMapOf(),
        val applicationCommandHandler: RegisteredApplicationCommandHandler? = null,
        val applicationCommandReceipts: LinkedHashMap<String, StoredApplicationCommandReceipt> = linkedMapOf(),
    )
    private class ClientConnection(
        val session: NetSession,
        val rateLimiter: InboundRateLimiter,
        var lastInboundTick: Long,
    ) {
        var sessionId: String = ""
        var playerId: String? = null
        var ready: Boolean = false
        var closed: Boolean = false
        val pocketEventsLimiter = TokenBucketRateLimiter(8, 8)
        var lastPocketEventsRequestId: Long = 0L
        val applicationCommandLimiter = TokenBucketRateLimiter(8, 8)
        var lastApplicationCommandRequestId: Long = 0L

        /** Principal resolved from the hello's capability token, if any. */
        var principal: Principal? = null
    }

    private class PendingEffect(
        val connection: ClientConnection,
        val principal: Principal,
        val commands: List<NetCommand>,
        val sequence: Long,
    )

    private data class PendingInput(
        val connection: ClientConnection,
        val playerId: String,
        val frame: InputFrame,
        val pocketId: String,
        val locationGeneration: Long,
        val policyGeneration: Long,
    )

    private val connections = mutableListOf<ClientConnection>()
    private val acceptedTransports = ConcurrentLinkedQueue<FramedNetTransport>()
    private val pendingInputs = mutableListOf<PendingInput>()
    private val pendingEffects = mutableListOf<PendingEffect>()
    private val disconnectedSince = TreeMap<String, Long>()
    private val rejectionLog = ArrayDeque<HostRejection>()
    private val locations: PlayerLocationRegistry = restored?.locations ?: PlayerLocationRegistry()
    private val pocketWorlds: LinkedHashMap<String, NetworkWorld> = restored?.pocketWorlds ?: linkedMapOf(
        PlayerLocationRegistry.DEFAULT_POCKET_ID to defaultWorld,
    )
    private val pocketPolicies: LinkedHashMap<String, PocketTimePolicy> = restored?.pocketPolicies ?: linkedMapOf(
        PlayerLocationRegistry.DEFAULT_POCKET_ID to PocketTimePolicy.REALTIME,
    )
    private val pocketPolicyGenerations: LinkedHashMap<String, Long> = restored?.pocketPolicyGenerations ?: linkedMapOf(
        PlayerLocationRegistry.DEFAULT_POCKET_ID to 0L,
    )
    private val pocketPendingTurnSteps = linkedSetOf<String>()
    private val pocketRuntimes = linkedMapOf<String, PocketRuntime>().also { map ->
        restored?.pocketRuntimes?.forEach { (k, v) -> map[k] = v }
    }
    private val quarantinedPockets = linkedSetOf<String>()
    private val closedRuntimeInstances = mutableListOf<WeakReference<PocketRuntime>>()
    private var tickInProgress = false
    private var runtimeCallbackInProgress = false
    private val eventJournal: PocketEventJournal = restored?.eventJournal ?: PocketEventJournal()
    private var stagingPocketId: String? = null
    private val stagedDrafts = mutableListOf<PocketEventDraft>()
    private val stagedIds = linkedSetOf<String>()
    private val reservedDraftIds = linkedSetOf<String>()
    private var stagingGeneration = 0L

    // Application command handler (opt-in). No handler => UNAVAILABLE/NO_HANDLER.
    private data class PendingApplicationCommand(
        val playerId: String,
        val sessionId: String,
        val request: org.oncraft.net.ApplicationCommandRequest,
        val rule: ApplicationCommandRule,
        val admittedPocketId: String,
        val admittedLocationGeneration: Long,
        val admittedPolicyGeneration: Long,
    )
    private data class StoredApplicationCommandReceipt(
        val playerId: String,
        val commandId: String,
        val commandType: String,
        val scope: ApplicationCommandScope,
        val pocketId: String,
        val locationGeneration: Long,
        val policyGeneration: Long,
        val payloadDigest: String,
        val outcomeCode: String,
        val resultPayload: String?,
        val committedHostTick: Long,
    )
    private var applicationCommandHandler: RegisteredApplicationCommandHandler? = restored?.applicationCommandHandler
    private var applicationCommandHandlerQuarantined: Boolean = false
    private val pendingApplicationCommands = ArrayList<PendingApplicationCommand>(MAX_PENDING_APPLICATION_COMMANDS)
    private val applicationCommandReceipts = LinkedHashMap<String, StoredApplicationCommandReceipt>().also {
        restored?.applicationCommandReceipts?.let { src -> it.putAll(src) }
    }
    private val accepting = AtomicBoolean(true)
    private var acceptThread: Thread? = null
    private var connectionCounter: Long = 0L
    private var hostTickCounter: Long = restored?.hostTick ?: 0L
    private var closed: Boolean = false
    private val reservedSavedPlayerIdsState: LinkedHashSet<String> = linkedSetOf<String>().also { it.addAll(restored?.reservedSavedPlayerIds ?: emptySet()) }

    /** Global campaign host tick (monotonic; advances once per successful host step). */
    val hostTick: Long get() = hostTickCounter

    /** Actual bound port, useful when [bind] was called with `0`. */
    val port: Int get() = server.port

    /** Last unexpected listener failure, if any. */
    var lastAcceptError: NetProtocolException? = null
        private set

    /** Saved-roster player IDs reserved until first valid non-spectator admission (sorted). */
    val reservedSavedPlayerIds: List<String> get() = reservedSavedPlayerIdsState.sorted()

    /** Protocol errors in arrival order. The log is capped at [MAX_REJECTIONS]. */
    val rejections: List<HostRejection> get() = rejectionLog.toList()

    /** Ready player ids, sorted and de-duplicated. */
    val readyPlayerIds: List<String>
        get() = connections
            .asSequence()
            .filter { it.ready && !it.closed }
            .mapNotNull { it.playerId }
            .distinct()
            .sorted()
            .toList()

    /** Connections that completed the handshake and are not closed. */
    val connectedClientCount: Int
        get() = connections.count { !it.closed && it.session.state == NetSessionState.CONNECTED }

    /** Accepted input frames waiting for the next [tick]. */
    val pendingInputCount: Int get() = pendingInputs.size
    internal val pendingApplicationCommandCount: Int get() = pendingApplicationCommands.size

    /** Accepted effect commands waiting for the next [tick]. */
    val pendingEffectCount: Int get() = pendingEffects.size

    /** Append-only director audit, including refusals. Empty when no control is configured. */
    fun directorAudit(): List<AuditEntry> = director?.audit() ?: emptyList()

    /**
     * Registers one application-command handler before clients/queued work.
     * Immutable defensive copy of validated rules; no director/effect reuse.
     * Legacy no-persistence registration: capture remains fail-closed when handler is attached.
     */
    fun registerApplicationCommandHandler(
        rules: Map<String, ApplicationCommandRule>,
        handler: ApplicationCommandHandler,
    ): Result<Unit> {
        if (closed) return failure(NetErrorCode.DISCONNECTED, "Host is closed")
        if (tickInProgress || runtimeCallbackInProgress) {
            return failure(NetErrorCode.INVALID_FIELD, "Cannot register application command handler during tick/runtime callback")
        }
        if (applicationCommandHandler != null || applicationCommandHandlerQuarantined) {
            return failure(NetErrorCode.INVALID_FIELD, "Application command handler already registered")
        }
        if (connections.isNotEmpty() || acceptedTransports.isNotEmpty() || pendingApplicationCommands.isNotEmpty()) {
            return failure(NetErrorCode.INVALID_FIELD, "Application command handler must be registered before clients or queued work")
        }
        val validated = when (val r = ApplicationCommandValidation.validateRules(rules)) {
            is Result.Failure -> return r
            is Result.Success -> r.value
        }
        applicationCommandHandler = RegisteredApplicationCommandHandler(validated, handler, persistenceAdapter = null)
        applicationCommandHandlerQuarantined = false
        applicationCommandReceipts.clear()
        return Result.Success(Unit)
    }

    /**
     * Registers one persistent application-command adapter (handler + persistence is the same object).
     * Explicit opt-in: enables v3 checkpoint capture only when quiescent.
     */
    fun registerPersistentApplicationCommandHandler(
        rules: Map<String, ApplicationCommandRule>,
        adapter: ApplicationCommandPersistenceAdapter,
    ): Result<Unit> {
        if (closed) return failure(NetErrorCode.DISCONNECTED, "Host is closed")
        if (tickInProgress || runtimeCallbackInProgress) {
            return failure(NetErrorCode.INVALID_FIELD, "Cannot register application command handler during tick/runtime callback")
        }
        if (applicationCommandHandler != null || applicationCommandHandlerQuarantined) {
            return failure(NetErrorCode.INVALID_FIELD, "Application command handler already registered")
        }
        if (connections.isNotEmpty() || acceptedTransports.isNotEmpty() || pendingApplicationCommands.isNotEmpty()) {
            return failure(NetErrorCode.INVALID_FIELD, "Application command handler must be registered before clients or queued work")
        }
        val validated = when (val r = ApplicationCommandValidation.validateRules(rules)) {
            is Result.Failure -> return r
            is Result.Success -> r.value
        }
        val frozenTypeId = try { adapter.handlerTypeId } catch (t: Throwable) {
            return Result.Failure(NetProtocolException(NetErrorCode.INVALID_FIELD, "Application persistence adapter type lookup failed: ${t.message ?: t::class.simpleName}", t))
        }
        val frozenSchemaVersion = try { adapter.handlerSchemaVersion } catch (t: Throwable) {
            return Result.Failure(NetProtocolException(NetErrorCode.INVALID_FIELD, "Application persistence adapter schema lookup failed: ${t.message ?: t::class.simpleName}", t))
        }
        if (!ApplicationCommandCheckpointSnapshot.HANDLER_TYPE_ID_REGEX.matches(frozenTypeId)) {
            return Result.Failure(NetProtocolException(NetErrorCode.INVALID_FIELD, "Invalid application persistence handlerTypeId"))
        }
        if (frozenSchemaVersion < 1 || frozenSchemaVersion > ApplicationCommandCheckpointSnapshot.MAX_HANDLER_SCHEMA_VERSION) {
            return Result.Failure(NetProtocolException(NetErrorCode.INVALID_FIELD, "Invalid application persistence handlerSchemaVersion"))
        }
        val frozenRules = ApplicationCommandValidation.canonicalRuleSnapshots(validated)
        // Same object is handler and persistence adapter (no split-brain).
        // Caller retains ownership if registration fails; host owns after success.
        applicationCommandHandler = RegisteredApplicationCommandHandler(validated, adapter, adapter, frozenTypeId, frozenSchemaVersion, frozenRules)
        applicationCommandHandlerQuarantined = false
        applicationCommandReceipts.clear()
        return Result.Success(Unit)
    }

    private data class CapturedCheckpointInternal(
        val base: PocketHostCheckpoint,
        val applicationCommandSnapshot: ApplicationCommandCheckpointSnapshot?,
    )

    private fun captureCheckpointInternal(allowApplication: Boolean): Result<CapturedCheckpointInternal> {
        if (closed) return failure(NetErrorCode.DISCONNECTED, "Host is closed")
        if (tickInProgress || runtimeCallbackInProgress) {
            return failure(NetErrorCode.INVALID_FIELD, "Cannot capture during tick/runtime callback")
        }
        if (stagingPocketId != null || stagedDrafts.isNotEmpty() || stagedIds.isNotEmpty() || reservedDraftIds.isNotEmpty()) {
            return failure(NetErrorCode.INVALID_FIELD, "Cannot capture while event staging is active")
        }
        if (pendingInputs.isNotEmpty() || pendingEffects.isNotEmpty()) {
            return failure(NetErrorCode.INVALID_FIELD, "Cannot capture with pending inputs/effects")
        }
        if (pendingApplicationCommands.isNotEmpty()) {
            return failure(NetErrorCode.INVALID_FIELD, "Cannot capture with pending application commands")
        }
        val registeredHandler = applicationCommandHandler
        if (applicationCommandHandlerQuarantined) {
            return failure(NetErrorCode.INVALID_FIELD, "Cannot capture with quarantined application command handler")
        }
        if (registeredHandler != null && registeredHandler.persistenceAdapter == null) {
            return failure(NetErrorCode.INVALID_FIELD, "Cannot capture with attached application command handler (persistence adapter not implemented)")
        }
        if (registeredHandler != null && !allowApplication) {
            // Legacy capture cannot carry application-command state. Fail before callbacks.
            return failure(NetErrorCode.INVALID_FIELD, "Cannot capture with attached application command handler (use captureApplicationCheckpoint)")
        }
        if (pocketPendingTurnSteps.isNotEmpty()) {
            return failure(NetErrorCode.INVALID_FIELD, "Cannot capture with pending turn steps")
        }
        if (quarantinedPockets.isNotEmpty()) {
            return failure(NetErrorCode.INVALID_FIELD, "Cannot capture with quarantined pockets")
        }
        if (director != null) {
            return failure(NetErrorCode.INVALID_FIELD, "Cannot capture while director control is attached (state unsupported)")
        }

        // Preflight before invoking any runtime callback: all attached runtimes must be checkpointable.
        val runtimeEntries = pocketRuntimes.entries.sortedBy { it.key }
        val checkpointable = ArrayList<Pair<String, CheckpointablePocketRuntime>>(runtimeEntries.size)
        for ((pocketId, runtime) in runtimeEntries) {
            if (runtime !is CheckpointablePocketRuntime) {
                return failure(NetErrorCode.INVALID_FIELD, "Cannot capture: attached runtime for '$pocketId' does not support checkpoint capture")
            }
            checkpointable += pocketId to runtime
        }

        val pocketEntries = pocketWorlds.keys.sorted().map { pocketId ->
            val world = pocketWorlds.getValue(pocketId)
            val worldState = world.snapshotState()
            val policy = pocketPolicies[pocketId] ?: return failure(NetErrorCode.INVALID_FIELD,"Missing pocket policy")
            val policyGeneration = pocketPolicyGenerations[pocketId] ?: return failure(NetErrorCode.INVALID_FIELD,"Missing policy generation")
            PocketCheckpointEntry(
                pocketId = pocketId,
                localTick = worldState.tick,
                policy = policy,
                policyGeneration = policyGeneration,
                world = worldState,
            )
        }
        val pocketLocalTicks = pocketEntries.associate { it.pocketId to it.localTick }

        val runtimeSnapshots = ArrayList<PocketRuntimeCheckpointSnapshot>(checkpointable.size)
        if (checkpointable.isNotEmpty()) {
            runtimeCallbackInProgress = true
            try {
                for ((pocketId, runtime) in checkpointable) {
                    val typeId = runtime.checkpointTypeId
                    val schemaVersion = runtime.checkpointSchemaVersion
                    val payload = try {
                        runtime.captureCheckpointPayload()
                    } catch (t: Throwable) {
                        return failure(NetErrorCode.INVALID_FIELD, "Runtime checkpoint capture failed for '$pocketId': ${t.message ?: t::class.simpleName}")
                    }
                    when (payload) {
                        is Result.Failure -> return failure(NetErrorCode.INVALID_FIELD, "Runtime checkpoint capture failed for '$pocketId': ${payload.error.message}")
                        is Result.Success -> Unit
                    }
                    // Post-call verification: callback must not mutate runtime identity metadata.
                    if (runtime.checkpointTypeId != typeId || runtime.checkpointSchemaVersion != schemaVersion) {
                        return failure(NetErrorCode.INVALID_FIELD, "Runtime checkpoint metadata changed during capture for '$pocketId'")
                    }
                    val localTick = pocketLocalTicks[pocketId]
                        ?: return failure(NetErrorCode.INVALID_FIELD, "Runtime checkpoint has no pocket state for '$pocketId'")
                    runtimeSnapshots += PocketRuntimeCheckpointSnapshot(
                        pocketId = pocketId,
                        localTick = localTick,
                        typeId = typeId,
                        schemaVersion = schemaVersion,
                        payload = payload.value,
                    )
                }
            } catch (t: Throwable) {
                return failure(NetErrorCode.INVALID_FIELD, "Runtime checkpoint metadata or capture failed")
            } finally {
                runtimeCallbackInProgress = false
            }
        }

        val applicationCommandSnapshot = if (registeredHandler != null) {
            val adapter = registeredHandler.persistenceAdapter
                ?: return failure(NetErrorCode.INVALID_FIELD, "Cannot capture with attached application command handler (persistence adapter not implemented)")
            val frozenTypeId = registeredHandler.frozenHandlerTypeId
                ?: return failure(NetErrorCode.INVALID_FIELD, "Persistent application command handler metadata missing")
            val frozenSchemaVersion = registeredHandler.frozenHandlerSchemaVersion
                ?: return failure(NetErrorCode.INVALID_FIELD, "Persistent application command handler metadata missing")
            val frozenRules = registeredHandler.frozenRulesSnapshot
            runtimeCallbackInProgress = true
            val captured: Result<ApplicationCommandCheckpointSnapshot> = try {
                val appState = try { adapter.captureAppState() } catch (t: Throwable) {
                    Result.Failure(OnCraftError.ValidationError("Application command adapter capture failed: ${t.message ?: t::class.simpleName}"))
                }
                when (appState) {
                    is Result.Failure -> Result.Failure(OnCraftError.ValidationError("Application command adapter capture failed: ${appState.error.message}"))
                    is Result.Success -> {
                        val receipts = applicationCommandReceipts.values
                            .sortedWith(compareBy({ it.playerId }, { it.commandId }))
                            .map {
                                ApplicationCommandReceipt(
                                    playerId = it.playerId,
                                    commandId = it.commandId,
                                    commandType = it.commandType,
                                    scope = it.scope,
                                    pocketId = it.pocketId,
                                    locationGeneration = it.locationGeneration,
                                    policyGeneration = it.policyGeneration,
                                    payloadDigest = it.payloadDigest,
                                    outcomeCode = it.outcomeCode,
                                    resultPayload = it.resultPayload,
                                    committedHostTick = it.committedHostTick,
                                )
                            }
                        Result.Success(
                            ApplicationCommandCheckpointSnapshot(
                                handlerTypeId = frozenTypeId,
                                handlerSchemaVersion = frozenSchemaVersion,
                                rules = frozenRules,
                                appStatePayload = appState.value,
                                acceptedReceipts = receipts,
                            )
                        )
                    }
                }
            } finally {
                runtimeCallbackInProgress = false
            }
            when (captured) {
                is Result.Failure -> return failure(NetErrorCode.INVALID_FIELD, captured.error.message ?: "Application command adapter capture failed")
                is Result.Success -> captured.value
            }
        } else null

        val version = when {
            applicationCommandSnapshot != null -> PocketHostCheckpoint.VERSION_WITH_APP_COMMANDS
            runtimeSnapshots.isNotEmpty() -> PocketHostCheckpoint.VERSION_WITH_RUNTIMES
            else -> PocketHostCheckpoint.VERSION
        }
        val base = PocketHostCheckpoint(
            version = version,
            hostTick = hostTickCounter,
            seed = seed,
            maxPlayers = maxPlayers,
            defaultPocketId = PlayerLocationRegistry.DEFAULT_POCKET_ID,
            registryGeneration = locations.generationHighWater(),
            pockets = pocketEntries,
            locations = locations.snapshot().sortedBy { it.playerId },
            journal = JournalCheckpoint(
                nextSequence = eventJournal.nextSequenceValue(),
                retained = eventJournal.snapshotRetained(),
            ),
            runtimeSnapshots = runtimeSnapshots,
        )
        return Result.Success(CapturedCheckpointInternal(base, applicationCommandSnapshot))
    }

    /** Legacy v1/v2 capture. Fails closed when an application-command handler is attached. */
    fun captureCheckpoint(): Result<PocketHostCheckpoint> {
        return when (val captured = captureCheckpointInternal(allowApplication = false)) {
            is Result.Failure -> captured
            is Result.Success -> {
                val cp = captured.value.base
                when (val v = PocketHostCheckpointCodec.encode(cp)) {
                    is Result.Failure -> Result.Failure(v.error)
                    is Result.Success -> Result.Success(cp)
                }
            }
        }
    }

    /** Explicit v3 wrapper capture. Requires an attached persistent application-command adapter. */
    fun captureApplicationCheckpoint(): Result<ApplicationPocketHostCheckpoint> {
        return when (val captured = captureCheckpointInternal(allowApplication = true)) {
            is Result.Failure -> captured
            is Result.Success -> {
                val snap = captured.value.applicationCommandSnapshot
                    ?: return failure(NetErrorCode.INVALID_FIELD, "No attached persistent application command handler")
                val wrapper = ApplicationPocketHostCheckpoint(captured.value.base, snap)
                when (val v = PocketHostCheckpointCodec.encodeApplication(wrapper)) {
                    is Result.Failure -> Result.Failure(v.error)
                    is Result.Success -> Result.Success(wrapper)
                }
            }
        }
    }

    /** Owner-only: removes only an unclaimed saved reservation. No-op false when not reserved. */
    fun releaseReservedSavedPlayer(playerId: String): Result<Boolean> {
        if (closed) return failure(NetErrorCode.DISCONNECTED, "Host is closed")
        if (tickInProgress || runtimeCallbackInProgress) return failure(NetErrorCode.INVALID_FIELD, "Cannot release reservation during tick/runtime callback")
        if (!NetworkWorld.isValidPlayerId(playerId)) return failure(NetErrorCode.INVALID_FIELD, "Invalid playerId")
        if (playerId !in reservedSavedPlayerIdsState) return Result.Success(false)
        if (hasLiveConnection(playerId)) return failure(NetErrorCode.INVALID_FIELD, "Cannot release reservation for connected player '$playerId'")
        val pocketId = locations.snapshot().firstOrNull { it.playerId == playerId }?.pocketId
            ?: return failure(NetErrorCode.INVALID_FIELD, "Reserved player has no location")
        val world = pocketWorlds[pocketId]
            ?: return failure(NetErrorCode.INVALID_FIELD, "Reserved player '$playerId' has no pocket runtime")
        if (!world.hasPlayer(playerId)) {
            return failure(NetErrorCode.INVALID_FIELD, "Reserved player '$playerId' is missing world state")
        }
        // Consistent removal: world + location + reservation.
        world.removePlayer(playerId)
        locations.remove(playerId)
        reservedSavedPlayerIdsState.remove(playerId)
        return Result.Success(true)
    }

    /** Effects that reached the director sink, in application order. */
    fun appliedDirectorEffects(): List<Effect> =
        director?.appliedEffects()?.map(AppliedEffect::effect) ?: emptyList()

    /** Players currently present in authoritative pocket worlds, connected or in grace. */
    val playerCount: Int get() = pocketWorlds.values.sumOf { it.playerCount }

    /** Authoritative pocket location for a player (default when unknown). */
    fun playerLocation(playerId: String): PlayerLocation = locations.locationOf(playerId)

    /** Registers a known pocket ID and creates its runtime world. Owner-side. */
    fun registerPocket(pocketId: String): Result<String> {
        if (runtimeCallbackInProgress) return Result.Failure(NetProtocolException(NetErrorCode.INVALID_FIELD, "Pocket runtime callback cannot reenter host lifecycle"))
        if(pocketId.trim().length > org.oncraft.net.NetJson.MAX_POCKET_ID_CHARS) return failure(NetErrorCode.INVALID_FIELD,"Pocket id too long")
        val registered = locations.registerPocket(pocketId)
        if (registered is Result.Failure) return registered
        val id = (registered as Result.Success).value
        if (id !in pocketWorlds) {
            pocketWorlds[id] = NetworkWorld(maxPlayers = maxPlayers)
        }
        pocketPolicies[id] = PocketTimePolicy.REALTIME
        pocketPolicyGenerations[id] = 0L
        pocketPendingTurnSteps.remove(id)
        return Result.Success(id)
    }

    /** Unregisters a pocket ID. Fails when unknown, default, or occupied (including grace). */
    fun unregisterPocket(pocketId: String): Result<String> {
        if (runtimeCallbackInProgress) return Result.Failure(NetProtocolException(NetErrorCode.INVALID_FIELD, "Pocket runtime callback cannot reenter host lifecycle"))
        val unregistered = locations.unregisterPocket(pocketId)
        if (unregistered is Result.Failure) return unregistered
        val id = (unregistered as Result.Success).value
        pocketWorlds.remove(id)
        pocketPolicies.remove(id)
        pocketPolicyGenerations.remove(id)
        pocketPendingTurnSteps.remove(id)
        quarantinedPockets.remove(id)
        detachPocketRuntimeInternal(id)
        return Result.Success(id)
    }

    fun isPocketQuarantined(pocketId: String): Boolean = pocketId.trim() in quarantinedPockets

    /** Owner-read global/campaign journal view (bounded, gap-aware). */
    fun readCampaignEvents(cursor: Long = 1L, limit: Int = 50): PocketEventPage =
        eventJournal.read(cursor = cursor, limit = limit, pocketId = null)

    /** Owner-read pocket view (includes campaign events + local events from that pocket). */
    fun readPocketEvents(pocketId: String, cursor: Long = 1L, limit: Int = 50): Result<PocketEventPage> {
        val normalized = pocketId.trim()
        if (normalized.isEmpty() || normalized !in pocketWorlds) return Result.Failure(OnCraftError.ValidationError("pocketId not registered"))
        return Result.Success(eventJournal.read(cursor = cursor, limit = limit, pocketId = normalized))
    }

    private fun beginEventStaging(pocketId: String) {
        stagingGeneration += 1L
        stagingPocketId = pocketId
        stagedDrafts.clear()
        stagedIds.clear()
    }

    private fun endEventStaging(): List<PocketEventDraft> {
        val drafts = stagedDrafts.toList()
        stagingPocketId = null
        stagedDrafts.clear()
        stagedIds.clear()
        return drafts
    }

    private fun stageDraftFromCallback(draft: PocketEventDraft, generation: Long, ownerThread: Thread): Result<Unit> {
        if (!runtimeCallbackInProgress || stagingGeneration != generation || Thread.currentThread() !== ownerThread) return Result.Failure(OnCraftError.ValidationError("Event staging is not active"))
        val pocketId = stagingPocketId
            ?: return Result.Failure(OnCraftError.ValidationError("Event staging is not active"))
        if (stagedDrafts.size >= eventJournal.maxEventsPerStep) {
            return Result.Failure(OnCraftError.ValidationError("Too many staged events for step (max ${eventJournal.maxEventsPerStep})"))
        }
        val validated = eventJournal.validateDraft(draft, stagedIds + reservedDraftIds)
        if (validated is Result.Failure) return validated
        stagedDrafts += draft
        stagedIds += draft.eventId
        return Result.Success(Unit)
    }

    private fun bumpPocketPolicyGeneration(pocketId: String) {
        pocketPolicyGenerations[pocketId] = (pocketPolicyGenerations[pocketId] ?: 0L) + 1L
    }

    private fun quarantinePocket(pocketId: String, reason: String, cause: Throwable? = null) {
        if (quarantinedPockets.add(pocketId)) {
            // Invalidate queued turn/input boundaries; no stale backlog replay.
            pocketPendingTurnSteps.remove(pocketId)
            bumpPocketPolicyGeneration(pocketId)
        }
        record(
            connection = null,
            error = NetProtocolException(NetErrorCode.INVALID_FIELD, reason, cause),
            playerId = null,
        )
    }

    /** Owner-only attach of an optional per-pocket runtime. Rejects unknown pocket or reused instance. */
    fun attachPocketRuntime(pocketId: String, runtime: PocketRuntime): Result<String> {
        val normalized = pocketId.trim()
        if (closed) return Result.Failure(NetProtocolException(NetErrorCode.DISCONNECTED, "Host is closed"))
        if (runtimeCallbackInProgress) {
            return Result.Failure(NetProtocolException(NetErrorCode.INVALID_FIELD, "Pocket runtime callback cannot reenter host lifecycle"))
        }
        if (normalized !in pocketWorlds) {
            return Result.Failure(NetProtocolException(NetErrorCode.INVALID_FIELD, "Pocket '$normalized' is not registered"))
        }
        if (pocketRuntimes[normalized] === runtime) return Result.Success(normalized)
        closedRuntimeInstances.removeAll { it.get() == null }
        if (closedRuntimeInstances.any { it.get() === runtime } || pocketRuntimes.values.any { it === runtime }) {
            return Result.Failure(NetProtocolException(NetErrorCode.INVALID_FIELD, "Pocket runtime instance is already attached/closed"))
        }
        if (normalized in pocketRuntimes) {
            return Result.Failure(NetProtocolException(NetErrorCode.INVALID_FIELD, "Pocket '$normalized' already has an attached runtime"))
        }
        pocketRuntimes[normalized] = runtime
        quarantinedPockets.remove(normalized)
        pocketPendingTurnSteps.remove(normalized)
        bumpPocketPolicyGeneration(normalized)
        return Result.Success(normalized)
    }

    /** Owner-only detach/close of an optional per-pocket runtime. Clears quarantine and invalidates stale queued work. */
    fun detachPocketRuntime(pocketId: String): Boolean {
        val normalized = pocketId.trim()
        if (closed || runtimeCallbackInProgress || normalized !in pocketRuntimes) return false
        quarantinedPockets.remove(normalized)
        pocketPendingTurnSteps.remove(normalized)
        bumpPocketPolicyGeneration(normalized)
        return detachPocketRuntimeInternal(normalized)
    }

    private fun detachPocketRuntimeInternal(pocketId: String): Boolean {
        val runtime = pocketRuntimes.remove(pocketId) ?: return false
        closedRuntimeInstances.removeAll { it.get() == null }
        if (closedRuntimeInstances.none { it.get() === runtime }) {
            closedRuntimeInstances.add(WeakReference(runtime))
            try {
                runtimeCallbackInProgress = true
                runtime.close()
            } catch (_: Exception) {
                // best-effort close; ownership already transferred to closed set
            } finally {
                runtimeCallbackInProgress = false
            }
        }
        return true
    }

    /** Owner-side per-pocket simulation policy (default REALTIME). No-op does not bump generation. */
    fun setPocketTimePolicy(pocketId: String, policy: PocketTimePolicy): Result<PocketTimePolicy> {
        if (runtimeCallbackInProgress) return Result.Failure(NetProtocolException(NetErrorCode.INVALID_FIELD, "Pocket runtime callback cannot reenter host lifecycle"))
        val normalized = pocketId.trim()
        val world = pocketWorlds[normalized]
            ?: return Result.Failure(NetProtocolException(NetErrorCode.INVALID_FIELD, "Pocket '$normalized' is not registered"))
        val current = pocketPolicies[normalized] ?: PocketTimePolicy.REALTIME
        if (current == policy) return Result.Success(current)
        pocketPolicies[normalized] = policy
        pocketPolicyGenerations[normalized] = (pocketPolicyGenerations[normalized] ?: 0L) + 1L
        pocketPendingTurnSteps.remove(normalized)
        if (policy.mode == PocketTimePolicy.Mode.PAUSED) {
            // Prevent replay of controls captured before pause.
            world.clearPendingControls()
        }
        return Result.Success(policy)
    }

    fun pocketTimePolicy(pocketId: String): PocketTimePolicy? = pocketPolicies[pocketId.trim()]

    /** Owner-side request for one explicit PAUSED turn step. Coalesced; consumed by next tick. */
    fun requestPocketTurnStep(pocketId: String): Result<String> {
        if (runtimeCallbackInProgress) return Result.Failure(NetProtocolException(NetErrorCode.INVALID_FIELD, "Pocket runtime callback cannot reenter host lifecycle"))
        val normalized = pocketId.trim()
        val policy = pocketPolicies[normalized]
            ?: return Result.Failure(NetProtocolException(NetErrorCode.INVALID_FIELD, "Pocket '$normalized' is not registered"))
        if (policy.mode != PocketTimePolicy.Mode.PAUSED) {
            return Result.Failure(NetProtocolException(NetErrorCode.INVALID_FIELD, "Pocket '$normalized' is not paused"))
        }
        pocketPendingTurnSteps.add(normalized) // coalesced: at most one pending step
        return Result.Success(normalized)
    }

    /** Known pocket IDs in registration order (default first). */
    fun knownPocketIds(): List<String> = locations.knownPocketIds()

    /** Owner-side transition to another pocket runtime. Atomic: transfer + registry update or fail closed. */
    fun movePlayerToPocket(playerId: String, pocketId: String): Result<PlayerLocation> {
        if (runtimeCallbackInProgress) return Result.Failure(NetProtocolException(NetErrorCode.INVALID_FIELD, "Pocket runtime callback cannot reenter host lifecycle"))
        if (!isActiveNonSpectatorPlayer(playerId)) {
            return Result.Failure(
                NetProtocolException(NetErrorCode.INVALID_FIELD, "Player '$playerId' is not active"),
            )
        }
        val normalizedPocket = pocketId.trim()
        if (normalizedPocket.isEmpty()) {
            return Result.Failure(
                NetProtocolException(NetErrorCode.INVALID_FIELD, "pocketId must not be blank"),
            )
        }
        if (!locations.isKnownPocket(normalizedPocket)) {
            return Result.Failure(
                NetProtocolException(NetErrorCode.INVALID_FIELD, "Pocket '$normalizedPocket' is not registered"),
            )
        }
        val current = locations.locationOf(playerId)
        if (current.pocketId == normalizedPocket) return Result.Success(current)
        val sourceWorld = pocketWorlds[current.pocketId]
            ?: return Result.Failure(
                NetProtocolException(NetErrorCode.INVALID_FIELD, "Source pocket '${current.pocketId}' has no runtime"),
            )
        val targetWorld = pocketWorlds[normalizedPocket]
            ?: return Result.Failure(
                NetProtocolException(NetErrorCode.INVALID_FIELD, "Target pocket '$normalizedPocket' has no runtime"),
            )
        if (!sourceWorld.hasPlayer(playerId)) {
            return Result.Failure(
                NetProtocolException(NetErrorCode.INVALID_FIELD, "Player '$playerId' is not in source pocket runtime"),
            )
        }
        if (targetWorld.hasPlayer(playerId)) {
            return Result.Failure(
                NetProtocolException(NetErrorCode.INVALID_FIELD, "Player '$playerId' already exists in target pocket runtime"),
            )
        }
        val transferred = sourceWorld.transferPlayerTo(targetWorld, playerId)
        if (transferred is Result.Failure) return transferred
        val moved = locations.movePlayer(playerId, normalizedPocket)
        if (moved is Result.Failure) {
            // Invariant breach: restore transfer to keep authority consistent.
            val restored = targetWorld.transferPlayerTo(sourceWorld, playerId)
            if (restored is Result.Failure) {
                return Result.Failure(
                    NetProtocolException(
                        NetErrorCode.INVALID_FIELD,
                        "Move failed and restore failed for '$playerId': ${moved.error.message}",
                        moved.error,
                    ),
                )
            }
            return moved
        }
        return moved
    }

    /** Global player capacity across all pocket worlds (sum). */
    val maxPlayers: Int get() = defaultWorld.maxPlayers

    /** Ready players whose connection closed and whose grace window has not expired yet. */
    val disconnectedPlayerIds: List<String> get() = disconnectedSince.keys.toList()

    init {
        require(hostId.isNotBlank()) { "hostId must not be blank" }
    }

    private fun startAcceptLoop() {
        check(acceptThread == null) { "accept loop already started" }
        acceptThread = Thread(::acceptLoop, "oncraft-net-host-accept").apply {
            isDaemon = true
            start()
        }
    }

    /**
     * Processes all queued envelopes. Returns the number of accepted events and recoverable
     * rejections handled. Safe to call without ticking, e.g. to complete a handshake.
     */
    fun poll(): Int {
        if (closed || runtimeCallbackInProgress) return 0
        drainAcceptedTransports()
        var processed = 0
        val iterator = connections.iterator()
        while (iterator.hasNext()) {
            val connection = iterator.next()
            if (connection.closed) {
                iterator.remove()
                continue
            }
            processed += drainConnection(connection)
            if (connection.closed || connection.session.state == NetSessionState.CLOSED ||
                connection.session.state == NetSessionState.DISCONNECTED
            ) {
                noteDisconnected(connection)
                iterator.remove()
            }
        }
        return processed
    }

    /**
     * Legacy aggregate snapshot across all pocket worlds (stable sorted by playerId), stamped with
     * the global host tick for deterministic owner-side inspection.
     */
    fun worldSnapshot(): WorldSnapshot {
        val rows = pocketWorlds.values
            .flatMap { it.snapshot().players }
            .sortedBy { it.playerId }
        return NetworkWorld.snapshotOf(hostTickCounter, rows)
    }

    /** Owner-side actual pocket runtime snapshot (local pocket tick) for proof/inspection. */
    fun pocketSnapshot(pocketId: String): WorldSnapshot? {
        val normalized = pocketId.trim()
        val world = pocketWorlds[normalized] ?: return null
        return world.snapshot()
    }

    private fun visibleSnapshotFor(connection: ClientConnection): WorldSnapshot? {
        val pocketId = when {
            connection.session.peerSpectator -> PlayerLocationRegistry.DEFAULT_POCKET_ID
            connection.playerId != null -> locations.pocketOf(connection.playerId!!)
            else -> return null
        }
        val world = pocketWorlds[pocketId] ?: return null
        val rows = world.snapshot().players // actual selected world rows only
        // Wire tick must equal state JSON tick and never regress across younger pockets:
        // stamp with monotonic global host tick while keeping actual world rows.
        return NetworkWorld.snapshotOf(hostTickCounter, rows)
    }

    private fun shouldStepPocket(pocketId: String, nextHostTick: Long): Boolean {
        val policy = pocketPolicies[pocketId] ?: PocketTimePolicy.REALTIME
        return when (policy.mode) {
            PocketTimePolicy.Mode.REALTIME -> true
            PocketTimePolicy.Mode.PAUSED -> pocketId in pocketPendingTurnSteps
            PocketTimePolicy.Mode.CADENCE -> nextHostTick % policy.cadenceTicks.toLong() == 0L
        }
    }

    /**
     * Applies all pending inputs, advances scheduled pocket worlds exactly one fixed step and broadcasts
     * per-recipient snapshots. Global host tick is monotonic; local pocket ticks advance independently
     * only when scheduled by per-pocket policy (default REALTIME = every tick). Paused pockets step only
     * when an owner-side turn step was explicitly requested (coalesced, consumed after successful step).
     */
    fun tick(): Result<HostTick> {
        if (closed) {
            return failure(NetErrorCode.DISCONNECTED, "Host is closed")
        }
        if (tickInProgress || runtimeCallbackInProgress) {
            return failure(NetErrorCode.INVALID_FIELD, "Host tick is not reentrant")
        }
        tickInProgress = true
        try {
        poll()
        expireIdleConnections()
        expireDisconnectedPlayers()

        // Preflight before any simulation/control mutation to avoid partial ticks.
        if (hostTickCounter == Long.MAX_VALUE) {
            return failure(NetErrorCode.INVALID_FIELD, "Host tick counter overflow at ${Long.MAX_VALUE}")
        }
        val nextHostTick = hostTickCounter + 1
        val stepOrder = pocketWorlds.keys.sorted().filter { shouldStepPocket(it, nextHostTick) }
        for (pocketId in stepOrder) {
            val world = pocketWorlds[pocketId] ?: continue
            if (world.tick == Long.MAX_VALUE) {
                return Result.Failure(
                    org.oncraft.core.errors.OnCraftError.EngineError("World tick counter overflow at ${Long.MAX_VALUE}")
                )
            }
        }

        // Optional runtime hook for actual scheduled steps only. Failure quarantines pocket (no step).
        val effectiveStepOrder = mutableListOf<String>()
        val stagedByPocket = linkedMapOf<String, List<PocketEventDraft>>()
        reservedDraftIds.clear()
        for (pocketId in stepOrder) {
            if (pocketId in quarantinedPockets) continue
            val runtime = pocketRuntimes[pocketId]
            if (runtime != null) {
                val world = pocketWorlds[pocketId]
                beginEventStaging(pocketId)
                val generation = stagingGeneration
                val ownerThread = Thread.currentThread()
                val context = PocketStepContext(
                    pocketId = pocketId,
                    localTick = (world?.tick ?: 0L) + 1L,
                    hostTick = nextHostTick,
                    stager = { draft -> stageDraftFromCallback(draft, generation, ownerThread) },
                    active = { runtimeCallbackInProgress && stagingGeneration == generation && stagingPocketId == pocketId && Thread.currentThread() === ownerThread },
                )
                val failureMessage: String?
                val drafts: List<PocketEventDraft>
                try {
                    failureMessage = try {
                        runtimeCallbackInProgress = true
                        runtime.onPocketStep(context)
                        null
                    } catch (t: Exception) {
                        "Pocket runtime failed for '$pocketId' (quarantined before world step): ${t.message ?: t::class.simpleName}"
                    } catch (t: Throwable) {
                        throw t
                    } finally {
                        runtimeCallbackInProgress = false
                    }
                } finally {
                    drafts = endEventStaging(); context.closeStaging()
                }
                if (failureMessage != null) {
                    quarantinePocket(pocketId, failureMessage)
                    continue
                }
                if (drafts.isNotEmpty()) { stagedByPocket[pocketId] = drafts; reservedDraftIds.addAll(drafts.map { it.eventId }) }
            }
            effectiveStepOrder += pocketId
        }

        applyPendingEffects()

        val accepted = pendingInputs.toList()
        pendingInputs.clear()
        var acceptedInputs = 0
        accepted
            .sortedWith(compareBy({ it.playerId }, { it.frame.sequence }))
            .forEach { pending ->
                if (pending.connection.closed) return@forEach
                val current = locations.locationOf(pending.playerId)
                if (current.pocketId != pending.pocketId || current.generation != pending.locationGeneration) {
                    // Deterministic transition boundary: inputs queued before a move/re-move are not
                    // applied (no stale cross-pocket or stale-generation control mix).
                    record(
                        connection = pending.connection,
                        error = NetProtocolException(
                            NetErrorCode.INVALID_FIELD,
                            "Input for '${pending.playerId}' crossed pocket/location boundary " +
                                "(${pending.pocketId}@${pending.locationGeneration} -> ${current.pocketId}@${current.generation}); discarded",
                        ),
                        playerId = pending.playerId,
                    )
                    when (val acked = pending.connection.session.send(Ack(pending.frame.sequence))) {
                        is Result.Failure -> {
                            record(pending.connection, acked.error, pending.playerId)
                            closeConnection(pending.connection)
                        }
                        is Result.Success -> Unit
                    }
                    return@forEach
                }
                val world = pocketWorlds[current.pocketId]
                if (world == null) {
                    record(
                        connection = pending.connection,
                        error = NetProtocolException(
                            NetErrorCode.INVALID_FIELD,
                            "Pocket '${current.pocketId}' has no runtime for '${pending.playerId}'",
                        ),
                        playerId = pending.playerId,
                    )
                    return@forEach
                }
                if (current.pocketId in quarantinedPockets) {
                    record(
                        connection = pending.connection,
                        error = NetProtocolException(
                            NetErrorCode.INVALID_FIELD,
                            "Input for '${pending.playerId}' rejected: pocket '${current.pocketId}' runtime is quarantined",
                        ),
                        playerId = pending.playerId,
                    )
                    when (val acked = pending.connection.session.send(Ack(pending.frame.sequence))) {
                        is Result.Failure -> { record(pending.connection, acked.error, pending.playerId); closeConnection(pending.connection) }
                        is Result.Success -> Unit
                    }
                    return@forEach
                }
                val policy = pocketPolicies[current.pocketId] ?: PocketTimePolicy.REALTIME
                val policyGeneration = pocketPolicyGenerations[current.pocketId] ?: 0L
                if (pending.policyGeneration != policyGeneration) {
                    // Stale policy boundary (e.g. paused before resume / realtime->paused->realtime).
                    record(
                        connection = pending.connection,
                        error = NetProtocolException(
                            NetErrorCode.INVALID_FIELD,
                            "Input for '${pending.playerId}' rejected: pocket policy changed (${pending.policyGeneration} -> $policyGeneration)",
                        ),
                        playerId = pending.playerId,
                    )
                    when (val acked = pending.connection.session.send(Ack(pending.frame.sequence))) {
                        is Result.Failure -> { record(pending.connection, acked.error, pending.playerId); closeConnection(pending.connection) }
                        is Result.Success -> Unit
                    }
                    return@forEach
                }
                if (policy.mode == PocketTimePolicy.Mode.PAUSED) {
                    // No generic movement input in paused pocket, even when a turn step is queued.
                    record(
                        connection = pending.connection,
                        error = NetProtocolException(
                            NetErrorCode.INVALID_FIELD,
                            "Input for '${pending.playerId}' rejected: pocket '${current.pocketId}' is paused",
                        ),
                        playerId = pending.playerId,
                    )
                    when (val acked = pending.connection.session.send(Ack(pending.frame.sequence))) {
                        is Result.Failure -> { record(pending.connection, acked.error, pending.playerId); closeConnection(pending.connection) }
                        is Result.Success -> Unit
                    }
                    return@forEach
                }
                if (current.pocketId !in stepOrder) {
                    // Cadence-gated off-tick: reject+ACK so controls do not pile up or apply stale.
                    record(
                        connection = pending.connection,
                        error = NetProtocolException(
                            NetErrorCode.INVALID_FIELD,
                            "Input for '${pending.playerId}' rejected: pocket '${current.pocketId}' is not stepping this tick",
                        ),
                        playerId = pending.playerId,
                    )
                    when (val acked = pending.connection.session.send(Ack(pending.frame.sequence))) {
                        is Result.Failure -> { record(pending.connection, acked.error, pending.playerId); closeConnection(pending.connection) }
                        is Result.Success -> Unit
                    }
                    return@forEach
                }
                if (current.pocketId !in effectiveStepOrder) {
                    // Quarantined runtime / unsafe to step: reject+ACK, no world advance.
                    record(
                        connection = pending.connection,
                        error = NetProtocolException(
                            NetErrorCode.INVALID_FIELD,
                            "Input for '${pending.playerId}' rejected: pocket '${current.pocketId}' is quarantined",
                        ),
                        playerId = pending.playerId,
                    )
                    when (val acked = pending.connection.session.send(Ack(pending.frame.sequence))) {
                        is Result.Failure -> { record(pending.connection, acked.error, pending.playerId); closeConnection(pending.connection) }
                        is Result.Success -> Unit
                    }
                    return@forEach
                }
                when (val applied = world.applyCommands(pending.playerId, pending.frame.commands)) {
                    is Result.Failure -> record(
                        connection = pending.connection,
                        error = applied.error,
                        playerId = pending.playerId,
                    )
                    is Result.Success -> {
                        acceptedInputs += 1
                        when (val acked = pending.connection.session.send(Ack(pending.frame.sequence))) {
                            is Result.Failure -> {
                                record(pending.connection, acked.error, pending.playerId)
                                closeConnection(pending.connection)
                            }
                            is Result.Success -> Unit
                        }
                    }
                }
            }

        val completedDrafts = mutableListOf<Triple<String, Long, List<PocketEventDraft>>>()
        for (pocketId in effectiveStepOrder) {
            val world = pocketWorlds[pocketId] ?: continue
            val localTick = world.tick + 1L
            when(val stepped=world.step()) {
                is Result.Failure -> return Result.Failure(stepped.error)
                is Result.Success -> Unit
            }
            val drafts=stagedByPocket[pocketId].orEmpty()
            if(drafts.isNotEmpty()) completedDrafts += Triple(pocketId,localTick,drafts)
        }
        hostTickCounter += 1
        for((pocketId,localTick,drafts) in completedDrafts) eventJournal.commitDrafts(hostTickCounter,pocketId,localTick,drafts)
        // Consume explicit turn-step requests only after successful step.
        for (pocketId in effectiveStepOrder) {
            pocketPendingTurnSteps.remove(pocketId)
        }

        if(pendingApplicationCommands.isNotEmpty()) processPendingApplicationCommands(effectiveStepOrder.toSet())

        val snapshot = worldSnapshot()
        val recipients = connections
            .filter { !it.closed && it.session.state == NetSessionState.CONNECTED }
            .sortedWith(compareBy({ it.playerId ?: "" }, { it.sessionId }))
        for (connection in recipients) {
            syncSessionTick(connection, hostTickCounter)
            if (connection.closed) continue
            val visible = visibleSnapshotFor(connection) ?: continue
            val payload = Snapshot(
                tick = visible.tick,
                checksum = visible.stateChecksum,
                state = visible.state,
            )
            when (val sent = connection.session.send(payload)) {
                is Result.Failure -> {
                    record(connection, sent.error, connection.playerId)
                    closeConnection(connection)
                }
                is Result.Success -> Unit
            }
        }

        return Result.Success(
            HostTick(
                tick = snapshot.tick,
                checksum = snapshot.checksum,
                stateChecksum = snapshot.stateChecksum,
                players = snapshot.players,
                acceptedInputs = acceptedInputs,
                snapshot = snapshot,
            ),
        )
        } finally {
            reservedDraftIds.clear()
            tickInProgress = false
        }
    }

    override fun close() {
        if (closed || runtimeCallbackInProgress) return
        closed = true
        accepting.set(false)
        server.close()
        while (true) {
            val transport = acceptedTransports.poll() ?: break
            transport.close()
        }
        connections.forEach {
            it.closed = true
            it.session.close()
        }
        connections.clear()
        pendingInputs.clear()
        pendingApplicationCommands.clear()
        val adapter = applicationCommandHandler?.persistenceAdapter
        applicationCommandHandler = null
        applicationCommandHandlerQuarantined = false
        applicationCommandReceipts.clear()
        try { adapter?.close() } catch (_: Throwable) {}
        val runtimeIds = pocketRuntimes.keys.toList()
        for (id in runtimeIds) {
            detachPocketRuntimeInternal(id)
        }
        quarantinedPockets.clear()
        closedRuntimeInstances.clear()
        val t = acceptThread
        if (t != null && Thread.currentThread() !== t) t.join(ACCEPT_JOIN_MILLIS)
    }

    private fun acceptLoop() {
        while (accepting.get()) {
            when (val accepted = server.accept()) {
                is Result.Success -> acceptedTransports.add(accepted.value)
                is Result.Failure -> {
                    if (accepting.get()) {
                        lastAcceptError = accepted.error as? NetProtocolException
                            ?: NetProtocolException(
                                NetErrorCode.TRANSPORT_IO,
                                "TCP accept failed: ${accepted.error.message}",
                                accepted.error,
                            )
                    }
                    return
                }
            }
        }
    }

    private fun drainAcceptedTransports() {
        while (true) {
            val transport = acceptedTransports.poll() ?: break
            if (closed) {
                transport.close()
                continue
            }
            if (connectionCounter == Long.MAX_VALUE) {
                transport.close()
                continue
            }
            connectionCounter += 1
            val session = NetSession(
                transport = transport,
                role = NetRole.SERVER,
                playerId = hostId,
                protocolVersion = protocolVersion,
                playerName = hostId,
                baseSeed = seed,
                sessionIdPrefix = "session-$connectionCounter",
                authToken = authToken,
            )
            when (val listening = session.connect()) {
                is Result.Failure -> {
                    transport.close()
                    record(null, listening.error, null)
                }
                is Result.Success -> {
                    connections += ClientConnection(
                        session = session,
                        rateLimiter = rateLimiterFactory.create(),
                        lastInboundTick = hostTickCounter,
                    )
                }
            }
        }
    }

    private fun drainConnection(connection: ClientConnection): Int {
        var processed = 0
        while (!closed && !connection.closed) {
            when (val received = connection.session.receive()) {
                is Result.Failure -> {
                    val code = codeOf(received.error)
                    if (code == NetErrorCode.DUPLICATE_SEQUENCE ||
                        code == NetErrorCode.OUT_OF_ORDER_SEQUENCE
                    ) {
                        // A reachable peer sent a frame, even if the sequence was rejected.
                        connection.lastInboundTick = hostTickCounter
                        record(connection, received.error, connection.playerId)
                        processed += 1
                        continue
                    }
                    record(connection, received.error, connection.playerId)
                    closeConnection(connection)
                    break
                }
                is Result.Success -> {
                    val event = received.value ?: break
                    if (!connection.rateLimiter.tryAcquire()) {
                        record(
                            connection,
                            NetProtocolException(
                                NetErrorCode.RATE_LIMITED,
                                "Inbound frame rate limit exceeded; closing connection",
                            ),
                            connection.playerId,
                        )
                        closeConnection(connection)
                        break
                    }
                    processed += 1
                    connection.lastInboundTick = hostTickCounter
                    if (!handleEvent(connection, event)) break
                }
            }
        }
        return processed
    }

    private fun handleEvent(connection: ClientConnection, event: NetEvent): Boolean = when (event) {
        is NetEvent.Connected -> {
            connection.sessionId = event.sessionId
            bindPrincipal(connection)
        }
        is NetEvent.Ready -> handleReady(connection, event.playerId)
        is NetEvent.InputReceived -> handleInput(connection, event.playerId, event.frame)
        is NetEvent.SnapshotReceived -> {
            record(
                connection,
                NetProtocolException(
                    NetErrorCode.UNEXPECTED_MESSAGE,
                    "A client must not send snapshots",
                ),
                connection.playerId,
            )
            closeConnection(connection)
            false
        }
        is NetEvent.Acknowledged -> {
            record(
                connection,
                NetProtocolException(
                    NetErrorCode.UNEXPECTED_MESSAGE,
                    "A client must not send acknowledgements",
                ),
                connection.playerId,
            )
            closeConnection(connection)
            false
        }
        is NetEvent.Disconnected -> {
            closeConnection(connection)
            false
        }
        is NetEvent.PocketEventsRequested -> handlePocketEventsRequest(connection, event.request)
        is NetEvent.PocketEventsPageReceived -> {
            record(
                connection,
                NetProtocolException(
                    NetErrorCode.UNEXPECTED_MESSAGE,
                    "A client must not send pocket event pages",
                ),
                connection.playerId,
            )
            closeConnection(connection)
            false
        }
        is NetEvent.ApplicationCommandRequested -> handleApplicationCommandRequest(connection, event.request)
        is NetEvent.ApplicationCommandResultReceived -> {
            record(
                connection,
                NetProtocolException(
                    NetErrorCode.UNEXPECTED_MESSAGE,
                    "A client must not send application command results",
                ),
                connection.playerId,
            )
            closeConnection(connection)
            false
        }
        is NetEvent.PingReceived,
        is NetEvent.PongReceived,
        -> true
    }

    private fun handleApplicationCommandRequest(
        connection: ClientConnection,
        request: org.oncraft.net.ApplicationCommandRequest,
    ): Boolean {
        if (!connection.ready || connection.closed || connection.playerId == null) {
            record(connection, NetProtocolException(NetErrorCode.HANDSHAKE_REQUIRED, "Application command requires a ready bound connection"), connection.playerId)
            closeConnection(connection)
            return false
        }
        // Per-connection monotonic requestId and separate rate bound.
        if (!connection.applicationCommandLimiter.tryAcquire() || request.requestId <= connection.lastApplicationCommandRequestId) {
            record(connection, NetProtocolException(NetErrorCode.RATE_LIMITED, "Application command request budget or request sequence invalid"), connection.playerId)
            closeConnection(connection)
            return false
        }
        connection.lastApplicationCommandRequestId = request.requestId

        fun sendResult(status: org.oncraft.net.ApplicationCommandStatus, outcomeCode: String, tick: Long? = null, payload: String? = null): Boolean {
            val result = org.oncraft.net.ApplicationCommandResult(request.requestId, request.commandId, status, outcomeCode, tick, payload)
            return when (val sent = connection.session.send(result)) {
                is Result.Failure -> { record(connection, sent.error, connection.playerId); closeConnection(connection); false }
                is Result.Success -> true
            }
        }

        val registered = applicationCommandHandler
        if (registered == null || applicationCommandHandlerQuarantined) {
            // No handler (or quarantined) => existing unavailable behavior for normal & spectator.
            return sendResult(org.oncraft.net.ApplicationCommandStatus.UNAVAILABLE, "NO_HANDLER")
        }
        if (connection.session.peerSpectator) {
            // Spectator always unavailable without location/body.
            return sendResult(org.oncraft.net.ApplicationCommandStatus.UNAVAILABLE, "NO_HANDLER")
        }

        val playerId = connection.playerId ?: return false
        // Remove disconnected/closed pending entries defensively (no replay).
        pendingApplicationCommands.removeAll { pending ->
            connections.none { !it.closed && it.ready && it.sessionId == pending.sessionId && it.playerId == pending.playerId }
        }

        // Idempotency replay/conflict check before queue/in-flight/unknown-type/location checks.
        // Bound non-spectator player identity only; no untrusted payload identity.
        val receiptKey = applicationCommandReceiptKey(playerId, request.commandId)
        val existingReceipt = applicationCommandReceipts[receiptKey]
        if (existingReceipt != null) {
            val payloadDigest = ApplicationCommandValidation.payloadDigestHex(request.payload)
            val ruleForScope = registered.rules[request.commandType]
            val scopeMatches = if (ruleForScope != null) existingReceipt.scope == ruleForScope.scope else false
            val isExact = existingReceipt.commandType == request.commandType &&
                scopeMatches &&
                existingReceipt.pocketId == request.pocketId &&
                existingReceipt.locationGeneration == request.pocketGeneration &&
                existingReceipt.payloadDigest == payloadDigest
            return if (isExact) {
                sendResult(
                    org.oncraft.net.ApplicationCommandStatus.ACCEPTED,
                    existingReceipt.outcomeCode,
                    existingReceipt.committedHostTick,
                    existingReceipt.resultPayload,
                )
            } else {
                sendResult(org.oncraft.net.ApplicationCommandStatus.REJECTED, "IDEMPOTENCY_CONFLICT")
            }
        }

        if (pendingApplicationCommands.any { it.sessionId == connection.sessionId && it.playerId == playerId }) {
            return sendResult(org.oncraft.net.ApplicationCommandStatus.REJECTED, "ALREADY_IN_FLIGHT")
        }
        if (pendingApplicationCommands.size >= MAX_PENDING_APPLICATION_COMMANDS) {
            return sendResult(org.oncraft.net.ApplicationCommandStatus.REJECTED, "QUEUE_FULL")
        }

        val rule = registered.rules[request.commandType]
            ?: return sendResult(org.oncraft.net.ApplicationCommandStatus.REJECTED, "UNKNOWN_COMMAND_TYPE")

        // Validate client precondition at admission for both scopes (never authority).
        val location = locations.locationOf(playerId)
        if (request.pocketId != location.pocketId || request.pocketGeneration != location.generation) {
            return sendResult(org.oncraft.net.ApplicationCommandStatus.STALE_LOCATION, "STALE_LOCATION")
        }
        val policyGeneration = pocketPolicyGenerations[location.pocketId] ?: 0L

        if (registered.persistenceAdapter != null && !canStoreApplicationCommandReceipt(playerId)) {
            return sendResult(org.oncraft.net.ApplicationCommandStatus.REJECTED, "IDEMPOTENCY_STORE_FULL")
        }

        // Queue for tick-boundary processing. No mutation/prepare here.
        pendingApplicationCommands += PendingApplicationCommand(
            playerId = playerId,
            sessionId = connection.sessionId,
            request = request,
            rule = rule,
            admittedPocketId = location.pocketId,
            admittedLocationGeneration = location.generation,
            admittedPolicyGeneration = policyGeneration,
        )
        return true
    }

    private fun applicationCommandReceiptKey(playerId: String, commandId: String): String = "$playerId\u0000$commandId"

    private fun canStoreApplicationCommandReceipt(playerId: String): Boolean {
        if (applicationCommandReceipts.size >= ApplicationCommandCheckpointSnapshot.MAX_RECEIPTS) return false
        val perPlayer = applicationCommandReceipts.values.count { it.playerId == playerId }
        return perPlayer < ApplicationCommandCheckpointSnapshot.MAX_RECEIPTS_PER_PLAYER
    }

    private fun prospectiveReceiptLedgerBytes(
        item: PendingApplicationCommand,
        outcomeCode: String,
        resultPayload: String?,
        committedHostTick: Long,
    ): Int {
        val receipts = ArrayList<ApplicationCommandReceipt>(applicationCommandReceipts.size + 1)
        for (r in applicationCommandReceipts.values) {
            receipts += ApplicationCommandReceipt(
                r.playerId, r.commandId, r.commandType, r.scope, r.pocketId,
                r.locationGeneration, r.policyGeneration, r.payloadDigest,
                r.outcomeCode, r.resultPayload, r.committedHostTick,
            )
        }
        receipts += ApplicationCommandReceipt(
            item.playerId,
            item.request.commandId,
            item.request.commandType,
            item.rule.scope,
            item.request.pocketId,
            item.request.pocketGeneration,
            item.admittedPolicyGeneration,
            ApplicationCommandValidation.payloadDigestHex(item.request.payload),
            outcomeCode,
            resultPayload,
            committedHostTick,
        )
        return PocketHostCheckpointCodec.estimatedReceiptsLedgerBytes(receipts)
    }

    private fun processPendingApplicationCommands(effectiveSteppedPockets: Set<String>) {
        if (pendingApplicationCommands.isEmpty()) return
        val pending = pendingApplicationCommands.sortedWith(compareBy({ it.playerId }, { it.request.requestId }))
        pendingApplicationCommands.clear()

        for (item in pending) {
            val connection = connections.firstOrNull { !it.closed && it.ready && it.sessionId == item.sessionId && it.playerId == item.playerId }
            val registered = applicationCommandHandler
            if (connection == null) {
                continue // disconnected/closed; no replay
            }
            fun send(status: org.oncraft.net.ApplicationCommandStatus, outcomeCode: String, tick: Long? = null, payload: String? = null) {
                syncSessionTick(connection, hostTickCounter)
                if(connection.closed)return
                val result = org.oncraft.net.ApplicationCommandResult(item.request.requestId, item.request.commandId, status, outcomeCode, tick, payload)
                when (val sent = connection.session.send(result)) {
                    is Result.Failure -> { record(connection, sent.error, connection.playerId); closeConnection(connection) }
                    is Result.Success -> Unit
                }
            }

            if (registered == null || applicationCommandHandlerQuarantined) {
                send(org.oncraft.net.ApplicationCommandStatus.UNAVAILABLE, "NO_HANDLER")
                continue
            }
            if (connection.session.peerSpectator) {
                send(org.oncraft.net.ApplicationCommandStatus.UNAVAILABLE, "NO_HANDLER")
                continue
            }

            // Recheck authoritative location/policy at commit.
            val location = locations.locationOf(item.playerId)
            val policyGeneration = pocketPolicyGenerations[location.pocketId] ?: 0L
            val policy = pocketPolicies[location.pocketId] ?: PocketTimePolicy.REALTIME
            if (location.pocketId != item.admittedPocketId ||
                location.generation != item.admittedLocationGeneration ||
                policyGeneration != item.admittedPolicyGeneration ||
                item.request.pocketId != location.pocketId ||
                item.request.pocketGeneration != location.generation) {
                send(org.oncraft.net.ApplicationCommandStatus.STALE_LOCATION, "STALE_LOCATION")
                continue
            }
            if (location.pocketId in quarantinedPockets) {
                send(org.oncraft.net.ApplicationCommandStatus.REJECTED, "POCKET_UNAVAILABLE")
                continue
            }

            when (item.rule.scope) {
                ApplicationCommandScope.CURRENT_POCKET_STEP -> {
                    val effective = location.pocketId in effectiveSteppedPockets
                    if (!effective || policy.mode == PocketTimePolicy.Mode.PAUSED) {
                        send(org.oncraft.net.ApplicationCommandStatus.REJECTED, "STEP_NOT_EFFECTIVE")
                        continue
                    }
                }
                ApplicationCommandScope.CAMPAIGN_GLOBAL -> {
                    // allowed independent of pause/off-cadence, but location/policy already rechecked.
                }
            }

            val world = pocketWorlds[location.pocketId]
            if (world == null) {
                send(org.oncraft.net.ApplicationCommandStatus.REJECTED, "POCKET_UNAVAILABLE")
                continue
            }

            if (registered.persistenceAdapter != null) {
                val receiptKey = applicationCommandReceiptKey(item.playerId, item.request.commandId)
                val existing = applicationCommandReceipts[receiptKey]
                if (existing != null) {
                    val payloadDigest = ApplicationCommandValidation.payloadDigestHex(item.request.payload)
                    val exact = existing.commandType == item.request.commandType &&
                        existing.scope == item.rule.scope &&
                        existing.pocketId == item.request.pocketId &&
                        existing.locationGeneration == item.request.pocketGeneration &&
                        existing.payloadDigest == payloadDigest
                    if (exact) {
                        send(org.oncraft.net.ApplicationCommandStatus.ACCEPTED, existing.outcomeCode, existing.committedHostTick, existing.resultPayload)
                    } else {
                        send(org.oncraft.net.ApplicationCommandStatus.REJECTED, "IDEMPOTENCY_CONFLICT")
                    }
                    continue
                }
                if (!canStoreApplicationCommandReceipt(item.playerId)) {
                    send(org.oncraft.net.ApplicationCommandStatus.REJECTED, "IDEMPOTENCY_STORE_FULL")
                    continue
                }
            }

            val context = ApplicationCommandContext(
                playerId = item.playerId,
                pocketId = location.pocketId,
                locationGeneration = location.generation,
                policyGeneration = policyGeneration,
                scope = item.rule.scope,
                committedHostTick = hostTickCounter,
                localTick = world.tick,
                commandId = item.request.commandId,
                commandType = item.request.commandType,
                payload = item.request.payload,
            )

            var sendStatus: org.oncraft.net.ApplicationCommandStatus = org.oncraft.net.ApplicationCommandStatus.UNAVAILABLE
            var sendCode: String = "HANDLER_FAILED"
            var sendPayload: String? = null
            var sendTick: Long? = null
            var quarantine = false

            runtimeCallbackInProgress = true
            try {
                val prepared = try {
                    registered.handler.prepare(context)
                } catch (t: Exception) {
                    quarantine = true
                    sendStatus = org.oncraft.net.ApplicationCommandStatus.UNAVAILABLE
                    sendCode = "HANDLER_FAILED"
                    null
                }

                if (prepared != null) {
                    when (prepared) {
                        is Result.Failure -> {
                            quarantine = true
                            sendStatus = org.oncraft.net.ApplicationCommandStatus.UNAVAILABLE
                            sendCode = "HANDLER_FAILED"
                        }
                        is Result.Success -> when (val decision = prepared.value) {
                            is ApplicationCommandDecision.Rejected -> {
                                val validated = ApplicationCommandValidation.validateDecision(
                                    requestId = item.request.requestId,
                                    commandId = item.request.commandId,
                                    status = org.oncraft.net.ApplicationCommandStatus.REJECTED,
                                    outcomeCode = decision.outcomeCode,
                                    payload = decision.payload,
                                    committedHostTick = null,
                                )
                                when (validated) {
                                    is Result.Failure -> {
                                        quarantine = true
                                        sendStatus = org.oncraft.net.ApplicationCommandStatus.UNAVAILABLE
                                        sendCode = "HANDLER_FAILED"
                                    }
                                    is Result.Success -> {
                                        sendStatus = org.oncraft.net.ApplicationCommandStatus.REJECTED
                                        sendCode = validated.value.outcomeCode
                                        sendPayload = validated.value.payload
                                    }
                                }
                            }
                            is ApplicationCommandDecision.Accepted -> {
                                val validated = ApplicationCommandValidation.validateDecision(
                                    requestId = item.request.requestId,
                                    commandId = item.request.commandId,
                                    status = org.oncraft.net.ApplicationCommandStatus.ACCEPTED,
                                    outcomeCode = decision.outcomeCode,
                                    payload = decision.payload,
                                    committedHostTick = hostTickCounter,
                                )
                                when (validated) {
                                    is Result.Failure -> {
                                        quarantine = true
                                        sendStatus = org.oncraft.net.ApplicationCommandStatus.UNAVAILABLE
                                        sendCode = "HANDLER_FAILED"
                                    }
                                    is Result.Success -> {
                                        val budgetExceeded = if (registered.persistenceAdapter != null) {
                                            val receiptKey = applicationCommandReceiptKey(item.playerId, item.request.commandId)
                                            if (receiptKey in applicationCommandReceipts) false else {
                                                prospectiveReceiptLedgerBytes(
                                                    item = item,
                                                    outcomeCode = validated.value.outcomeCode,
                                                    resultPayload = validated.value.payload,
                                                    committedHostTick = hostTickCounter,
                                                ) > ApplicationCommandCheckpointSnapshot.MAX_RECEIPTS_LEDGER_BYTES
                                            }
                                        } else false
                                        if (budgetExceeded) {
                                            sendStatus = org.oncraft.net.ApplicationCommandStatus.REJECTED
                                            sendCode = "IDEMPOTENCY_STORE_FULL"
                                            sendPayload = null
                                            sendTick = null
                                        } else {
                                            val committed = try {
                                                decision.commit()
                                            } catch (t: Exception) {
                                                Result.Failure(org.oncraft.core.errors.OnCraftError.ValidationError("Application command commit failed"))
                                            }
                                            when (committed) {
                                                is Result.Failure -> {
                                                    quarantine = true
                                                    sendStatus = org.oncraft.net.ApplicationCommandStatus.UNAVAILABLE
                                                    sendCode = "HANDLER_FAILED"
                                                }
                                                is Result.Success -> {
                                                    sendStatus = org.oncraft.net.ApplicationCommandStatus.ACCEPTED
                                                    sendCode = validated.value.outcomeCode
                                                    sendPayload = validated.value.payload
                                                    sendTick = hostTickCounter
                                                    if (registered.persistenceAdapter != null) {
                                                        val receiptKey = applicationCommandReceiptKey(item.playerId, item.request.commandId)
                                                        // Capacity/byte-budget checked before commit; store the accepted receipt.
                                                        applicationCommandReceipts[receiptKey] = StoredApplicationCommandReceipt(
                                                            playerId = item.playerId,
                                                            commandId = item.request.commandId,
                                                            commandType = item.request.commandType,
                                                            scope = item.rule.scope,
                                                            pocketId = item.request.pocketId,
                                                            locationGeneration = item.request.pocketGeneration,
                                                            policyGeneration = item.admittedPolicyGeneration,
                                                            payloadDigest = ApplicationCommandValidation.payloadDigestHex(item.request.payload),
                                                            outcomeCode = validated.value.outcomeCode,
                                                            resultPayload = validated.value.payload,
                                                            committedHostTick = hostTickCounter,
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            } finally {
                runtimeCallbackInProgress = false
            }

            if (quarantine) {
                val quarantinedAdapter = applicationCommandHandler?.persistenceAdapter
                applicationCommandHandlerQuarantined = true
                applicationCommandHandler = null
                applicationCommandReceipts.clear()
                try { quarantinedAdapter?.close() } catch (_: Throwable) {}
                // fail closed: stop future calls; remaining queued items get NO_HANDLER.
            }
            send(sendStatus, sendCode, sendTick, sendPayload)
        }
    }

    private fun handlePocketEventsRequest(
        connection: ClientConnection,
        request: org.oncraft.net.PocketEventsRequest,
    ): Boolean {
        if (!connection.ready || connection.closed || connection.playerId == null) {
            record(connection, NetProtocolException(NetErrorCode.HANDSHAKE_REQUIRED,"Pocket events require a ready bound connection"),connection.playerId)
            closeConnection(connection)
            return false
        }
        if (!connection.pocketEventsLimiter.tryAcquire() || request.requestId <= connection.lastPocketEventsRequestId) {
            record(connection, NetProtocolException(NetErrorCode.RATE_LIMITED,"Pocket event request budget or request sequence invalid"),connection.playerId)
            closeConnection(connection)
            return false
        }
        connection.lastPocketEventsRequestId = request.requestId
        val limit = request.limit.coerceIn(1, 32)
        val page = when (request.scope) {
            org.oncraft.net.PocketEventsScope.CAMPAIGN -> {
                val p = eventJournal.read(cursor = request.cursor, limit = limit, pocketId = null)
                // Campaign scope: only campaign-scoped entries.
                val events = p.events.filter { it.scope == PocketEventScope.CAMPAIGN }
                org.oncraft.net.PocketEventsPage(
                    requestId = request.requestId,
                    cursor = request.cursor,
                    nextSequence = p.nextSequence,
                    gap = p.gap,
                    oldestRetainedSequence = p.oldestRetainedSequence,
                    pocketId = null,
                    pocketGeneration = null,
                    scope = request.scope,
                    events = events.map { it.toWire() },
                )
            }
            org.oncraft.net.PocketEventsScope.CURRENT_POCKET -> {
                if (connection.session.peerSpectator) {
                    org.oncraft.net.PocketEventsPage(
                        requestId = request.requestId,
                        cursor = request.cursor,
                        nextSequence = request.cursor,
                        gap = false,
                        denied = true,
                        oldestRetainedSequence = null,
                        pocketId = null,
                        pocketGeneration = null,
                        scope = request.scope,
                        events = emptyList(),
                    )
                } else {
                    val playerId = connection.playerId ?: return true
                    // Resolve strictly from authoritative bound connection + location at processing time.
                    val location = locations.locationOf(playerId)
                    val p = eventJournal.read(cursor = request.cursor, limit = limit, pocketId = location.pocketId)
                    val events = p.events.filter {
                        it.scope == PocketEventScope.CAMPAIGN ||
                            (it.scope == PocketEventScope.LOCAL_POCKET && it.sourcePocketId == location.pocketId)
                    }
                    org.oncraft.net.PocketEventsPage(
                        requestId = request.requestId,
                        cursor = request.cursor,
                        nextSequence = p.nextSequence,
                        gap = p.gap,
                        oldestRetainedSequence = p.oldestRetainedSequence,
                        pocketId = location.pocketId,
                        pocketGeneration = location.generation,
                        scope = request.scope,
                        events = events.map { it.toWire() },
                    )
                }
            }
        }
        when (val sent = connection.session.send(page)) {
            is Result.Failure -> {
                record(connection, sent.error, connection.playerId)
                closeConnection(connection)
                return false
            }
            is Result.Success -> Unit
        }
        return true
    }

    private fun PocketEventEnvelope.toWire(): org.oncraft.net.PocketEventRecord =
        org.oncraft.net.PocketEventRecord(
            sequence = sequence,
            hostTick = hostTick,
            sourcePocketId = sourcePocketId,
            localTick = localTick,
            eventId = eventId,
            type = type,
            payload = payload,
            scope = scope.name,
        )

    private fun handleReady(connection: ClientConnection, playerId: String): Boolean {
        if (connection.ready) {
            if (connection.playerId == playerId) return true
            record(
                connection,
                NetProtocolException(
                    NetErrorCode.UNEXPECTED_MESSAGE,
                    "ClientReady for '$playerId' after binding to '${connection.playerId}'",
                ),
                playerId,
            )
            closeConnection(connection)
            return false
        }
        if (connection.session.peerSpectator) {
            // An observer never becomes a world player. It still binds the session id and
            // receives every snapshot, but no player is created or replaced.
            connection.playerId = playerId
            connection.ready = true
            return true
        }
        val targetPocket = locations.locationOf(playerId).pocketId
        val targetWorld = pocketWorlds[targetPocket]
        if (targetWorld == null) {
            record(
                connection,
                NetProtocolException(
                    NetErrorCode.INVALID_FIELD,
                    "Pocket '$targetPocket' has no runtime for '$playerId'",
                ),
                playerId,
            )
            closeConnection(connection)
            return false
        }
        val alreadyPresent = targetWorld.hasPlayer(playerId)
        if (!alreadyPresent && totalPlayerCount() >= maxPlayers) {
            record(
                connection,
                NetProtocolException(
                    NetErrorCode.INVALID_FIELD,
                    "World is full: $maxPlayers players, cannot add '$playerId'",
                ),
                playerId,
            )
            closeConnection(connection)
            return false
        }
        val added = targetWorld.addPlayer(playerId)
        if (added is Result.Failure) {
            record(connection, added.error, playerId)
            closeConnection(connection)
            return false
        }
        val existing = connections.firstOrNull {
            it !== connection && it.ready && !it.closed && !it.session.peerSpectator && it.playerId == playerId
        }
        if (existing != null) {
            record(
                existing,
                NetProtocolException(
                    NetErrorCode.UNEXPECTED_MESSAGE,
                    "Player '$playerId' reconnected; replacing the previous connection",
                ),
                playerId,
            )
            closeConnection(existing)
        }
        connection.playerId = playerId
        connection.ready = true
        disconnectedSince.remove(playerId)
        locations.ensureAssigned(playerId)
        // Reserved saved roster is consumed only on first valid non-spectator admission.
        reservedSavedPlayerIdsState.remove(playerId)
        return true
    }

    private fun handleInput(
        connection: ClientConnection,
        playerId: String,
        frame: InputFrame,
    ): Boolean {
        if (connection.session.peerSpectator) {
            // Observations are read-only in every plane: world commands and director effects
            // are both refused, and the connection stays open so the observer keeps its stream.
            record(
                connection,
                NetProtocolException(
                    NetErrorCode.SPECTATOR_READ_ONLY,
                    "Spectator input from '$playerId' was refused; spectators cannot change the world",
                ),
                playerId,
            )
            return true
        }
        if (frame.commands.any(NetCommand::isEffect)) {
            return handleEffectInput(connection, frame)
        }
        if (!connection.ready || connection.playerId != playerId) {
            record(
                connection,
                NetProtocolException(
                    NetErrorCode.UNEXPECTED_MESSAGE,
                    "Input from '$playerId' before clientReady or outside its session",
                ),
                playerId,
            )
            closeConnection(connection)
            return false
        }
        val location = locations.locationOf(playerId)
        val policyGeneration = pocketPolicyGenerations[location.pocketId] ?: 0L
        pendingInputs += PendingInput(
            connection = connection,
            playerId = playerId,
            frame = frame,
            pocketId = location.pocketId,
            locationGeneration = location.generation,
            policyGeneration = policyGeneration,
        )
        return true
    }

    /**
     * Accepts an effect-only frame from a connection holding a resolved principal.
     *
     * Effects are never applied here: the frame is queued and submitted at the next [tick], so an
     * effect cannot interleave with a partially applied world frame. A frame that mixes effect and
     * world commands is rejected as a whole; a connection without a capability principal is
     * refused and nothing changes in the world.
     */
    private fun handleEffectInput(connection: ClientConnection, frame: InputFrame): Boolean {
        if (frame.commands.any { !it.isEffect }) {
            record(
                connection,
                NetProtocolException(
                    NetErrorCode.UNEXPECTED_MESSAGE,
                    "A frame must not mix effect and world commands",
                ),
                connection.playerId,
            )
            return true
        }
        if (frame.commands.size > MAX_EFFECTS_PER_FRAME) {
            record(
                connection,
                NetProtocolException(
                    NetErrorCode.INVALID_FIELD,
                    "Effect frame has ${frame.commands.size} commands, limit is $MAX_EFFECTS_PER_FRAME",
                ),
                connection.playerId,
            )
            return true
        }
        if (director == null) {
            record(
                connection,
                NetProtocolException(
                    NetErrorCode.UNEXPECTED_MESSAGE,
                    "Director effects are not enabled on this host",
                ),
                connection.playerId,
            )
            return true
        }
        val principal = connection.principal
        if (principal == null) {
            record(
                connection,
                NetProtocolException(
                    NetErrorCode.AUTH_REQUIRED,
                    "Effect command requires a capability token",
                ),
                connection.playerId,
            )
            return true
        }
        pendingEffects += PendingEffect(
            connection = connection,
            principal = principal,
            commands = frame.commands.toList(),
            sequence = frame.sequence,
        )
        return true
    }

    /**
     * Submits queued effect frames at the tick boundary in stable `(principalId, sequence)` order.
     *
     * Only [EffectDecision.Apply] reaches the sink; a duplicate `commandId` replays the recorded
     * result and a refusal stays in the director audit. The frame is acknowledged once, whether
     * or not its effects were permitted — the acknowledgement is transport-level.
     */
    private fun applyPendingEffects() {
        if (pendingEffects.isEmpty()) return
        val frames = pendingEffects.toList()
        pendingEffects.clear()
        val control = director ?: return
        frames
            .sortedWith(compareBy({ it.principal.id }, { it.sequence }))
            .forEach { pending ->
                if (pending.connection.closed) return@forEach
                pending.commands.forEach { command ->
                    control.submit(pending.principal, command, hostTickCounter)
                }
                when (val acked = pending.connection.session.send(Ack(pending.sequence))) {
                    is Result.Failure -> {
                        record(pending.connection, acked.error, pending.connection.playerId)
                        closeConnection(pending.connection)
                    }
                    is Result.Success -> Unit
                }
            }
    }

    /**
     * Resolves the hello's capability claim into a principal. An unknown token closes the
     * connection with [NetErrorCode.AUTH_FAILED]; the token itself never appears in diagnostics.
     */
    private fun bindPrincipal(connection: ClientConnection): Boolean {
        val token = connection.session.peerCapabilityToken ?: return true
        val principal = director?.resolve(token)
        if (principal == null) {
            record(
                connection,
                NetProtocolException(
                    NetErrorCode.AUTH_FAILED,
                    "Capability token was not recognised by this host",
                ),
                null,
            )
            closeConnection(connection)
            return false
        }
        connection.principal = principal
        return true
    }

    private fun syncSessionTick(connection: ClientConnection, worldTick: Long) {
        val delta = worldTick - connection.session.tick
        if (delta <= 0L) return
        when (val advanced = connection.session.tick(delta)) {
            is Result.Failure -> {
                record(connection, advanced.error, connection.playerId)
                closeConnection(connection)
            }
            is Result.Success -> Unit
        }
    }

    private fun closeConnection(connection: ClientConnection) {
        if (connection.closed) return
        connection.closed = true
        pendingApplicationCommands.removeAll { it.sessionId == connection.sessionId }
        noteDisconnected(connection)
        connection.session.close()
    }

    /**
     * Records when a ready player lost its last live connection. Purely tick-based: the grace
     * window is measured in host ticks, so replays and tests never depend on a wall clock.
     */
    private fun noteDisconnected(connection: ClientConnection) {
        val playerId = connection.playerId ?: return
        if (!connection.ready) return
        if (connection.session.peerSpectator) return
        disconnectedSince[playerId] = hostTickCounter
    }

    /**
     * Closes connections that stayed silent for [heartbeatTimeoutTicks] host ticks.
     *
     * A live client sends an application heartbeat (`ping`) even when it has no gameplay input,
     * so half-open TCP connections do not linger as ghost players. The check is tick-based and
     * therefore deterministic: it only runs when the caller advances the host. Closing a ready
     * player starts the normal reconnect grace window.
     */
    private fun expireIdleConnections() {
        if (heartbeatTimeoutTicks <= 0) return
        val now = hostTickCounter
        val idle = connections
            .filter { !it.closed && now - it.lastInboundTick >= heartbeatTimeoutTicks }
            .sortedBy { it.sessionId }
        for (connection in idle) {
            val silentTicks = now - connection.lastInboundTick
            record(
                connection,
                NetProtocolException(
                    NetErrorCode.HEARTBEAT_TIMEOUT,
                    "No inbound frame for $silentTicks ticks " +
                        "(timeout $heartbeatTimeoutTicks ticks)",
                ),
                connection.playerId,
            )
            closeConnection(connection)
        }
    }

    /**
     * Removes players whose grace window elapsed. A player that reconnected in the same poll is
     * cleared in [handleReady] and is not touched here. Ties are resolved by sorted player id so
     * worlds with the same command log expire in the same order.
     */
    private fun expireDisconnectedPlayers() {
        if (reconnectGraceTicks < 0 || disconnectedSince.isEmpty()) return
        val now = hostTickCounter
        val expired = disconnectedSince.entries
            .filter { (now - it.value) >= reconnectGraceTicks }
            .map { it.key }
            .sorted()
        for (playerId in expired) {
            if (hasLiveConnection(playerId)) {
                disconnectedSince.remove(playerId)
                continue
            }
            val pocketId = locations.pocketOf(playerId)
            val world = pocketWorlds[pocketId]
            if (world == null) {
                record(
                    connection = null,
                    error = NetProtocolException(
                        NetErrorCode.INVALID_FIELD,
                        "Pocket '$pocketId' has no runtime for expired '$playerId' (fail closed)",
                    ),
                    playerId = playerId,
                )
                // Keep marker + bounded diagnostic; do not silently drop unresolved player.
                continue
            }
            disconnectedSince.remove(playerId)
            world.removePlayer(playerId)
            locations.remove(playerId)
        }
    }

    private fun hasLiveConnection(playerId: String): Boolean =
        connections.any { it.ready && !it.closed && !it.session.peerSpectator && it.playerId == playerId }

    private fun isActiveNonSpectatorPlayer(playerId: String): Boolean =
        connections.any { it.ready && !it.closed && !it.session.peerSpectator && it.playerId == playerId }

    private fun totalPlayerCount(): Int = pocketWorlds.values.sumOf { it.playerCount }

    private fun record(
        connection: ClientConnection?,
        error: Throwable,
        playerId: String?,
    ) {
        val code = codeOf(error)
        val rejection = HostRejection(
            code = code,
            playerId = playerId ?: connection?.playerId,
            sessionId = connection?.sessionId?.takeIf { it.isNotBlank() },
            message = error.message ?: code.name,
        )
        if (rejectionLog.size >= MAX_REJECTIONS) rejectionLog.removeFirst()
        rejectionLog.addLast(rejection)
    }

    private fun codeOf(error: Throwable): NetErrorCode =
        (error as? NetProtocolException)?.code ?: NetErrorCode.INVALID_FIELD

    private fun failure(code: NetErrorCode, message: String): Result.Failure =
        Result.Failure(NetProtocolException(code, message))

    companion object {
        private const val MAX_REJECTIONS = 128
        private const val ACCEPT_JOIN_MILLIS = 500L
        private const val MAX_EFFECTS_PER_FRAME = 8
        private const val MAX_PENDING_APPLICATION_COMMANDS = 128

        /** Default reconnect window: 600 ticks, ten seconds at the demo's 60 Hz cadence. */
        const val DEFAULT_RECONNECT_GRACE_TICKS: Int = 600

        /**
         * Liveness window used by the render demo: 600 ticks, ten seconds at 60 Hz. The library
         * default stays `0` (disabled) so existing hosts keep their behaviour unless they opt in.
         */
        const val DEFAULT_HEARTBEAT_TIMEOUT_TICKS: Int = 600

        /**
         * Restores a fresh host from a validated checkpoint. No listener is bound before restore/validation succeeds.
         * Seed/maxPlayers come from the checkpoint. Caller chooses network/auth/runtime settings.
         * Runtime snapshots (v2) require explicit [runtimeFactories] by typeId.
         */
        fun bindFromCheckpoint(
            checkpoint: PocketHostCheckpoint,
            hostId: String = "host",
            port: Int = 0,
            protocolVersion: Int = NetProtocol.PROTOCOL_VERSION,
            maxFrameBytes: Int = NetFrames.MAX_FRAME_BYTES,
            serverFactory: NetServerFactory = PlaintextNetTransportFactory,
            sharedSecret: String? = null,
            bindAddress: InetAddress = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)),
            reconnectGraceTicks: Int = DEFAULT_RECONNECT_GRACE_TICKS,
            heartbeatTimeoutTicks: Int = 0,
            rateLimiterFactory: InboundRateLimiterFactory = InboundRateLimiterFactory.UNLIMITED,
            runtimeFactories: Map<String, PocketRuntimeCheckpointFactory> = emptyMap(),
        ): Result<NetworkHost> = bindFromCheckpointWithApplicationPersistence(
            checkpoint = checkpoint,
            hostId = hostId,
            port = port,
            protocolVersion = protocolVersion,
            maxFrameBytes = maxFrameBytes,
            serverFactory = serverFactory,
            sharedSecret = sharedSecret,
            bindAddress = bindAddress,
            reconnectGraceTicks = reconnectGraceTicks,
            heartbeatTimeoutTicks = heartbeatTimeoutTicks,
            rateLimiterFactory = rateLimiterFactory,
            runtimeFactories = runtimeFactories,
            applicationCommandPersistenceFactory = null,
        )

        /** Opt-in v3 restore: validates app-command persistence factory before listener bind. */
        fun bindFromApplicationCheckpoint(
            checkpoint: ApplicationPocketHostCheckpoint,
            hostId: String = "host",
            port: Int = 0,
            protocolVersion: Int = NetProtocol.PROTOCOL_VERSION,
            maxFrameBytes: Int = NetFrames.MAX_FRAME_BYTES,
            serverFactory: NetServerFactory = PlaintextNetTransportFactory,
            sharedSecret: String? = null,
            bindAddress: InetAddress = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)),
            reconnectGraceTicks: Int = DEFAULT_RECONNECT_GRACE_TICKS,
            heartbeatTimeoutTicks: Int = 0,
            rateLimiterFactory: InboundRateLimiterFactory = InboundRateLimiterFactory.UNLIMITED,
            runtimeFactories: Map<String, PocketRuntimeCheckpointFactory> = emptyMap(),
            applicationCommandPersistenceFactory: ApplicationCommandPersistenceFactory? = null,
        ): Result<NetworkHost> {
            val decoded = when (val e = PocketHostCheckpointCodec.encodeApplication(checkpoint)) {
                is Result.Failure -> return e
                is Result.Success -> when (val d = PocketHostCheckpointCodec.decodeApplication(e.value)) {
                    is Result.Failure -> return d
                    is Result.Success -> d.value
                }
            }
            return bindFromCheckpointInternal(
                checkpoint = decoded.base,
                applicationCommandSnapshot = decoded.applicationCommandSnapshot,
                hostId = hostId,
                port = port,
                protocolVersion = protocolVersion,
                maxFrameBytes = maxFrameBytes,
                serverFactory = serverFactory,
                sharedSecret = sharedSecret,
                bindAddress = bindAddress,
                reconnectGraceTicks = reconnectGraceTicks,
                heartbeatTimeoutTicks = heartbeatTimeoutTicks,
                rateLimiterFactory = rateLimiterFactory,
                runtimeFactories = runtimeFactories,
                applicationCommandPersistenceFactory = applicationCommandPersistenceFactory,
            )
        }

        fun bindFromCheckpointWithApplicationPersistence(
            checkpoint: PocketHostCheckpoint,
            hostId: String = "host",
            port: Int = 0,
            protocolVersion: Int = NetProtocol.PROTOCOL_VERSION,
            maxFrameBytes: Int = NetFrames.MAX_FRAME_BYTES,
            serverFactory: NetServerFactory = PlaintextNetTransportFactory,
            sharedSecret: String? = null,
            bindAddress: InetAddress = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)),
            reconnectGraceTicks: Int = DEFAULT_RECONNECT_GRACE_TICKS,
            heartbeatTimeoutTicks: Int = 0,
            rateLimiterFactory: InboundRateLimiterFactory = InboundRateLimiterFactory.UNLIMITED,
            runtimeFactories: Map<String, PocketRuntimeCheckpointFactory> = emptyMap(),
            applicationCommandPersistenceFactory: ApplicationCommandPersistenceFactory? = null,
        ): Result<NetworkHost> {
            val detached = when (val e = PocketHostCheckpointCodec.encode(checkpoint)) {
                is Result.Failure -> return e
                is Result.Success -> when (val d = PocketHostCheckpointCodec.decode(e.value)) {
                    is Result.Failure -> return d
                    is Result.Success -> d.value
                }
            }
            return bindFromCheckpointInternal(
                checkpoint = detached,
                applicationCommandSnapshot = null,
                hostId = hostId,
                port = port,
                protocolVersion = protocolVersion,
                maxFrameBytes = maxFrameBytes,
                serverFactory = serverFactory,
                sharedSecret = sharedSecret,
                bindAddress = bindAddress,
                reconnectGraceTicks = reconnectGraceTicks,
                heartbeatTimeoutTicks = heartbeatTimeoutTicks,
                rateLimiterFactory = rateLimiterFactory,
                runtimeFactories = runtimeFactories,
                applicationCommandPersistenceFactory = applicationCommandPersistenceFactory,
            )
        }

        private fun bindFromCheckpointInternal(
            checkpoint: PocketHostCheckpoint,
            applicationCommandSnapshot: ApplicationCommandCheckpointSnapshot?,
            hostId: String,
            port: Int,
            protocolVersion: Int,
            maxFrameBytes: Int,
            serverFactory: NetServerFactory,
            sharedSecret: String?,
            bindAddress: InetAddress,
            reconnectGraceTicks: Int,
            heartbeatTimeoutTicks: Int,
            rateLimiterFactory: InboundRateLimiterFactory,
            runtimeFactories: Map<String, PocketRuntimeCheckpointFactory>,
            applicationCommandPersistenceFactory: ApplicationCommandPersistenceFactory?,
        ): Result<NetworkHost> {
            if (hostId.isBlank()) {
                return Result.Failure(NetProtocolException(NetErrorCode.INVALID_FIELD, "hostId must not be blank"))
            }
            if (reconnectGraceTicks < 0) {
                return Result.Failure(NetProtocolException(NetErrorCode.INVALID_FIELD, "reconnectGraceTicks must be >= 0, got $reconnectGraceTicks"))
            }
            if (heartbeatTimeoutTicks < 0) {
                return Result.Failure(NetProtocolException(NetErrorCode.INVALID_FIELD, "heartbeatTimeoutTicks must be >= 0, got $heartbeatTimeoutTicks"))
            }
            if (sharedSecret != null) {
                when (val token = NetAuth.validateRequiredToken(sharedSecret)) {
                    is Result.Failure -> return token
                    is Result.Success -> Unit
                }
            }
            val factories = runtimeFactories.toMap() // defensive copy
            // Preflight runtime restore requirements before any factory call or listener bind.
            if (checkpoint.version == PocketHostCheckpoint.VERSION) {
                if (checkpoint.runtimeSnapshots.isNotEmpty()) {
                    return Result.Failure(NetProtocolException(NetErrorCode.INVALID_FIELD, "v1 checkpoint must not contain runtimeSnapshots"))
                }
                if (applicationCommandSnapshot != null) {
                    return Result.Failure(NetProtocolException(NetErrorCode.INVALID_FIELD, "v1 checkpoint must not contain applicationCommandSnapshot"))
                }
            } else if (checkpoint.version == PocketHostCheckpoint.VERSION_WITH_RUNTIMES) {
                if (checkpoint.runtimeSnapshots.isEmpty()) {
                    return Result.Failure(NetProtocolException(NetErrorCode.INVALID_FIELD, "v2 checkpoint requires runtimeSnapshots"))
                }
                if (applicationCommandSnapshot != null) {
                    return Result.Failure(NetProtocolException(NetErrorCode.INVALID_FIELD, "v2 checkpoint must not contain applicationCommandSnapshot"))
                }
                for (snap in checkpoint.runtimeSnapshots) {
                    if (snap.typeId !in factories) {
                        return Result.Failure(NetProtocolException(NetErrorCode.INVALID_FIELD, "Missing runtime factory for typeId '${snap.typeId}'"))
                    }
                }
            } else if (checkpoint.version == PocketHostCheckpoint.VERSION_WITH_APP_COMMANDS) {
                val appSnap = applicationCommandSnapshot
                    ?: return Result.Failure(NetProtocolException(NetErrorCode.INVALID_FIELD, "v3 checkpoint requires applicationCommandSnapshot"))
                if (checkpoint.runtimeSnapshots.isNotEmpty()) {
                    for (snap in checkpoint.runtimeSnapshots) {
                        if (snap.typeId !in factories) {
                            return Result.Failure(NetProtocolException(NetErrorCode.INVALID_FIELD, "Missing runtime factory for typeId '${snap.typeId}'"))
                        }
                    }
                }
                if (applicationCommandPersistenceFactory == null) {
                    return Result.Failure(NetProtocolException(NetErrorCode.INVALID_FIELD, "Missing application command persistence factory"))
                }
            } else {
                return Result.Failure(NetProtocolException(NetErrorCode.INVALID_FIELD, "Unsupported checkpoint version ${checkpoint.version}"))
            }

            val maxPlayers = checkpoint.maxPlayers
            val seed = checkpoint.seed
            val defaultPocketId = checkpoint.defaultPocketId

            // Restore everything before binding/listening. No partial listener, no active host mutated.
            val restoredWorlds = linkedMapOf<String, NetworkWorld>()
            val restoredPolicies = linkedMapOf<String, PocketTimePolicy>()
            val restoredPolicyGenerations = linkedMapOf<String, Long>()
            for (entry in checkpoint.pockets.sortedBy { it.pocketId }) {
                val world = NetworkWorld(maxPlayers = maxPlayers)
                when (val restored = world.restore(entry.world)) {
                    is Result.Failure -> return restored
                    is Result.Success -> Unit
                }
                if (world.tick != entry.localTick) {
                    return Result.Failure(NetProtocolException(NetErrorCode.INVALID_FIELD, "Restored world tick mismatch for '${entry.pocketId}'"))
                }
                restoredWorlds[entry.pocketId] = world
                restoredPolicies[entry.pocketId] = entry.policy
                restoredPolicyGenerations[entry.pocketId] = entry.policyGeneration
            }
            val defaultWorld = restoredWorlds[defaultPocketId]
                ?: return Result.Failure(NetProtocolException(NetErrorCode.INVALID_FIELD, "Checkpoint missing default pocket"))

            val knownPocketIds = checkpoint.pockets.map { it.pocketId }.sorted()
            val restoredLocations = when (val reg = PlayerLocationRegistry.restored(
                defaultPocketId = defaultPocketId,
                knownPocketIds = knownPocketIds,
                locations = checkpoint.locations.sortedBy { it.playerId },
                generationHighWater = checkpoint.registryGeneration,
            )) {
                is Result.Failure -> return reg
                is Result.Success -> reg.value
            }
            val restoredJournal = when (val j = PocketEventJournal.restored(
                nextSequence = checkpoint.journal.nextSequence,
                retained = checkpoint.journal.retained.toList(),
            )) {
                is Result.Failure -> return j
                is Result.Success -> j.value
            }

            // Reserved saved roster: all saved players until first valid non-spectator admission.
            val reserved = checkpoint.locations.map { it.playerId }.toSortedSet()

            var restoredAppHandler: RegisteredApplicationCommandHandler? = null
            var restoredAppReceipts: LinkedHashMap<String, StoredApplicationCommandReceipt> = linkedMapOf()
            val appSnap = applicationCommandSnapshot
            fun closeRestoredAppAdapter() {
                val adapter = restoredAppHandler?.persistenceAdapter ?: return
                try { adapter.close() } catch (_: Throwable) {}
            }
            if (appSnap != null) {
                val factory = applicationCommandPersistenceFactory
                    ?: return Result.Failure(NetProtocolException(NetErrorCode.INVALID_FIELD, "Missing application command persistence factory"))
                val factoryTypeId = try { factory.handlerTypeId } catch (t: Throwable) {
                    return Result.Failure(NetProtocolException(NetErrorCode.INVALID_FIELD, "Application command persistence factory type lookup failed: ${t.message ?: t::class.simpleName}", t))
                }
                val factorySchemaVersion = try { factory.handlerSchemaVersion } catch (t: Throwable) {
                    return Result.Failure(NetProtocolException(NetErrorCode.INVALID_FIELD, "Application command persistence factory schema lookup failed: ${t.message ?: t::class.simpleName}", t))
                }
                val factoryRules = try { factory.declaredRules } catch (t: Throwable) {
                    return Result.Failure(NetProtocolException(NetErrorCode.INVALID_FIELD, "Application command persistence factory rules lookup failed: ${t.message ?: t::class.simpleName}", t))
                }
                if (factoryTypeId != appSnap.handlerTypeId) {
                    return Result.Failure(NetProtocolException(NetErrorCode.INVALID_FIELD, "Application command persistence factory type mismatch"))
                }
                if (factorySchemaVersion != appSnap.handlerSchemaVersion) {
                    return Result.Failure(NetProtocolException(NetErrorCode.INVALID_FIELD, "Application command persistence factory schema mismatch"))
                }
                val declaredRuleMap = LinkedHashMap<String, ApplicationCommandRule>(factoryRules.size)
                for (rule in factoryRules) {
                    if (rule.commandType in declaredRuleMap) {
                        return Result.Failure(NetProtocolException(NetErrorCode.INVALID_FIELD, "Application command persistence factory rules contain duplicate commandType '${rule.commandType}'"))
                    }
                    declaredRuleMap[rule.commandType] = ApplicationCommandRule(rule.scope)
                }
                val validatedFactoryRules = when (val vr = ApplicationCommandValidation.validateRules(declaredRuleMap)) {
                    is Result.Failure -> return Result.Failure(NetProtocolException(NetErrorCode.INVALID_FIELD, "Application command persistence factory rules are invalid: ${vr.error.message}", vr.error))
                    is Result.Success -> vr.value
                }
                val canonicalFactoryRules = ApplicationCommandValidation.canonicalRuleSnapshots(validatedFactoryRules)
                if (canonicalFactoryRules != factoryRules) {
                    return Result.Failure(NetProtocolException(NetErrorCode.INVALID_FIELD, "Application command persistence factory rules must be canonical"))
                }
                if (canonicalFactoryRules != appSnap.rules) {
                    return Result.Failure(NetProtocolException(NetErrorCode.INVALID_FIELD, "Application command persistence factory rules do not match snapshot"))
                }

                val created = try {
                    factory.create()
                } catch (t: Throwable) {
                    return Result.Failure(NetProtocolException(NetErrorCode.INVALID_FIELD, "Application command adapter create failed: ${t.message ?: t::class.simpleName}", t))
                }
                val adapter = when (created) {
                    is Result.Failure -> return Result.Failure(NetProtocolException(NetErrorCode.INVALID_FIELD, "Application command adapter create failed: ${created.error.message}", created.error))
                    is Result.Success -> created.value
                }
                val adapterTypeId = try { adapter.handlerTypeId } catch (t: Throwable) {
                    try { adapter.close() } catch (_: Throwable) {}
                    return Result.Failure(NetProtocolException(NetErrorCode.INVALID_FIELD, "Application command adapter type lookup failed: ${t.message ?: t::class.simpleName}", t))
                }
                val adapterSchemaVersion = try { adapter.handlerSchemaVersion } catch (t: Throwable) {
                    try { adapter.close() } catch (_: Throwable) {}
                    return Result.Failure(NetProtocolException(NetErrorCode.INVALID_FIELD, "Application command adapter schema lookup failed: ${t.message ?: t::class.simpleName}", t))
                }
                if (adapterTypeId != appSnap.handlerTypeId || adapterSchemaVersion != appSnap.handlerSchemaVersion) {
                    try { adapter.close() } catch (_: Throwable) {}
                    return Result.Failure(NetProtocolException(NetErrorCode.INVALID_FIELD, "Restored application command adapter type/schema mismatch"))
                }
                if (!ApplicationCommandCheckpointSnapshot.HANDLER_TYPE_ID_REGEX.matches(adapterTypeId) ||
                    adapterSchemaVersion < 1 || adapterSchemaVersion > ApplicationCommandCheckpointSnapshot.MAX_HANDLER_SCHEMA_VERSION) {
                    try { adapter.close() } catch (_: Throwable) {}
                    return Result.Failure(NetProtocolException(NetErrorCode.INVALID_FIELD, "Restored application command adapter metadata is invalid"))
                }
                // Restore app-owned state exactly once after validation.
                when (val rr = try { adapter.restoreAppState(appSnap.appStatePayload) } catch (t: Throwable) { Result.Failure(OnCraftError.ValidationError(t.message ?: "restore failed")) }) {
                    is Result.Failure -> {
                        try { adapter.close() } catch (_: Throwable) {}
                        return Result.Failure(NetProtocolException(NetErrorCode.INVALID_FIELD, "Application command adapter restore failed: ${rr.error.message}", rr.error))
                    }
                    is Result.Success -> Unit
                }
                val receipts = LinkedHashMap<String, StoredApplicationCommandReceipt>(appSnap.acceptedReceipts.size)
                for (r in appSnap.acceptedReceipts) {
                    val key = r.playerId + "\u0000" + r.commandId
                    if (key in receipts) {
                        try { adapter.close() } catch (_: Throwable) {}
                        return Result.Failure(NetProtocolException(NetErrorCode.INVALID_FIELD, "Duplicate application command receipt in snapshot"))
                    }
                    receipts[key] = StoredApplicationCommandReceipt(
                        playerId = r.playerId,
                        commandId = r.commandId,
                        commandType = r.commandType,
                        scope = r.scope,
                        pocketId = r.pocketId,
                        locationGeneration = r.locationGeneration,
                        policyGeneration = r.policyGeneration,
                        payloadDigest = r.payloadDigest,
                        outcomeCode = r.outcomeCode,
                        resultPayload = r.resultPayload,
                        committedHostTick = r.committedHostTick,
                    )
                }
                restoredAppReceipts = receipts
                restoredAppHandler = RegisteredApplicationCommandHandler(validatedFactoryRules, adapter, adapter, adapterTypeId, adapterSchemaVersion, canonicalFactoryRules)
            }

            // Create runtimes before opening listener. Ownership stays here until host construction succeeds.
            val restoredRuntimes = linkedMapOf<String, PocketRuntime>()
            val createdRuntimeIdentities = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<PocketRuntime, Boolean>())
            fun closeCreatedRuntimes() {
                for (runtime in restoredRuntimes.values) {
                    try {
                        runtime.close()
                    } catch (_: Throwable) {
                        // Best-effort cleanup; close must remain safe.
                    }
                }
                closeRestoredAppAdapter()
            }
            for (snap in checkpoint.runtimeSnapshots.sortedBy { it.pocketId }) {
                val factory = factories[snap.typeId]
                    ?: run {
                        closeCreatedRuntimes()
                        return Result.Failure(NetProtocolException(NetErrorCode.INVALID_FIELD, "Missing runtime factory for typeId '${snap.typeId}'"))
                    }
                val created = try {
                    factory.restore(snap)
                } catch (t: Throwable) {
                    closeCreatedRuntimes()
                    return Result.Failure(NetProtocolException(NetErrorCode.INVALID_FIELD, "Runtime restore failed for '${snap.pocketId}': ${t.message ?: t::class.simpleName}", t))
                }
                val runtime = when (created) {
                    is Result.Failure -> {
                        closeCreatedRuntimes()
                        return Result.Failure(NetProtocolException(NetErrorCode.INVALID_FIELD, "Runtime restore failed for '${snap.pocketId}': ${created.error.message}", created.error))
                    }
                    is Result.Success -> created.value
                }
                val ownsReturned = createdRuntimeIdentities.add(runtime)
                if (!ownsReturned) {
                    // Duplicate instance returned: original already tracked; close each created once.
                    closeCreatedRuntimes()
                    return Result.Failure(NetProtocolException(NetErrorCode.INVALID_FIELD, "Runtime factory returned duplicate instance for '${snap.pocketId}'"))
                }
                val metadataMatches = try { runtime.checkpointTypeId == snap.typeId && runtime.checkpointSchemaVersion == snap.schemaVersion } catch (_: Throwable) { false }
                if (!metadataMatches) {
                    try { runtime.close() } catch (_: Throwable) {}
                    closeCreatedRuntimes()
                    return Result.Failure(NetProtocolException(NetErrorCode.INVALID_FIELD, "Restored runtime type/schema mismatch for '${snap.pocketId}'"))
                }
                val pocketId = snap.pocketId
                if (pocketId in restoredRuntimes) {
                    try { runtime.close() } catch (_: Throwable) {}
                    closeCreatedRuntimes()
                    return Result.Failure(NetProtocolException(NetErrorCode.INVALID_FIELD, "Duplicate runtime snapshot for '$pocketId'"))
                }
                if (restoredWorlds[pocketId]?.tick != snap.localTick) {
                    try { runtime.close() } catch (_: Throwable) {}
                    closeCreatedRuntimes()
                    return Result.Failure(NetProtocolException(NetErrorCode.INVALID_FIELD, "Runtime snapshot localTick mismatch for '$pocketId'"))
                }
                restoredRuntimes[pocketId] = runtime
            }

            val bindResult = try { serverFactory.bind(bindAddress, port, maxFrameBytes) } catch (t: Throwable) {
                closeCreatedRuntimes()
                return Result.Failure(NetProtocolException(NetErrorCode.INVALID_FIELD, "Failed to bind restored host", t))
            }
            val server = when (val bound = bindResult) {
                is Result.Failure -> {
                    closeCreatedRuntimes()
                    return bound
                }
                is Result.Success -> bound.value
            }

            val host = try {
                NetworkHost(
                    hostId = hostId,
                    server = server,
                    defaultWorld = defaultWorld,
                    protocolVersion = protocolVersion,
                    seed = seed,
                    authToken = sharedSecret,
                    reconnectGraceTicks = reconnectGraceTicks,
                    heartbeatTimeoutTicks = heartbeatTimeoutTicks,
                    rateLimiterFactory = rateLimiterFactory,
                    director = null,
                    restored = RestoredHostState(
                        hostTick = checkpoint.hostTick,
                        locations = restoredLocations,
                        pocketWorlds = restoredWorlds,
                        pocketPolicies = restoredPolicies,
                        pocketPolicyGenerations = restoredPolicyGenerations,
                        eventJournal = restoredJournal,
                        reservedSavedPlayerIds = reserved,
                        pocketRuntimes = restoredRuntimes,
                        applicationCommandHandler = restoredAppHandler,
                        applicationCommandReceipts = restoredAppReceipts,
                    ),
                )
            } catch (t: Exception) {
                runCatching { server.close() }
                closeCreatedRuntimes()
                return Result.Failure(NetProtocolException(NetErrorCode.INVALID_FIELD, "Failed to initialize restored host: ${t.message}"))
            }
            // Ownership transferred to host at successful construction.
            try {
                host.startAcceptLoop()
            } catch (t: Exception) {
                runCatching { host.close() }
                return Result.Failure(NetProtocolException(NetErrorCode.INVALID_FIELD, "Failed to start restored host: ${t.message}"))
            }
            return Result.Success(host)
        }
        /**
         * Binds the host. [port] `0` selects an ephemeral port exposed by [NetworkHost.port].
         * [maxPlayers] is passed to [NetworkWorld] and must be in `1..8`.
         *
         * [serverFactory] defaults to plaintext TCP, preserving the historical behaviour.
         * [bindAddress] defaults to loopback; pass a LAN address (or `0.0.0.0`) to accept remote
         * peers. Pass a TLS factory (for example `TlsServerFactory` from `:net-tls`) for an
         * encrypted listener. [sharedSecret] is the application-layer token every client must
         * present in `clientHello`; `null` keeps the session unauthenticated.
         *
         * [reconnectGraceTicks] keeps a disconnected player's state for that many host ticks so a
         * client can reconnect without losing its position; `0` removes it on the next tick.
         * [heartbeatTimeoutTicks] closes a connection that sent no frame for that many host ticks;
         * `0` disables the check. Enable it together with [NetworkClient] [HeartbeatOptions].
         * [rateLimiterFactory] creates one inbound frame limiter per connection; the default is
         * unlimited and preserves existing throughput.
         */
        fun bind(
            hostId: String = "host",
            port: Int = 0,
            maxPlayers: Int = NetworkWorld.DEFAULT_MAX_PLAYERS,
            protocolVersion: Int = NetProtocol.PROTOCOL_VERSION,
            seed: Long = 0L,
            maxFrameBytes: Int = NetFrames.MAX_FRAME_BYTES,
            serverFactory: NetServerFactory = PlaintextNetTransportFactory,
            sharedSecret: String? = null,
            bindAddress: InetAddress = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)),
            reconnectGraceTicks: Int = DEFAULT_RECONNECT_GRACE_TICKS,
            heartbeatTimeoutTicks: Int = 0,
            rateLimiterFactory: InboundRateLimiterFactory = InboundRateLimiterFactory.UNLIMITED,
            director: DirectorControl? = null,
        ): Result<NetworkHost> {
            if (hostId.isBlank()) {
                return Result.Failure(
                    NetProtocolException(NetErrorCode.INVALID_FIELD, "hostId must not be blank"),
                )
            }
            if (maxPlayers !in 1..NetworkWorld.DEFAULT_MAX_PLAYERS) {
                return Result.Failure(
                    NetProtocolException(
                        NetErrorCode.INVALID_FIELD,
                        "maxPlayers must be in 1..${NetworkWorld.DEFAULT_MAX_PLAYERS}, got $maxPlayers",
                    ),
                )
            }
            if (reconnectGraceTicks < 0) {
                return Result.Failure(
                    NetProtocolException(
                        NetErrorCode.INVALID_FIELD,
                        "reconnectGraceTicks must be >= 0, got $reconnectGraceTicks",
                    ),
                )
            }
            if (heartbeatTimeoutTicks < 0) {
                return Result.Failure(
                    NetProtocolException(
                        NetErrorCode.INVALID_FIELD,
                        "heartbeatTimeoutTicks must be >= 0, got $heartbeatTimeoutTicks",
                    ),
                )
            }
            if (sharedSecret != null) {
                when (val token = NetAuth.validateRequiredToken(sharedSecret)) {
                    is Result.Failure -> return token
                    is Result.Success -> Unit
                }
            }
            val server = when (val bound = serverFactory.bind(bindAddress, port, maxFrameBytes)) {
                is Result.Failure -> return bound
                is Result.Success -> bound.value
            }
            val world = NetworkWorld(maxPlayers = maxPlayers)
            val host = NetworkHost(
                hostId = hostId,
                server = server,
                defaultWorld = world,
                protocolVersion = protocolVersion,
                seed = seed,
                authToken = sharedSecret,
                reconnectGraceTicks = reconnectGraceTicks,
                heartbeatTimeoutTicks = heartbeatTimeoutTicks,
                rateLimiterFactory = rateLimiterFactory,
                director = director,
            )
            host.startAcceptLoop()
            return Result.Success(host)
        }
    }
}
