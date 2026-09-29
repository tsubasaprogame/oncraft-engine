package org.oncraft.event.model

/**
 * Category of an event. Used for filtering subscribers.
 */
enum class EventType {
    QUEST,
    PLAYER,
    GALAXY,
    COMBAT,
    ACTIVITY,
    UI,
    MOVEMENT,
    DIALOGUE,
    WORLD,
    SYSTEM,
    CUSTOM
}
