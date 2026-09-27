# TD-21 — Quests as Activities (единая механика заданий)

**Статус:** OPEN
**Приоритет:** средний
**Оценка:** 1-2 дня
**Когда:** после аппа (TD-6b, TD-6c, TD-38-49)

## Проблема

Сейчас в проекте **две параллельные системы заданий**:

| | Missions (.json) | Quests (.qm/.qmm) |
|---|---|---|
| Accept | есть | нет |
| Список активных | есть | нет |
| Прогресс в HUD | есть | нет |
| Objectives | visit_* | локации |
| Turn in | есть | нет |
| Награда | есть | нет |
| Полёт | реальный | текстовый |

Игрок видит **три кнопки** (Missions / Contracts / Quests) и не понимает разницу. Плюс Quests ощущаются как «болтавня», потому что нет механики взятия/прогресса/награды.

## Цель

Объединить в **единую механику Activities**:

- Любое задание (mission/quest/lore) **можно взять** (accept).
- Попадает в **общий список активных**.
- Прогресс видно в **HUD**.
- На завершении — **награда** (credits/items/reputation).
- Разделение по типу: **Работа / История / Сюжет** — визуальный тег, не отдельная механика.

## Реализация (черновик)

### 1. Модель: `Quest` получает `reward`

В `:quest-model`:
data class Quest(
...
val reward: QuestReward? = null, // новый
val lore: Boolean = false, // сюжет vs история
)

data class QuestReward(
val credits: Long = 0,
val items: List<String> = emptyList(),
val reputation: Map<String, Int> = emptyMap()
)

text

Формат `.qmm` дополняется секцией:
```json
"reward": {
  "credits": 800,
  "items": [],
  "reputation": { "federation": 20 }
}
Backward-compatible: старые .qmm без reward работают.

2. Quest становится "принимаемым"
Сейчас: клик по quest → сразу Screen.Quest(...) → старт.

Нужно: клик → Screen.TaskDetail(...) → Accept / Отмена.

После accept:

QuestEngine.start(fileName).

QuestState сохраняется в PlayerState (персистентность!).

Quest попадает в общий список активных.

3. Единый "Activity" в UI
ActivityType enum:

WORK — Mission с repeatable = true.

LORE — Mission с lore = true.

STORY_MISSION — Mission с isStory = true.

STORY_QUEST — Quest .qmm.

Activity sealed interface:

Activity.Mission(Mission)

Activity.Quest(QuestMeta)

Оба имеют: id, title, description, reward, type.

4. Единый HUD
Сейчас HUD показывает только активные missions. Должен показывать и quests:

Прогресс missions — objectives.

Прогресс quests — «локация X из Y» (можно считать по visitedLocationIds).

5. Единый Turn-in
Сейчас turn-in только у Missions (кнопка в FacilityScreen).

Quest с terminal=true должен сам выдавать награду через TransitionExecutor, а не через FacilityScreen.

Проблема: TransitionExecutor.execute() работает с QuestState, не имеет доступа к playerEngine. Нужен bridge:

Либо QuestEngine после completed-state вызывает eventBus.publish(QuestCompletedEvent(reward=...)).

Подписчик в :app выдаёт награду через playerEngine.

Это правильный путь — EventBus уже используется для репутации.

6. Миграция контента
lost_cargo.qmm — добавить reward.

shadow_over_jupiter.qmm — добавить reward.

Все 3 старые mission (bounty/delivery/patrol) — оставить как Work.

Удалить или переделать find_brother.json (ссылался на несуществующий dark_forest).

Риски
PlayerState не хранит quest state. Сейчас QuestEngine.currentState — in-memory. После save/load квесты теряются. Надо:

Добавить activeQuests: Map<String, QuestState> в PlayerState.

Save-секция для квестов (QuestSaveSection уже есть — расширить).

Screen.Quest — screen-based. Каждый квест = отдельный экран. При переделке в Activity придётся переделывать навигацию.

EventBus для наград. Добавляет связанность. Альтернатива — QuestEngine.rewardCallback.

Что НЕ в этом TD
Мультиплеер (TD-35).

Процедурная генерация квестов.

LLM (Director).

Порядок
Модель: QuestReward + lore + save секция (0.5 дня).

Принятие quests: Screen.TaskDetail + accept flow (0.5 дня).

Единый Activity UI: TasksScreen rework (0.5 дня).

HUD + Turn-in для quests (0.5 дня).

Миграция контента (0.5 дня).

Итого: 2-3 дня.

text

## После рефакторинга (короткий TD-22-notes)

**Второй TD — что делать со старыми миссиями.**
Файл: docs/TD-22-content-cleanup.md (создать)