package org.oncraft.net.mode

import com.fasterxml.jackson.core.JsonFactory
import com.fasterxml.jackson.core.JsonParser
import com.fasterxml.jackson.core.StreamReadConstraints
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ArrayNode
import com.fasterxml.jackson.databind.node.JsonNodeFactory
import com.fasterxml.jackson.databind.node.ObjectNode
import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result

/**
 * Checkpoint contract for one authoritative pocket host.
 *
 * Pure DTO + strict codec; no credentials/session/auth or director state.
 * V1: no runtime snapshots, no application-command snapshot.
 * V2: optional per-pocket opaque runtime snapshots for checkpointable runtimes (non-empty).
 * V3: explicit application-command persistence snapshot (handler identity/schema/rules +
 * bounded accepted receipt ledger + app-owned state), optionally with existing v2 runtime
 * snapshots. V1/V2 bytes/fields remain unchanged.
 * Restore requires explicit matching factories before listener binding.
 */
data class PocketHostCheckpoint(
    val version: Int = VERSION,
    val hostTick: Long,
    val seed: Long,
    val maxPlayers: Int,
    val defaultPocketId: String = PlayerLocationRegistry.DEFAULT_POCKET_ID,
    val registryGeneration: Long,
    val pockets: List<PocketCheckpointEntry>,
    val locations: List<PlayerLocation>,
    val journal: JournalCheckpoint,
    val runtimeSnapshots: List<PocketRuntimeCheckpointSnapshot> = emptyList(),
) {
    companion object {
        const val VERSION: Int = 1
        const val VERSION_WITH_RUNTIMES: Int = 2
        const val VERSION_WITH_APP_COMMANDS: Int = 3
        const val MAX_JSON_BYTES: Int = 1024 * 1024
        const val MAX_POCKETS: Int = 256
        const val MAX_POCKET_ID_CHARS: Int = 256
        const val MAX_JOURNAL_ENTRIES: Int = 256
        const val MAX_EVENT_ID_CHARS: Int = 128
        const val MAX_EVENT_TYPE_CHARS: Int = 128
        const val MAX_EVENT_PAYLOAD_CHARS: Int = 512
        const val MAX_SOURCE_POCKET_ID_CHARS: Int = 256
        const val MAX_RUNTIME_TYPE_ID_CHARS: Int = 96
        const val MAX_RUNTIME_SCHEMA_VERSION: Int = 65535
        const val MAX_RUNTIME_PAYLOAD_BYTES: Int = 64 * 1024
        const val MAX_RUNTIME_PAYLOADS_BYTES_TOTAL: Int = 256 * 1024
        val RUNTIME_TYPE_ID_REGEX: Regex = Regex("^[A-Za-z0-9._:-]{1,$MAX_RUNTIME_TYPE_ID_CHARS}$")
        // Same identifier contract as NetworkHost.registerPocket: trimmed/nonblank, max 256 chars.
    }
}

data class PocketRuntimeCheckpointSnapshot(
    val pocketId: String,
    val localTick: Long,
    val typeId: String,
    val schemaVersion: Int,
    val payload: String,
)

data class PocketCheckpointEntry(
    val pocketId: String,
    val localTick: Long,
    val policy: PocketTimePolicy,
    val policyGeneration: Long,
    val world: NetworkWorldState,
)

data class JournalCheckpoint(
    val nextSequence: Long,
    val retained: List<PocketEventEnvelope>,
)

/**
 * Opt-in v3 wrapper. Keeps legacy PocketHostCheckpoint ABI/shape exact (v1/v2) while carrying
 * an explicit application-command persistence snapshot.
 */
data class ApplicationPocketHostCheckpoint(
    val base: PocketHostCheckpoint,
    val applicationCommandSnapshot: ApplicationCommandCheckpointSnapshot,
)

