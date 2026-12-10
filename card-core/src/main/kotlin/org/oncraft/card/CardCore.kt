package org.oncraft.card

/**
 * Version of the card state contract.
 *
 * Card state is plain data (ids, definitions, instances, zone order and face-down flags) and does
 * not require a serialization framework. Persist this version next to any saved or replayed card
 * state. Increment it when instance-id allocation, zone ordering, shuffle/draw/reshuffle semantics,
 * event order or snapshot visibility rules change.
 */
object CardCore {
    const val VERSION: Int = 1
}
