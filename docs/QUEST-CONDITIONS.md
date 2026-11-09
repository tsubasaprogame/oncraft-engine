# Игровые условия Activity

Документ описывает исполняемый контракт условий, а не только подписи целей в интерфейсе. Общая схема заданий находится в `QUESTS.md`.

## WAIT: ожидание от входа в шаг

Шаг завершается на `TimeHourPassedEvent`, только если с момента входа именно в этот шаг прошло не меньше `ticks` тиков. При переходе на следующий шаг отсчёт начинается заново.

- `ticks: 0` сохраняет прежнее поведение.
- В старом сейве без `currentStepStartedAtTick` используется `startedAtTick` активности.
- Это игровое время, а не таймер реальных секунд.

## KILL: фракция, конкретная цель и убийца

- `targetId` сравнивается с `ShipKilledEvent.targetId`.
- `requirePlayerKill: true` требует `ShipKilledEvent.shooterId == playerId`.
- `factionId`, `targetId` и фильтр стрелка можно сочетать.
- По умолчанию `requirePlayerKill: false`.
- `count` задаёт количество засчитанных уничтожений.

## ObjectiveSpec не заменяет Condition

`ObjectiveSpec` объясняет игроку цель в интерфейсе. Выполнение определяет `Step.condition`.

## Проверка

```bash
./gradlew :activity-engine:test --tests org.oncraft.activity.engine.QuestConditionTargetingTest
```
