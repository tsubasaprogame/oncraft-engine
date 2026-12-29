package org.oncraft.net.mode

import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result
import org.oncraft.net.ApplicationCommandResult
import org.oncraft.net.ApplicationCommandStatus
import org.oncraft.net.NetEnvelope
import org.oncraft.net.NetJson
import org.oncraft.net.NetPayloadType
import org.oncraft.net.NetProtocol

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

internal data class RegisteredApplicationCommandHandler(
    val rules: Map<String, ApplicationCommandRule>,
    val handler: ApplicationCommandHandler,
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
