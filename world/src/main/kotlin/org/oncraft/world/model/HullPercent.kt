package org.oncraft.world.model

/**
 * Перевод прочности корпуса между абсолютными HP и процентами.
 *
 * ## Почему отдельный объект
 *
 * Формула используется в четырёх местах: посадка в ангар, вылет из него,
 * `dematerialize` при выходе игрока из системы и материализация обратно.
 * Раньше посадка HP **не сохраняла вообще**, а `SystemSpawner.rebuildShip`
 * лечил корабль до максимума — из-за этого раненый пират садился в ангар
 * и вылетал невредимым (абьюз механики).
 *
 * ## Почему Long
 *
 * `hullHp * 100` на больших корпусах переполняет Int при значениях
 * свыше ~21 млн. Сейчас таких нет, но формула должна быть корректной
 * независимо от баланса. `Long` снимает вопрос навсегда.
 *
 * ## Почему деление, а не Float
 *
 * `(hullHp.toFloat() / maxHp * 100).toInt()` даёт разный результат на
 * разных JVM из-за особенностей округления Float. Реплей (TD-230)
 * требует побитовой воспроизводимости, поэтому только целочисленное
 * деление с усечением.
 */
object HullPercent {

    /** Проценты (0..100) от абсолютных HP. `maxHp <= 0` → 0. */
    fun fromHp(hullHp: Int, maxHullHp: Int): Int {
        if (maxHullHp <= 0) return 0
        if (hullHp <= 0) return 0
        return (hullHp.toLong() * 100L / maxHullHp).toInt().coerceIn(0, 100)
    }

    /**
     * Абсолютные HP из процентов. Округление вниз, минимум 1 для живого.
     *
     * Минимум 1 важен: NPC с 1% HP должен остаться живым, иначе округление
     * в 0 превратит его в труп прямо в ангаре.
     */
    fun toHp(percent: Int, maxHullHp: Int): Int {
        if (maxHullHp <= 0) return 0
        val clamped = percent.coerceIn(0, 100)
        if (clamped <= 0) return 0
        val hp = (maxHullHp.toLong() * clamped / 100L).toInt()
        return hp.coerceAtLeast(1).coerceAtMost(maxHullHp)
    }
}
