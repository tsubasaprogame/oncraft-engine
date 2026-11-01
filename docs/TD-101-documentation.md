# TD-101: Документация для моддеров

> **Статус (ревизия 2026-10-18):** ФИЧА НА БУДУЩЕЕ — сознательно после анонса; `docs/modding/` уже есть, но полная программа моддеров — нет.

**Приоритет:** 🟡 (после анонса)
**Оценка:** 1-2 недели

## Суть

1 страница «hello world». 10 страниц API. 5 видео.

Люди не уходят после первого часа.

## Решение

### Структура документации

```
docs/modding/
  ├── 01-hello-world.md          # Создание первого квеста
  ├── 02-ship-blueprint.md       # Создание корабля
  ├── 03-module-blueprint.md     # Создание модуля
  ├── 04-quest-template.md       # Шаблон квеста
  ├── 05-star-system.md          # Создание системы
  ├── 06-dialogue.md             # Диалоги NPC
  ├── 07-activities.md           # Activities (квесты)
  ├── 08-triggers.md             # Trigger system
  ├── 09-packaging.md            # Упаковка в пакет (.pkg)
  ├── 10-testing.md              # Тестирование контента
  ├── api/
  │   ├── data-models.md         # Описание всех data class
  │   ├── json-schema.md         # JSON schema reference
  │   └── field-guide.md         # Справочник полей
  └── videos/
      ├── 01-create-quest.mp4    # Создание квеста (5 мин)
      ├── 02-create-ship.mp4     # Создание корабля (8 мин)
      ├── 03-create-system.mp4   # Создание системы (10 мин)
      ├── 04-dialogue-system.mp4 # Диалоги (7 мин)
      └── 05-publishing.mp4      # Публикация контента (5 мин)
```

### 01-hello-world.md

```markdown
# Hello World: Ваш первый квест

## Шаг 1: Создайте файл

Создайте `content/custom/quests/hello_quest.json`:

```json
{
  "id": "hello_quest",
  "name": "Привет, мир!",
  "description": "Первый квест",
  "source": "custom",
  "steps": [
    {
      "type": "TALK_TO",
      "target": "npc_hub",
      "description": "Поговорите с NPC на хаб-станции"
    },
    {
      "type": "GIVE_CREDITS",
      "amount": 100,
      "description": "Получите 100 кредитов"
    }
  ]
}
```

## Шаг 2: Запустите игру

```bash
gradlew :app:run
```

## Шаг 3: Проверьте в игре

Откройте TasksList → ваш квест должен появиться.
```

### 02-ship-blueprint.md

```markdown
# Создание корабля

## Базовый шаблон

```json
{
  "id": "my_ship",
  "name": "Мой корабль",
  "hullHp": 200,
  "shieldHp": 100,
  "speed": 150,
  "maxSlots": 5,
  "slots": [
    {"type": "HULL", "locked": true},
    {"type": "COCKPIT", "locked": true},
    {"type": "ENGINE", "moduleId": "engine_mk1"},
    {"type": "WEAPON", "moduleId": "laser_mk1"},
    {"type": "SHIELD", "moduleId": "shield_mk1"}
  ]
}
```

## Поля

| Поле | Тип | Описание |
|---|---|---|
| id | String | Уникальный ID |
| name | String | Имя корабля |
| hullHp | Int | Прочность корпуса |
| shieldHp | Int | Прочность щитов |
| speed | Int | Скорость |
| maxSlots | Int | Максимум слотов |
| slots | Slot[] | Конфигурация слотов |
```

### API reference

```markdown
# API Reference: Data Models

## Quest

| Поле | Тип | Обязательное | Описание |
|---|---|---|---|
| id | String | да | Уникальный ID |
| name | String | да | Имя квеста |
| description | String | да | Описание |
| source | String | да | Источник: story, work, history |
| steps | Step[] | да | Шаги квеста |
| rewards | QuestRewards | нет | Награды |

## Step

| Поле | Тип | Обязательное | Описание |
|---|---|---|---|
| type | String | да | Тип: TALK_TO, KILL, VISIT, WAIT, DELIVER |
| target | String | условие | Целевой ID |
| description | String | да | Описание шага |

## Reward

| Поле | Тип | Обязательное | Описание |
|---|---|---|---|
| credits | Int | нет | Кредиты |
| items | ItemReward[] | нет | Предметы |
| reputation | ReputationReward[] | нет | Репутация |
```

### Видео-гайды

```markdown
# Видео-гайды

## 01: Создание квеста (5 мин)
- Что такое квест
- Структура JSON
- Создание первого квеста
- Тестирование

## 02: Создание корабля (8 мин)
- Структура ShipBlueprint
- Слоты и модули
- Баланс характеристик
- Тестирование в игре

## 03: Создание системы (10 мин)
- Структура StarSystem
- Планеты и маршруты
- NPC спавн
- Интеграция с галактикой

## 04: Диалоговая система (7 мин)
- Структура Dialogue
- Диалоговые действия
- Цепочки диалогов
- Интеграция с квестами

## 05: Публикация контента (5 мин)
- Упаковка в .pkg
- Тестирование импорта
- Публикация на Workshop
```

## Файлы

- `docs/modding/01-hello-world.md`
- `docs/modding/02-ship-blueprint.md`
- `docs/modding/03-module-blueprint.md`
- `docs/modding/04-quest-template.md`
- `docs/modding/05-star-system.md`
- `docs/modding/06-dialogue.md`
- `docs/modding/07-activities.md`
- `docs/modding/08-triggers.md`
- `docs/modding/09-packaging.md`
- `docs/modding/10-testing.md`
- `docs/modding/api/data-models.md`
- `docs/modding/api/json-schema.md`
- `docs/modding/api/field-guide.md`
- `docs/TD-101-documentation.md`
