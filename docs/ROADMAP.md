# OnCraft — Roadmap

Дата: 2026-10-25
Версия: v16.0

> **Что читать первым:** [`RELEASE-SCOPE.md`](RELEASE-SCOPE.md) — что значит «игра готова»,
> контентный минимум, что вне 1.0, milestone **Playable Slice**.
>
> **Этот файл — только «что делать сейчас и дальше».** Статусы — в
> [`TD-REGISTRY.md`](TD-REGISTRY.md). История — в [`HISTORY.md`](HISTORY.md).
> Уроки и ловушки — в [`LESSONS.md`](LESSONS.md). Разбивка квестов по фазам —
> в [`WORK-BREAKDOWN.md`](WORK-BREAKDOWN.md).

---

## 1. Где мы сейчас

**Работает:**

- **Архитектура:** 7 slices (core → content → registry → domain → player → session → root),
  immutable data classes, 58 Gradle-модулей
- **Activity-квесты:** corelib (5 дней, 33 шага, 7 финалов) + 8 других activity
- **Статы:** d20 (crits 19–20, fails 1–2), burnout (max 200)
- **Социалка:** help, lie, steal, silent, witness + 3 бота
- **Галактика:** 6 систем, маршруты, топливо, прыжки, автопилот
- **Полёт:** 2D, FlightEngine, инерция, TimeScale, WorldPhase
- **Бой:** фазовая машина, per-weapon targeting, энергия модулей, DoT,
  очередь залпа по инициативе, конвейер урона (щит % → сопротивление → броня)
- **NPC:** Utility AI (considerations + веса ролей), ангары, репутация с затуханием,
  гиперпрыжки, LOD-симуляция вне активной системы
- **Маркет:** `MarketAccess` (тиры + репутация), корпуса, 5 hull-офферов
- **UI:** тема `OnCraftTheme`, магазин с 3D-голограммами на `Wire3D`,
  LOD + куллинг + F3-оверлей, спрайт-анимации, крен, обломки
- **Save/Load, i18n (10 языков), AudioEngine**

**Не сделано:**

- **Effect-слой:** TD-108a/c (баффы, ауры, комбо) — только DoT
- **PIERCE/SPLASH/CHAIN:** TD-109b
- **Экономика:** dynamic pricing, used goods, restock
- **Co-op:** только интерфейсы, сетевого кода нет
- **Контент:** 6 систем — это демо-объём; нужно 10–12

**Тесты:** 2058, 0 падений.

---

## 2. Ближний план — Playable Slice

> Полная таблица с оценками — [`RELEASE-SCOPE.md`](RELEASE-SCOPE.md) §4.1.
> Все 8 пунктов закрыты. Ниже — что осталось до playtest.

| # | Что | Почему |
|---|---|---|
| 1 | **Playtest ×3** — незнакомые люди, записанные впечатления | Решение о приоритетах, а не галочка |
| 2 | Полировка петли по итогам playtest | Что реально мешает играть |
| 3 | Контент до минимума §2 RELEASE-SCOPE | 10–12 систем, 20–25 activity, 45–55 модулей |

**Вне Playable Slice** (см. [`RELEASE-SCOPE.md`](RELEASE-SCOPE.md) §3):
`INVENTORY` шаг 4 (эффекты) и 5 (способности); `ACTIVITY` фазы 4a–7;
`LIVING-WORLD` фазы 2–6.

---

## 3. Средний план — после Playable Slice

| Блок | Что | В 1.0 |
|---|---|---|
| **A** | Living World MVP — LOD, события, лента | только фазы 0–1 |
| **B** | Бой — effect-слой, PIERCE/SPLASH/CHAIN | шаги 0–4 |
| **C** | Экономика — dynamic pricing, used goods | только Ф3a (сделано) |

Детали — в [`LIVING-WORLD-ROADMAP.md`](LIVING-WORLD-ROADMAP.md),
[`COMBAT-ROADMAP.md`](COMBAT-ROADMAP.md), [`TD-22-f3-economy-design.md`](TD-22-f3-economy-design.md).

---

## 4. Открытые вопросы

- Деление награды за групповые миссии — правило TBD.
- Мировые миссии: если A принял, B нет — эффект для кого?
- News log — точный формат, что показывать, где (бар/станция/борт).
- Карта активности на galaxy map — визуализация состояния мира.
- Save migration: `world.json` новый, `player.json` без изменений.

---

## 5. Правила

1. **Глубина > количество.** 8–10 проработанных систем лучше 100 пустых.
2. **Перед «давайте добавим ещё систему» — открыть [`RELEASE-SCOPE.md`](RELEASE-SCOPE.md) §3**
   и проверить, входит ли она в 1.0.
3. **Playtest после каждого блока** — обязательно.
4. **1 баг = 1 коммит.** Перед коммитом — `git status --short`.
5. **Не верить статусу в документе** — проверить кодом (`grep`, `./gradlew test`).
   Единственный источник статусов — [`TD-REGISTRY.md`](TD-REGISTRY.md).
6. **После правки data-класса:** `./gradlew test --rerun-tasks`.
7. **Не резать блоки построчно через PowerShell** — только `edit_file`.

---

## Как пользоваться

- Этот файл — план, не история. Что сделано — в [`HISTORY.md`](HISTORY.md).
- Обновлять при смене приоритетов, а не после каждой задачи.
- Не пытаться закрыть всё сразу — идти по порядку.
