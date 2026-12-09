package org.oncraft.animation

import kotlin.math.abs
import kotlin.test.assertTrue

internal const val TEST_EPSILON = 1e-5f

internal fun assertVecEquals(
    expected: Vec3,
    actual: Vec3,
    tolerance: Float = TEST_EPSILON,
    label: String = "vector",
) {
    assertTrue(
        abs(expected.x - actual.x) <= tolerance &&
            abs(expected.y - actual.y) <= tolerance &&
            abs(expected.z - actual.z) <= tolerance,
        "$label expected $expected but was $actual",
    )
}

internal fun assertFloatEquals(
    expected: Float,
    actual: Float,
    tolerance: Float = TEST_EPSILON,
    label: String = "float",
) {
    assertTrue(
        abs(expected - actual) <= tolerance,
        "$label expected $expected but was $actual",
    )
}
