# Консолидация Gradle-модулей

Пилотный аудит и первый безопасный шаг по сокращению числа модулей и дублирования
build-скриптов. Документ фиксирует фактическое состояние на коммите
`6500ac09` (main) и результат пилота в ветке `agent/module-consolidation`.

## Итог пилота

| Метрика | До | После |
|---|---:|---:|
| Уникальные `include(...)` в `settings.gradle.kts` | 101 | 97 |
| Дубли `include` для `:social-model` / `:social-engine` | 2 | 0 |
| Модули на convention-плагинах | 0 | 17 |
| Строк в `build.gradle.kts` мигрированных модулей | — | сокращено примерно на 200 |
| Публичные Kotlin-пакеты | — | без изменений |

Проверка количества:

```bash
./gradlew projects
```

Gradle показывает 97 subproject-ов (101 минус 4 слитых пары). Root project в счёт
модулей не входит, как и раньше в `docs/MODULES.md`.

## Итог фазы 2

В ветке `agent/consolidation-2` (main `8b953310`) выполнена вторая волна: четыре
безопасные content-пары слиты в один модуль, ещё 25 модулей переведены на
convention-плагины. Фактическое число `include` до фазы 2 — 100, а не 97:
пилотная таблица отражала состояние на `6500ac09`, после чего в main добавились
новые модули (`:ai-onnx`, `:editor`, `:packaging` и другие). Источник истины —
`settings.gradle.kts`, а не исторические таблицы.

| Метрика | До фазы 2 | После фазы 2 |
|---|---:|---:|
| Уникальные `include(...)` | 100 | 96 |
| Модули на convention-плагинах | 18 | 46 |
| Слитые пары за фазу | — | 4 |
| Публичные Kotlin-пакеты | — | без изменений |

Пилотная таблица указывала 17 convention-модулей; фактически на старте фазы 2 их
было 18 — в пилотный список не попал `:primitive-catalog`, который уже применял
`oncraft.kotlin-library`.

Проверка: `.\gradlew.bat projects` показывает 96 subproject-ов.

### Что слито в фазе 2

Пакеты Kotlin не переименовывались; менялись только Gradle project path и каталог
исходников. Публичный API, JSON-форматы и поведения не менялись.

| Было | Стало | Пакеты | Расширение classpath |
|---|---|---|---|
| `:dialogue-model` + `:dialogue-engine` | `:dialogue` | `org.oncraft.dialogue.model`, `.engine` | Только `:event` (`api`), уже был у всех engine-потребителей. |
| `:social-model` + `:social-engine` | `:social` | `org.oncraft.social.model`, `.engine` | Только `:event` (`api`). Model-only потребитель `:slices-content` получает лёгкий чистый модуль. |
| `:galaxy-model` + `:galaxy-engine` | `:galaxy` | `org.oncraft.galaxy.model`, `.engine` | `:event` и `kotlinx-coroutines` объявлены `implementation`, поэтому не попадают в compile classpath потребителей. Model-only потребители видят engine-классы, но не новые внешние библиотеки. |
| `:world-model` + `:world-engine` | `:world` | `org.oncraft.world.model`, `.engine` | Добавляет `:market-model` в `api`, но все потребители (`:combat-model`, `:slices-session`, `:session-api`) уже зависели от `:world-engine` и получали market через него. Новых потребителей нет. |

### Потребители кандидатов (до слияния фазы 2)

| Пара | Только model | Model + engine | Только engine |
|---|---|---|---|
| dialogue | `content-validator`, `slices-content` | `app`, `ui-desktop` | `slices-session`, `slices-domain`, `slices-player`, `slices-registry` |
| social | `slices-content` | — | `slices-session` |
| galaxy | `content-validator`, `slices-content`, `slices-registry`, `world-model`, `world-engine` | `ui-desktop` | `app`, `slices-domain` |
| world | — | `combat-model`, `slices-session` | `app`, `session-api`, `slices-content`, `ui-desktop` |

