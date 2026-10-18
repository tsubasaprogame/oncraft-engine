# TD-50 — Blueprint Composition (Celestial + System)

> **Статус (ревизия 2026-10-18):** НЕ НАЧАТ — `BlueprintComposition` — 0 вхождений в коде; blueprint'ы плоские.

**Статус:** design note, реализация не начата.
**Оценка:** L1 — 1-1.5 дня; L2 — 2-3 дня; L3 — 3-5 дней. Итого 7-10 дней.
**Приоритет:** L1 — после fun-check; L2/L3 — по мере роста контента.
**Связано:** TD-8 (модули), TD-19 (слоты), TD-20.0h (AssetRef celestial),
TD-36 (UI Blueprint), TD-21 (quests-as-activities).

---

## 0. TL;DR

Системы уже в JSON. Задача — добавить три уровня композиции поверх существующего:

| Уровень | Что даёт | Оценка |
|---|---|---|
| **L1** Per-field AssetRef | Хардкод из Main.kt/SystemMapView уходит в JSON. Defaults[type] работают для ambient, surface, glow, clouds, hitRadius. | 1-1.5 дня |
| **L2** CelestialBlueprint | Планета = 5 строк + template-ссылка. Моддер не копипастит 30 полей. | 2-3 дня |
| **L3** SystemBlueprint | Система собирается из шаблонов. 20 строк на систему. | 3-5 дней |
| **L4** Procedural / LLM | Генератор «сделай 6 планет, 2 обитаемых, 1 газовый гигант». Отдельный design note. | TBD |

L1 даёт 80% пользы за 15% времени. L2/L3 — по мере контента.

---

## 1. Проблема

- **Хардкод в коде.** `<id>_ambient.mp3` в Main.kt, `radius*0.52` в SystemSession,
  `HABITABLE → clouds.png` в SystemMapView. Каждая новая фича — +1 хардкод.
- **Дублирование.** 6 планет в `sol.json` — 6 раз похожие поля. 20 систем →
  120 планет → каша.
- **Моддер не может.** «Дай мне 20 планет как Земля, но пустынные» — сейчас
  только копипаст с правкой.
- **Художник не может.** «Поменяй ambient у всех HABITABLE» — надо править
  10 систем вручную.

---

## 2. Цель

| Роль | Хочет | Получит |
|---|---|---|
| Художник | Один JSON → все HABITABLE звучат по-новому | `defaults[planet:HABITABLE].ambient` |
| Моддер | Новая планета = 5 строк | `{ "template": "celestial/habitable", "id": "x" }` |
| Левел-дизайнер | Новая система = 20 строк | `{ "template": "system/single_star", "bodies": [...] }` |
| Разработчик | Новая фича = 0 строк кода | поле в defaults, не в Main.kt |

---

## 3. Три уровня

### L1 — Per-field AssetRef (Presentation)

Каждое celestial-поле, указывающее на ассет, становится `AssetRef`
с цепочкой fallback:

    {
      "id": "jupiter",
      "type": "GAS_GIANT",
      "image":    { "custom": "planets/jupiter.png" },
      "ambient":  { "custom": "audio/planets/jupiter_ambient.mp3" },
      "surface":  { "custom": "planets/surfaces/jupiter.png" },
      "glow":     { "color": "#FFCE93D8", "factor": 1.3 },
      "clouds":   { "asset": "planets/clouds.png", "rotation": 0.001 },
      "hitRadiusFactor": 0.52
    }

Все поля nullable. Не задал — берётся из defaults.

`AssetRegistry` расширяется категориями:

    image:planet, image:planet_surface, image:facility_bg
    audio:planet_ambient, audio:system_music
    glow:planet, clouds:planet

Defaults — в `content/blueprints/defaults/`:

    planet_habitable.json   → ambient, glow, clouds, surface
    planet_gas_giant.json   → glow (оранжевый), облака потолще
    moon.json               → ambient = "inherit:parent"

**Что уходит из кода:**

