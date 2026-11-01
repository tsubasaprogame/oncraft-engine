# OnCraft — Разбивка работ: квесты по фазам

Перенесено из `ROADMAP.md` §5. **Источник правды по активности —
[`ACTIVITY-ROADMAP.md`](ACTIVITY-ROADMAP.md)** (фазы 0–7, panel registry,
`imageId`, `linked-write`). Здесь — сводка и детали для планирования.

При любом расхождении прав ACTIVITY-ROADMAP.

---

## 1. Сводка фаз

| Фаза | Дней | Milestone | Что нового |
|---|---|---|---|
| 0. Стабилизация | 1–2 | мерж v0.14.2 | TD-140, TD-216, TD-217, TD-213 |
| 1. Каталог KSP | 2–3 | — | panelTypes, viewTypes, itemSources, @ImageRef |
| 2. Дни — данные | 2 | M2 | ADVANCE_DAY, NO_SLEEP, ночной лор |
| 3. Финалы — данные | 3 | M3 | condition tree, FinaleResolver generic |
| 4a. Panel Registry + ItemSource + ViewSwitcher | 4–5 | — | панели, табы, инвентарь, imageId в шаге |
| 4b. SOLO/GROUP | 4–5 | M4 | Participant, TeamState, variants |
| 5. Сеть MVP | 5–7 | M5 | host-authoritative, seq, AutoCloseable |
| 6. LLM + voices/NPC | 6–8 | M6 | кэш, bible, npcRef, imageId из манифеста |
| 7. linked-write | 4–5 | M7 | транзакции, идемпотентность, кооп-награда |
| **Итого** | **31–40** | | |

После Фазы 3 (~8 дней) — «финалы без кода».
После 4a (~13 дней) — «панели/табы/инвентарь/картинки из JSON».

> **Вне 1.0:** фазы 4a–7 (см. [`RELEASE-SCOPE.md`](RELEASE-SCOPE.md) §3).

---

## 2. Ключевые решения

**ViewSwitcher — в 4a, а не после.** Панель-контейнер с табами: ChatView,
ImageView, MapView, TerminalView. Незарегистрированный ViewType → ошибка
валидатора. ImageView читает `currentStep.imageId` → `content/images/manifest.json` → путь.

**imageId живёт в шаге, не в панели.** Панель декларирует тип, шаг — картинку.
Merging через `variants` работает как для `sceneText`/`choices`.
Fallback: `content/images/quests/{questId}/default.png` или placeholder.
Отсутствие файла → ошибка валидатора при сборке контента.

**linked-write — Фаза 7, после сети.** Без `Participant`+`TeamState` (4b) и сети (5)
кооп-семантика не решается. Каждый `PlayerEngine` отдельный, транзакции требуют
seq и snapshot (5). PendingRewards — при загрузке: player → ship → quest.

---

## 3. Глобальные инварианты квестов

- Не выдумывать поля/классы. Сверить сигнатуру по коду.
- Иммутабельные состояния. `ActiveActivity` и `PlayerState` — в одном update.
- `PlayerState.flags` — глобальные. Локальные — в `questStats`.
- `FinaleResolver` — чистый, без UI.
- Новое поле в сериализуемом классе → default value. `@get:JsonIgnore` на computed.
- После правки data-класса: `./gradlew test --rerun-tasks`.
- 1 баг = 1 коммит.
- Подписки/сетевые ресурсы — `AutoCloseable`.
- LLM пишет JSON против каталога, НЕ Kotlin.
- Логика квеста НЕ подписана на EventBus. EventBus — только UI-нотификации.
- `PanelType`/`ViewType` — закрытые sealed-иерархии в коде, НЕ сериализуются из JSON.
- ImageView без `config.imageId`. Читает `currentStep.imageId` → `manifest.json`.

---

## 4. Детали по фазам

**Фаза 0** — TD-140 (init `questStats`), TD-216 (ChatMessage формат),
TD-217 (окно 40), TD-213 (1500 мс в настройки). ✅ закрыта.

