package org.oncraft.race.demo

import org.oncraft.physics.jolt.Quat
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2

/**
 * Euler angles in the render contract's `Y`, `X`, `Z` order: `yaw`, `pitch`, `roll`.
 * The native client reconstructs the rotation with `Quat::from_euler(EulerRot::YXZ, ...)`.
 */
data class EulerYXZ(
    val yaw: Double,
    val pitch: Double,
    val roll: Double,
)

/**
 * Converts a Jolt chassis quaternion `(x, y, z, w)` to the render contract's Euler angles.
 *
 * The composition is `R = Ry(yaw) * Rx(pitch) * Rz(roll)`, which is what the Rust client
 * builds from `rotation = [pitch, yaw, roll]`. Near the gimbal singularity the roll is
 * pinned to zero and the yaw absorbs the remaining rotation; a car never reaches that pose
 * in this demo, but the branch keeps the output finite for arbitrary input.
 */
fun quatToEulerYXZ(rotation: Quat): EulerYXZ {
    val x = rotation.x.toDouble()
    val y = rotation.y.toDouble()
    val z = rotation.z.toDouble()
    val w = rotation.w.toDouble()

    val m00 = 1.0 - 2.0 * (y * y + z * z)
    val m02 = 2.0 * (x * z + w * y)
    val m10 = 2.0 * (x * y + w * z)
    val m11 = 1.0 - 2.0 * (x * x + z * z)
    val m12 = 2.0 * (y * z - w * x)
    val m20 = 2.0 * (x * z - w * y)
    val m22 = 1.0 - 2.0 * (x * x + y * y)

    val sinPitch = (-m12).coerceIn(-1.0, 1.0)
    val pitch = asin(sinPitch)
    if (abs(sinPitch) < 0.999_999_9) {
        return EulerYXZ(
            yaw = atan2(m02, m22),
            pitch = pitch,
            roll = atan2(m10, m11),
        )
    }
    return EulerYXZ(
        yaw = atan2(-m20, m00),
        pitch = pitch,
        roll = 0.0,
    )
}
