# OnCraft — космическая RPG в духе Space Rangers 2

Модульный Kotlin/Gradle проект: галактическая песочница, квесты, полёт, симуляция мира.
40+ модулей, 800+ тестов, играбельный CLI.

## Возможности

- **Галактика**: 6 систем, 14 маршрутов, топливо, прыжки, автопилот
- **Полёт в системе**: 2D-пространство, thrust/turn/autopilot, инерция, TimeScale
- **Спавн NPC**: детерминированный (seed), по зонам безопасности, LRU-кэш систем
- **Системная карта в CLI**: ASCII-рендер (игрок, звёзды, планеты, станции, jump points, NPC)
- **Квесты** в формате .qm/.qmm (JSON) с локациями, переходами, условиями, действиями
- **Язык формул** для условий и действий
- **Миссии и диалоги** (JSON, data-driven)
- **Blueprints**: один JSON — целый корабль/персонаж (ship, pilot, inventory, loot, faction, behavior)
- **Планеты** с 7 типами заведений (космопорт, рынок, бар, верфь, больница, банк, правительство)
- **Персонажи, корабли, предметы**: factory + resolver, override stats
- **Инвентарь**: immutable stacking
- **События** (EventBus): 18+ типов, авто-append в EventStore
- **Сохранение/загрузка**: атомарные записи, миграции v1→v2→v3→v4, fallback FAT32
- **i18n**: EN + RU полностью, 8 языков-заглушек (zh, es, de, fr, pt-BR, ja, ko, it)
- **Мультиплеер**: модель + engine (заглушка для offline)

## Быстрый старт

**Требования:** JDK 17+, Gradle 8.13+

**Windows (PowerShell):**
```powershell
cd C:\Users\User\IdeaProjects\oncraft
Remove-Item -Recurse -Force .\app\build -ErrorAction SilentlyContinue
.\gradlew.bat clean build :app:installDist --rerun-tasks
chcp 65001
.\app\build\install\app\bin\app.bat

./gradlew clean build :app:installDist --rerun-tasks
./app/build/install/app/bin/app

> help
> map
> goto ironhold
> enter ironhold
> system                      # карта + Contacts
> autopilot 400 500
> tick 20
> land ironhold_prime
> visit 1
> leave
> takeoff
> start example.qm
> choose 1
> status
> exit

Структура проекта
Ядро
Модуль	Назначение
:core	Result<T>, OnCraftError, JsonUtil
:i18n	Локализация (EN, RU + 8 заглушек)
Модели данных
Модуль	Назначение
:entity-model	Базовые сущности, Coordinates
:template-model	Шаблоны (Ship, Character, Item)
:item-model, :inventory-model	Предметы, инвентарь
:character-model, :ship-model	Персонажи, корабли
:quest-model, :formula	Квесты, язык формул
:galaxy-model	Галактика, системы, планеты
:player-model	Состояние игрока
:mission-model, :dialogue-model	Миссии, диалоги
:blueprint-model	Blueprint'ы (JSON-сущности)
:grid-model, :system-state, :tick-model	Пространство, состояние системы, время
Движки
Модуль	Назначение
:parser-qm, :parser-qmm	Парсеры квестов
:engine	QuestEngine
:galaxy-engine	GalaxyEngine (travel, land, takeoff)
:player-engine	PlayerEngine
:flight-engine	FlightEngine (thrust, autopilot, tick)
:blueprint-engine	BlueprintSpawner, LootRoller
:mission-engine, :dialogue-engine	Логика миссий и диалогов
:event-model, :event-engine	EventBus, EventStore
:multiplayer-model, :multiplayer-engine	Мультиплеер (stub)
Сохранение, UI, приложение
Модуль	Назначение
:save-model	GameSaveService, миграции, атомарные записи
:ui-cli	CLI (JLine), рендер, команды
:app	Main.kt, FileSource'ы, сборка движков
app/.../system/	SystemSession, SystemSpawner, SystemMapRenderer
Архитектура
Проект строго модулярен. Каждый модуль зависит только от нижестоящих.

Ключевые правила:

api(project(...)) — для библиотечных модулей

implementation(project(...)) — для прикладных (:ui-cli, :app)

Иммутабельные состояния (каждое изменение — новый state)

Result<T> вместо throw

Data-driven: контент в JSON (content/, quests/, galaxy/)

Сохранения
Формат: JSON, посекционный (player, quest, galaxy, rng, multiplayer)

Миграции: v1 → v2 → v3 → v4, применяются автоматически при загрузке

Атомарные записи: writeString(tmp) → move(ATOMIC_MOVE)

Fallback для FAT32: copy + delete

Зависимости
Библиотека	Версия
Kotlin	2.1.20
Gradle	8.13
Jackson	2.18.2
JLine	3.29.0
JUnit 5	5.11.4
Kotlin Coroutines	1.10.1
SLF4J	2.0.16
Тесты
powershell
.\gradlew.bat test                          # все
.\gradlew.bat :blueprint-engine:test --rerun-tasks
.\gradlew.bat :flight-engine:test --rerun-tasks
Документация
AI_CONTEXT.md — контекст для AI-ассистента (самый актуальный)

ARCHITECTURE.md — архитектура и потоки данных

docs/QUESTS.md — создание квестов

docs/GALAXY.md — создание галактики

docs/CLI.md — справочник команд

docs/SAVE_FORMAT.md — формат сохранений

Статус
Фаза 1 (Blueprint + Пространство) — закрыта.
Работает: квесты, полёт, спавн NPC, системная карта, save/load, i18n.
Дальше: Фаза 2 (Actions + World: LOD, NPC priority, reputation).

Лицензия
Уточняется.