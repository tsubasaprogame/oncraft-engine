package org.oncraft.combat.model

/**
 * TD-79b-anim: alpha-анимация посадки/вылета (прозрачность без shrink).
 *
 * Landing — по ДИСТАНЦИИ до объекта (КР2-стиль: корабль физически влетает
 * в планету и растворяется у поверхности, а не стоит в пустоте).
 * Takeoff — по времени (быстрый fade-in, чтобы корабль «проявился» у планеты и полетел).
 */
object ShipPhaseAlpha {

    /** Дистанция (units), на которой корабль полностью растворяется при посадке. */
    const val LANDING_FADE_DIST: Double = 30.0

    /**
     * Посадка: alpha 1 → 0 по физической дистанции до объекта.
     * Далеко (>= fadeDist) → 1; у поверхности (0) → 0.
     * Оставлено для обратной совместимости/тестов.
     */
    fun shipAlphaLanding(physDist: Double, fadeDist: Double = LANDING_FADE_DIST): Float {
        if (fadeDist <= 0.0) return 0f
        return (physDist / fadeDist).coerceIn(0.0, 1.0).toFloat()
    }

    /**
     * TD-79b phase 2.1: посадка — комбинируем дистанцию И прогресс.
     * Берём min — гарантирует alpha = 0 к концу фазы, даже если корабль
     * не долетел (не «pop»-ает на fade).
     */
    fun shipAlphaLandingFade(
        physDist: Double,
        progress: Double,
        fadeDist: Double = LANDING_FADE_DIST
    ): Float {
        val byDist = if (fadeDist <= 0.0) 1.0 else (physDist / fadeDist).coerceIn(0.0, 1.0)
        val byProgress = (1.0 - progress).coerceIn(0.0, 1.0)
        return minOf(byDist, byProgress).toFloat()
    }

    /** Доля прохождения фазы по тикам (0f..1f), durationTicks >= 1. */
    fun progress(currentTick: Long, phaseStartTick: Long, durationTicks: Long): Float {
        if (durationTicks <= 0L) return 1f
        val elapsed = currentTick - phaseStartTick
        if (elapsed <= 0L) return 0f
        if (elapsed >= durationTicks) return 1f
        return (elapsed.toDouble() / durationTicks.toDouble()).toFloat()
    }

    /**
     * Посадка ИГРОКА: alpha 1 → 0 по progress (UI-driven анимация, без изменений).
     */
    fun landing(progress: Float): Float = (1f - progress).coerceIn(0f, 1f)

    /**
     * Вылет ИГРОКА: alpha 0 → 1 по progress (UI-driven анимация, без изменений).
     */
    fun takeoff(progress: Float): Float = progress.coerceIn(0f, 1f)

    /**
     * Вылет: быстрый fade-in за первую половину фазы — корабль проявляется у планеты,
     * затем летит уже полностью видимым.
     */
    fun shipAlphaTakeoff(
        currentTick: Long,
        phaseStartTick: Long,
        takeoffTicks: Long
    ): Float {
        val half = (takeoffTicks / 2L).coerceAtLeast(1L)
        return progress(currentTick, phaseStartTick, half)
    }
}
