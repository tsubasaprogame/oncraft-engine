# OnCraft — космическая RPG в духе Space Rangers 2

Модульный Kotlin/Gradle-проект: галактическая песочница, Activity-квесты на JSON, пошаговый бой, корабельные модули, живой мир и два независимых визуальных клиента.

## Что реализовано

- **Галактика и полёт:** системы, маршруты, топливо прыжков, планеты, луны, станции, автопилот, посадка и взлёт.
- **Симуляция:** детерминированный спавн, persistent NPC, Utility AI, ангары, перелёты, репутация и LOD-симуляция вне активной системы.
- **Бой и корабль:** фазы `PLANNING`/`RESOLVING`, наведение каждого оружия отдельно, энергия и износ модулей, корпуса, лоадаут, рынок и инвентарь.
- **Activity-квесты:** шаги, условия, ветвления, действия, награды, d20, социальные действия, финалы, картинки и мини-игры. Старые QM/mission-системы удалены.
- **Сохранения:** секционный JSON, атомарная запись, отдельный autosave/replay с логом команд.
- **Интерфейсы:** Compose Desktop и внешний LWJGL/OpenGL-клиент, работающий с тем же ядром через loopback JSON Lines/TCP.
- **Звук:** общий `AudioEngine` и подключаемый OpenAL backend с эффектами, позиционным звуком, потоками и плейлистами.

Сетевого multiplayer нет: `:multiplayer-*` содержит модели и offline-заглушку, а render TCP предназначен только для связи двух процессов на одной машине.

## Требования

- JDK 17 или новее;
- Gradle не нужно устанавливать отдельно — используется `gradlew`/`gradlew.bat`;
- для LWJGL и OpenAL нужны поддерживаемые платформой нативные библиотеки, которые подтягивает Gradle.

## Запуск Compose Desktop

Из корня репозитория:

```powershell
.\gradlew.bat :ui-desktop:run --console=plain
```

Собрать desktop-дистрибутив:

```powershell
.\gradlew.bat :ui-desktop:createDistributable --console=plain
```

При упаковке `content/` и `saves/` размещаются рядом с приложением; пути задаются конфигурацией `:ui-desktop`.

## Запуск внешнего LWJGL-рендера

Самый простой способ — дважды щёлкнуть `play.bat` в корне репозитория. Launcher сам запустит мост, дождётся его готовности и откроет игру. После закрытия игрового окна мост остановится. Логи находятся в `.run/logs/`; при ошибке окно launcher останется открытым.

Для ручного запуска по-прежнему нужны два терминала. Сначала запускается headless-ядро и мост, затем визуальный клиент:

```powershell
# Терминал 1: ядро, симуляция и loopback TCP
.\gradlew.bat :render-bridge:run --console=plain

# Терминал 2: GLFW/OpenGL-окно
.\gradlew.bat :render-lwjgl:run --console=plain
```

По умолчанию используется loopback-порт `4747` и стартовая система галактики. Другой порт и система:

```powershell
.\gradlew.bat :render-bridge:run -Doncraft.render.port=4748 -Doncraft.systemId=sol
.\gradlew.bat :render-lwjgl:run -Doncraft.render.port=4748
```

Для визуальной проверки посадки можно запустить мост рядом с целью:

```powershell
.\gradlew.bat :render-bridge:run -Doncraft.render.startNear=earth
```

Benchmark и зафиксированные результаты описаны в [docs/render-acceptance.md](docs/render-acceptance.md). После ручного запуска оба процесса нужно закрыть.

`:app` не является игровым CLI. Его `Main.kt` выполняет bootstrap, регистрирует save-секции и сообщает, что основной UI находится в `:ui-desktop`.

## Тесты и проверки

```powershell
# Все JVM-тесты проекта
.\gradlew.bat test --console=plain

# Тесты отдельных модулей
.\gradlew.bat :activity-engine:test :save-model:test :ui-desktop:test

# Внешний рендер и пороги покрытия
.\gradlew.bat :render-api:check :render-bridge:check :render-lwjgl:check

# Аудио без обязательного аудиоустройства
.\gradlew.bat :audio-engine:test :audio-openal:test

# Opt-in проверка реального OpenAL device/context
.\gradlew.bat :audio-openal:openAlSmoke
```

UI-тесты существуют и находятся в `ui-desktop/src/test`, включая Compose и навигационные сценарии. Количество тестов и общий статус сборки не дублируются в документации: актуальный результат нужно получать свежим прогоном. Последний зафиксированный статус render-модулей и известный нативный сбой перечислены в [docs/render-acceptance.md](docs/render-acceptance.md).

## Структура

```text
oncraft/
├── app/                         # bootstrap и save-секции
├── slices-*/                    # последовательная сборка приложения
├── session-api/                 # контракт FlightSession
├── *-model/                     # типы и сериализуемое состояние
├── *-engine/                    # правила предметной области
├── ui-desktop/                  # Compose Desktop
├── render-api/                  # версионированный render-контракт
├── render-bridge/               # headless GameLoop + JSON Lines/TCP
├── render-lwjgl/                # отдельный OpenGL-клиент
├── audio-engine/                # публичный аудио-контракт
├── audio-openal/                # нативный backend
├── content/                     # JSON-контент и ресурсы
└── docs/                        # руководства, планы и исторические материалы
```

Полный перечень модулей — [docs/MODULES.md](docs/MODULES.md), потоки и инварианты — [ARCHITECTURE.md](ARCHITECTURE.md).

## Документация

- [docs/INDEX.md](docs/INDEX.md) — карта актуальных и исторических документов;
- [AGENTS.md](AGENTS.md) — правила разработки и ключевые API;
- [AI_CONTEXT.md](AI_CONTEXT.md) — компактный контекст для новой рабочей сессии;
- [docs/QUESTS.md](docs/QUESTS.md) — формат Activity;
- [content/README.md](content/README.md) — каталоги контента;
- [docs/GALAXY.md](docs/GALAXY.md) — галактика и системы;
- [docs/SAVE_FORMAT.md](docs/SAVE_FORMAT.md) — save v1 и replay-autosave;
- [docs/CLI.md](docs/CLI.md) — статус удалённого CLI и актуальные точки входа;
- [docs/ROADMAP.md](docs/ROADMAP.md) — текущие приоритеты;
- [docs/HISTORY.md](docs/HISTORY.md) — история решений.

Лицензия пока не определена.
