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
    // ACTIVITY Фаза 5: сколько раз игрок входил в шаг (visitedStepId, visitedMin/Max).
    //
    // Счётчик живёт в `ActiveActivity.visitedCounts`, а не в `questStats`:
    // в questStats пишет и автор квеста — счётчик мог бы быть перетёрт.
    // Нужен для циклов и повторов (Борзухан, Лабиринт, Ксенолог).
    STEP_VISITED,
    // ACTIVITY Фаза 5 (TD-237): игрок физически в этой локации сейчас.
    //
    // `locationId` — строковый ключ из `Step.locationId` (`facility:<id>`),
    // резолвится в `:slices-registry`. Движок получает готовый предикат.
    CHECK_LOCATION,
}
