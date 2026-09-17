# OnCraft Quest Manager

Модульный Kotlin/Gradle проект для создания текстовых квестов с элементами RPG.
Вдохновлён Space Rangers 2 и классическими текстовыми приключениями.

Проект поддерживает квесты в формате JSON (.qm), галактическую карту с перемещением между системами, язык формул для условий и действий, а также интерактивный CLI-интерфейс.

## Возможности

- Квесты в формате .qm (JSON) с локациями, переходами, условиями и действиями
- Галактическая карта: системы, маршруты, топливо
- Планеты с заведениями (космопорт, рынок, бар, верфь, больница, банк, правительство)
- Язык формул для условий переходов и действий
- CLI-интерфейс (JLine, UTF-8) с цветным выводом
- Сохранение и загрузка квестов
- 187 тестов

## Быстрый старт

**Требования:**
- JDK 17+
- Gradle 8.13+

**Windows (PowerShell):**
```powershell
cd C:\Users\User\IdeaProjects\oncraft
.\gradlew.bat build
.\gradlew.bat :app:installDist --rerun-tasks
chcp 65001
.\app\build\install\app\bin\app.bat
```

**Linux/macOS:**
```bash
./gradlew build
./gradlew :app:installDist --rerun-tasks
./app/build/install/app/bin/app
```

## Первая игра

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
> exit
```

## Структура проекта

| Модуль | Назначение | Зависит от |
|--------|-----------|------------|
| `:core` | Ошибки (OnCraftError, Result), JSON-утилиты | — |
| `:quest-model` | Модели квестов (Quest, Location, Transition, Parameter) | `:core` |
| `:formula` | Язык формул (лексер, парсер, evaluator) | `:core` |
| `:parser-qm` | Парсер .qm файлов | `:core`, `:quest-model` |
| `:parser-qmm` | Парсер .qmm файлов | `:core`, `:quest-model` |
| `:engine` | QuestEngine, действия, условия | `:core`, `:quest-model`, `:formula` |
| `:galaxy-model` | Модели галактики (Galaxy, StarSystem, Planet, Facility) | `:core` |
| `:galaxy-engine` | GalaxyEngine: перемещение, топливо, планеты | `:core`, `:galaxy-model` |
| `:ui-cli` | CLI-интерфейс (JLine, команды, рендеринг) | `:core`, `:engine`, `:quest-model`, `:galaxy-engine` |
| `:app` | Точка входа (Main.kt, FileQuestSource, FileGalaxySource) | все модули |

## Документация

- [ARCHITECTURE.md](ARCHITECTURE.md) — архитектура и потоки данных
- [docs/QUESTS.md](docs/QUESTS.md) — создание квестов
- [docs/GALAXY.md](docs/GALAXY.md) — создание галактики
- [docs/CLI.md](docs/CLI.md) — справочник команд

## Лицензия

Уточняется.

## Статус

Активный проект. Ядро готово, идёт разработка миссий.
