package org.oncraft.minigame.bomber

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * SR2 «Бомбер»: конфиг игры целиком в данных.
 *
 * ## Почему всё в JSON
 *
 * Это доказательство выразимости. Если правила «Бомбера» — карта, типы
 * урона, диапазоны сноса ветром, бюджет топлива, hazard-сектор — живут
 * в конфиге, то остальные 33 квеста SR2 тоже выражаются без правки `.kt`.
 *
 * @param grid карта: `grid[y][x]` — приемлемые типы урона в секторе.
 *   Пустой список означает «сектор уже разрушен».
 * @param ammo сколько снарядов каждого типа есть у игрока
 * @param windDriftBand снос по диапазонам скорости ветра
 * @param windChangeMinTicks ветер не меняется чаще, чем раз в N тиков
 * @param shotTicks время на выстрел
 * @param moveTicks время на перелёт на соседний сектор
 * @param moveFuel топливо на перелёт
 * @param hazardCells секторы, взрыв в которых означает мгновенный проигрыш
 * @param noDoubleHit повторный удар по сектору не даёт эффекта
 * @param startX стартовая колонка
 * @param startY стартовая строка
 * @param seedSalt соль для детерминированного ветра
 */
data class BomberConfig @JsonCreator constructor(
    @JsonProperty("grid") val grid: List<List<List<String>>> = emptyList(),
    @JsonProperty("ammo") val ammo: Map<String, Int> = emptyMap(),
    @JsonProperty("windDriftBand") val windDriftBand: List<WindBand> = emptyList(),
    @JsonProperty("windChangeMinTicks") val windChangeMinTicks: Int = 3,
    @JsonProperty("shotTicks") val shotTicks: Int = 3,
    @JsonProperty("moveTicks") val moveTicks: Int = 1,
    @JsonProperty("moveFuel") val moveFuel: Int = 1,
    @JsonProperty("hazardCells") val hazardCells: List<HazardCell> = emptyList(),
    @JsonProperty("noDoubleHit") val noDoubleHit: Boolean = true,
    @JsonProperty("startX") val startX: Int = 0,
    @JsonProperty("startY") val startY: Int = 0,
    @JsonProperty("seedSalt") val seedSalt: Long = 0L,
) {
    init {
        require(grid.isNotEmpty()) { "BomberConfig.grid must not be empty" }
        require(grid.all { it.isNotEmpty() }) { "BomberConfig.grid rows must not be empty" }
        require(windDriftBand.isNotEmpty()) { "BomberConfig.windDriftBand must not be empty" }
    }

    val width: Int get() = grid.first().size
    val height: Int get() = grid.size

    /** Попадает ли координата в карту. */
    fun inBounds(x: Int, y: Int): Boolean = x in 0 until width && y in 0 until height

    /** Типы урона, приемлемые в секторе; пусто — сектор уже разрушен. */
    fun damageTypesAt(x: Int, y: Int): List<String> =
        if (inBounds(x, y)) grid[y][x] else emptyList()

    /** Сектор, где этот тип урона даёт максимальный эффект. */
    fun isHazard(x: Int, y: Int, damageType: String): Boolean =
        hazardCells.any { it.x == x && it.y == y && it.damageType == damageType }

    /**
     * Снос от ветра для скорости [windSpeed].
     *
     * Диапазоны берутся из конфига: в SR2 их семь, но автор может
     * переписать шкалу под свой баланс, не трогая код.
     */
    fun driftFor(windSpeed: Int): IntRange {
        val band = windDriftBand.firstOrNull { windSpeed in it.min..it.max }
            ?: windDriftBand.last()
        return band.driftMin..band.driftMax
    }
}

/** Диапазон скорости ветра и соответствующий снос в секторах. */
data class WindBand @JsonCreator constructor(
    @JsonProperty("min") val min: Int,
    @JsonProperty("max") val max: Int,
    @JsonProperty("driftMin") val driftMin: Int = 0,
    @JsonProperty("driftMax") val driftMax: Int = 0,
) {
    init {
        require(min <= max) { "WindBand.min must be <= max" }
        require(driftMin <= driftMax) { "WindBand.driftMin must be <= driftMax" }
    }
}

/** Сектор, взрыв в котором определённым типом урона = мгновенный проигрыш. */
data class HazardCell @JsonCreator constructor(
    @JsonProperty("x") val x: Int,
    @JsonProperty("y") val y: Int,
    @JsonProperty("damageType") val damageType: String,
)
