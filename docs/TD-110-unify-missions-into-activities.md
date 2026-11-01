# TD-110 — Unify missions into activities

> **Статус (ревизия 2026-10-18):** ЗАКРЫТ — `:mission-model`, `:mission-engine`, `parser-qm`, `parser-qmm`, `ui-cli` удалены; `DialogueValidator.kt:182` явно скипает `StartMission`. В документе стоит «open».

**Статус:** open
**Создан:** 2026-10-13 (был TD-110-mission-accept-hardening, переформулирован)
**Оценка:** 5-8 ч (3 фазы)
**Приоритет:** после TD-86 permanent

## Цель

Одна система квестов — **Activities** (TD-21, v7.0). Legacy Mission
(MissionEngine, MissionScreen, Screen.TaskMission/Screen.Missions) удалить
полностью — UI, движок, модель, save-поле, CLI-команды, dialogue-actions.

## Контекст

- Активная система: Activities. Единый цикл STATION/DIALOGUE/PLANET/EVENT.
- Legacy: Mission. Дублирует Activities через MissionEngine.
- Дубли в контенте: content/missions/{bounty_pirate,delivery_run,patrol_sol}.json
  имеют идентичные activities (те же id). Уже отфильтрованы в Main.kt:1754
  (`result.filter { it.id !in activityIds }`) — Screen.Missions всегда пуст.
- StartMission/CompleteMission живут в 7 модулях — не dead code.
- Quests (.qmm, Screen.Quest, :parser-qmm) — ОТДЕЛЬНАЯ система, в этом TD не трогаем.

## Точки в коде (recon 2026-10-13)

### UI (Main.kt, 1835 строк — править РУКАМИ в IntelliJ, не промтом)
| Строки | Что | Действие |
|--------|-----|----------|
| 308-311 | screen-условие (HUD visible?) | убрать `Screen.Missions` |
| 341-344 | screen-условие (дубль) | убрать `Screen.Missions` |
| 737-738 | onMissionsClick → navigateTo(Screen.TasksList) | оставить |
| 1353 | `is Screen.TasksList ->` | оставить |
| 1408 | navigateTo(Screen.Quest(...)) | оставить (quests отдельно) |
| 1411 | navigateTo(Screen.TaskMission(...)) | УДАЛИТЬ |
| 1414, 1423 | navigateTo(Screen.ActivityDetail(...)) | оставить |
| 1535-1562 | `is Screen.TaskMission ->` + MissionScreen #1 | УДАЛИТЬ блок |
| 1565 | `is Screen.ActivityDetail ->` | оставить |
| 1614 | `is Screen.Quest ->` | оставить |
| 1708-1790 | `is Screen.Missions ->` + MissionScreen #2 | УДАЛИТЬ блок |
| 2040-2043 | список screen-types | убрать TaskMission + Missions |

### TasksScreen.kt
- Signature: убрать `storyMissions`, `loreMissions`, `workMissions`, `onMissionClick`.
- Строка 30 (KDoc): обновить описание.
- Строка 64: упростить счётчик `quests.size + activeActivities.size`.
- Строки 73, 193: условия empty/isNotEmpty.
- Оставить: `quests`, `activeActivities`, `onQuestClick`, `onActivityClick`,
  `onActivityTrackToggle`, `onActivityView`, `onBack`.

### Screen.kt (nav)
- Удалить `data class TaskMission(...)`.
- Удалить `data object Missions` (или `data class`, что там).

### MissionScreen.kt
- Удалить файл полностью.

### Content
- Удалить `content/missions/bounty_pirate.json`.
- Удалить `content/missions/delivery_run.json`.
- Удалить `content/missions/patrol_sol.json`.
- Удалить пустую папку `content/missions/`.
- Проверить `content/templates/` — нет ли ссылок на missions.

