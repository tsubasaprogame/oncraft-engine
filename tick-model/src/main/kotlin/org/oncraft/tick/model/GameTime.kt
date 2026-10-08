package org.oncraft.tick.model

import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * Игровое время.
 *
 * tick — номер хода.
 * secondsPerTick — сколько игровых секунд в одном тике.
 * timeScale — скорость автопрокрутки (1x, 2x, 5x).
 *
 * Автопрокрутка НЕ реализуется здесь — только данные.
 */
data class GameTime(
    @JsonProperty("tick") val tick: Long = 0,
    @JsonProperty("secondsPerTick") val secondsPerTick: Double = 40.0,
    @JsonProperty("timeScale") val timeScale: TimeScale = TimeScale.NORMAL
) {
    init {
        require(secondsPerTick > 0.0) { "secondsPerTick must be > 0" }
    }

    @get:JsonIgnore
    val totalSeconds: Double
        get() = tick * secondsPerTick

    @get:JsonIgnore
    val totalMinutes: Double
        get() = totalSeconds / 60.0

    @get:JsonIgnore
    val totalHours: Double
        get() = totalSeconds / 3600.0

    @get:JsonIgnore
    val totalDays: Long
        get() = (totalSeconds / SECONDS_PER_DAY).toLong()

    fun advance(): GameTime = copy(tick = tick + 1)

    companion object {
        /** c.3.2: 1 час в секундах. Используется для посадки, взлёта, прыжка (бой — 1 ход = 1 час). */
        const val SECONDS_PER_HOUR: Long = 3600L
        const val SECONDS_PER_DAY = 86400L
        const val DAYS_PER_MONTH = 30L
        const val MONTHS_PER_YEAR = 12L
        const val DAYS_PER_YEAR = DAYS_PER_MONTH * MONTHS_PER_YEAR
        const val START_YEAR = 8000L
    }

    fun advance(n: Long): GameTime {
        require(n >= 0) { "Cannot advance by negative: $n" }
        return copy(tick = tick + n)
    }

    fun withScale(scale: TimeScale): GameTime = copy(timeScale = scale)

    /**
     * Форматировать для отображения: "12:34" или "1d 2h 30m".
     */
    fun formatted(): String {
        val total = totalSeconds.toLong()
        val days = total / 86400
        val hours = (total % 86400) / 3600
        val minutes = (total % 3600) / 60
        val seconds = total % 60
        return when {
            days > 0 -> "${days}d ${hours}h ${minutes}m"
            hours > 0 -> "${hours}h ${minutes}m ${seconds}s"
            minutes > 0 -> "${minutes}m ${seconds}s"
            else -> "${seconds}s"
        }
    }

    /**
     * Calendar format: YYYY-MM-DD HH:MM from START_YEAR (8000).
     */
    fun formattedCalendar(): String {
        val total = totalSeconds.toLong()
        val days = totalDays
        val year = START_YEAR + (days / DAYS_PER_YEAR)
        val dayOfYear = days % DAYS_PER_YEAR
        val month = (dayOfYear / DAYS_PER_MONTH) + 1
        val day = (dayOfYear % DAYS_PER_MONTH) + 1
        val hour = (total % SECONDS_PER_DAY) / 3600
        val minute = (total % 3600) / 60
        return String.format("%04d-%02d-%02d %02d:%02d", year, month, day, hour, minute)
    }
}
