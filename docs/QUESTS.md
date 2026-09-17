# Quests

## Формат .qm

Квесты хранятся в JSON-файлах с расширением `.qm`.

### Структура

```json
{
  "id": "example",
  "name": "Example Quest",
  "description": "A test quest",
  "locations": {
    "loc1": { ... },
    "loc2": { ... }
  }
}
```

### Location

```json
{
  "id": "loc1",
  "name": "Location Name",
  "description": "Description of the location",
  "exits": [
    {
      "id": "exit1",
      "text": "Go to loc2",
      "targetLocation": "loc2",
      "condition": "has_key == true",
      "actions": ["inc_hp"]
    }
  ]
}
```

### Поля Location

| Поле | Тип | Обязательный | Описание |
|------|-----|-------------|----------|
| `id` | String | Да | Уникальный ID локации |
| `name` | String | Да | Название локации |
| `description` | String | Да | Описание локации |
| `exits` | Exit[] | Да | Список выходов |

### Поля Exit

| Поле | Тип | Обязательный | Описание |
|------|-----|-------------|----------|
| `id` | String | Да | Уникальный ID выхода |
| `text` | String | Да | Текст для пользователя |
| `targetLocation` | String | Да | ID целевой локации |
| `condition` | String? | Нет | Условие (формула) |
| `actions` | String[] | Нет | Список действий |

## Условия (Conditions)

Условия — это выражения на языке формул.

### Доступные параметры

| Параметр | Тип | Описание |
|----------|-----|----------|
| `has_key` | Boolean | Есть ли ключ |
| `hp` | Int | Здоровье игрока |
| `ammo` | Int | Патроны |
| `credits` | Long | Кредиты |

### Операторы

- `==` — равно
- `!=` — не равно
- `>` — больше
- `<` — меньше
- `>=` — больше или равно
- `<=` — меньше или равно
- `&&` — И
- `||` — ИЛИ
- `!` — НЕ

### Примеры

```json
"condition": "has_key == true"
"condition": "hp > 10 && ammo > 0"
"condition": "!has_key"
```

## Действия (Actions)

Действия регистрируются в `QuestActionRegistry`.

### Встроенные действия

| Действие | Описание |
|----------|----------|
| `dec_hp` | Уменьшить HP на 10 |
| `inc_hp` | Увеличить HP на 1 |
| `dec_ammo` | Уменьшить патроны на 1 |
| `has_key_check` | Проверить наличие ключа |
| `take_key` | Взять ключ |

### Регистрация действий

```kotlin
val registry = QuestActionRegistry().also { reg ->
    reg.register(SetParameterAction("dec_hp", "hp", "hp - 10", formulaFacade))
    reg.register(SetParameterAction("inc_hp", "hp", "hp + 1", formulaFacade))
    reg.register(SetParameterAction("dec_ammo", "ammo", "ammo - 1", formulaFacade))
    reg.register(SetParameterAction("has_key_check", "has_key", "has_key", formulaFacade))
    reg.register(SetParameterAction("take_key", "has_key", "true", formulaFacade))
}
```

### Создание своих действий

```kotlin
reg.register(SetParameterAction(
    actionId = "heal_big",
    parameter = "hp",
    formula = "hp + 50",
    formulaFacade = formulaFacade
))
```

## Формулы

### Синтаксис

```
hp - 10
hp + 50
ammo - 1
has_key
```

### Доступные переменные

| Переменная | Тип | Описание |
|-----------|-----|----------|
| `hp` | Int | Здоровье |
| `ammo` | Int | Патроны |
| `has_key` | Boolean | Ключ |
| `credits` | Long | Кредиты |

### Random

```
random(1, 10)  // случайное число от 1 до 10
```

## Пример квеста

```json
{
  "id": "example",
  "name": "Example Quest",
  "description": "A simple test quest",
  "locations": {
    "start": {
      "id": "start",
      "name": "Start",
      "description": "You are at the start.",
      "exits": [
        {
          "id": "to_dungeon",
          "text": "Go to dungeon",
          "targetLocation": "dungeon",
          "actions": ["inc_hp"]
        }
      ]
    },
    "dungeon": {
      "id": "dungeon",
      "name": "Dungeon",
      "description": "A dark dungeon.",
      "exits": [
        {
          "id": "to_start",
          "text": "Go back",
          "targetLocation": "start"
        },
        {
          "id": "to_vault",
          "text": "Open vault",
          "targetLocation": "vault",
          "condition": "has_key == true",
          "actions": ["take_key"]
        }
      ]
    },
    "vault": {
      "id": "vault",
      "name": "Vault",
      "description": "A treasure vault!",
      "exits": [
        {
          "id": "to_dungeon",
          "text": "Go back",
          "targetLocation": "dungeon",
          "actions": ["dec_hp"]
        }
      ]
    }
  }
}
```

## Flow

```
start -> (inc_hp) -> dungeon -> (has_key==true, take_key) -> vault
  ^                                                                      |
  +------------------------ (dec_hp) <-----------------------------------+
```

## Tips

1. **Условия** проверяются перед показом выхода
2. **Действия** выполняются при выборе выхода
3. **Parameters** хранятся в QuestState и доступны в формулах
4. **visitedLocations** отслеживается автоматически
5. **HP** можно использовать как условие смерти (hp <= 0)
