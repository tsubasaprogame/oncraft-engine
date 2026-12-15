package org.oncraft.race.demo

import org.oncraft.render.api.RenderVector3
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.assertTrue

/**
 * Independent test-side rotation math using the render contract:
 * `R = Ry(yaw) * Rx(pitch) * Rz(roll)` (row-major 3x3 matrices, column vectors).
 */
internal fun testRotationX(angle: Double): DoubleArray {
    val c = cos(angle)
    val s = sin(angle)
    return doubleArrayOf(
        1.0, 0.0, 0.0,
        0.0, c, -s,
        0.0, s, c,
    )
}

internal fun testRotationY(angle: Double): DoubleArray {
    val c = cos(angle)
    val s = sin(angle)
    return doubleArrayOf(
        c, 0.0, s,
        0.0, 1.0, 0.0,
        -s, 0.0, c,
    )
}

internal fun testRotationZ(angle: Double): DoubleArray {
    val c = cos(angle)
    val s = sin(angle)
    return doubleArrayOf(
        c, -s, 0.0,
        s, c, 0.0,
        0.0, 0.0, 1.0,
    )
}

internal fun testMultiply(left: DoubleArray, right: DoubleArray): DoubleArray {
    val result = DoubleArray(9)
    for (row in 0 until 3) {
        for (column in 0 until 3) {
            var sum = 0.0
            for (k in 0 until 3) {
                sum += left[row * 3 + k] * right[k * 3 + column]
            }
            result[row * 3 + column] = sum
        }
    }
    return result
}

/** Same composition the Kotlin/native render contract uses for `rotation = (x=pitch, y=yaw, z=roll)`. */
internal fun testEulerYXZToMatrix(rotation: RenderVector3): DoubleArray = testMultiply(
    testRotationY(rotation.y),
    testMultiply(testRotationX(rotation.x), testRotationZ(rotation.z)),
)

internal fun testYXZ(yaw: Double, pitch: Double, roll: Double): DoubleArray = testMultiply(
    testRotationY(yaw),
    testMultiply(testRotationX(pitch), testRotationZ(roll)),
)

internal fun testApply(matrix: DoubleArray, vector: Triple<Double, Double, Double>): Triple<Double, Double, Double> {
    val (x, y, z) = vector
    return Triple(
        matrix[0] * x + matrix[1] * y + matrix[2] * z,
        matrix[3] * x + matrix[4] * y + matrix[5] * z,
        matrix[6] * x + matrix[7] * y + matrix[8] * z,
    )
}

internal fun assertRotationMatrixClose(
    expected: DoubleArray,
    actual: DoubleArray,
    tolerance: Double = 1e-9,
    label: String = "rotation",
) {
    for (index in 0 until 9) {
        assertTrue(
            abs(expected[index] - actual[index]) <= tolerance,
            "$label[$index]: expected ${expected[index]}, got ${actual[index]}",
        )
    }
}

internal fun assertAngleEquals(expected: Double, actual: Double, tolerance: Double = 1e-6, label: String = "angle") {
    var difference = expected - actual
    while (difference > Math.PI) difference -= 2.0 * Math.PI
    while (difference < -Math.PI) difference += 2.0 * Math.PI
    assertTrue(abs(difference) <= tolerance, "$label: expected $expected, got $actual")
}
