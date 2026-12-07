package org.oncraft.core.hex

import kotlin.math.sqrt

/**
 * TD-52: flat-top hex geometry (axial coordinates q, r).
 * Используется в ShipScreen для расстановки слотов вокруг корпуса.
 *
 * Ориентация: flat-top (грань сверху). Формулы:
 *   x = size * 3/2 * q
 *   y = size * sqrt(3) * (r + q/2)
 */
object HexGeometry {

    private val SQRT_3: Float = sqrt(3.0).toFloat()

    /** Axial (q, r) → pixel (x, y). Центр (0,0) axial = (0,0) pixel. */
    fun axialToPixel(q: Int, r: Int, size: Float): Pair<Float, Float> {
        val x = size * 1.5f * q
        val y = size * SQRT_3 * (r + q / 2f)
        return x to y
    }

    /** Pixel (x, y) → axial (q, r) через rounding кубических координат. */
    fun pixelToAxial(x: Float, y: Float, size: Float): Pair<Int, Int> {
        val qf = (2f / 3f) * (x / size)
        val rf = (-1f / 3f) * (x / size) + (SQRT_3 / 3f) * (y / size)
        return axialRound(qf, rf)
    }

    /**
     * Вершины flat-top hex вокруг (cx, cy).
     * Порядок: углы 0°, 60°, 120°, 180°, 240°, 300°.
     */
    fun hexVertices(cx: Float, cy: Float, size: Float): List<Pair<Float, Float>> {
        return (0 until 6).map { i ->
            val angle = Math.toRadians((60 * i).toDouble())
            val px = cx + size * Math.cos(angle).toFloat()
            val py = cy + size * Math.sin(angle).toFloat()
            px to py
        }
    }

    /** Округление axial (float) → axial (int). */
    private fun axialRound(qf: Float, rf: Float): Pair<Int, Int> {
        val sf = -qf - rf
        var q = Math.round(qf)
        var r = Math.round(rf)
        val s = Math.round(sf)
        val qDiff = kotlin.math.abs(q - qf)
        val rDiff = kotlin.math.abs(r - rf)
        val sDiff = kotlin.math.abs(s - sf)
        if (qDiff > rDiff && qDiff > sDiff) q = -r - s
        else if (rDiff > sDiff) r = -q - s
        return q to r
    }
}
