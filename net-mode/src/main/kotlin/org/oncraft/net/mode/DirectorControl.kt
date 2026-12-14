package org.oncraft.net.mode

import org.oncraft.net.NetAuth
import org.oncraft.net.NetCommand
import org.oncraft.uicontrol.AuditEntry
import org.oncraft.uicontrol.DirectorLedger
import org.oncraft.uicontrol.Effect
import org.oncraft.uicontrol.EffectBudget
import org.oncraft.uicontrol.EffectDecision
import org.oncraft.uicontrol.EffectKind
import org.oncraft.uicontrol.Principal
import org.oncraft.uicontrol.UiControlError

/**
 * Table of opaque capability tokens owned by the host.
 *
 * A token is a bearer value that arrives in `clientHello.capabilityToken`. The registry is the
 * only place that maps it to a [Principal]; a client can never name its own role. Tokens are
 * bounded and must not contain control characters, and no message produced here includes the
 * token value.
 */
class CapabilityRegistry(tokens: Map<String, Principal>) {
    private val byToken: Map<String, Principal> = LinkedHashMap<String, Principal>(tokens.size).apply {
        for ((token, principal) in tokens) {
            require(token.isNotBlank()) { "capability token must not be blank" }
            require(principal.id.isNotBlank()) { "principal id must not be blank" }
            require(NetAuth.validateRequiredToken(token).isSuccess()) {
                "capability token is malformed (length or control characters)"
            }
            require(put(token, principal) == null) { "capability tokens must be unique" }
        }
    }

    /** Principals configured for this host. Never exposes tokens. */
    val size: Int get() = byToken.size

    /** Resolves a peer claim. `null` means "no token" or "unknown token"; both are unauthorized. */
    fun resolve(token: String?): Principal? {
        if (token == null) return null
        return byToken[token]
    }
}

/** Where an authorized director effect is applied. Called at most once per accepted command. */
fun interface DirectorEffectSink {
    fun apply(principal: Principal, effect: Effect)
}

/** One effect that reached the world sink. */
data class AppliedEffect(
    val principalId: String,
    val effect: Effect,
)

/**
 * Deterministic host-side director control.
 *
 * It owns the token table, the [DirectorLedger] (idempotency, budgets, audit) and the sink that
 * applies effects. [NetworkHost] resolves a connection's principal at handshake time and submits
 * effect commands at tick boundaries; nothing here reads a clock, starts a thread or uses an RNG.
 *
 * The sink runs in host tick order and only for [EffectDecision.Apply]. A replayed `commandId`
 * returns the original decision without touching the sink, and a rejected command never reaches
 * it.
 */
class DirectorControl(
    val registry: CapabilityRegistry,
    budget: EffectBudget = EffectBudget.DEFAULT,
    private val sink: DirectorEffectSink = DirectorEffectSink { _, _ -> },
    idempotencyCapacity: Int = DirectorLedger.DEFAULT_IDEMPOTENCY_CAPACITY,
) {
    private val ledger = DirectorLedger(budget = budget, idempotencyCapacity = idempotencyCapacity)
    private val applied = mutableListOf<AppliedEffect>()

    /** Resolves a peer capability claim to a principal. */
    fun resolve(token: String?): Principal? = registry.resolve(token)

    /**
     * Submits one effect command against [tick].
     *
     * The command is expected to be protocol-validated (`type=effect`, ids and params present);
     * malformed identity fields become [UiControlError.BadParams] in the ledger instead of an
     * exception, so a bad frame cannot crash the host tick.
     */
    fun submit(principal: Principal, command: NetCommand, tick: Long): EffectDecision {
        val decision = ledger.submit(
            principal = principal,
            commandId = command.commandId.orEmpty(),
            wireId = command.effectId.orEmpty(),
            params = command.params.orEmpty(),
            tick = tick,
        )
        if (decision is EffectDecision.Apply) {
            applied += AppliedEffect(principal.id, decision.effect)
            sink.apply(principal, decision.effect)
        }
        return decision
    }

    /** Append-only audit of every decision, including refusals. */
    fun audit(): List<AuditEntry> = ledger.audit()

    /** Effects that reached the sink, in application order. */
    fun appliedEffects(): List<AppliedEffect> = applied.toList()

    /** Number of effects applied at least once. */
    fun appliedCount(): Int = applied.size

    /** True when [principal] may submit [kind] at all; a policy pre-check for callers. */
    fun permits(principal: Principal, kind: EffectKind): Boolean =
        principal.can(kind.capability)
}
