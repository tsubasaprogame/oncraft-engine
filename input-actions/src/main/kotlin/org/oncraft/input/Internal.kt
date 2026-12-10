package org.oncraft.input

import java.util.Collections

internal fun <T> immutableList(values: Collection<T>): List<T> =
    Collections.unmodifiableList(ArrayList(values))

internal fun <K, V> immutableMap(values: Map<K, V>): Map<K, V> =
    Collections.unmodifiableMap(LinkedHashMap(values))

internal fun <T> immutableSet(values: Collection<T>): Set<T> =
    Collections.unmodifiableSet(LinkedHashSet(values))

/** Clamps to the canonical `-1..1` range and folds `-0.0` into `0.0` for stable diagnostics. */
internal fun clampUnit(value: Float): Float {
    val clamped = value.coerceIn(-1f, 1f)
    return if (clamped == 0f) 0f else clamped
}

/**
 * Rescales an absolute axis value outside [deadZone] so that the dead zone edge maps to `0` and
 * full deflection maps to `1`:
 *
 * ```text
 * |x| <= dz        -> 0
 * |x| >  dz        -> sign(x) * (|x| - dz) / (1 - dz)
 * ```
 */
internal fun applyDeadZone(value: Float, deadZone: Float): Float {
    if (deadZone == 0f) return clampUnit(value)
    val magnitude = kotlin.math.abs(value)
    if (magnitude <= deadZone) return 0f
    val rescaled = (magnitude - deadZone) / (1f - deadZone)
    return clampUnit(if (value < 0f) -rescaled else rescaled)
}