Вывод: у dialogue/social/world нет model-only потребителя, который получил бы
тяжёлую внешнюю библиотеку. У galaxy расширяется видимая surface (engine-классы
рядом с model), но `implementation`-зависимости engine не протекают в compile
classpath. Риск признан приемлемым и зафиксирован здесь.

## Что именно слито

Пакеты Kotlin не переименовывались: менялись только Gradle project path и каталог
исходников. Публичный API и JSON-форматы не менялись.

| Было | Стало | Пакеты | Почему безопасно |
|---|---|---|---|
| `:event-model` + `:event-engine` | `:event` | `org.oncraft.event.model`, `org.oncraft.event.engine` | `:event-model` уже содержал контракты `EventBus`/`EventStore`, а `:event-engine` — только их in-memory реализации. Ни один потребитель не использовал engine без model. |
| `:reputation-model` + `:reputation-engine` | `:reputation` | `org.oncraft.reputation.model`, `org.oncraft.reputation.engine` | Engine не добавлял ни одной зависимости сверх model (`:core`, `:event`). Model-only потребители получают только чистые классы правил. |
| `:stat-model` + `:stat-engine` | `:stat` | `org.oncraft.stat.model`, `org.oncraft.stat.engine` | Engine зависит только от model и не тянет Jackson/native. Объединённый модуль остаётся content-agnostic и Jackson-only. |
| `:primitive-annotation` + `:primitive-catalog` | `:primitive-catalog` | `org.oncraft.primitive` | У аннотации `@PrimitiveDoc` был ровно один потребитель — каталог. Файлы с одинаковым именем разведены (`PrimitiveAnnotation.kt`, `PrimitiveEntry.kt`). |

`:primitive-catalog-ksp` остаётся отдельным: KSP-процессор обязан жить на
отдельном processor-classpath и не должен попадать в runtime-зависимости.

## Как считался граф

Источник истины — `project(":...")` в `build.gradle.kts`, а не догадки по именам.
Для каждой пары проверялись:

- прямые `api`/`implementation`/`testImplementation`/`ksp` зависимости;
- импорты пакетов `org.oncraft.<domain>.model` и `.engine` в `src/main` и `src/test`;
- наличие потребителей только model, только engine и обоих;
- транзитивное расширение classpath после слияния.

### Потребители кандидатов (до слияния)

| Пара | Только model | Model + engine | Только engine |
|---|---|---|---|
| event | `dialogue-engine`, `combat-engine`, `player-engine`, `galaxy-engine`, `ui-desktop` | `slices-core`, `activity-engine`, `slices-session`, `social-engine` (test) | `app` (engine приносил model транзитивно) |
| reputation | `player-engine`, `market-engine` | `slices-domain`, `slices-session` | `app` |
| stat | `activity-model`, `blueprint-model`, `social-model`, `slices-content` | `activity-engine`, `social-engine`, `slices-session` | — |
| primitive | `:activity-model` использует аннотацию через `api(:primitive-catalog)` | `:primitive-catalog` (единственный прямой потребитель аннотации) | — |

Вывод: у event/stat/reputation есть model-only потребители, но слияние не добавляет
им ни одной новой внешней зависимости — engine-часть чистая и опирается только на
уже экспортируемую model. Это делает риск низким. У primitive независимых
потребителей аннотации не было вовсе.

## Convention-плагины

Добавлен included build `build-logic/` (Gradle 8.13, Kotlin DSL). Версия
Kotlin-плагина читается из того же `gradle/libs.versions.toml`, что и у проекта,
поэтому второй источник версий не появился.

| Plugin id | Что делает |
|---|---|
| `oncraft.kotlin-library` | `org.jetbrains.kotlin.jvm`, toolchain 17, JUnit-конвенция |
| `oncraft.junit5` | `kotlin-test`, `junit-bom`, `junit-jupiter`, `useJUnitPlatform()` |
| `oncraft.jackson-library` | `oncraft.kotlin-library` + `api(jackson-databind)` + `implementation(jackson-module-kotlin)` |
| `oncraft.application` | `oncraft.kotlin-library` + `application`; `mainClass` и кастомные задачи остаются в модуле |
| `oncraft.render-quality` | JaCoCo report + verification, LINE ≥ 80 %, BRANCH ≥ 75 %, привязка к `check` |

