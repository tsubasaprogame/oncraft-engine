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
}
