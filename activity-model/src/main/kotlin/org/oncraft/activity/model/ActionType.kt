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
    NO_SLEEP,        // threshold (default 40)
    // ACTIVITY Фаза 2: явный переход на следующий день.
    //
    // До этого день менялся только потому, что id шага содержал `_morning`:
    // переименование шага в контенте молча ломало симуляцию ботов (ночь
    // переставала считаться). Теперь день — данные: действие в шаге, а не
    // соглашение об именах. `_morning` остаётся fallback для старых активностей.
    ADVANCE_DAY,     // toDay (null = текущий + 1)
    // ACTIVITY Фаза 5: seeded-ролл в questStats (15 из 20 квестов SR2).
    //
    // Детерминизм — требование реплея: seed считается хешем от
    // (questId, stepId, rollId), а не последовательным вызовом Random.
    // Иначе порядок вычисления действий влиял бы на результат.
    ROLL_RANDOM,     // statId, rollMin, rollMax, rollId
}
