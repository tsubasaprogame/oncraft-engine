package org.oncraft.activity.model

/** Тип условия завершения шага Activity. */
enum class ConditionType {
    TALK_TO,
    KILL,
    VISIT,
    DELIVER,
    WAIT,
    CHOICE,
    FLAG_NOT_SET,
    STEP_VISITED,
    CHECK_LOCATION,
    SCAN,
    SURVIVE,
    ESCORT,
    DEFEND,
}
