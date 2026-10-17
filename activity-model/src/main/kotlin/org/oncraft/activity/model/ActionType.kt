package org.oncraft.activity.model

/**
 * TD-21: тип Action при завершении Step.
 */
enum class ActionType {
    GIVE_CREDITS,    // amount
    GIVE_ITEM,       // itemId, count
    ADD_REPUTATION,  // factionId, delta
    UNLOCK_ACTIVITY, // activityId
    UNLOCK_FACILITY, // facilityId
    SET_FLAG,        // key, value
    PUBLISH_EVENT,   // eventType, payload
    // TD-22-quest-corelib: quest-stats внутри ActivityState.
    ADD_QUEST_STAT,  // key, amount (delta)
    SET_QUEST_MODE,  // value (mode name)
    ROLL_QUEST_MODE, // d20: 1..10 → "lies", 11..20 → "truth"
    // TD-120: stat-action (d20 roll * multiplier → questStats)
    STAT_ACTION,     // statId, multiplier
    // TD-121: resource actions (energy/burnout — без кубика)
    SET_RESOURCE,    // resourceId, value (жестко)
    ADD_RESOURCE,    // resourceId, amount (прибавка)
    // TD-123: no-sleep roll (stability check)
    NO_SLEEP         // threshold (default 40)
}
