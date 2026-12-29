package org.oncraft.net.mode

import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result
import org.oncraft.net.ApplicationCommandResult
import org.oncraft.net.ApplicationCommandStatus
import org.oncraft.net.NetEnvelope
import org.oncraft.net.NetJson
import org.oncraft.net.NetPayloadType
import org.oncraft.net.NetProtocol
import java.security.MessageDigest

/** Where an application command is allowed to commit. */
enum class ApplicationCommandScope {
    /** Requires the pocket to be effectively scheduled/stepped this tick and not paused/quarantined. */
    CURRENT_POCKET_STEP,
    /** Campaign/global command; independent of pocket pause/off-cadence but still location/policy bound. */
    CAMPAIGN_GLOBAL,
}

data class ApplicationCommandRule(
    val scope: ApplicationCommandScope,
)

/**
 * Immutable engine-neutral context. No mutable host/world references.
 * [committedHostTick] is the actual host tick that has already committed.
 */
data class ApplicationCommandContext(
    val playerId: String,
    val pocketId: String,
    val locationGeneration: Long,
    val policyGeneration: Long,
    val scope: ApplicationCommandScope,
    val committedHostTick: Long,
    val localTick: Long,
    val commandId: String,
    val commandType: String,
    val payload: String,
)

sealed interface ApplicationCommandDecision {
    data class Rejected(
        val outcomeCode: String,
        val payload: String? = null,
    ) : ApplicationCommandDecision

    /**
     * Accepted decision with an explicit atomic commit callback.
     * Commit must be app-owned transactional/all-or-nothing; engine cannot roll back malicious app code.
     */
    data class Accepted(
        val outcomeCode: String,
        val payload: String? = null,
        val commit: () -> Result<Unit>,
    ) : ApplicationCommandDecision
}

/**
 * Engine-neutral application command handler.
 * prepare() is called on owner tick thread only and must not mutate host/world/app state.
 */
fun interface ApplicationCommandHandler {
    fun prepare(context: ApplicationCommandContext): Result<ApplicationCommandDecision>
}

/**
 * Explicit opt-in persistence adapter for application-command idempotency/checkpoint state.
 *
 * The adapter is app-owned and also serves as the command handler. It must capture/restore app
 * state atomically with the engine's accepted receipt ledger at a quiescent committed tick.
 * If the app commits to an external store independently of this adapter, the engine cannot claim
 * crash-safe exactly-once behavior.
 */
interface ApplicationCommandPersistenceAdapter : ApplicationCommandHandler {
    val handlerTypeId: String
    val handlerSchemaVersion: Int

    /** Captures opaque app-owned state at a quiescent committed tick. Must be read-only and bounded. */
    fun captureAppState(): Result<String>

    /** Restores opaque app-owned state before host listener/admission. Must fail closed on mismatch. */
    fun restoreAppState(payload: String): Result<Unit>

    /** Best-effort close for staged/failed restore resources. Must be safe to call more than once. */
    fun close() {}
}

/**
 * Factory used only during checkpoint restore.
 *
 * Factory declares allowed identity/schema/rules independently of the checkpoint. Host validates
 * snapshot identity/schema/rules against the factory before mutation/listener bind, then calls
 * create() to obtain a fresh UNRESTORED adapter and restoreAppState() exactly once.
 * Factory is responsible for cleanup on failed create(); host closes staged adapter on failure.
 */
interface ApplicationCommandPersistenceFactory {
    val handlerTypeId: String
    val handlerSchemaVersion: Int
    val declaredRules: List<ApplicationCommandRuleSnapshot>

    /** Creates a fresh UNRESTORED adapter. Must not restore app state. */
    fun create(): Result<ApplicationCommandPersistenceAdapter>
}

data class ApplicationCommandRuleSnapshot(
    val commandType: String,
    val scope: ApplicationCommandScope,
)

