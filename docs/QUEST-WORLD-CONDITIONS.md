# Мировые условия и цепочки Activity

Документ описывает исполняемый слой `ActivityEngine` и его подключение в `slices-session`.

## Условия

- `TALK_TO`: поддерживает `npcRace`, `npcArchetype`, `npcHasHiddenMotive`. NPC без сохранённого профиля профильное условие не проходит.
- `SCAN`: принимает `WorldEventOccurredEvent`; по умолчанию подходят `scan_completed` и `scanner_result`.
- `SURVIVE`: завершается после `ticks` от начала текущего шага.
- `ESCORT`: успех по прибытию или таймеру; гибель `targetId` ведёт на `failureNextStepId` или закрывает Activity без награды.
- `DEFEND`: успех после `ticks`, гибель цели обрабатывается как при сопровождении.

## Цепочки и повторы

`Reward.nextActivities` и `UNLOCK_ACTIVITY` запускают следующие Activity. `UNLOCK_FACILITY` ставит `facility_unlocked:<facilityId>`. `Activity.repeatCooldownTicks` ограничивает повторный приём.

## Мировые события

`PUBLISH_EVENT` публикует только `WorldEventOccurredEvent`.

## Проверка

Перед релизом необходимо запустить тесты `:activity-engine` и компиляцию `:slices-session`.
