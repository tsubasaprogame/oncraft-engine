package org.oncraft.combat.engine

/**
 * Попадание оружия — детерминированно, без `Random`.
 *
 * ## Почему не случайность
 *
 * Бой уже детерминирован: реплей собирает тот же `SystemState` из
 * `CommandLog`. Один `Random()` в расчёте попадания — и при
 * воспроизведении одна и та же пушка промахнётся в другой раз,
 * а расхождение заметят только по несовпавшему финалу боя.
 *
 * Поэтому бросок — хеш от `(tick, shooterId, slotIndex, targetId)`.
 * Те же числа всегда дают тот же результат, а разные выстрелы
 * в одном тике по разным целям — независимые броски.
 *
 * ## Почему не `hashCode()`
 *
 * `String.hashCode()` в Kotlin/JVM стабилен, но полагаться на это
 * в сохранённом состоянии рискованно: реализация — деталь платформы.
 * Хеш считается вручную и явно.
 */
internal object HitRoll {

    /**
     * Попало ли оружие.
     *
     * @param accuracy шанс в процентах, `1..100`; `100` — всегда попадает
     * @return `true`, если попал
     */
    fun hits(
        accuracy: Int,
        tick: Long,
        shooterId: String,
        slotIndex: Int,
        targetId: String,
    ): Boolean {
        val clamped = accuracy.coerceIn(1, 100)
        // 100 — «всегда», и без броска: экономит вычисления и не даёт
        // теоретического шанса промаха из-за границы диапазона хеша.
        if (clamped >= 100) return true

        var h = tick * 31L + slotIndex * 131L
        shooterId.forEach { ch -> h = h * 31L + ch.code }
        targetId.forEach { ch -> h = h * 31L + ch.code }
        // 0..99 — ровно сто исходов, чтобы 70% давало ровно 70 из 100.
        val roll = ((h % 100L) + 100L) % 100L
        return roll < clamped
    }
}
