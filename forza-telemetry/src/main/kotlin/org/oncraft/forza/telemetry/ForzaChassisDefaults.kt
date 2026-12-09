package org.oncraft.forza.telemetry

import kotlin.math.round

/**
 * Generic chassis dimensions and mass fallbacks derived only from the Forza class/PI fields.
 *
 * This is deliberately not a car database. It returns plausible placeholder dimensions so a
 * preset can always produce a valid Jolt vehicle. Every value is marked approximate in the
 * preset.
 */
object ForzaChassisDefaults {
    /** Forza classes: 0=D, 1=C, 2=B, 3=A, 4=S1, 5=S2, 6=X. */
    fun estimate(carClass: Int?, performanceIndex: Int?): ForzaChassisEstimate {
        val cls = (carClass ?: 3).coerceIn(0, 6)
        val pi = (performanceIndex ?: 600).coerceIn(100, 999)
        val classLengthOffset = when (cls) {
            0 -> -0.25
            1 -> -0.15
            2 -> -0.05
            3 -> 0.05
            4 -> 0.10
            5 -> 0.15
            else -> 0.20
        }
        val length = (4.30 + classLengthOffset + (pi - 500) * 0.0002).coerceIn(3.6, 4.9)
        val width = (1.82 + (pi - 500) * 0.00008).coerceIn(1.65, 2.05)
        val height = when (cls) {
            6 -> 1.13
            5 -> 1.17
            4 -> 1.20
            else -> 1.24
        }
        val wheelbase = (length * 0.61).coerceIn(2.2, 3.0)
        return ForzaChassisEstimate(
            lengthM = round2(length),
            widthM = round2(width),
            heightM = round2(height),
            wheelbaseM = round2(wheelbase),
            approximate = true,
            method = "generic class/PI placeholder (not measured from the car)",
        )
    }

    /** Fallback mass used only when the power/drag least-squares fit is unusable. */
    fun defaultMassKg(carClass: Int?, performanceIndex: Int?): Double {
        val cls = (carClass ?: 3).coerceIn(0, 6)
        val pi = (performanceIndex ?: 600).coerceIn(100, 999)
        val mass = 1_350.0 + (cls - 2) * 120.0 + (pi - 500) * 0.20
        return mass.coerceIn(850.0, 2_300.0)
    }

    private fun round2(value: Double): Double = round(value * 100.0) / 100.0
}