/** Bounded accepted receipt stored in checkpoint v3 for reconnect/idempotency replay. */
data class ApplicationCommandReceipt(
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

data class ApplicationCommandCheckpointSnapshot(
    val handlerTypeId: String,
    val handlerSchemaVersion: Int,
    val rules: List<ApplicationCommandRuleSnapshot>,
    val appStatePayload: String,
    val acceptedReceipts: List<ApplicationCommandReceipt>,
) {
    companion object {
        const val MAX_HANDLER_TYPE_ID_CHARS: Int = 96
        const val MAX_HANDLER_SCHEMA_VERSION: Int = 65535
        const val MAX_RULES: Int = 128
        const val MAX_RECEIPTS: Int = 1024
        const val MAX_RECEIPTS_PER_PLAYER: Int = 64
        const val MAX_APP_STATE_PAYLOAD_BYTES: Int = 64 * 1024
        /** Conservative serialized-byte budget for the full accepted receipt ledger (includes escaping/metadata). */
        const val MAX_RECEIPTS_LEDGER_BYTES: Int = 192 * 1024
        const val MAX_RESULT_PAYLOAD_BYTES: Int = 2048
        const val MAX_OUTCOME_CODE_CHARS: Int = 64
        const val DIGEST_HEX_CHARS: Int = 64
        val HANDLER_TYPE_ID_REGEX: Regex = Regex("^[A-Za-z0-9._:-]{1,$MAX_HANDLER_TYPE_ID_CHARS}$")
        // Wire-compatible outcome code validation (matches NetPayload.ApplicationCommandResult.OUTCOME_CODE_REGEX).
        val OUTCOME_CODE_REGEX: Regex = Regex("^[A-Za-z0-9._:-]{1,$MAX_OUTCOME_CODE_CHARS}$")
    }
}

internal data class RegisteredApplicationCommandHandler(
    val rules: Map<String, ApplicationCommandRule>,
    val handler: ApplicationCommandHandler,
    val persistenceAdapter: ApplicationCommandPersistenceAdapter? = null,
    val frozenHandlerTypeId: String? = null,
    val frozenHandlerSchemaVersion: Int? = null,
    val frozenRulesSnapshot: List<ApplicationCommandRuleSnapshot> = emptyList(),
)

internal object ApplicationCommandValidation {
    private val commandTypeRegex = Regex("^[a-z][a-z0-9._-]{0,63}$")
    private val reserved = setOf("effect", "admin", "director")

    fun validateRules(rules: Map<String, ApplicationCommandRule>): Result<Map<String, ApplicationCommandRule>> {
        if (rules.isEmpty() || rules.size > 128) return Result.Failure(OnCraftError.ValidationError("Application command handler rules require 1..128 entries"))
        val copy = LinkedHashMap<String, ApplicationCommandRule>(rules.size)
        for ((rawType, rule) in rules.entries.sortedBy { it.key }) {
            val type = rawType.trim()
            if (type != rawType || !commandTypeRegex.matches(type) || type.substringBefore('.') in reserved) {
                return Result.Failure(OnCraftError.ValidationError("Invalid application command type in handler rules"))
            }
            copy[type] = rule
        }
        return Result.Success(copy.toMap())
    }

    fun canonicalRuleSnapshots(rules: Map<String, ApplicationCommandRule>): List<ApplicationCommandRuleSnapshot> =
        rules.entries.sortedBy { it.key }.map { ApplicationCommandRuleSnapshot(it.key, it.value.scope) }

    fun validateAdapter(adapter: ApplicationCommandPersistenceAdapter): Result<Unit> {
        if (!ApplicationCommandCheckpointSnapshot.HANDLER_TYPE_ID_REGEX.matches(adapter.handlerTypeId)) {
            return Result.Failure(OnCraftError.ValidationError("Invalid application persistence handlerTypeId"))
        }
        val schema = adapter.handlerSchemaVersion
        if (schema < 1 || schema > ApplicationCommandCheckpointSnapshot.MAX_HANDLER_SCHEMA_VERSION) {
            return Result.Failure(OnCraftError.ValidationError("Invalid application persistence handlerSchemaVersion"))
        }
        return Result.Success(Unit)
    }

    fun payloadDigestHex(payload: String): String {
        val bytes = payload.toByteArray(Charsets.UTF_8)
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val out = StringBuilder(digest.size * 2)
        for (b in digest) {
            val i = b.toInt() and 0xff
            out.append("0123456789abcdef"[i ushr 4])
            out.append("0123456789abcdef"[i and 0x0f])
        }
        return out.toString()
    }

    fun validateDecision(
        requestId: Long,
        commandId: String,
        status: ApplicationCommandStatus,
        outcomeCode: String,
        payload: String?,
        committedHostTick: Long?,
    ): Result<ApplicationCommandResult> {
        val result = ApplicationCommandResult(
            requestId = requestId,
            commandId = commandId,
            status = status,
            outcomeCode = outcomeCode,
            committedHostTick = committedHostTick,
            payload = payload,
        )
        val envelope = NetEnvelope(
            schemaVersion = NetProtocol.CURRENT_VERSION,
            type = NetPayloadType.APPLICATION_COMMAND_RESULT,
            sessionId = "validation",
            playerId = "validation",
            sequence = 0L,
            tick = 0L,
            payload = result,
        )
        return when (val v = NetJson.validate(envelope)) {
            is Result.Failure -> v
            is Result.Success -> Result.Success(result)
        }
    }
}
