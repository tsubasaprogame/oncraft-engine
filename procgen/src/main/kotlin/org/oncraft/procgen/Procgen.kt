package org.oncraft.procgen

/**
 * Version of the procgen generation contract.
 *
 * Persist this value together with a dungeon [DungeonConfig] (or any other generator input) when
 * the generated output must be reproducible after an upgrade. A change to the RNG algorithm,
 * stream/fork derivation, collection order, weighted selection or dungeon placement invalidates
 * previous snapshots and requires incrementing [VERSION].
 */
object Procgen {
    const val VERSION: Int = 1
}