- `Main.kt`: логика `<id>_ambient.mp3`, fallback на родителя — в JSON.
- `SystemMapView.kt`: `HABITABLE → clouds.png` — в defaults.
- `AssetLoader.kt`: конвенция `planets/surfaces/<id>.png` — в AssetRef.
- `SystemSession.canLand`: `radius * 0.52` — читает `hitRadiusFactor` из модели.

### L2 — CelestialBlueprint (Template)

Planet/Moon наследуется от шаблона:

    {
      "id": "earth",
      "template": "celestial/habitable",
      "name": "Earth",
      "radius": 35
    }

Шаблон `content/blueprints/celestial/habitable.json`:

    {
      "type": "HABITABLE",
      "radius": 30,
      "image":    { "default": "image:planet:HABITABLE" },
      "ambient":  { "default": "audio:planet_ambient:HABITABLE" },
      "surface":  { "default": "image:planet_surface:HABITABLE" },
      "glow":     { "color": "#6688FF", "factor": 1.4 },
      "clouds":   { "asset": "planets/clouds.png", "rotation": 0.001 },
      "hitRadiusFactor": 0.52
    }

Резолв: `instance → template → parent template → default[type] → null`.

Шаблон может наследоваться от шаблона:

    celestial/base → celestial/planet → celestial/habitable → (instance: earth)

**Что нужно в коде:**

- `CelestialBlueprintResolver` (по образцу `AssetRegistry`, но для всей структуры).
- `:blueprint-engine`: расширение `FileAssetDefaultsSource` до `FileBlueprintSource`.
- `:space-model`: `Planet`, `Moon` получают поле `template: String?`.

### L3 — SystemBlueprint (Composition)

Система собирается из шаблонов:

    {
      "id": "sol",
      "template": "system/single_star",
      "star":   { "template": "star/g_type", "id": "sol_star" },
      "bodies": [
        { "template": "celestial/earth_like", "id": "earth",
          "moons": [ { "template": "celestial/moon_small", "id": "luna" } ] },
        { "template": "celestial/red_dust",   "id": "mars" },
        { "template": "celestial/gas_giant",  "id": "jupiter",
          "moons": [
            { "template": "celestial/moon_volcanic", "id": "io" },
            { "template": "celestial/moon_icy",      "id": "europa" }
          ] }
      ],
      "jumpPoints": [
        { "template": "jump/standard", "targetSystemId": "alpha_centauri" }
      ]
    }

Шаблон системы задаёт: тип звезды, число орбит, spacing, дефолтные jump points.
Моддер дописывает конкретику.

**Что нужно:**

- `SystemBlueprintResolver`.
- Композиция списков: `moons` — append к template или replace? (см. §9).
- Наследование id — у instance свой id, у template — нет.

### L4 — Procedural / LLM (эскиз)

Правила-генераторы: «сделай мне 6 планет, 2 обитаемых, 1 газовый гигант,
1 asteroid belt». Строится поверх L3: генератор выдаёт JSON, который
резолвится существующим кодом. Отдельный design note.

---

## 4. Схема данных

    content/
    ├── systems/
    │   └── sol.json                    ← instance, может ссылаться на template
    ├── blueprints/
    │   ├── celestial/
    │   │   ├── habitable.json          ← L2 template
    │   │   ├── gas_giant.json
    │   │   └── moon_small.json
    │   ├── system/
    │   │   └── single_star.json        ← L3 template
    │   └── defaults/                   ← L1 defaults
    │       ├── planet_habitable.json
    │       ├── planet_gas_giant.json
    │       └── moon.json

**Ключевой инвариант:** шаблоны **не имеют собственного id в игровом мире**.
`"id": "earth"` — только у instance. Template — это набор значений по умолчанию,
не сущность.

---

## 5. Fallback chain

Сейчас (только `image`):

    custom → standard → default[type] → crash (resolve) / null (resolvePath)

Станет:

    instance field
      → instance.template field
      → template.parent chain
      → parent celestial (для лун)
      → default[type]
      → default[base] (planet / moon / star)
      → null

