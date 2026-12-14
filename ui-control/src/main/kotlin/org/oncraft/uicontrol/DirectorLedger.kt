package org.oncraft.uicontrol

/**
 * Аудит и учёт эффектов директора.
 *
 * Модуль намеренно не знает про мир: он решает, **можно ли** применить эффект,
 * и фиксирует решение. Применение к миру остаётся на серверной границе тика,
 * ровно один раз на `Apply`.
 *
 * Инварианты:
 * * `commandId` уникален в пределах принципала; повтор возвращает прежний эффект
 *   и **не** применяется второй раз;
 * * отклонённая команда не тратит бюджет и не создаёт запись идемпотентности;
 * * аудит append-only, без wall clock: только тик и монотонный номер события;
 * * хранилище идемпотентности ограничено и вытесняет самые старые записи.
 */
class DirectorLedger(
    private val budget: EffectBudget = EffectBudget.DEFAULT,
    private val idempotencyCapacity: Int = DEFAULT_IDEMPOTENCY_CAPACITY,
) {
    init {
        require(idempotencyCapacity > 0) { "idempotencyCapacity must be positive" }
    }

    private data class Key(val principalId: String, val commandId: String)

    private data class Recorded(val effect: Effect, val appliedSequence: Long)

    private val recorded = LinkedHashMap<Key, Recorded>()
    private val recordedOrder = ArrayDeque<Key>()
    private val tickUsage = LinkedHashMap<String, Int>()
    private val sessionUsage = LinkedHashMap<String, Int>()
    private val entries = mutableListOf<AuditEntry>()
    private var sequence = 0L
    private var currentTick = Long.MIN_VALUE

    /** Снимок аудита в порядке событий. */
    fun audit(): List<AuditEntry> = entries.toList()

    /** Сколько эффектов реально применено. */
    fun appliedCount(): Int = entries.count { it.outcome == AuditOutcome.Applied }

    /** Сколько записей идемпотентности удерживается сейчас (для тестов и метрик). */
    fun retainedCommands(): Int = recorded.size

    /**
     * Проверить и учесть команду директора.
     *
     * @param tick монотонный серверный тик; уменьшение отклоняется как
     *   [UiControlError.StaleTick].
     */
    fun submit(
        principal: Principal,
        commandId: String,
        wireId: String,
        params: Map<String, String>,
        tick: Long,
    ): EffectDecision {
        if (tick < 0) {
            return reject(principal, commandId, wireId, tick, UiControlError.BadParams)
        }
        if (tick < currentTick) {
            return reject(principal, commandId, wireId, tick, UiControlError.StaleTick)
        }
        if (tick > currentTick) {
            currentTick = tick
            tickUsage.clear()
        }
        if (commandId.isBlank() || commandId.length > MAX_COMMAND_ID_CHARS) {
            return reject(principal, commandId, wireId, tick, UiControlError.BadParams)
        }
        val kind = EffectKind.fromWireId(wireId)
            ?: return reject(principal, commandId, wireId, tick, UiControlError.UnknownEffect)
        UiControlPolicy.check(principal, kind)?.let { error ->
            return reject(principal, commandId, wireId, tick, error)
        }
        val effect = when (val parsed = EffectCatalog.parse(wireId, params)) {
            is EffectParse.Accepted -> parsed.effect
            is EffectParse.Rejected ->
                return reject(principal, commandId, wireId, tick, parsed.error)
        }

        val key = Key(principal.id, commandId)
        recorded[key]?.let { previous ->
            sequence += 1
            entries += auditEntry(
                principal, commandId, wireId, tick, AuditOutcome.Replayed, null,
            )
            return EffectDecision.Replayed(
                effect = previous.effect,
                appliedSequence = previous.appliedSequence,
                auditSequence = sequence,
            )
        }

        val usedThisTick = tickUsage[principal.id] ?: 0
        val usedThisSession = sessionUsage[principal.id] ?: 0
        if (usedThisTick >= budget.perTick || usedThisSession >= budget.perSession) {
            return reject(principal, commandId, wireId, tick, UiControlError.BudgetExceeded)
        }

        sequence += 1
        recorded[key] = Recorded(effect, sequence)
        recordedOrder.addLast(key)
        while (recorded.size > idempotencyCapacity) {
            val evicted = recordedOrder.removeFirst()
            recorded.remove(evicted)
        }
        tickUsage[principal.id] = usedThisTick + 1
        sessionUsage[principal.id] = usedThisSession + 1
        entries += auditEntry(principal, commandId, wireId, tick, AuditOutcome.Applied, null)
        return EffectDecision.Apply(effect = effect, auditSequence = sequence)
    }

    private fun reject(
        principal: Principal,
        commandId: String,
        wireId: String,
        tick: Long,
        error: UiControlError,
    ): EffectDecision.Reject {
        sequence += 1
        entries += auditEntry(principal, commandId, wireId, tick, AuditOutcome.Rejected, error)
        return EffectDecision.Reject(error = error, auditSequence = sequence)
    }

    private fun auditEntry(
        principal: Principal,
        commandId: String,
        wireId: String,
        tick: Long,
        outcome: AuditOutcome,
        error: UiControlError?,
    ): AuditEntry = AuditEntry(
        sequence = sequence,
        tick = tick,
        principalId = principal.id,
        role = principal.role,
        commandId = commandId,
        wireId = wireId,
        outcome = outcome,
        error = error,
    )

    companion object {
        /** Хватает на длинную сессию, но не растёт бесконечно. */
        const val DEFAULT_IDEMPOTENCY_CAPACITY: Int = 4096
        const val MAX_COMMAND_ID_CHARS: Int = 64
    }
}

/** Бюджет эффектов одного принципала. */
data class EffectBudget(
    /** Сколько эффектов можно применить за один тик. */
    val perTick: Int,
    /** Сколько эффектов можно применить за сессию. */
    val perSession: Int,
) {
    init {
        require(perTick > 0) { "perTick must be positive" }
        require(perSession > 0) { "perSession must be positive" }
    }

    companion object {
        val DEFAULT: EffectBudget = EffectBudget(perTick = 8, perSession = 256)
    }
}

/** Исход записи аудита. */
enum class AuditOutcome {
    Applied,
    Replayed,
    Rejected,
}

/**
 * Одно событие аудита. Без wall clock: порядок задаёт [sequence], время — [tick].
 */
data class AuditEntry(
    val sequence: Long,
    val tick: Long,
    val principalId: String,
    val role: UiRole,
    val commandId: String,
    val wireId: String,
    val outcome: AuditOutcome,
    val error: UiControlError? = null,
)

/** Решение по команде директора. */
sealed interface EffectDecision {
    /** Номер события аудита для этого решения. */
    val auditSequence: Long

    /** Эффект надо применить к миру ровно один раз. */
    data class Apply(
        val effect: Effect,
        override val auditSequence: Long,
    ) : EffectDecision

    /** Повтор `commandId`: мир не меняется, эффект — из первого применения. */
    data class Replayed(
        val effect: Effect,
        val appliedSequence: Long,
        override val auditSequence: Long,
    ) : EffectDecision

    /** Отказ; состояние мира и бюджеты не тронуты. */
    data class Reject(
        val error: UiControlError,
        override val auditSequence: Long,
    ) : EffectDecision
}