**Фаза 1 (KSP)** — `object Flags` (константы), аннотации (`@PrimitiveDoc`,
`@Range`, `@StatRef`, `@FlagRef`, `@ItemRef`, `@ImageRef`), модули
`(:primitive-annotation — чистая аннотация, без тестов;
 :primitive-catalog — PrimitiveEntry + тесты;
 :primitive-catalog-ksp — KSP-процессор)`,
генерация `primitives.json`, diff-тест, read-set `FinaleResolver`.

**Фаза 2** — `ADVANCE_DAY` примитив, `NO_SLEEP` читает порог из stats,
миграция `corelib.json` (d0..d5 → граф с `ADVANCE_DAY`), ночной лор по day/seed.

**Фаза 3** — `Condition` sealed (`FlagSet`, `FlagNotSet`, `StatAbove`, `StatBetween`,
`And`, `Or`, `Not`, `RandomChance`, `StepVisited`, `ItemHeld`), `FinaleSpec` в JSON,
Generic `FinaleResolver` (priority desc, first true), `RandomChance` seeded,
тест паритета SOLO==GROUP(1).

**Фаза 4a** — `ItemSource` + `QuestInventory` + `LinkedInventory` (read-only),
Query/Command примитивы (`CHECK_ITEM`, `GRANT_QUEST_ITEM`), `PanelType`/`ViewType`
реестры, `quest-screen.json`, ViewSwitcher, ImageView, MapView,
EventBus `QuestItemGrantedEvent` (только UI), валидатор.

**Фаза 4b** — `Participant` sealed (Bot/Player), `SocialSessionOrchestrator` на
`List<Participant>`, `TeamState` (flags, aggregates), `participantStats` migration,
inline `variants`, `FinaleResolver.mode` SOLO|GROUP.

**Фаза 5** — `RoomSession` (комнаты, host election, seq, snapshot, `AutoCloseable`),
NetworkClient/NetworkServer, `StepChanged(seq, nextStepId)`, ChatMessage по WS,
`WitnessResolver` по stepId, LLM-кэш на хосте.

**Фаза 6** — Кэш на хосте (ключ: questId, stepId, day, seed), voices JSON,
`npcRef` → голос с fallback, контракт LLM-выхода, `:content-validator`,
граф-валидатор достижимости.

**Фаза 7** — `GRANT_SHIP_MODULE`, `REMOVE_SHIP_MODULE`, `GRANT_PLAYER_ITEM`,
`REMOVE_PLAYER_ITEM`, `GRANT_CREDITS`. Transaction log (`questStats["transactions"]`),
idempotent по (stepId, transactionId), атомарность под mutex, откат при reset,
кооп `target` participantId|`"team"`, PendingRewards при загрузке.

---

## 5. Отложенные фичи (после Фазы 7)

| TD | Название | Зависимости |
|---|---|---|
| TD-225 | Универсальный терминал (`MessageType` в ChatMessage) | TD-216 |
| TD-226 | UI Themes (шкурки и кастомизация) | Фаза 4a, TD-213 |
| TD-227 | Сетевой чат игроков в ChatLog | Фаза 5, TD-225 |
| TD-228 | Бортовой компьютер (LLM) через ChatLog | Фаза 6, TD-225 |

**TD-225** — `ChatMessage.type: MessageType { CHAT, COMBAT, SYSTEM, NARRATIVE }`.
`ChatLog` рендерит только CHAT (пузыри). COMBAT — моноширинный красный текст,
SYSTEM — по центру серым. Переиспользовать `ChatLog` для боевого лога и сетевого чата.

**TD-226** — `data class UiTheme` (backgroundColor, bubbleColors, fontFamily,
typewriterSpeedMs). `CompositionLocal` (`LocalUiTheme`). Темы в
`content/ui/themes/*.json` — мододелы добавляют шкурки без перекомпиляции.

**TD-227** — Кооп-чат: игрок пишет → `ChatMessage(author=PLAYER, senderId="player_1")`
→ WebSocket → все в комнате → `ChatLog`. Выравнивание PLAYER — слева, BOT — справа.

**TD-228** — Панель «Связь с ИИ» (через ViewSwitcher). Ввод игрока → промт в LLM
→ ответ в `ChatMessage(author=NARRATOR, type=CHAT)` → `ChatLog`.

