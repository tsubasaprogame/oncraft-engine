package org.oncraft.activity.model

/**
 * TD-21: откуда Activity приходит.
 */
enum class ActivitySource {
    DIALOGUE,   // диалог с NPC
    STATION,    // facility на планете
    PLANET,     // при заходе на планету
    EVENT,      // из мира (EventBus)
}