Мигрированы в пилоте (18 модулей): `:engine-core`, `:ecs-core`, `:pathfinding`,
`:procgen`, `:behavior-tree`, `:steering`, `:turn-scheduler`, `:card-core`,
`:input-actions`, `:entity-model`, `:dialogue-model`, `:app`, `:event`,
`:reputation`, `:stat`, `:primitive-catalog`, `:render-api`,
`:render-snapshot-client`.

В фазе 2 к ним добавлены 25 существующих модулей:
`:activity-model`, `:activity-engine`, `:blueprint-model`, `:blueprint-engine`,
`:flight-engine`, `:content-validator`, `:formula`, `:market-model`,
`:market-engine`, `:combat-model`, `:combat-engine`, `:player-model`,
`:player-engine`, `:faction-model`, `:system-state`, `:space-model`,
`:ship-model`, `:inventory-model`, `:item-model`, `:character-model`,
`:tick-model`, `:save-model`, `:scene-model`, `:replay-model`, `:minigame-model`.
Плюс четыре слитых модуля `:dialogue`, `:social`, `:galaxy`, `:world` изначально
созданы на convention-плагинах; `:dialogue-model` при этом перестал существовать
и заменён на `:dialogue`. Итого 18 − 1 + 25 + 4 = 46 модулей с общими
build-настройками.

`:dialogue` (бывший `:dialogue-model`) использует `oncraft.jackson-library`;
`:activity-model` — `oncraft.jackson-library` + KSP; `:space-model`, `:social`,
`:galaxy`, `:world` — `oncraft.kotlin-library` с явными Jackson/coroutines-
зависимостями, потому что их прежний scope не был `api`-Jackson.

Модули с нестандартными блоками (`:render-bridge`, `:render-lwjgl`,
`:render-protocol-v2`, `:ui-desktop`) сознательно не переводились целиком:
у них есть исключения coverage, Compose-настройки или несколько entry points.

## Что сознательно не слито

| Модули | Причина |
|---|---|
| `:ecs-core` / `:ecs-save` | Jackson и versioned persistence не должны попадать в deterministic ECS-ядро. |
| `:physics` / `:physics-jolt`, `:destruction-core` / `:destruction-jolt` | Jolt — opt-in native backend; базовая модель должна собираться без JNI. |
| `:ai-core` / `:ai-openai`, `:net-*`, render-модули | Явные границы адаптеров и транспорта; в пилоте не трогались. |
| `:world-streaming` / `:world-streaming-ocpk` | OCPK — опциональный адаптер хранения, ядро streaming от него не зависит. |
| `:animation-core` / `:animation-format` | Versioned JSON — опциональный codec; core остаётся без Jackson. |
| `:lua-scripting` / `:lua-game-bridge` | Мост к `:net-mode`; сетевая граница не входит в пилот. |
| `:multiplayer-model` / `:multiplayer-engine` | `:slices-session` сознательно зависит только от model; комментарий в build-файле фиксирует правило «правила хода снаружи». |
| `:market-model` / `:market-engine` | Engine добавляет `player-model`, `reputation`, `item-model`, `inventory-model` к model-only потребителям `:slices-content`, `:slices-registry`, `:world-engine`. Нужен отдельный замер и решение по слоям. |
| `:player-model` / `:player-engine` | Engine добавляет `reputation` (`api`) и coroutines/event (`implementation`) к model-only потребителям `:activity-engine`, `:market-engine`, `:replay-model`, `:slices-content`, `:slices-player`. Отложено до фазы 3. |
| `:combat-model` / `:combat-engine` | Model уже тянет `world`, `system-state`, `space-model`, `tick-model`; engine добавляет `flight-engine`, `event`, `tick-model` к `:session-api`, `:slices-content`, `:slices-player`, `:slices-registry`. Расширение заметное. |

## Roadmap после фазы 2 (96 → ~85 модулей)

