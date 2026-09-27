# CLI Reference

## Команды

### Общие

| Команда | Описание |
|---------|----------|
| `help` | Справка по командам |
| `status` | Статус игрока (credits, inventory, ship, version) |
| `exit` / `quit` | Выход |

### Квесты

| Команда | Описание |
|---------|----------|
| `start <file.qm>` | Загрузить квест |
| `choose <option>` | Выбрать опцию в текущей локации |
| `back` | Вернуться в предыдущую локацию |
| `inventory` | Показать инвентарь |

### Галактика

| Команда | Описание |
|---------|----------|
| `map` | Показать галактическую карту |
| `goto <system>` | Перейти в систему (требует топливо) |
| `system` | Показать текущую систему |
| `land <planet>` | Приземлиться на планету |
| `leave` | Покинуть планету |
| `takeoff` | Взлететь |
| `visit <facility>` | Посетить заведение |

### Сохранения

| Команда | Описание |
|---------|----------|
| `save <slot>` | Сохранить игру |
| `load <slot>` | Загрузить игру |
| `list` | Показать сохранённые слоты |

### Бой (debug)

| Команда | Описание |
|---------|----------|
| `combat.start <shipId>` | Начать бой с кораблём (shipId из Contacts) |
| `combat.waypoint <x> <y>` | Задаить waypoint в бою |
| `combat.setTarget <shipId>` | Выбрать цель |
| `combat.setWaypointObject <objectId>` | Waypoint с привязкой к планете/луне |
| `combat.ready` | Отметить готовность |
| `combat.resolve <ticks>` | Резолвить N тактов |
| `combat.status` | Показать статус боя (фаза, target, shots) |
| `combat.end` | Завершить бой |

### Примеры

```
> help
> map
> goto 1
> system
> land 1
> visit 1
> leave
> takeoff
> start example.qm
> choose 1
> status
> save game1
> load game1
> exit
```

### Бой (debug)

```
> enter sol
> combat.start <realShipId>     (shipId берётся из Contacts: id=courier--9345b41)
> combat.ready
> combat.resolve 5
> combat.status
> combat.end
```

## Вывод

### Player Status

```
+==================================================+
|                 Player: Ranger                   +
+==================================================+

  Credits:    1000
  Ship:       Freighter
  Version:    5

  Inventory (2):
    1. iron x10
    2. Excalibur (sword) x1
```

### Galaxy Map

```
+==================================================+
|              Galaxy Map                          +
+==================================================+

  Systems:
    1. sol (current)
    2. alpha
    3. beta

  Routes:
    sol -> alpha
    sol -> beta
    alpha -> beta
```

## Ошибки

| Сообщение | Причина |
|-----------|---------|
| `Not enough fuel` | Недостаточно топлива для перехода |
| `System not found: X` | Система не существует |
| `Quest not found: X` | Квест не загружен |
| `Slot already exists` | Слот сохранения уже существует |
| `Slot not found: X` | Слот не найден |

## Горячие клавиши (JLine)

- `Ctrl+C` — прервать ввод
- `Ctrl+D` — выход
- `Up/Down` — история команд
- `Tab` — автодополнение