Резолвится **на этапе загрузки**, не при рендере. `Planet` в памяти — уже
с проставленными значениями. `Main.kt` / `SystemMapView` читают поля напрямую,
без fallback-логики.

Это важно: сейчас `resolvePath(ambient, "audio:planet_ambient", "audio:planet")`
вызывается в рантайме. После L1 — просто `planet.ambientPath: String?`.

---

## 6. Что blueprint, что код

| Слой | Blueprint (JSON) | Код (Kotlin) |
|---|---|---|
| Значения | ✅ цвета, пути, факторы | ❌ |
| Шаблоны | ✅ `celestial/habitable` | ❌ |
| Цепочки наследования | ✅ декларативно | ❌ |
| Формулы | ❌ | ✅ `dist ≤ r * factor` |
| Условия | ❌ | ✅ `if moon → parent` |
| Резолвер | ❌ | ✅ `BlueprintResolver` |
| Рендер | ❌ | ✅ Canvas |

**Правило:** blueprint описывает **что**; код — **как**.

---

## 7. Что НЕ blueprint'ить (пока)

- **Логику боя.** Это модель, не presentation.
- **Квесты.** Уже отдельная система (TD-21).
- **Состояния.** Save — stateful, blueprint — stateless.
- **Формулы.** Даже если они параметризованы — сами формулы в коде.
- **Логику fallback.** Blueprint даёт данные; resolver решает.
- **Facilities.** Отдельный жизненный цикл (появляются/исчезают).
  Отдельный TD.

---

## 8. MVP — что делать

**Phase 1 (L1) — после fun-check:**

- Расширить `AssetRegistry` категориями.
- Добавить 6 полей на `Planet`/`Moon`/`StarSystem`.
- Убрать хардкод из `Main.kt`, `SystemMapView.kt`, `AssetLoader.kt`.
- Defaults для всех типов.
- **НЕ templating.** Только fallback.

Оценка: 1-1.5 дня.

**Phase 2 (L2) — после того, как появится 3-я система с похожими планетами:**

- `CelestialBlueprintResolver`.
- Templates.
- Миграция 6 систем.

Оценка: 2-3 дня.

**Phase 3 (L3) — когда будет 10+ систем и/или моддеры:**

- System templates.
- Composition.

Оценка: 3-5 дней.

---

## 9. Открытые вопросы

1. **Multi-level наследование шаблонов** — цепочка или 1 уровень?
   Цепочка удобнее, но debug сложнее.
   Предложение: 1 уровень для L2, цепочка для L3.

2. **Списки (moons, facilities):** append или replace?
   Предложение: replace. Append сложнее и опаснее.

3. **Ссылки на id:** в template `$id` или отдельный синтаксис?
   Предложение: template не имеет id вообще, только instance.

4. **Override vs extend:** `"extends": "..."` или `"template": "..."`?
   Разница семантическая (наследование vs ссылка).
   Предложение: `template` — слабее, безопаснее.

5. **L4 — procedural / LLM:** правила-генераторы — куда вписывается?
   Предложение: отдельный слой над L3.

6. **Facilities:** могут появляться/исчезать — отдельный TD.
   Не смешивать с celestial.

7. **Порядок полей в JSON:** важен ли для человека (читаемость) или
   только для резолвера? Предложение: alphabetical, стабильно для diff'ов.

---

## 10. Связанные TD

- **TD-20.0h** — AssetRef для celestial (image). L1 расширяет этот механизм.
- **TD-36** — UI Blueprint. Общая идея: ядро — код, обёртка — blueprint.
- **TD-8 / TD-19** — модули и слоты. Тот же принцип шаблонов, применённый
  к кораблям.
- **TD-21** — quests-as-activities. Отдельная система, не пересекается.
- **TD-XX Facilities Blueprint** — отдельный TD (не написан).

---

*Design note. Реализация — после fun-check. Не коммитить без обновления
AI_CONTEXT.md (добавить TD-50 в §4).*