### Dialogue (StartMission / CompleteMission)
| Файл | Строки | Действие |
|------|--------|----------|
| dialogue-model/DialogueAction.kt | 16-17 | убрать Jackson subtypes |
| dialogue-model/DialogueAction.kt | 55, 59 | удалить data class StartMission/CompleteMission |
| slices-player/PlayerDialogueActionApplier.kt | 39-43 | удалить ветки или перевести на ActivitySlices |
| content-validator/DialogueValidator.kt | 181, 196 | удалить проверки |
| ui-cli/QuestCli.kt | 1426, 1448 | удалить handleXxx |
| ui-cli/QuestCli.kt | 308 | убрать Command.CompleteMission |
| ui-cli/Command.kt | 60 | удалить data class CompleteMission |
| ui-cli/CommandParser.kt | 132 | убрать парсинг |
| dialogue-engine/.../DialogueEngineIntegrationTest.kt | 29, 77 | обновить тесты |
| dialogue-model/.../DialogueActionTest.kt | 23, 26 | обновить тесты |
| content-validator/.../DialogueValidatorTest.kt | 204, 280 | обновить тесты |

**Решение:** StartMission/CompleteMission удалить, т.к. content/dialogues/*.json
их не использует (git grep по JSON пуст). Если понадобятся — есть
StartActivity/CompleteActivity.

### Engine + model + save
- Удалить модуль `:mission-model`.
- Удалить модуль `:mission-engine`.
- Удалить `:slices-domain.DomainSlices.missionEngine`.
- `PlayerState.missionLog` → мигрировать в `activities.completed`.
- SaveMigrator: v1 → v2 (или следующий формат) — конвертация missionLog.
- Обновить AI_CONTEXT, ARCHITECTURE.md, AGENTS.md.

## Порядок работ (3 коммита)

### Фаза 1 — UI + content (безопасно, 2-3 ч)
Цель: Activities — единственная поверхность. Engine жив, но недоступен.
1. Удалить MissionScreen.kt + Screen.TaskMission + Screen.Missions.
2. Main.kt: вычистить все строки из таблицы.
3. TasksScreen.kt: убрать story/lore/work поля и onMissionClick.
4. Content: удалить content/missions/*.json.
5. Compile + smoke test.
Коммит: `refactor: remove legacy Mission UI, Activities is the only surface`

### Фаза 2 — DialogueAction + CLI (2-3 ч)
Цель: StartMission/CompleteMission больше нет.
1. dialogue-model: убрать enum-значения + Jackson subtypes.
2. PlayerDialogueActionApplier: убрать ветки.
3. DialogueValidator: убрать проверки.
4. QuestCli + Command + CommandParser: убрать complete mission.
5. Тесты: обновить или удалить.
Коммит: `refactor: remove StartMission/CompleteMission dialogue actions`

### Фаза 3 — Engine + save (1-2 ч)
Цель: MissionEngine больше нет.
1. Save миграция: missionLog → activities.completed.
2. Удалить :mission-model, :mission-engine.
3. Удалить :slices-domain.missionEngine.
4. Обновить docs (AI_CONTEXT, ARCHITECTURE, AGENTS).
Коммит: `refactor: remove MissionEngine and mission-model`

## Риски

- Main.kt 1835 строк — правки руками в IDE, никакого промта.
- Save игрока содержит missionLog — миграция обязательна ДО удаления модели.
  Иначе load сломается.
- TasksScreen — переиспользовать существующие i18n-ключи, не создавать новые.
- После удаления Screen.TaskMission/Missions — проверить, что нет
  ORPHANED навигаций (returnTo, navHistory, backstack).
- Проверить `content/templates/` — упоминает ли missions.

## Что НЕ входит

- Quests (.qmm) — отдельный TD-111.
- :parser-qm (старый формат .qm) — отдельный TD-112.
- Миграция контента: 3 mission JSON просто удаляются, дубли Activities уже есть.

## Проверка после каждой фазы

```powershell
.\gradlew.bat :ui-desktop:compileKotlin
.\gradlew.bat :app:installDist
.\gradlew.bat test
GUI smoke-test: запустить, проверить кнопку Задания в HUD, TasksScreen
(только Quests + Activities), клик по activity, accept.
```