object PocketHostCheckpointCodec {
    private val factory: JsonFactory = JsonFactory()
        .configure(JsonParser.Feature.STRICT_DUPLICATE_DETECTION, true)
        .setStreamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(32).maxNumberLength(128).maxStringLength(PocketHostCheckpoint.MAX_JSON_BYTES).build())
    private val mapper: ObjectMapper = ObjectMapper(factory)
    private val nodes: JsonNodeFactory = mapper.nodeFactory

    fun encode(checkpoint: PocketHostCheckpoint): Result<String> {
        return when (val v = validate(checkpoint)) {
            is Result.Failure -> v
            is Result.Success -> {
                val encoded = mapper.writeValueAsString(toNode(checkpoint, null))
                if (encoded.toByteArray(Charsets.UTF_8).size > PocketHostCheckpoint.MAX_JSON_BYTES) {
                    err("Encoded checkpoint exceeds maximum UTF-8 bytes")
                } else Result.Success(encoded)
            }
        }
    }

    fun encodeApplication(checkpoint: ApplicationPocketHostCheckpoint): Result<String> {
        return when (val v = validateApplication(checkpoint)) {
            is Result.Failure -> v
            is Result.Success -> {
                val base = checkpoint.base.copy(version = PocketHostCheckpoint.VERSION_WITH_APP_COMMANDS)
                val encoded = mapper.writeValueAsString(toNode(base, checkpoint.applicationCommandSnapshot))
                if (encoded.toByteArray(Charsets.UTF_8).size > PocketHostCheckpoint.MAX_JSON_BYTES) {
                    err("Encoded checkpoint exceeds maximum UTF-8 bytes")
                } else Result.Success(encoded)
            }
        }
    }

    fun estimatedReceiptsLedgerBytes(receipts: List<ApplicationCommandReceipt>): Int {
        val arr = nodes.arrayNode()
        for (r in receipts.sortedWith(compareBy({ it.playerId }, { it.commandId }))) {
            val rn = arr.addObject()
            rn.put("playerId", r.playerId)
            rn.put("commandId", r.commandId)
            rn.put("commandType", r.commandType)
            rn.put("scope", r.scope.name)
            rn.put("pocketId", r.pocketId)
            rn.put("locationGeneration", r.locationGeneration)
            rn.put("policyGeneration", r.policyGeneration)
            rn.put("payloadDigest", r.payloadDigest)
            rn.put("outcomeCode", r.outcomeCode)
            if (r.resultPayload != null) rn.put("resultPayload", r.resultPayload) else rn.putNull("resultPayload")
            rn.put("committedHostTick", r.committedHostTick)
        }
        return mapper.writeValueAsString(arr).toByteArray(Charsets.UTF_8).size
    }

    fun decode(json: String): Result<PocketHostCheckpoint> {
        if (json.length > PocketHostCheckpoint.MAX_JSON_BYTES || json.toByteArray(Charsets.UTF_8).size > PocketHostCheckpoint.MAX_JSON_BYTES) {
            return err("Checkpoint JSON exceeds ${PocketHostCheckpoint.MAX_JSON_BYTES} UTF-8 bytes")
        }
        val root = try {
            val parser = factory.createParser(json)
            parser.use {
                val node = mapper.readTree<JsonNode>(it) ?: return err("Checkpoint JSON is empty")
                val trailing = it.nextToken()
                if (trailing != null) return err("Checkpoint JSON has trailing tokens")
                node
            }
        } catch (e: Exception) {
            return err("Checkpoint JSON is malformed: ${e.message ?: e::class.simpleName}")
        }
        if (root !is ObjectNode) return err("Checkpoint root must be an object")
        return fromNode(root)
    }

    fun decodeApplication(json: String): Result<ApplicationPocketHostCheckpoint> {
        if (json.length > PocketHostCheckpoint.MAX_JSON_BYTES || json.toByteArray(Charsets.UTF_8).size > PocketHostCheckpoint.MAX_JSON_BYTES) {
            return err("Checkpoint JSON exceeds ${PocketHostCheckpoint.MAX_JSON_BYTES} UTF-8 bytes")
        }
        val root = try {
            val parser = factory.createParser(json)
            parser.use {
                val node = mapper.readTree<JsonNode>(it) ?: return err("Checkpoint JSON is empty")
                val trailing = it.nextToken()
                if (trailing != null) return err("Checkpoint JSON has trailing tokens")
                node
            }
        } catch (e: Exception) {
            return err("Checkpoint JSON is malformed: ${e.message ?: e::class.simpleName}")
        }
        if (root !is ObjectNode) return err("Checkpoint root must be an object")
        return fromNodeApplication(root)
    }

    fun validate(cp: PocketHostCheckpoint): Result<Unit> {
        if (cp.version != PocketHostCheckpoint.VERSION &&
            cp.version != PocketHostCheckpoint.VERSION_WITH_RUNTIMES) {
            return err("Unsupported checkpoint version ${cp.version}")
        }
        if (cp.hostTick < 0L || cp.hostTick == Long.MAX_VALUE) return err("hostTick must be in 0..<Long.MAX_VALUE")
        if (cp.maxPlayers !in 1..NetworkWorld.DEFAULT_MAX_PLAYERS) return err("invalid maxPlayers")
        if (cp.locations.size > cp.maxPlayers) return err("locations exceeds maxPlayers")
        val defaultId = normalizePocketId(cp.defaultPocketId) ?: return err("defaultPocketId must not be blank")
        if (cp.defaultPocketId != PlayerLocationRegistry.DEFAULT_POCKET_ID) return err("defaultPocketId must be '${PlayerLocationRegistry.DEFAULT_POCKET_ID}'")
        if (cp.registryGeneration < 0L) return err("registryGeneration must be >= 0")
        if (cp.registryGeneration == Long.MAX_VALUE) return err("registryGeneration is at overflow boundary")
        if (cp.pockets.isEmpty()) return err("pockets must not be empty")
        if (cp.pockets.size > PocketHostCheckpoint.MAX_POCKETS) return err("pockets exceeds ${PocketHostCheckpoint.MAX_POCKETS}")

        val seenPocketIds = HashSet<String>(cp.pockets.size)
        val pocketLocalTicks = HashMap<String, Long>(cp.pockets.size)
        var prevPocketId: String? = null
        var sawDefault = false
        var aggregatePlayers = 0
        val allPlayerIds = HashSet<String>()
        for ((index, pocket) in cp.pockets.withIndex()) {
            val pid = normalizePocketId(pocket.pocketId) ?: return err("pockets[$index].pocketId must not be blank")
            if (pid != pocket.pocketId) return err("pockets[$index].pocketId must be trimmed/canonical")
            if (pid.length > PocketHostCheckpoint.MAX_POCKET_ID_CHARS) return err("pockets[$index].pocketId too long")
            if (!seenPocketIds.add(pid)) return err("duplicate pocketId '$pid'")
            prevPocketId?.let { if (pid <= it) return err("pockets must be sorted canonically by pocketId") }
            prevPocketId = pid
            if (pid == defaultId) sawDefault = true
            if (pocket.localTick < 0L) return err("pockets[$index].localTick must be >= 0")
            if (pocket.localTick > cp.hostTick) return err("pockets[$index].localTick must be <= hostTick")
            if (pocket.policyGeneration < 0L) return err("pockets[$index].policyGeneration must be >= 0")
            if (pocket.policyGeneration == Long.MAX_VALUE) return err("pockets[$index].policyGeneration is at overflow boundary")
            // validate policy (init already enforces, but be explicit)
            val policyErr = validatePolicy(pocket.policy)
            if (policyErr is Result.Failure) return policyErr
            when (val w = pocket.world.validate()) {
                is Result.Failure -> return err("pockets[$index].world invalid: ${w.error.message}")
                is Result.Success -> Unit
            }
            if (pocket.world.tick != pocket.localTick) return err("pockets[$index].localTick must match world.tick")
            if (pocket.world.players.size > cp.maxPlayers) return err("pockets[$index].world exceeds maxPlayers")
            for (player in pocket.world.players) {
                if (player.thrust != 0.0 || player.turn != 0.0 || player.brake != 0.0) {
                    return err("pockets[$index] has pending controls for '${player.playerId}' (capture requires quiescent host)")
                }
                if (!allPlayerIds.add(player.playerId)) return err("duplicate player '${player.playerId}' across pockets")
            }
            aggregatePlayers += pocket.world.players.size
            if (aggregatePlayers > cp.maxPlayers) return err("aggregate players exceeds maxPlayers")
            pocketLocalTicks[pid] = pocket.localTick
        }
        if (!sawDefault) return err("default pocket '$defaultId' must be present exactly once")
        if (aggregatePlayers > cp.maxPlayers) return err("aggregate players $aggregatePlayers exceeds maxPlayers ${cp.maxPlayers}")

        // locations
        val seenLocationPlayers = HashSet<String>(cp.locations.size)
        var prevPlayerId: String? = null
        var maxLocationGeneration = -1L
        for ((index, loc) in cp.locations.withIndex()) {
            if (!NetworkWorld.isValidPlayerId(loc.playerId)) return err("locations[$index].playerId is invalid")
            if (!seenLocationPlayers.add(loc.playerId)) return err("duplicate location for player '${loc.playerId}'")
            prevPlayerId?.let { if (loc.playerId <= it) return err("locations must be sorted canonically by playerId") }
            prevPlayerId = loc.playerId
            val pocketId = normalizePocketId(loc.pocketId) ?: return err("locations[$index].pocketId must not be blank")
            if (pocketId != loc.pocketId) return err("locations[$index].pocketId must be trimmed/canonical")
            if (pocketId !in seenPocketIds) return err("locations[$index] references unknown pocket '$pocketId'")
            if (loc.generation < 0L) return err("locations[$index].generation must be >= 0")
            if (loc.generation == Long.MAX_VALUE) return err("locations[$index].generation is at overflow boundary")
            if (loc.generation > cp.registryGeneration) return err("locations[$index].generation exceeds registry high-water")
            if (loc.generation > maxLocationGeneration) maxLocationGeneration = loc.generation
            if (loc.playerId !in allPlayerIds) return err("location player '${loc.playerId}' is not present in any pocket world")
            // membership must match same pocket
            val pocketEntry = cp.pockets.first { it.pocketId == pocketId }
            if (pocketEntry.world.players.none { it.playerId == loc.playerId }) {
                return err("location player '${loc.playerId}' is not a member of pocket '$pocketId'")
            }
        }
        // ensure every world player has a location in the same pocket
        for (pocket in cp.pockets) {
            for (player in pocket.world.players) {
                val loc = cp.locations.firstOrNull { it.playerId == player.playerId }
                    ?: return err("missing location for world player '${player.playerId}'")
                if (loc.pocketId != pocket.pocketId) return err("location/world pocket mismatch for '${player.playerId}'")
            }
        }
        // A location generation is a version, not an identity: several admissions can
        // share the current registry generation. Only player ids must be unique.
        if (maxLocationGeneration > cp.registryGeneration) return err("registryGeneration below max location generation")

        when (val rv = validateRuntimeSnapshots(cp, pocketLocalTicks, allowApplication = false)) {
            is Result.Failure -> return rv
            is Result.Success -> Unit
        }
        return validateJournal(cp.journal, cp.hostTick)
    }

    fun validateApplication(cp: ApplicationPocketHostCheckpoint): Result<Unit> {
        val base = cp.base.copy(version = PocketHostCheckpoint.VERSION_WITH_APP_COMMANDS)
        // validate base fields (v3 allows runtimeSnapshots optional)
        if (base.hostTick < 0L || base.hostTick == Long.MAX_VALUE) return err("hostTick must be in 0..<Long.MAX_VALUE")
        if (base.maxPlayers !in 1..NetworkWorld.DEFAULT_MAX_PLAYERS) return err("invalid maxPlayers")
        if (base.locations.size > base.maxPlayers) return err("locations exceeds maxPlayers")
        val defaultId = normalizePocketId(base.defaultPocketId) ?: return err("defaultPocketId must not be blank")
        if (base.defaultPocketId != PlayerLocationRegistry.DEFAULT_POCKET_ID) return err("defaultPocketId must be '${PlayerLocationRegistry.DEFAULT_POCKET_ID}'")
        if (base.registryGeneration < 0L) return err("registryGeneration must be >= 0")
        if (base.registryGeneration == Long.MAX_VALUE) return err("registryGeneration is at overflow boundary")
        if (base.pockets.isEmpty()) return err("pockets must not be empty")
        if (base.pockets.size > PocketHostCheckpoint.MAX_POCKETS) return err("pockets exceeds ${PocketHostCheckpoint.MAX_POCKETS}")

        val seenPocketIds = HashSet<String>(base.pockets.size)
        val pocketLocalTicks = HashMap<String, Long>(base.pockets.size)
        var prevPocketId: String? = null
        var sawDefault = false
        var aggregatePlayers = 0
        val allPlayerIds = HashSet<String>()
        for ((index, pocket) in base.pockets.withIndex()) {
            val pid = normalizePocketId(pocket.pocketId) ?: return err("pockets[$index].pocketId must not be blank")
            if (pid != pocket.pocketId) return err("pockets[$index].pocketId must be trimmed/canonical")
            if (pid.length > PocketHostCheckpoint.MAX_POCKET_ID_CHARS) return err("pockets[$index].pocketId too long")
            if (!seenPocketIds.add(pid)) return err("duplicate pocketId '$pid'")
            prevPocketId?.let { if (pid <= it) return err("pockets must be sorted canonically by pocketId") }
            prevPocketId = pid
            if (pid == defaultId) sawDefault = true
            if (pocket.localTick < 0L) return err("pockets[$index].localTick must be >= 0")
            if (pocket.localTick > base.hostTick) return err("pockets[$index].localTick must be <= hostTick")
            if (pocket.policyGeneration < 0L) return err("pockets[$index].policyGeneration must be >= 0")
            if (pocket.policyGeneration == Long.MAX_VALUE) return err("pockets[$index].policyGeneration is at overflow boundary")
            val policyErr = validatePolicy(pocket.policy)
            if (policyErr is Result.Failure) return policyErr
            when (val w = pocket.world.validate()) {
                is Result.Failure -> return err("pockets[$index].world invalid: ${w.error.message}")
                is Result.Success -> Unit
            }
            if (pocket.world.tick != pocket.localTick) return err("pockets[$index].localTick must match world.tick")
            if (pocket.world.players.size > base.maxPlayers) return err("pockets[$index].world exceeds maxPlayers")
            for (player in pocket.world.players) {
                if (player.thrust != 0.0 || player.turn != 0.0 || player.brake != 0.0) {
                    return err("pockets[$index] has pending controls for '${player.playerId}' (capture requires quiescent host)")
                }
                if (!allPlayerIds.add(player.playerId)) return err("duplicate player '${player.playerId}' across pockets")
            }
            aggregatePlayers += pocket.world.players.size
            if (aggregatePlayers > base.maxPlayers) return err("aggregate players exceeds maxPlayers")
            pocketLocalTicks[pid] = pocket.localTick
        }
        if (!sawDefault) return err("default pocket '$defaultId' must be present exactly once")
        if (aggregatePlayers > base.maxPlayers) return err("aggregate players $aggregatePlayers exceeds maxPlayers ${base.maxPlayers}")

        val seenLocationPlayers = HashSet<String>(base.locations.size)
        var prevPlayerIdLoc: String? = null
        var maxLocationGeneration = -1L
        for ((index, loc) in base.locations.withIndex()) {
            if (!NetworkWorld.isValidPlayerId(loc.playerId)) return err("locations[$index].playerId is invalid")
            if (!seenLocationPlayers.add(loc.playerId)) return err("duplicate location for player '${loc.playerId}'")
            prevPlayerIdLoc?.let { if (loc.playerId <= it) return err("locations must be sorted canonically by playerId") }
            prevPlayerIdLoc = loc.playerId
            val pocketId = normalizePocketId(loc.pocketId) ?: return err("locations[$index].pocketId must not be blank")
            if (pocketId != loc.pocketId) return err("locations[$index].pocketId must be trimmed/canonical")
            if (pocketId !in seenPocketIds) return err("locations[$index] references unknown pocket '$pocketId'")
            if (loc.generation < 0L) return err("locations[$index].generation must be >= 0")
            if (loc.generation == Long.MAX_VALUE) return err("locations[$index].generation is at overflow boundary")
            if (loc.generation > base.registryGeneration) return err("locations[$index].generation exceeds registry high-water")
            if (loc.generation > maxLocationGeneration) maxLocationGeneration = loc.generation
            if (loc.playerId !in allPlayerIds) return err("location player '${loc.playerId}' is not present in any pocket world")
            val pocketEntry = base.pockets.first { it.pocketId == pocketId }
            if (pocketEntry.world.players.none { it.playerId == loc.playerId }) {
                return err("location player '${loc.playerId}' is not a member of pocket '$pocketId'")
            }
        }
        for (pocket in base.pockets) {
            for (player in pocket.world.players) {
                val loc = base.locations.firstOrNull { it.playerId == player.playerId }
                    ?: return err("missing location for world player '${player.playerId}'")
                if (loc.pocketId != pocket.pocketId) return err("location/world pocket mismatch for '${player.playerId}'")
            }
        }
        if (maxLocationGeneration > base.registryGeneration) return err("registryGeneration below max location generation")
        when (val rv = validateRuntimeSnapshots(base, pocketLocalTicks, allowApplication = true)) {
            is Result.Failure -> return rv
            is Result.Success -> Unit
        }
        when (val av = validateApplicationCommandSnapshot(base, cp.applicationCommandSnapshot)) {
            is Result.Failure -> return av
            is Result.Success -> Unit
        }
        return validateJournal(base.journal, base.hostTick)
    }

    private fun validatePolicy(policy: PocketTimePolicy): Result<Unit> {
        return try {
            // Reconstruct to trigger init invariants.
            PocketTimePolicy(policy.mode, policy.cadenceTicks)
            Result.Success(Unit)
        } catch (e: Exception) {
            err("invalid policy: ${e.message ?: e::class.simpleName}")
        }
    }

    private fun validateRuntimeSnapshots(
        cp: PocketHostCheckpoint,
        pocketLocalTicks: Map<String, Long>,
        allowApplication: Boolean = false,
    ): Result<Unit> {
        if (cp.version == PocketHostCheckpoint.VERSION) {
            if (cp.runtimeSnapshots.isNotEmpty()) return err("v1 checkpoint must not contain runtimeSnapshots")
            return Result.Success(Unit)
        }
        if (cp.version == PocketHostCheckpoint.VERSION_WITH_RUNTIMES) {
            if (cp.runtimeSnapshots.isEmpty()) return err("v2 checkpoint requires non-empty runtimeSnapshots")
        }
        if (cp.version == PocketHostCheckpoint.VERSION_WITH_APP_COMMANDS && !allowApplication) {
            return err("Unsupported checkpoint version ${cp.version}")
        }
        // v3: runtimeSnapshots are optional (present only when non-empty).
        if (cp.runtimeSnapshots.isEmpty()) return Result.Success(Unit)
        if (cp.runtimeSnapshots.size > cp.pockets.size) return err("runtimeSnapshots exceeds pocket count")

        var prevPocketId: String? = null
        var aggregatePayloadBytes = 0
        val seenPockets = HashSet<String>(cp.runtimeSnapshots.size)
        for ((index, snap) in cp.runtimeSnapshots.withIndex()) {
            val pid = normalizePocketId(snap.pocketId) ?: return err("runtimeSnapshots[$index].pocketId must not be blank")
            if (pid != snap.pocketId) return err("runtimeSnapshots[$index].pocketId must be trimmed/canonical")
            if (pid.length > PocketHostCheckpoint.MAX_POCKET_ID_CHARS) return err("runtimeSnapshots[$index].pocketId too long")
            if (!seenPockets.add(pid)) return err("duplicate runtime snapshot for pocket '$pid'")
            prevPocketId?.let { if (pid <= it) return err("runtimeSnapshots must be sorted canonically by pocketId") }
            prevPocketId = pid

            val expectedLocalTick = pocketLocalTicks[pid] ?: return err("runtimeSnapshots[$index] references unknown pocket '$pid'")
            if (snap.localTick < 0L) return err("runtimeSnapshots[$index].localTick must be >= 0")
            if (snap.localTick != expectedLocalTick) return err("runtimeSnapshots[$index].localTick must match pocket local committed tick")

            if (!PocketHostCheckpoint.RUNTIME_TYPE_ID_REGEX.matches(snap.typeId)) {
                return err("runtimeSnapshots[$index].typeId is invalid")
            }
            if (snap.schemaVersion < 1 || snap.schemaVersion > PocketHostCheckpoint.MAX_RUNTIME_SCHEMA_VERSION) {
                return err("runtimeSnapshots[$index].schemaVersion must be in 1..${PocketHostCheckpoint.MAX_RUNTIME_SCHEMA_VERSION}")
            }

            if (snap.payload.length > PocketHostCheckpoint.MAX_RUNTIME_PAYLOAD_BYTES) {
                return err("runtimeSnapshots[$index].payload exceeds max length")
            }
            if (hasUnpairedSurrogate(snap.payload)) {
                return err("runtimeSnapshots[$index].payload contains unpaired surrogate")
            }
            val payloadBytes = snap.payload.toByteArray(Charsets.UTF_8).size
            if (payloadBytes > PocketHostCheckpoint.MAX_RUNTIME_PAYLOAD_BYTES) {
                return err("runtimeSnapshots[$index].payload exceeds ${PocketHostCheckpoint.MAX_RUNTIME_PAYLOAD_BYTES} UTF-8 bytes")
            }
            aggregatePayloadBytes += payloadBytes
            if (aggregatePayloadBytes > PocketHostCheckpoint.MAX_RUNTIME_PAYLOADS_BYTES_TOTAL) {
                return err("runtimeSnapshots aggregate payload exceeds ${PocketHostCheckpoint.MAX_RUNTIME_PAYLOADS_BYTES_TOTAL} UTF-8 bytes")
            }
        }
        return Result.Success(Unit)
    }

    private fun validateApplicationCommandSnapshot(cp: PocketHostCheckpoint, snap: ApplicationCommandCheckpointSnapshot): Result<Unit> {

        if (!ApplicationCommandCheckpointSnapshot.HANDLER_TYPE_ID_REGEX.matches(snap.handlerTypeId)) {
            return err("applicationCommandSnapshot.handlerTypeId is invalid")
        }
        if (snap.handlerSchemaVersion < 1 || snap.handlerSchemaVersion > ApplicationCommandCheckpointSnapshot.MAX_HANDLER_SCHEMA_VERSION) {
            return err("applicationCommandSnapshot.handlerSchemaVersion is invalid")
        }

        if (snap.rules.isEmpty() || snap.rules.size > ApplicationCommandCheckpointSnapshot.MAX_RULES) {
            return err("applicationCommandSnapshot.rules size is invalid")
        }
        val seenTypes = HashSet<String>(snap.rules.size)
        var prevType: String? = null
        for ((index, rule) in snap.rules.withIndex()) {
            val type = rule.commandType
            if (type.isBlank() || type.length > org.oncraft.net.ApplicationCommandRequest.MAX_COMMAND_TYPE_CHARS) return err("applicationCommandSnapshot.rules[$index].commandType is invalid")
            if (type != type.trim()) return err("applicationCommandSnapshot.rules[$index].commandType must be canonical")
            // same command type validation as wire/handler registration
            if (!org.oncraft.net.ApplicationCommandRequest.COMMAND_TYPE_REGEX.matches(type)) return err("applicationCommandSnapshot.rules[$index].commandType is invalid")
            val reserved = setOf("effect", "admin", "director")
            if (type.substringBefore('.') in reserved) return err("applicationCommandSnapshot.rules[$index].commandType is reserved")
            if (!seenTypes.add(type)) return err("applicationCommandSnapshot.rules has duplicate commandType '$type'")
            prevType?.let { if (type <= it) return err("applicationCommandSnapshot.rules must be sorted canonically by commandType") }
            prevType = type
            // scope enum is valid by construction
        }

        if (snap.appStatePayload.length > ApplicationCommandCheckpointSnapshot.MAX_APP_STATE_PAYLOAD_BYTES) {
            return err("applicationCommandSnapshot.appStatePayload exceeds max length")
        }
        if (hasUnpairedSurrogate(snap.appStatePayload)) {
            return err("applicationCommandSnapshot.appStatePayload contains unpaired surrogate")
        }
        val appStateBytes = snap.appStatePayload.toByteArray(Charsets.UTF_8).size
        if (appStateBytes > ApplicationCommandCheckpointSnapshot.MAX_APP_STATE_PAYLOAD_BYTES) {
            return err("applicationCommandSnapshot.appStatePayload exceeds ${ApplicationCommandCheckpointSnapshot.MAX_APP_STATE_PAYLOAD_BYTES} UTF-8 bytes")
        }

        if (snap.acceptedReceipts.size > ApplicationCommandCheckpointSnapshot.MAX_RECEIPTS) {
            return err("applicationCommandSnapshot.acceptedReceipts exceeds ${ApplicationCommandCheckpointSnapshot.MAX_RECEIPTS}")
        }
        val knownPockets = cp.pockets.map { it.pocketId }.toHashSet()
        val seenReceiptKeys = HashSet<String>(snap.acceptedReceipts.size)
        val perPlayerCounts = HashMap<String, Int>()
        var prevKey: String? = null
        for ((index, r) in snap.acceptedReceipts.withIndex()) {
            val path = "applicationCommandSnapshot.acceptedReceipts[$index]"
            if (!NetworkWorld.isValidPlayerId(r.playerId)) return err("$path.playerId is invalid")
            if (r.commandId.isBlank() || r.commandId.length > org.oncraft.net.ApplicationCommandRequest.MAX_COMMAND_ID_CHARS) return err("$path.commandId is invalid")
            if (r.commandId != r.commandId.trim()) return err("$path.commandId must be canonical")
            if (!org.oncraft.net.ApplicationCommandRequest.COMMAND_ID_REGEX.matches(r.commandId)) return err("$path.commandId has invalid chars")
            val key = r.playerId + "\u0000" + r.commandId
            if (!seenReceiptKeys.add(key)) return err("$path duplicates playerId+commandId")
            prevKey?.let { if (key <= it) return err("applicationCommandSnapshot.acceptedReceipts must be sorted canonically by playerId,commandId") }
            prevKey = key

            val count = (perPlayerCounts[r.playerId] ?: 0) + 1
            if (count > ApplicationCommandCheckpointSnapshot.MAX_RECEIPTS_PER_PLAYER) {
                return err("$path exceeds per-player receipt cap ${ApplicationCommandCheckpointSnapshot.MAX_RECEIPTS_PER_PLAYER}")
            }
            perPlayerCounts[r.playerId] = count

            if (r.commandType !in seenTypes) return err("$path.commandType is not declared in handler rules")
            // scope must match rule
            val rule = snap.rules.first { it.commandType == r.commandType }
            if (r.scope != rule.scope) return err("$path.scope does not match handler rule")

            val pid = normalizePocketId(r.pocketId) ?: return err("$path.pocketId is invalid")
            if (pid != r.pocketId) return err("$path.pocketId must be canonical")
            if (pid.length > PocketHostCheckpoint.MAX_POCKET_ID_CHARS) return err("$path.pocketId too long")

            if (r.locationGeneration < 0L || r.locationGeneration == Long.MAX_VALUE) return err("$path.locationGeneration is invalid")
            if (r.locationGeneration > cp.registryGeneration) return err("$path.locationGeneration exceeds registryGeneration")
            if (r.policyGeneration < 0L || r.policyGeneration == Long.MAX_VALUE) return err("$path.policyGeneration is invalid")
            if (r.committedHostTick < 0L || r.committedHostTick > cp.hostTick) return err("$path.committedHostTick is invalid")

            if (r.payloadDigest.length != ApplicationCommandCheckpointSnapshot.DIGEST_HEX_CHARS || !Regex("^[0-9a-f]{64}$").matches(r.payloadDigest)) {
                return err("$path.payloadDigest is invalid")
            }
            if (!ApplicationCommandCheckpointSnapshot.OUTCOME_CODE_REGEX.matches(r.outcomeCode)) {
                return err("$path.outcomeCode is invalid")
            }
            if (r.resultPayload != null) {
                if (r.resultPayload.length > ApplicationCommandCheckpointSnapshot.MAX_RESULT_PAYLOAD_BYTES) return err("$path.resultPayload too long")
                if (hasUnpairedSurrogate(r.resultPayload)) return err("$path.resultPayload contains unpaired surrogate")
                val rpBytes = r.resultPayload.toByteArray(Charsets.UTF_8).size
                if (rpBytes > ApplicationCommandCheckpointSnapshot.MAX_RESULT_PAYLOAD_BYTES) return err("$path.resultPayload exceeds max UTF-8 bytes")
            }
        }
        val ledgerBytes = receiptsLedgerBytes(snap)
        if (ledgerBytes > ApplicationCommandCheckpointSnapshot.MAX_RECEIPTS_LEDGER_BYTES) {
            return err("applicationCommandSnapshot.acceptedReceipts exceeds serialized byte budget ${ApplicationCommandCheckpointSnapshot.MAX_RECEIPTS_LEDGER_BYTES}")
        }
        return Result.Success(Unit)
    }

    private fun receiptsLedgerBytes(snap: ApplicationCommandCheckpointSnapshot): Int {
        val arr = nodes.arrayNode()
        for (r in snap.acceptedReceipts.sortedWith(compareBy({ it.playerId }, { it.commandId }))) {
            val rn = arr.addObject()
            rn.put("playerId", r.playerId)
            rn.put("commandId", r.commandId)
            rn.put("commandType", r.commandType)
            rn.put("scope", r.scope.name)
            rn.put("pocketId", r.pocketId)
            rn.put("locationGeneration", r.locationGeneration)
            rn.put("policyGeneration", r.policyGeneration)
            rn.put("payloadDigest", r.payloadDigest)
            rn.put("outcomeCode", r.outcomeCode)
            if (r.resultPayload != null) rn.put("resultPayload", r.resultPayload) else rn.putNull("resultPayload")
            rn.put("committedHostTick", r.committedHostTick)
        }
        return mapper.writeValueAsString(arr).toByteArray(Charsets.UTF_8).size
    }

    private fun hasUnpairedSurrogate(s: String): Boolean {
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c.isHighSurrogate()) {
                if (i + 1 >= s.length || !s[i + 1].isLowSurrogate()) return true
                i += 2
                continue
            }
            if (c.isLowSurrogate()) return true
            i++
        }
        return false
    }

    private fun validateJournal(journal: JournalCheckpoint, hostTick: Long): Result<Unit> {
        if (journal.nextSequence < 1L) return err("journal.nextSequence must be >= 1")
        if (journal.nextSequence == Long.MAX_VALUE) return err("journal.nextSequence is at overflow boundary")
        if (journal.retained.size > PocketHostCheckpoint.MAX_JOURNAL_ENTRIES) {
            return err("journal.retained exceeds ${PocketHostCheckpoint.MAX_JOURNAL_ENTRIES}")
        }
        val retained = journal.retained
        if (retained.isEmpty()) {
            // existing journal not cleared except new; nextSequence 1 if empty
            if (journal.nextSequence != 1L) return err("empty journal requires nextSequence == 1")
            return Result.Success(Unit)
        }
        // contiguous sequence list ending nextSequence-1
        val first = retained.first().sequence
        if (first < 1L) return err("journal sequence must be >= 1")
        val expectedLast = journal.nextSequence - 1L
        val actualLast = retained.last().sequence
        if (actualLast != expectedLast) return err("journal retained must end at nextSequence-1")
        var prevSeq: Long? = null
        var prevHostTick: Long? = null
        val seenEventIds = HashSet<String>(retained.size)
        for ((index, event) in retained.withIndex()) {
            if (event.sequence < 1L) return err("journal[$index].sequence must be >= 1")
            prevSeq?.let { if (event.sequence != it + 1L) return err("journal sequences must be contiguous") }
            prevSeq = event.sequence
            if (event.hostTick < 0L) return err("journal[$index].hostTick must be >= 0")
            if (event.hostTick > hostTick) return err("journal[$index].hostTick must be <= hostTick")
            prevHostTick?.let { if (event.hostTick < it) return err("journal host ticks must be nondecreasing") }
            prevHostTick = event.hostTick
            if (event.localTick < 0L) return err("journal[$index].localTick must be >= 0")
            if (event.localTick > event.hostTick) return err("journal[$index].localTick must be <= event.hostTick")
            val source = normalizePocketId(event.sourcePocketId) ?: return err("journal[$index].sourcePocketId must not be blank")
            if (source != event.sourcePocketId) return err("journal[$index].sourcePocketId must be trimmed/canonical")
            if (source.length > PocketHostCheckpoint.MAX_SOURCE_POCKET_ID_CHARS) return err("journal[$index].sourcePocketId too long")
            if (event.eventId.isBlank() || event.eventId.length > PocketHostCheckpoint.MAX_EVENT_ID_CHARS) return err("journal[$index].eventId invalid")
            if (event.type.isBlank() || event.type.length > PocketHostCheckpoint.MAX_EVENT_TYPE_CHARS) return err("journal[$index].type invalid")
            if (event.payload.length > PocketHostCheckpoint.MAX_EVENT_PAYLOAD_CHARS) return err("journal[$index].payload too long")
            if (!seenEventIds.add(event.eventId)) return err("duplicate journal eventId '${event.eventId}'")
            // scope enum is valid by construction; payload is opaque.
        }
        // also ensure first sequence is consistent (contiguous implies)
        val expectedFirst = journal.nextSequence - retained.size.toLong()
        if (first != expectedFirst) return err("journal sequence window is not contiguous")
        return Result.Success(Unit)
    }

    private fun toNode(cp: PocketHostCheckpoint, applicationSnapshot: ApplicationCommandCheckpointSnapshot?): ObjectNode {
        val root = nodes.objectNode()
        root.put("version", cp.version)
        root.put("hostTick", cp.hostTick)
        root.put("seed", cp.seed)
        root.put("maxPlayers", cp.maxPlayers)
        root.put("defaultPocketId", cp.defaultPocketId)
        root.put("registryGeneration", cp.registryGeneration)
        val pockets = root.putArray("pockets")
        for (p in cp.pockets.sortedBy { it.pocketId }) {
            val pn = pockets.addObject()
            pn.put("pocketId", p.pocketId)
            pn.put("localTick", p.localTick)
            pn.set<ObjectNode>("policy", policyNode(p.policy))
            pn.put("policyGeneration", p.policyGeneration)
            pn.set<ObjectNode>("world", worldNode(p.world))
        }
        val locations = root.putArray("locations")
        for (loc in cp.locations.sortedBy { it.playerId }) {
            val ln = locations.addObject()
            ln.put("playerId", loc.playerId)
            ln.put("pocketId", loc.pocketId)
            ln.put("generation", loc.generation)
        }
        root.set<ObjectNode>("journal", journalNode(cp.journal))
        if (cp.version == PocketHostCheckpoint.VERSION_WITH_RUNTIMES || (cp.version == PocketHostCheckpoint.VERSION_WITH_APP_COMMANDS && cp.runtimeSnapshots.isNotEmpty())) {
            val snaps = root.putArray("runtimeSnapshots")
            for (rs in cp.runtimeSnapshots.sortedBy { it.pocketId }) {
                val sn = snaps.addObject()
                sn.put("pocketId", rs.pocketId)
                sn.put("localTick", rs.localTick)
                sn.put("typeId", rs.typeId)
                sn.put("schemaVersion", rs.schemaVersion)
                sn.put("payload", rs.payload)
            }
        }
        if (cp.version == PocketHostCheckpoint.VERSION_WITH_APP_COMMANDS) {
            val snap = applicationSnapshot ?: error("v3 snapshot validated before encode")
            val an = root.putObject("applicationCommandSnapshot")
            an.put("handlerTypeId", snap.handlerTypeId)
            an.put("handlerSchemaVersion", snap.handlerSchemaVersion)
            val rules = an.putArray("rules")
            for (rule in snap.rules.sortedBy { it.commandType }) {
                val rn = rules.addObject()
                rn.put("commandType", rule.commandType)
                rn.put("scope", rule.scope.name)
            }
            an.put("appStatePayload", snap.appStatePayload)
            val receipts = an.putArray("acceptedReceipts")
            for (r in snap.acceptedReceipts.sortedWith(compareBy({ it.playerId }, { it.commandId }))) {
                val rn = receipts.addObject()
                rn.put("playerId", r.playerId)
                rn.put("commandId", r.commandId)
                rn.put("commandType", r.commandType)
                rn.put("scope", r.scope.name)
                rn.put("pocketId", r.pocketId)
                rn.put("locationGeneration", r.locationGeneration)
                rn.put("policyGeneration", r.policyGeneration)
                rn.put("payloadDigest", r.payloadDigest)
                rn.put("outcomeCode", r.outcomeCode)
                if (r.resultPayload != null) rn.put("resultPayload", r.resultPayload) else rn.putNull("resultPayload")
                rn.put("committedHostTick", r.committedHostTick)
            }
        }
        return root
    }

    private fun policyNode(policy: PocketTimePolicy): ObjectNode {
        val n = nodes.objectNode()
        n.put("mode", policy.mode.name)
        n.put("cadenceTicks", policy.cadenceTicks)
        return n
    }

    private fun worldNode(world: NetworkWorldState): ObjectNode {
        val n = nodes.objectNode()
        n.put("tick", world.tick)
        val players = n.putArray("players")
        for (p in world.players) {
            val pn = players.addObject()
            pn.put("id", p.playerId)
            pn.put("x", p.x)
            pn.put("y", p.y)
            pn.put("vx", p.vx)
            pn.put("vy", p.vy)
            pn.put("heading", p.heading)
            pn.put("thrust", p.thrust)
            pn.put("turn", p.turn)
            pn.put("brake", p.brake)
        }
        return n
    }

    private fun journalNode(journal: JournalCheckpoint): ObjectNode {
        val n = nodes.objectNode()
        n.put("nextSequence", journal.nextSequence)
        val retained = n.putArray("retained")
        for (e in journal.retained) {
            val en = retained.addObject()
            en.put("sequence", e.sequence)
            en.put("hostTick", e.hostTick)
            en.put("sourcePocketId", e.sourcePocketId)
            en.put("localTick", e.localTick)
            en.put("eventId", e.eventId)
            en.put("type", e.type)
            en.put("payload", e.payload)
            en.put("scope", e.scope.name)
        }
        return n
    }

    private fun fromNodeApplication(root: ObjectNode): Result<ApplicationPocketHostCheckpoint> {
        val version = requiredInt(root, "version") ?: return err("version must be an integer")
        if (version != PocketHostCheckpoint.VERSION_WITH_APP_COMMANDS) {
            return err("Unsupported checkpoint version $version")
        }
        val allowed = setOf("version", "hostTick", "seed", "maxPlayers", "defaultPocketId", "registryGeneration", "pockets", "locations", "journal", "runtimeSnapshots", "applicationCommandSnapshot")
        rejectUnknownFields(root, allowed, "checkpoint")?.let { return it }
        if (!root.has("applicationCommandSnapshot")) return err("v3 checkpoint requires applicationCommandSnapshot")
        val hostTick = requiredLong(root, "hostTick") ?: return err("hostTick must be a 64-bit integer")
        val seed = requiredLong(root, "seed") ?: return err("seed must be a 64-bit integer")
        val maxPlayers = requiredInt(root, "maxPlayers") ?: return err("maxPlayers must be an integer")
        if (maxPlayers !in 1..NetworkWorld.DEFAULT_MAX_PLAYERS) return err("invalid maxPlayers")
        val defaultPocketId = requiredText(root, "defaultPocketId") ?: return err("defaultPocketId must be a string")
        val registryGeneration = requiredLong(root, "registryGeneration") ?: return err("registryGeneration must be a 64-bit integer")

        val pocketsNode = root.get("pockets") ?: return err("pockets is required")
        if (pocketsNode !is ArrayNode) return err("pockets must be an array")
        if (pocketsNode.size() > PocketHostCheckpoint.MAX_POCKETS) return err("pockets exceeds ${PocketHostCheckpoint.MAX_POCKETS}")
        val pockets = ArrayList<PocketCheckpointEntry>(pocketsNode.size())
        var totalPlayers = 0
        pocketsNode.forEachIndexed { index, node ->
            val p = parsePocket(node, index)
            if (p is Result.Failure) return p
            val entry = (p as Result.Success).value
            totalPlayers += entry.world.players.size
            if(totalPlayers > maxPlayers) return err("aggregate players exceeds maxPlayers")
            pockets += entry
        }

        val locationsNode = root.get("locations") ?: return err("locations is required")
        if (locationsNode !is ArrayNode) return err("locations must be an array")
        if (locationsNode.size() > maxPlayers) return err("locations too large")
        val locations = ArrayList<PlayerLocation>(locationsNode.size())
        locationsNode.forEachIndexed { index, node ->
            val loc = parseLocation(node, index)
            if (loc is Result.Failure) return loc
            locations += (loc as Result.Success).value
        }

        val journalNode = root.get("journal") ?: return err("journal is required")
        if (journalNode !is ObjectNode) return err("journal must be an object")
        val journal = parseJournal(journalNode)
        if (journal is Result.Failure) return journal

        val runtimeSnapshots = if (root.has("runtimeSnapshots")) {
            val snapsNode = root.get("runtimeSnapshots") ?: return err("runtimeSnapshots is required")
            if (snapsNode !is ArrayNode) return err("runtimeSnapshots must be an array")
            if (snapsNode.isEmpty) return err("runtimeSnapshots must not be empty when present")
            if (snapsNode.size() > pockets.size) return err("runtimeSnapshots exceeds pocket count")
            val snaps = ArrayList<PocketRuntimeCheckpointSnapshot>(snapsNode.size())
            snapsNode.forEachIndexed { index, node ->
                val snap = parseRuntimeSnapshot(node, index)
                if (snap is Result.Failure) return snap
                snaps += (snap as Result.Success).value
            }
            snaps
        } else {
            emptyList()
        }

        val appNode = root.get("applicationCommandSnapshot") ?: return err("applicationCommandSnapshot is required")
        if (appNode !is ObjectNode) return err("applicationCommandSnapshot must be an object")
        val parsedApp = parseApplicationCommandSnapshot(appNode)
        if (parsedApp is Result.Failure) return parsedApp
        val app = (parsedApp as Result.Success).value

        val base = PocketHostCheckpoint(
            version = version,
            hostTick = hostTick,
            seed = seed,
            maxPlayers = maxPlayers,
            defaultPocketId = defaultPocketId,
            registryGeneration = registryGeneration,
            pockets = pockets,
            locations = locations,
            journal = (journal as Result.Success).value,
            runtimeSnapshots = runtimeSnapshots,
        )
        val cp = ApplicationPocketHostCheckpoint(base, app)
        return when (val v = validateApplication(cp)) {
            is Result.Failure -> v
            is Result.Success -> Result.Success(cp)
        }
    }

    private fun fromNode(root: ObjectNode): Result<PocketHostCheckpoint> {
        val version = requiredInt(root, "version") ?: return err("version must be an integer")
        if (version == PocketHostCheckpoint.VERSION_WITH_APP_COMMANDS) {
            return err("Unsupported checkpoint version $version")
        }
        if (version != PocketHostCheckpoint.VERSION && version != PocketHostCheckpoint.VERSION_WITH_RUNTIMES) {
            return err("Unsupported checkpoint version $version")
        }
        val allowed = when (version) {
            PocketHostCheckpoint.VERSION -> setOf("version", "hostTick", "seed", "maxPlayers", "defaultPocketId", "registryGeneration", "pockets", "locations", "journal")
            PocketHostCheckpoint.VERSION_WITH_RUNTIMES -> setOf("version", "hostTick", "seed", "maxPlayers", "defaultPocketId", "registryGeneration", "pockets", "locations", "journal", "runtimeSnapshots")
            else -> setOf("version", "hostTick", "seed", "maxPlayers", "defaultPocketId", "registryGeneration", "pockets", "locations", "journal", "runtimeSnapshots", "applicationCommandSnapshot")
        }
        rejectUnknownFields(root, allowed, "checkpoint")?.let { return it }
        if (version == PocketHostCheckpoint.VERSION && root.has("runtimeSnapshots")) {
            return err("v1 checkpoint must not contain runtimeSnapshots")
        }
        if (version == PocketHostCheckpoint.VERSION && root.has("applicationCommandSnapshot")) {
            return err("v1 checkpoint must not contain applicationCommandSnapshot")
        }
        if (version == PocketHostCheckpoint.VERSION_WITH_RUNTIMES && !root.has("runtimeSnapshots")) {
            return err("v2 checkpoint requires runtimeSnapshots")
        }
        if (version == PocketHostCheckpoint.VERSION_WITH_RUNTIMES && root.has("applicationCommandSnapshot")) {
            return err("v2 checkpoint must not contain applicationCommandSnapshot")
        }
        if (version == PocketHostCheckpoint.VERSION_WITH_APP_COMMANDS && !root.has("applicationCommandSnapshot")) {
            return err("v3 checkpoint requires applicationCommandSnapshot")
        }
        val hostTick = requiredLong(root, "hostTick") ?: return err("hostTick must be a 64-bit integer")
        val seed = requiredLong(root, "seed") ?: return err("seed must be a 64-bit integer")
        val maxPlayers = requiredInt(root, "maxPlayers") ?: return err("maxPlayers must be an integer")
        if (maxPlayers !in 1..NetworkWorld.DEFAULT_MAX_PLAYERS) return err("invalid maxPlayers")
        val defaultPocketId = requiredText(root, "defaultPocketId") ?: return err("defaultPocketId must be a string")
        val registryGeneration = requiredLong(root, "registryGeneration") ?: return err("registryGeneration must be a 64-bit integer")

        val pocketsNode = root.get("pockets") ?: return err("pockets is required")
        if (pocketsNode !is ArrayNode) return err("pockets must be an array")
        if (pocketsNode.size() > PocketHostCheckpoint.MAX_POCKETS) return err("pockets exceeds ${PocketHostCheckpoint.MAX_POCKETS}")
        val pockets = ArrayList<PocketCheckpointEntry>(pocketsNode.size())
        var totalPlayers = 0
        pocketsNode.forEachIndexed { index, node ->
            val p = parsePocket(node, index)
            if (p is Result.Failure) return p
            val entry = (p as Result.Success).value
            totalPlayers += entry.world.players.size
            if(totalPlayers > maxPlayers) return err("aggregate players exceeds maxPlayers")
            pockets += entry
        }

        val locationsNode = root.get("locations") ?: return err("locations is required")
        if (locationsNode !is ArrayNode) return err("locations must be an array")
        if (locationsNode.size() > maxPlayers) return err("locations too large")
        val locations = ArrayList<PlayerLocation>(locationsNode.size())
        locationsNode.forEachIndexed { index, node ->
            val loc = parseLocation(node, index)
            if (loc is Result.Failure) return loc
            locations += (loc as Result.Success).value
        }

        val journalNode = root.get("journal") ?: return err("journal is required")
        if (journalNode !is ObjectNode) return err("journal must be an object")
        val journal = parseJournal(journalNode)
        if (journal is Result.Failure) return journal

        val runtimeSnapshots = if (root.has("runtimeSnapshots")) {
            val snapsNode = root.get("runtimeSnapshots") ?: return err("runtimeSnapshots is required")
            if (snapsNode !is ArrayNode) return err("runtimeSnapshots must be an array")
            if (snapsNode.isEmpty) return err("runtimeSnapshots must not be empty when present")
            if (snapsNode.size() > pockets.size) return err("runtimeSnapshots exceeds pocket count")
            val snaps = ArrayList<PocketRuntimeCheckpointSnapshot>(snapsNode.size())
            snapsNode.forEachIndexed { index, node ->
                val snap = parseRuntimeSnapshot(node, index)
                if (snap is Result.Failure) return snap
                snaps += (snap as Result.Success).value
            }
            snaps
        } else {
            emptyList()
        }

        val applicationCommandSnapshot = if (version == PocketHostCheckpoint.VERSION_WITH_APP_COMMANDS) {
            val appNode = root.get("applicationCommandSnapshot") ?: return err("applicationCommandSnapshot is required")
            if (appNode !is ObjectNode) return err("applicationCommandSnapshot must be an object")
            val parsed = parseApplicationCommandSnapshot(appNode)
            if (parsed is Result.Failure) return parsed
            (parsed as Result.Success).value
        } else {
            null
        }

        val cp = PocketHostCheckpoint(
            version = version,
            hostTick = hostTick,
            seed = seed,
            maxPlayers = maxPlayers,
            defaultPocketId = defaultPocketId,
            registryGeneration = registryGeneration,
            pockets = pockets,
            locations = locations,
            journal = (journal as Result.Success).value,
            runtimeSnapshots = runtimeSnapshots,
        )
        return when (val v = validate(cp)) {
            is Result.Failure -> v
            is Result.Success -> Result.Success(cp)
        }
    }

    private fun parsePocket(node: JsonNode, index: Int): Result<PocketCheckpointEntry> {
        if (node !is ObjectNode) return err("pockets[$index] must be an object")
        rejectUnknownFields(node, setOf("pocketId", "localTick", "policy", "policyGeneration", "world"), "pockets[$index]")?.let { return it }
        val pocketId = requiredText(node, "pocketId") ?: return err("pockets[$index].pocketId must be a string")
        val localTick = requiredLong(node, "localTick") ?: return err("pockets[$index].localTick must be a 64-bit integer")
        val policyNode = node.get("policy") ?: return err("pockets[$index].policy is required")
        if (policyNode !is ObjectNode) return err("pockets[$index].policy must be an object")
        val policy = parsePolicy(policyNode, index)
        if (policy is Result.Failure) return policy
        val policyGeneration = requiredLong(node, "policyGeneration") ?: return err("pockets[$index].policyGeneration must be a 64-bit integer")
        val worldNode = node.get("world") ?: return err("pockets[$index].world is required")
        if (worldNode !is ObjectNode) return err("pockets[$index].world must be an object")
        val world = parseWorld(worldNode, index)
        if (world is Result.Failure) return world
        return Result.Success(PocketCheckpointEntry(pocketId, localTick, (policy as Result.Success).value, policyGeneration, (world as Result.Success).value))
    }

    private fun parsePolicy(node: ObjectNode, pocketIndex: Int): Result<PocketTimePolicy> {
        rejectUnknownFields(node, setOf("mode", "cadenceTicks"), "pockets[$pocketIndex].policy")?.let { return it }
        val modeText = requiredText(node, "mode") ?: return err("pockets[$pocketIndex].policy.mode must be a string")
        val mode = try { PocketTimePolicy.Mode.valueOf(modeText) } catch (_: Exception) {
            return err("pockets[$pocketIndex].policy.mode is unknown")
        }
        val cadenceTicks = requiredInt(node, "cadenceTicks") ?: return err("pockets[$pocketIndex].policy.cadenceTicks must be an integer")
        return try {
            Result.Success(PocketTimePolicy(mode, cadenceTicks))
        } catch (e: Exception) {
            err("pockets[$pocketIndex].policy invalid: ${e.message ?: e::class.simpleName}")
        }
    }

    private fun parseWorld(node: ObjectNode, pocketIndex: Int): Result<NetworkWorldState> {
        rejectUnknownFields(node, setOf("tick", "players"), "pockets[$pocketIndex].world")?.let { return it }
        val tick = requiredLong(node, "tick") ?: return err("pockets[$pocketIndex].world.tick must be a 64-bit integer")
        val playersNode = node.get("players") ?: return err("pockets[$pocketIndex].world.players is required")
        if (playersNode !is ArrayNode) return err("pockets[$pocketIndex].world.players must be an array")
        if (playersNode.size() > 8) return err("pockets[$pocketIndex].world.players too large")
        val players = ArrayList<PlayerWorldState>(playersNode.size())
        playersNode.forEachIndexed { index, pNode ->
            val p = parseWorldPlayer(pNode, pocketIndex, index)
            if (p is Result.Failure) return p
            players += (p as Result.Success).value
        }
        val state = NetworkWorldState(tick, players)
        return when (val v = state.validate()) {
            is Result.Failure -> err("pockets[$pocketIndex].world invalid: ${v.error.message}")
            is Result.Success -> Result.Success(state)
        }
    }

    private fun parseWorldPlayer(node: JsonNode, pocketIndex: Int, playerIndex: Int): Result<PlayerWorldState> {
        val path = "pockets[$pocketIndex].world.players[$playerIndex]"
        if (node !is ObjectNode) return err("$path must be an object")
        rejectUnknownFields(node, setOf("id", "x", "y", "vx", "vy", "heading", "thrust", "turn", "brake"), path)?.let { return it }
        val id = requiredText(node, "id") ?: return err("$path.id must be a string")
        val x = requiredDouble(node, "x") ?: return err("$path.x must be a finite number")
        val y = requiredDouble(node, "y") ?: return err("$path.y must be a finite number")
        val vx = requiredDouble(node, "vx") ?: return err("$path.vx must be a finite number")
        val vy = requiredDouble(node, "vy") ?: return err("$path.vy must be a finite number")
        val heading = requiredDouble(node, "heading") ?: return err("$path.heading must be a finite number")
        val thrust = requiredDouble(node, "thrust") ?: return err("$path.thrust must be a finite number")
        val turn = requiredDouble(node, "turn") ?: return err("$path.turn must be a finite number")
        val brake = requiredDouble(node, "brake") ?: return err("$path.brake must be a finite number")
        return Result.Success(PlayerWorldState(id, x, y, vx, vy, heading, thrust, turn, brake))
    }

    private fun parseLocation(node: JsonNode, index: Int): Result<PlayerLocation> {
        if (node !is ObjectNode) return err("locations[$index] must be an object")
        rejectUnknownFields(node, setOf("playerId", "pocketId", "generation"), "locations[$index]")?.let { return it }
        val playerId = requiredText(node, "playerId") ?: return err("locations[$index].playerId must be a string")
        val pocketId = requiredText(node, "pocketId") ?: return err("locations[$index].pocketId must be a string")
        val generation = requiredLong(node, "generation") ?: return err("locations[$index].generation must be a 64-bit integer")
        return Result.Success(PlayerLocation(playerId, pocketId, generation))
    }

    private fun parseRuntimeSnapshot(node: JsonNode, index: Int): Result<PocketRuntimeCheckpointSnapshot> {
        val path = "runtimeSnapshots[$index]"
        if (node !is ObjectNode) return err("$path must be an object")
        rejectUnknownFields(node, setOf("pocketId", "localTick", "typeId", "schemaVersion", "payload"), path)?.let { return it }
        val pocketId = requiredText(node, "pocketId") ?: return err("$path.pocketId must be a string")
        val localTick = requiredLong(node, "localTick") ?: return err("$path.localTick must be a 64-bit integer")
        val typeId = requiredText(node, "typeId") ?: return err("$path.typeId must be a string")
        val schemaVersion = requiredInt(node, "schemaVersion") ?: return err("$path.schemaVersion must be an integer")
        val payload = requiredText(node, "payload") ?: return err("$path.payload must be a string")
        if (payload.length > PocketHostCheckpoint.MAX_RUNTIME_PAYLOAD_BYTES) return err("$path.payload exceeds max length")
        if (hasUnpairedSurrogate(payload)) return err("$path.payload contains unpaired surrogate")
        val payloadBytes = payload.toByteArray(Charsets.UTF_8).size
        if (payloadBytes > PocketHostCheckpoint.MAX_RUNTIME_PAYLOAD_BYTES) {
            return err("$path.payload exceeds ${PocketHostCheckpoint.MAX_RUNTIME_PAYLOAD_BYTES} UTF-8 bytes")
        }
        return Result.Success(PocketRuntimeCheckpointSnapshot(pocketId, localTick, typeId, schemaVersion, payload))
    }

    private fun parseApplicationCommandSnapshot(node: ObjectNode): Result<ApplicationCommandCheckpointSnapshot> {
        rejectUnknownFields(node, setOf("handlerTypeId", "handlerSchemaVersion", "rules", "appStatePayload", "acceptedReceipts"), "applicationCommandSnapshot")?.let { return it }
        val handlerTypeId = requiredText(node, "handlerTypeId") ?: return err("applicationCommandSnapshot.handlerTypeId must be a string")
        val handlerSchemaVersion = requiredInt(node, "handlerSchemaVersion") ?: return err("applicationCommandSnapshot.handlerSchemaVersion must be an integer")
        val appStatePayload = requiredText(node, "appStatePayload") ?: return err("applicationCommandSnapshot.appStatePayload must be a string")
        if (appStatePayload.length > ApplicationCommandCheckpointSnapshot.MAX_APP_STATE_PAYLOAD_BYTES) return err("applicationCommandSnapshot.appStatePayload exceeds max length")
        if (hasUnpairedSurrogate(appStatePayload)) return err("applicationCommandSnapshot.appStatePayload contains unpaired surrogate")
        val appStateBytes = appStatePayload.toByteArray(Charsets.UTF_8).size
        if (appStateBytes > ApplicationCommandCheckpointSnapshot.MAX_APP_STATE_PAYLOAD_BYTES) return err("applicationCommandSnapshot.appStatePayload exceeds max UTF-8 bytes")

        val rulesNode = node.get("rules") ?: return err("applicationCommandSnapshot.rules is required")
        if (rulesNode !is ArrayNode) return err("applicationCommandSnapshot.rules must be an array")
        if (rulesNode.isEmpty || rulesNode.size() > ApplicationCommandCheckpointSnapshot.MAX_RULES) return err("applicationCommandSnapshot.rules size is invalid")
        val rules = ArrayList<ApplicationCommandRuleSnapshot>(rulesNode.size())
        rulesNode.forEachIndexed { index, ruleNode ->
            if (ruleNode !is ObjectNode) return err("applicationCommandSnapshot.rules[$index] must be an object")
            rejectUnknownFields(ruleNode, setOf("commandType", "scope"), "applicationCommandSnapshot.rules[$index]")?.let { return it }
            val commandType = requiredText(ruleNode, "commandType") ?: return err("applicationCommandSnapshot.rules[$index].commandType must be a string")
            val scopeText = requiredText(ruleNode, "scope") ?: return err("applicationCommandSnapshot.rules[$index].scope must be a string")
            val scope = try { ApplicationCommandScope.valueOf(scopeText) } catch (_: Exception) {
                return err("applicationCommandSnapshot.rules[$index].scope is unknown")
            }
            rules += ApplicationCommandRuleSnapshot(commandType, scope)
        }

        val receiptsNode = node.get("acceptedReceipts") ?: return err("applicationCommandSnapshot.acceptedReceipts is required")
        if (receiptsNode !is ArrayNode) return err("applicationCommandSnapshot.acceptedReceipts must be an array")
        if (receiptsNode.size() > ApplicationCommandCheckpointSnapshot.MAX_RECEIPTS) return err("applicationCommandSnapshot.acceptedReceipts exceeds ${ApplicationCommandCheckpointSnapshot.MAX_RECEIPTS}")
        val receipts = ArrayList<ApplicationCommandReceipt>(receiptsNode.size())
        receiptsNode.forEachIndexed { index, recNode ->
            val r = parseApplicationCommandReceipt(recNode, index)
            if (r is Result.Failure) return r
            receipts += (r as Result.Success).value
        }

        return Result.Success(
            ApplicationCommandCheckpointSnapshot(
                handlerTypeId = handlerTypeId,
                handlerSchemaVersion = handlerSchemaVersion,
                rules = rules,
                appStatePayload = appStatePayload,
                acceptedReceipts = receipts,
            )
        )
    }

    private fun parseApplicationCommandReceipt(node: JsonNode, index: Int): Result<ApplicationCommandReceipt> {
        val path = "applicationCommandSnapshot.acceptedReceipts[$index]"
        if (node !is ObjectNode) return err("$path must be an object")
        rejectUnknownFields(
            node,
            setOf("playerId", "commandId", "commandType", "scope", "pocketId", "locationGeneration", "policyGeneration", "payloadDigest", "outcomeCode", "resultPayload", "committedHostTick"),
            path,
        )?.let { return it }
        val playerId = requiredText(node, "playerId") ?: return err("$path.playerId must be a string")
        val commandId = requiredText(node, "commandId") ?: return err("$path.commandId must be a string")
        val commandType = requiredText(node, "commandType") ?: return err("$path.commandType must be a string")
        val scopeText = requiredText(node, "scope") ?: return err("$path.scope must be a string")
        val scope = try { ApplicationCommandScope.valueOf(scopeText) } catch (_: Exception) { return err("$path.scope is unknown") }
        val pocketId = requiredText(node, "pocketId") ?: return err("$path.pocketId must be a string")
        val locationGeneration = requiredLong(node, "locationGeneration") ?: return err("$path.locationGeneration must be a 64-bit integer")
        val policyGeneration = requiredLong(node, "policyGeneration") ?: return err("$path.policyGeneration must be a 64-bit integer")
        val payloadDigest = requiredText(node, "payloadDigest") ?: return err("$path.payloadDigest must be a string")
        val outcomeCode = requiredText(node, "outcomeCode") ?: return err("$path.outcomeCode must be a string")
        val resultPayloadNode = node.get("resultPayload") ?: return err("$path.resultPayload is required")
        val resultPayload = when {
            resultPayloadNode.isNull -> null
            resultPayloadNode.isTextual -> resultPayloadNode.textValue()
            else -> return err("$path.resultPayload must be a string or null")
        }
        if (resultPayload != null) {
            if (resultPayload.length > ApplicationCommandCheckpointSnapshot.MAX_RESULT_PAYLOAD_BYTES) return err("$path.resultPayload too long")
            if (hasUnpairedSurrogate(resultPayload)) return err("$path.resultPayload contains unpaired surrogate")
            val bytes = resultPayload.toByteArray(Charsets.UTF_8).size
            if (bytes > ApplicationCommandCheckpointSnapshot.MAX_RESULT_PAYLOAD_BYTES) return err("$path.resultPayload exceeds max UTF-8 bytes")
        }
        val committedHostTick = requiredLong(node, "committedHostTick") ?: return err("$path.committedHostTick must be a 64-bit integer")
        return Result.Success(
            ApplicationCommandReceipt(
                playerId = playerId,
                commandId = commandId,
                commandType = commandType,
                scope = scope,
                pocketId = pocketId,
                locationGeneration = locationGeneration,
                policyGeneration = policyGeneration,
                payloadDigest = payloadDigest,
                outcomeCode = outcomeCode,
                resultPayload = resultPayload,
                committedHostTick = committedHostTick,
            )
        )
    }

    private fun parseJournal(node: ObjectNode): Result<JournalCheckpoint> {
        rejectUnknownFields(node, setOf("nextSequence", "retained"), "journal")?.let { return it }
        val nextSequence = requiredLong(node, "nextSequence") ?: return err("journal.nextSequence must be a 64-bit integer")
        val retainedNode = node.get("retained") ?: return err("journal.retained is required")
        if (retainedNode !is ArrayNode) return err("journal.retained must be an array")
        if (retainedNode.size() > PocketHostCheckpoint.MAX_JOURNAL_ENTRIES) return err("journal.retained exceeds ${PocketHostCheckpoint.MAX_JOURNAL_ENTRIES}")
        val retained = ArrayList<PocketEventEnvelope>(retainedNode.size())
        retainedNode.forEachIndexed { index, eventNode ->
            val e = parseJournalEvent(eventNode, index)
            if (e is Result.Failure) return e
            retained += (e as Result.Success).value
        }
        return Result.Success(JournalCheckpoint(nextSequence, retained))
    }

    private fun parseJournalEvent(node: JsonNode, index: Int): Result<PocketEventEnvelope> {
        val path = "journal.retained[$index]"
        if (node !is ObjectNode) return err("$path must be an object")
        rejectUnknownFields(node, setOf("sequence", "hostTick", "sourcePocketId", "localTick", "eventId", "type", "payload", "scope"), path)?.let { return it }
        val sequence = requiredLong(node, "sequence") ?: return err("$path.sequence must be a 64-bit integer")
        val hostTick = requiredLong(node, "hostTick") ?: return err("$path.hostTick must be a 64-bit integer")
        val sourcePocketId = requiredText(node, "sourcePocketId") ?: return err("$path.sourcePocketId must be a string")
        val localTick = requiredLong(node, "localTick") ?: return err("$path.localTick must be a 64-bit integer")
        val eventId = requiredText(node, "eventId") ?: return err("$path.eventId must be a string")
        val type = requiredText(node, "type") ?: return err("$path.type must be a string")
        val payload = requiredText(node, "payload") ?: return err("$path.payload must be a string")
        val scopeText = requiredText(node, "scope") ?: return err("$path.scope must be a string")
        val scope = try { PocketEventScope.valueOf(scopeText) } catch (_: Exception) {
            return err("$path.scope is unknown")
        }
        return Result.Success(PocketEventEnvelope(sequence, hostTick, sourcePocketId, localTick, eventId, type, payload, scope))
    }

    private fun rejectUnknownFields(node: ObjectNode, allowed: Set<String>, path: String): Result.Failure? {
        val names = node.fieldNames()
        while (names.hasNext()) {
            val name = names.next()
            if (name !in allowed) return err("$path contains unknown field '$name'")
        }
        return null
    }

    private fun requiredText(node: ObjectNode, field: String): String? {
        val value = node.get(field) ?: return null
        if (!value.isTextual) return null
        return value.textValue()
    }

    private fun requiredInt(node: ObjectNode, field: String): Int? {
        val value = node.get(field) ?: return null
        if (!value.isIntegralNumber || !value.canConvertToInt()) return null
        return value.intValue()
    }

    private fun requiredLong(node: ObjectNode, field: String): Long? {
        val value = node.get(field) ?: return null
        if (!value.isIntegralNumber || !value.canConvertToLong()) return null
        return value.longValue()
    }

    private fun requiredDouble(node: ObjectNode, field: String): Double? {
        val value = node.get(field) ?: return null
        if (!value.isNumber) return null
        val d = value.doubleValue()
        if (!d.isFinite()) return null
        // preserve bitwise full precision finite doubles incl -0.0; reject nonfinite.
        return d
    }

    private fun normalizePocketId(pocketId: String): String? {
        val normalized = pocketId.trim()
        return normalized.ifEmpty { null }
    }

    private fun err(message: String): Result.Failure =
        Result.Failure(OnCraftError.ValidationError(message))
}
