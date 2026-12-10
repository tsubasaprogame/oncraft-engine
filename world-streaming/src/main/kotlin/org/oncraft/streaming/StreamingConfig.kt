package org.oncraft.streaming

/**
 * Validated streaming policy.
 *
 * All distances are square (Chebyshev) cell distances, not meters. [cellSizeMeters] is used only
 * to convert world-plane positions to [CellCoord] at the API boundary.
 *
 * ### Rings and LOD
 *
 * [loadRadiusCells] is the radius of the desired set around the camera/predicted cell.
 * [retainRadiusCells] is the outer radius that protects already-resident cells from unloading;
 * it must be at least the load radius.
 *
 * [lodDistanceBands] are non-negative, strictly increasing upper distances for LOD levels:
 * LOD `0` covers distance `0..bands[0]`, LOD `1` covers `bands[0]+1..bands[1]`, and so on.
 * The last band must cover [loadRadiusCells], so every desired cell has a defined LOD and LOD `0`
 * is always nearest. The list must not be mutated after construction.
 *
 * [hysteresisCells] delays only *downgrades*: a resident cell keeps its current LOD until it is
 * more than `bands[currentLod] + hysteresisCells` away. Upgrades happen immediately when a cell
 * enters a finer band. This stops oscillation at a band boundary without adding detail latency.
 *
 * [predictionTicks] moves the extra target ring by `velocity * predictionTicks` (velocity is in
 * meters per tick). `0` disables prediction.
 *
 * [retryLimit] is the maximum number of retries after an initial failed load. `0` means a failed
 * cell is not retried until it leaves the retain radius or [WorldStreamer.retry] is called.
 */
data class StreamingConfig(
    val cellSizeMeters: Double = 64.0,
    val loadRadiusCells: Int = 2,
    val retainRadiusCells: Int = 4,
    val maxLoadsPerTick: Int = 4,
    val maxUnloadsPerTick: Int = 4,
    val maxResidentCells: Int = 256,
    val lodDistanceBands: List<Int> = listOf(0, 1, 2),
    val hysteresisCells: Int = 1,
    val predictionTicks: Int = 0,
    val retryLimit: Int = 2,
) {
    init {
        require(cellSizeMeters.isFinite() && cellSizeMeters > 0.0) {
            "cellSizeMeters must be finite and positive: $cellSizeMeters"
        }
        require(loadRadiusCells >= 0) {
            "loadRadiusCells must be non-negative: $loadRadiusCells"
        }
        require(retainRadiusCells >= loadRadiusCells) {
            "retainRadiusCells ($retainRadiusCells) must be >= loadRadiusCells ($loadRadiusCells)"
        }
        require(maxLoadsPerTick >= 0) {
            "maxLoadsPerTick must be non-negative: $maxLoadsPerTick"
        }
        require(maxUnloadsPerTick >= 0) {
            "maxUnloadsPerTick must be non-negative: $maxUnloadsPerTick"
        }
        require(maxResidentCells >= 1) {
            "maxResidentCells must be at least 1: $maxResidentCells"
        }
        require(lodDistanceBands.isNotEmpty()) {
            "lodDistanceBands must not be empty"
        }
        require(lodDistanceBands.all { it >= 0 }) {
            "lodDistanceBands must be non-negative: $lodDistanceBands"
        }
        require(lodDistanceBands.zipWithNext().all { (near, far) -> near < far }) {
            "lodDistanceBands must be strictly increasing: $lodDistanceBands"
        }
        require(lodDistanceBands.last() >= loadRadiusCells) {
            "The last LOD band (${lodDistanceBands.last()}) must cover loadRadiusCells " +
                "($loadRadiusCells)"
        }
        require(hysteresisCells >= 0) {
            "hysteresisCells must be non-negative: $hysteresisCells"
        }
        require(predictionTicks >= 0) {
            "predictionTicks must be non-negative: $predictionTicks"
        }
        require(retryLimit >= 0) {
            "retryLimit must be non-negative: $retryLimit"
        }
    }

    /** Converts a world-plane position to its [CellCoord] with floor semantics. */
    fun cellOf(position: Vec2): CellCoord =
        CellCoord.fromWorld(position.x, position.y, cellSizeMeters)

    /** Exact distance-band LOD, without hysteresis. LOD `0` is nearest. */
    fun lodForDistance(distance: Long): Int {
        require(distance >= 0) { "Distance must be non-negative: $distance" }
        for (index in lodDistanceBands.indices) {
            if (distance <= lodDistanceBands[index].toLong()) return index
        }
        // The last band is the coarsest fallback; desired cells are validated to fit the bands.
        return lodDistanceBands.lastIndex
    }

    /**
     * Distance-band LOD with downgrade hysteresis.
     *
     * @param currentLod `null` for a new/loading cell, otherwise the resident cell's current LOD
     */
    fun resolveLod(distance: Long, currentLod: Int?): Int {
        require(distance >= 0) { "Distance must be non-negative: $distance" }
        val base = lodForDistance(distance)
        if (currentLod == null) return base
        require(currentLod in lodDistanceBands.indices) {
            "currentLod must be in 0..${lodDistanceBands.lastIndex}: $currentLod"
        }
        // Finer/equal bands are applied immediately.
        if (base <= currentLod) return base
        // Coarser bands are held back by the hysteresis margin at the current band's outer edge.
        val outerEdge = lodDistanceBands[currentLod].toLong()
        return if (distance > outerEdge + hysteresisCells.toLong()) base else currentLod
    }
}
