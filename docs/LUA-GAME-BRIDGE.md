# Lua → world bridge (`:lua-game-bridge`)

Дата: 2026-12-10

Модуль `:lua-game-bridge` (пакет `org.oncraft.script.game`) соединяет песочницу
`:lua-scripting` с детерминированным host-authoritative `NetworkWorld` из `:net-mode`.
Скрипт читает read-only снимок мира и ставит в очередь только `thrust`, `turn` и `brake`;
применение команд выполняет вызывающий код на следующем `NetworkWorld.step()`.

Модуль не входит в bootstrap slices, не импортирует Compose/LWJGL/Jackson, не открывает сокеты,
не читает wall clock и не запускает потоки. Это интеграционный слой, а не новая сетевая модель и
не замена Activity.

## Модуль и зависимости

```text
:lua-game-bridge
  org.oncraft.script.game        LuaWorldHost, LuaWorldRunner, команды, версии
  org.oncraft.script.game.demo   LuaGameDemo, CLI и main
```

Зависимости:

| Модуль | Зачем |
|---|---|
| `:lua-scripting` | `LuaScriptRuntime`, `ScriptHost`, `ScriptCommand`, `ScriptValue` |
| `:net-mode` | `NetworkWorld`, `NetworkWorldState`, `WorldSnapshot` |
| `:net-protocol` | `NetCommand` в публичной сигнатуре `NetworkWorld.applyCommands` |
| `:core` | `Result`, `OnCraftError` |

`:lua-scripting` не знает о мире и командах, `:net-mode` не знает о Lua. Мост находится между
ними и не меняет ни один из контрактов.

## Host snapshot

`LuaWorldHost` реализует `ScriptHost`:

- `tick()` возвращает `NetworkWorld.tick`, без wall clock;
- `snapshot()` каждый раз строит новый read-only граф `ScriptValue`;
- `submit(command)` только складывает команды в буфер, мир не меняется.

Lua видит таблицу ровно такого вида:

```lua
{
  tick = 120,
  players = {
    { id = "player-1", x = 0.0, y = 0.0, vx = 0.0, vy = 0.0, heading = 0.0 },
    -- ...
  }
}
```

Гарантии:

- `players` отсортирован по `playerId` (`NetworkWorld` хранит игроков в `TreeMap`);
- ключи map-значений экспортируются отсортированными;
- runtime копирует значения в свежую Lua-таблицу на каждый вызов, поэтому `state.tick = 999` или
  `state.players[1].x = 999` внутри скрипта не меняют ни мир, ни следующий snapshot;
- в snapshot нет wall clock, RNG, времени процесса, путей, env и произвольных Java-объектов.

## Allowlist команд

Разрешены ровно три типа; всё остальное отклоняется.

| Команда | Payload | Диапазон |
|---|---|---|
| `thrust` | `amount` — числовая строка | `[-1, 1]` |
| `turn` | `amount` — числовая строка | `[-1, 1]` |
| `brake` | `amount` — числовая строка | `[0, 1]` |

Правила `LuaWorldCommandPolicy`:

- payload должен содержать **ровно** ключ `amount`; отсутствие ключа, лишний ключ, пустое значение
  и не-таблица отклоняются;
- значение обязано быть конечным числом (`NaN`, `Infinity`, `-Infinity` и переполнение
  отклоняются);
- тип вне allowlist даёт `UNKNOWN_COMMAND`; sandbox с собственным allowlist отклоняет раньше с
  `COMMAND_NOT_ALLOWED`, мост переводит это в `COMMAND_REJECTED`;
- диапазон clamp'ится в `NetworkWorld.applyCommands`, а не в скрипте. `clampedAmount` повторяет
  это правило только для диагностики и command log;
- `LuaWorldRunner.create` принудительно заменяет `LuaScriptConfig.allowCommands` на точный набор
  `{thrust, turn, brake}`, даже если вызывающий передал более широкий конфиг.

Пример из скрипта:

```lua
host.submit("thrust", { amount = "0.75" })
host.submit("turn", { amount = "-0.5" })
host.submit("brake", { amount = "1" })
```

## Тик и применение команд

```kotlin
val runner = LuaWorldRunner.create(
    world,
    listOf(
        LuaWorldPlayer(
            playerId = "player-1",
            scriptName = "npc/pilot.lua",
            scriptSource = source,
            seed = 42L,
            cadenceTicks = 1,
            entryPoint = "think",
        ),
    ),
).getOrThrow()

runner.call("player-1")   // выполнить скрипт, команды ждут step
runner.step()             // применить ожидающие команды и сдвинуть мир на один шаг
```

