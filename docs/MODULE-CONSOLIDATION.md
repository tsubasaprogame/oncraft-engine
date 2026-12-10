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

Мигрированы: `:engine-core`, `:ecs-core`, `:pathfinding`, `:procgen`,
`:behavior-tree`, `:steering`, `:turn-scheduler`, `:card-core`, `:input-actions`,
`:entity-model`, `:dialogue-model`, `:app`, `:event`, `:reputation`, `:stat`,
`:render-api`, `:render-snapshot-client`.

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
| `:social-model` / `:social-engine` | У model есть независимый потребитель `:slices-content`; engine добавил бы ему `:event` и `:stat-engine`. Отложено до отдельного решения. |
| `:multiplayer-model` / `:multiplayer-engine` | `:slices-session` сознательно зависит только от model; комментарий в build-файле фиксирует правило «правила хода снаружи». |
| `:dialogue-model` / `:dialogue-engine` | Model — сериализуемый content-схема; слияние расширит classpath `:content-validator`, `:app`, `:ui-desktop`, `:slices-content`. Кандидат следующей волны. |
| `:galaxy-model` / `:galaxy-engine`, `:market-*`, `:world-*`, `:combat-*`, `:player-*` | Engine тянет заметно больше зависимостей, чем model; нужен отдельный замер и решение по слоям. |

## Целевой roadmap (~85 модулей)

Следующие шаги не входят в пилот и требуют отдельных проверок:

1. **97 → 93: безопасные content-пары.**
   `:dialogue-model`+`:dialogue-engine`, `:galaxy-model`+`:galaxy-engine`,
   `:player-model`+`:player-engine`, `:social-model`+`:social-engine`.
   Для каждой — замер transitive classpath до/после и проверка, что model-only
   потребители не получают новых внешних библиотек.
2. **93 → 89: engine-heavy пары.**
   `:combat-*`, `:market-*`, `:world-*`, `:multiplayer-*`. Сначала решить, допустимо
   ли model-only потребителям (`:session-api`, `:slices-registry`, `:ui-desktop`)
   видеть engine-классы; при сомнении оставить разделение.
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
