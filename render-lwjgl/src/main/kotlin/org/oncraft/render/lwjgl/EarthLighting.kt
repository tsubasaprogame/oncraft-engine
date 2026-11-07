package org.oncraft.render.lwjgl

object EarthLighting {
    fun nightAmount(dotNormalSun: Float): Float {
        val t = ((-dotNormalSun + 0.12f) / 0.30f).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }
}
