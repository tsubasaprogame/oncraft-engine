package org.oncraft.physics

data class Vec2(val x: Float, val y: Float) {
    init {
        require(x.isFinite() && y.isFinite()) { "Vector components must be finite" }
    }
}