Семантика:

- `call(playerId)` выполняет entry-функцию как `think(selfPlayerId, *arguments)` и складывает
  валидные команды в pending. Мир до `step()` не меняется.
- Второй `call` для того же игрока до `step()` даёт `PENDING_CALL`: одна успешная команда не может
  быть заменена или потеряна незаметно.
- `step()` сначала проверяет все pending-наборы, затем применяет их в порядке возрастания
  `playerId` через `NetworkWorld.applyCommands`, очищает pending и вызывает **один**
  `NetworkWorld.step()`. Успешный вызов применяется ровно один раз.
- `tick()` — один caller-owned тик: вызывает скрипты, у которых
  `world.tick % cadenceTicks == 0`, и затем делает `step()`. Уже ожидающий ручной `call` не
  повторяется.
- `run(ticks)` повторяет `tick()` и возвращает финальное состояние, checksums и command log.
- `call("player-2")`, если игрок существует, но не контролируется runner'ом, даёт `WRONG_PLAYER`;
  отсутствующий в мире id — `UNKNOWN_PLAYER`.
- `create` требует, чтобы все игроки уже были в `NetworkWorld`, и компилирует скрипты заранее;
  синтаксическая ошибка — `COMPILE_FAILED`.

Владелец тика — вызывающий код. Мост не спит, не читает часы, не создаёт потоков и не решает,
с какой частотой вызывать `tick()`.

## Детерминизм

- Нет wall clock, `Random.Default`, `kotlin.random`, `java.util.Random`, hash-order и
  параллельных потоков.
- Игроки и команды обходятся в стабильном порядке `playerId`.
- Команды и payload сортируются; экспорт `ScriptValue` тоже сортирует ключи map.
- `NetworkWorld` использует `StrictMath` и фиксированный шаг; мост не меняет его математику.
- Скрипт получает время только как `host.tick()`.
- RNG скрипта — детерминированный SplitMix64 из `(seed, tick)` внутри `:lua-scripting`.
- `BridgeDeterminismSourceTest` запрещает в production-исходниках моста wall clock, RNG, `Thread`
  и `parallelStream`.

Ограничение: `math.sin`/`math.cos`/`math.sqrt` внутри LuaJ выполняет сам LuaJ, а не
`StrictMath`. Одинаковый JVM на одной машине воспроизводим; межплатформенная bit-for-bit
воспроизводимость Lua-математики не гарантируется. Если нужна строгая межплатформенная
воспроизводимость, скрипт должен опираться на входы и операции, которые это обеспечивают.

## Replay и версии

`LuaWorldRunner.versions: LuaWorldVersions` — стабильные строки для command log:

| Поле | Содержание |
|---|---|
| `bridgeVersion` | `lua-game-bridge/1` |
| `snapshotSchemaVersion` | `lua-world-snapshot/v1` |
| `commandSchemaVersion` | `lua-world-command/v1` |
| `scriptVersion` | общий SHA-256 по всем скриптам (id + имя + исходник) |
| `configVersion` | SHA-256 по лимитам sandbox, allowlist, seed, cadence, entry point и аргументам |
| `scriptVersions` | SHA-256 отдельного скрипта по `playerId` |

Для replay нужно сохранить:

1. `scriptVersion`/`configVersion` (или исходники, seed, cadence и аргументы, из которых они
   посчитаны);
2. начальное состояние `NetworkWorld` (`NetworkWorldState`/seed мира);
3. число тиков и порядок вызовов `tick()`/`call()`/`step()`;
4. `LuaWorldRunner.commands` — записи `LuaWorldCommandRecord`.

`LuaWorldCommandRecord` содержит `producedTick` (тик вызова скрипта), `appliedTick` (тик шага),
`playerId`, `NetCommand`, `effectiveAmount` после clamp, `scriptVersion` и `configVersion`.
Изменение исходника меняет `scriptVersion`; изменение seed, cadence, лимитов или аргументов —
`configVersion`. Старые replay не должны молча получать другой результат.

Command log хранится в памяти runner'а; его размер контролирует вызывающий код.

## Demo

```powershell
.\gradlew.bat :lua-game-bridge:run --args="--ticks 120 --smoke" --console=plain
```

