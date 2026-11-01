package org.oncraft.minigame.bomber

/**
 * Состояние «Бомбера»: то, что кладётся в сейв.
 *
 * Всё изменение идёт через копию: `data class` + `copy` даёт бесплатный
 * откат и сравнение в тестах.
 *
 * @param x текущая колонка
 * @param y текущая строка
 * @param fuel остаток топлива
 * @param ammo остаток снарядов по типам
 * @param destroyed множество секторов, уже обработанных уроном
 * @param windSpeed текущая скорость ветра
 * @param tick текущее время игры
 * @param nextWindChangeTick когда ветер сменится в следующий раз
 * @param lastWindSeed соль для следующего расчёта ветра
 * @param lost причина поражения или `null`
 */
data class BomberState(
    val x: Int,
    val y: Int,
    val fuel: Int,
    val ammo: Map<String, Int>,
    val destroyed: Set<Pair<Int, Int>> = emptySet(),
    val windSpeed: Int = 0,
    val tick: Int = 0,
    val nextWindChangeTick: Int = 0,
    val lastWindSeed: Long = 0L,
    val lost: String? = null,
) {
    /** Снарядов не осталось ни одного типа. */
    fun outOfAmmo(): Boolean = ammo.values.all { it <= 0 }

    /** Остаток снарядов типа [damageType]. */
    fun ammoOf(damageType: String): Int = ammo[damageType] ?: 0
}

/**
 * Ход в «Бомбере».
 *
 * Три действия из SR2: перелёт, выстрел, ожидание (ветер меняется по времени).
 */
sealed interface BomberMove {

    /** Перелёт в соседний сектор по горизонтали или вертикали. */
    data class Move(val dx: Int, val dy: Int) : BomberMove

    /** Выстрел снарядом [damageType] по текущему сектору. */
    data class Shoot(val damageType: String) : BomberMove

    /** Подождать [ticks] тиков: тратит время, может сменить ветер. */
    data class Wait(val ticks: Int = 1) : BomberMove
}