Следующие шаги требуют отдельных проверок и не входят в эту фазу:

1. **96 → 93: engine-heavy пары по одной.**
   `:market-model`+`:market-engine`, `:player-model`+`:player-engine`,
   `:combat-model`+`:combat-engine`. Для каждой — замер compile/runtime
   classpath до/после. Слияние допустимо только если model-only потребители не
   получают новую внешнюю библиотеку в `api` или расширение признано безопасным.
   Ожидаемый результат — 3 пары, но при сомнении оставить разделение.
2. **93 → 89: оставшиеся engine/model и multiplayer-пары.**
   `:multiplayer-model`+`:multiplayer-engine` требует решения по границе
   «правила хода снаружи»; также пересмотреть пары, отложенные на шаге 1, если
   замер classpath окажется благоприятным.
3. **89 → 85: инструментальные модули.**
   Рассмотреть слияние `:session-api` с `:slices-session` (граница UI ↔ сессия),
   `:formula` с `:core`, `:scene-model`/`:minigame-model` с их единственными
   потребителями. Эти шаги менее очевидны и требуют отдельного ADR.

Не сливать ради цифры: `ecs-core`/`ecs-save`, physics/Jolt, AI-адаптеры,
render-модули, streaming, audio и optional codecs остаются отдельными.

## Проверки пилота

Выполнено в ветке `agent/module-consolidation`:

```text
./gradlew projects
./gradlew :event:test :reputation:test :stat:test :primitive-catalog:test \
          :activity-model:test :engine-core:test :ecs-core:test :pathfinding:test \
          :procgen:test :behavior-tree:test :steering:test :turn-scheduler:test \
          :card-core:test :input-actions:test :entity-model:test :dialogue-model:test
./gradlew :app:test :slices-session:test :slices-root:test :slices-player:test \
          :slices-domain:test :render-api:test :render-snapshot-client:test \
          :render-bridge:compileKotlin
./gradlew :activity-engine:test :social-engine:test :social-model:test \
          :market-engine:test :player-engine:test :galaxy-engine:test \
          :combat-engine:test :dialogue-engine:test :content-validator:test \
          :slices-content:test :slices-registry:test :world-engine:test
./gradlew :ui-desktop:test
./gradlew :render-api:check :render-snapshot-client:check
./gradlew checkLicense --no-parallel
./gradlew build -x test
```

Результат: все перечисленные прогоны завершились `BUILD SUCCESSFUL`; `:render-api:check` и
`:render-snapshot-client:check` прошли новые JaCoCo-гейты. Полный `build -x test`
собрал все 97 модулей. Тесты `:ui-desktop` (Compose) также прошли.

## Проверки фазы 2

Выполнено в ветке `agent/consolidation-2`:

```text
.\gradlew.bat projects                     -> 96 subproject-ов
.\gradlew.bat :dialogue:test :social:test :galaxy:test :world:test
.\gradlew.bat :activity-model:test :activity-engine:test :blueprint-model:test \
             :blueprint-engine:test :flight-engine:test :content-validator:test \
             :formula:test :market-model:test :market-engine:test :combat-model:test \
             :combat-engine:test :player-model:test :player-engine:test \
             :faction-model:test :system-state:test :space-model:test :ship-model:test \
             :inventory-model:test :item-model:test :character-model:test \
             :tick-model:test :save-model:test :scene-model:test :replay-model:test \
             :minigame-model:test
.\gradlew.bat :slices-content:test :slices-registry:test :slices-domain:test \
             :slices-player:test :slices-session:test :session-api:test \
             :app:test :slices-root:test
.\gradlew.bat :ui-desktop:test
.\gradlew.bat checkLicense --no-parallel
.\gradlew.bat build -x test
```

Результат: все прогоны завершились `BUILD SUCCESSFUL`; `build -x test` собрал
все 96 модулей, `:ui-desktop:test` (Compose) прошёл, `checkLicense` — без
нарушений. Полный вывод и точные счётчики тестов не фиксируются здесь, чтобы
не устаревать; актуальны только команды.
