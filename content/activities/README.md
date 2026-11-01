# Activities

TD-21: Activity JSON. Один файл = одна Activity.

## Источники
- DIALOGUE — выдаётся в диалоге с NPC
- STATION  — на станции / facility
- PLANET   — при посадке на планету
- EVENT    — из мировых событий

## Типы шагов (ConditionType)
- TALK_TO  — поговорить с NPC (npcId, dialogueId)
- KILL     — убить N кораблей (factionId, count)
- VISIT    — посетить (systemId, planetId, facilityId)
- DELIVER  — доставить (itemId, count, facilityId)
- WAIT     — подождать (ticks)
- CHOICE   — выбор игрока (через choices)

## Пример см. smoke_test_1.json
