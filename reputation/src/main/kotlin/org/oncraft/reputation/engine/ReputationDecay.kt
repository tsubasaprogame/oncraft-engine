package org.oncraft.reputation.engine

import org.oncraft.reputation.model.ReputationThresholds

/**
 * Затухание репутации игрока со временем.
 *
 * ## Зачем отдельный класс, а не расчёт «на лету»
 *
 * Формула `f(reputation, elapsedHours)` **не идемпотентна**: повторный вызов
 * с теми же часами поднял бы репутацию ещё раз. Поэтому нужен якорь —
 * сколько часов уже «оплачено» затуханием.
 *
 * Якорь хранится здесь, а не в `PlayerState`: репутация — долговременное
 * состояние в сейве, а якорь затухания — производная от игрового времени,
 * и при загрузке сейва он восстанавливается от `lastDecayHour`.
 *
 * ## Детерминизм
 *
 * Никакого wall clock: только игровые часы из `GameTime.totalHours`.
 * Два прогона с одинаковыми часами дают одинаковый результат — это
 * требование реплея (TD-230).
 */
class ReputationDecay(
    /** Игровой час, на котором затухание применялось в последний раз. */
    var lastDecayHour: Long = 0L,
) {

    /**
     * Применить затухание к репутации к моменту [currentHour].
     *
     * @param reputation текущая репутация с фракцией
     * @param currentHour текущий игровой час (`GameTime.totalHours`)
     * @return репутация после затухания; при отсутствии прошедших часов — та же
     */
    fun tick(reputation: Int, currentHour: Long): Int {
        if (currentHour <= lastDecayHour) return reputation
        val elapsed = currentHour - lastDecayHour
        return ReputationThresholds.applyDecay(reputation, elapsed)
    }

    /**
     * Сдвинуть якорь на [currentHour].
     *
     * Вызывается **после** того, как все фракции обработаны за этот час.
     * Если бы якорь двигался в [tick] на каждой фракции, первая фракция
     * «съедала» бы часы, а остальные не получали бы затухания вовсе.
     */
    fun markProcessed(currentHour: Long) {
        if (currentHour > lastDecayHour) lastDecayHour = currentHour
    }
}
