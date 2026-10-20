package org.oncraft.activity.model

/**
 * TD-21: тип условия Step. Поля в Condition — опциональные,
 * используются в зависимости от type.
 */
enum class ConditionType {
    TALK_TO,   // поговорить с NPC (npcId, dialogueId)
    KILL,      // убить N кораблей (factionId, count)
    VISIT,     // посетить (systemId, planetId, facilityId)
    DELIVER,   // доставить предмет (itemId, count, facilityId)
    WAIT,      // подождать (ticks)
    CHOICE,    // выбор игрока (в Condition — только type)
    FLAG_NOT_SET, // пропуск шага, если flag уже установлен (flag)
}