CLI:

```text
--ticks <n>    число тиков (по умолчанию 120, 0..100000)
--players <n>  число Lua-игроков (по умолчанию 3, 1..8)
--seed <n>     seed песочницы (по умолчанию 2026)
--smoke        выполнить тот же прогон дважды, сверить checksums и выйти с 0
--help         usage
```

Демо использует встроенный fixture `lua-game-demo/steer.lua`: агент поворачивает к центру,
уменьшает желаемую скорость при приближении и не выходит за арену `±35`. Скрипт вызывает только
`host.tick`, `host.snapshot`, `math`, `tostring` и разрешённые команды; файлов и сети нет.

Пример финального вывода (seed `2026`, 3 игрока):

```text
lua-game-demo: ticks=120 players=3 seed=2026
lua-game-demo: scriptVersion=sha256:a5859ba0cd715afada044b879a03d4a90f53059c977ea4e9914e687a0f50a1bf
lua-game-demo: configVersion=sha256:fbcc4bf12b195e2e67ea74410cf545d524e5194efefd1b5010a8ffb42d01b544
lua-game-demo: tick=120 checksum=81125dca210fcaf34fafad4a77c94ef097fc99328b56183ac129ab467d6a292f stateChecksum=9ceaccf30589efe6cd92678ba4dd643f6f1dbdb3eaaaba36d6c65aaf6bde544f
lua-game-demo: final tick=120 players=3 calls=360 commands=533 worldChecksum=81125dca210fcaf34fafad4a77c94ef097fc99328b56183ac129ab467d6a292f stateChecksum=9ceaccf30589efe6cd92678ba4dd643f6f1dbdb3eaaaba36d6c65aaf6bde544f
lua-game-demo: state={"tick":120,"players":[...],"checksum":"81125dca..."}
lua-game-demo: ok
lua-game-demo: smoke deterministic checksums match
lua-game-demo: ok
```

`calls=360` — 3 игрока × 120 тиков. `commands=533` — число реально применённых команд.
Checksums зависят от JVM/LuaJ-математики; smoke-прогон проверяет совпадение двух одинаковых
запусков, а не фиксированный golden.

## Проверки

```powershell
.\gradlew.bat :lua-game-bridge:test :lua-game-bridge:check --console=plain
.\gradlew.bat :lua-scripting:test :net-mode:test --console=plain
```

Покрытие:

- `LuaWorldHostTest` — сортировка/детерминизм/read-only snapshot, невозможность мутации мира,
  сбор команд и очистка буфера;
- `LuaWorldCommandPolicyTest` — точный allowlist, конвертация, clamp, неизвестные команды,
  отсутствующие/лишние/нечисловые/non-finite payload'ы;
- `LuaWorldRunnerTest` — ровно одно применение на тик, pending, неверный/неизвестный игрок,
  cadence, отсутствие мутации в `call`, стабильные ошибки sandbox (budget/forbidden/runtime),
  clamp через `NetworkWorld`, command log и версии, сортировка игроков;
- `LuaGameDemoTest` — 120-тиковый demo дважды даёт одинаковые checksums, другое число тиков —
  другое состояние, CLI `--smoke` выходит с 0, invalid options;
- `BridgeDeterminismSourceTest` — в production-исходниках нет wall clock/RNG/Thread.

## Ограничения и non-goals

- Нет интеграции с Activity, диалогами, `PlayerState`, `GameSave v1` или replay-autosave. Мост
  работает только с generic `NetworkWorld`.
- Нет сохранения Lua-состояния: каждый вызов — свежий sandbox; долговременное состояние должен
  передавать хост через snapshot.
- Нет hot reload: изменение скрипта — новый `LuaWorldRunner`/новый `scriptVersion`.
- Нет сетевого транспорта, server loop, rollback, prediction или reconciliation. Тик-цикл
  принадлежит вызывающему коду.
- Allowlist фиксирован. Расширение набора команд — изменение контракта моста, а не конфигурация
  скрипта.
- Command log не ограничен по памяти; для длинных сессий его нужно ротировать/сохранять
  вызывающему коду.
- LuaJ не потокобезопасен; вызовы должны быть последовательными, как и в детерминированном
  игровом цикле.
- Скрипты не являются источником истины о мире: истина — `NetworkWorld`, скрипт — чистая функция
  плюс разрешённые команды.
