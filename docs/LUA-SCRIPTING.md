# Lua scripting (`:lua-scripting`)

Дата: 2026-12-10

Модуль `:lua-scripting` (пакет `org.oncraft.script.lua`) — детерминированная песочница для
геймплейных и модификационных сценариев на Lua. Скрипт может читать состояние через хост и
ставить в очередь разрешённые команды, но не может напрямую менять движок, файлы, сеть или
процессы.

Зависимости: `:core` и `org.luaj:luaj-jse:3.0.1` (LuaJ, MIT). Модуль не входит в bootstrap
slices, не импортирует Compose/LWJGL/Jackson и не меняет доменные модели.

## Модель песочницы

Каждый вызов создаёт **новый** `Globals`: глобальные переменные скрипта не переживают вызов.
Долговременное состояние принадлежит хосту и приходит через `snapshot()`. Это делает вызов
функции воспроизводимым: один и тот же скрипт при одном и том же tick и seed не зависит от
предыдущих вызовов.

Доступные библиотеки:

| Библиотека | Что доступно |
|---|---|
| `base` | `assert`, `error`, `pcall`, `xpcall`, `type`, `tostring`, `tonumber`, `select`, `next`, `pairs`, `ipairs`, `rawget`, `rawset`, `rawequal`, `rawlen`, `getmetatable`, `setmetatable`, `print` |
| `math` | стандартные функции; `math.random`/`math.randomseed` заменены детерминированным потоком |
| `string` | стандартные функции; `string.dump` удалён |
| `table` | `concat`, `insert`, `pack`, `remove`, `sort`, `unpack` |
| `utf8` | `char`, `charpattern`, `codepoint`, `codes`, `len`, `offset` |

`utf8` реализован модулем, потому что LuaJ 3.0.1 не содержит библиотеку Lua 5.3. Поддерживается
безопасное подмножество; `utf8.offset` покрывает типовые случаи и не обязан повторять все
краевые случаи эталонной Lua 5.3.

Удалены и недоступны: `os`, `io`, `package`, `debug`, `dofile`, `loadfile`, `load`,
`loadstring`, `require`, `collectgarbage`, `module`, `coroutine`, `bit32`, `luajava`.
`require` и `package` загружаются только на время инициализации библиотек (`package.loaded`) и
удаляются до запуска скрипта. Прямое чтение запрещённого имени даёт
`FORBIDDEN_GLOBAL`, а не общую ошибку индексации. `rawget(_G, "os")` возвращает `nil`.

LuaJ хранит метатаблицу примитивных строк в статическом поле. Каждая песочница переустанавливает
её на собственную `string`-таблицу, поэтому мутация `getmetatable("").__index` не влияет на
следующий вызов.

`print` не пишет в stdout: строки попадают в ограниченный буфер результата. Каждая строка
собирается через детерминированный `tostring`: таблицы, функции и потоки печатаются как
`table`, `function`, `thread` без адресов и identity hash. `tostring` также заменён, поэтому
скрипт не может случайно протащить нестабильный адрес в лог или результат.

`math.random` использует SplitMix64-поток, инициализированный парой `(seed, host.tick())`.
`math.random()` возвращает `[0,1)`, `math.random(m)` — `1..m`, `math.random(m,n)` — `m..n`.
`math.randomseed(x)` детерминированно сбрасывает поток на `x`; без аргумента — на исходное
состояние вызова `(seed, tick)`.
Глобального RNG, `kotlin.random`, `java.util.Random` и wall clock в пути нет. Скрипт получает
время только через `host.tick()`.

## Граница с движком

```kotlin
interface ScriptHost {
    fun tick(): Long
    fun snapshot(): Map<String, ScriptValue>
    fun submit(command: ScriptCommand)
}

data class ScriptCommand(val type: String, val payload: Map<String, String> = emptyMap())
```

- `tick()` — текущий детерминированный тик. Runtime читает его один раз при создании песочницы
  для seed RNG; скрипт может вызывать `host.tick()` повторно.
- `snapshot()` — read-only карта примитивов/массивов/строковых карт. Runtime каждый раз копирует
  её в Lua-таблицу, поэтому изменения внутри скрипта не затрагивают состояние хоста.
- `submit(command)` — вызывается runtime после успешного завершения скрипта, по одному разу на
  команду, в порядке отправки. Runtime сам ничего не применяет.

`ScriptValue` — единственный тип, пересекающий границу:

```text
Nil | Bool | Integer(Long) | Decimal(Double) | Text | ListValue | MapValue
```

Функции, userdata, потоки, произвольные Java-объекты и non-finite числа отклоняются
(`INVALID_RESULT`/`INVALID_ARGUMENT`). Таблица с непрерывными целыми ключами `1..n`
экспортируется как `ListValue`, остальные — как `MapValue` с строковыми ключами. Ключи карты при
экспорте сортируются; пустая таблица экспортируется как пустая `MapValue`. Циклические таблицы
и превышение глубины/количества элементов отклоняются. Lua не различает целые и дробные числа:
`LuaInteger` экспортируется как `Integer`, `LuaDouble` — как `Decimal`; целое значение вне
32-битного диапазона пересекает Lua как `Double` (Lua 5.2 в LuaJ хранит числа как double).
После прохода через Lua дробное целое (`2.0`) может вернуться как `Integer(2)`.

### Команды

Скрипт вызывает:

```lua
host.submit("ALERT", { level = "high", source = "lua" })
```

`type` должен быть строкой из `LuaScriptConfig.allowCommands`; пустой allowlist запрещает все
команды. Payload — таблица со строковыми ключами и строковыми значениями; ключи сортируются при
постановке в очередь. Ограничения: `maxCommandPayloadEntries`, `maxStringLength`,
`maxCommandsPerCall`. Команды копятся в детерминированной очереди и попадают в
`LuaScriptResult.commands`; они же передаются в `ScriptHost.submit` только после успешного
завершения скрипта и конвертации результата. Если скрипт упал, команды не доставляются.

Применение команд — ответственность вызывающего кода. Runtime не мутирует движок и не знает,
что означает `ALERT`; это решает интеграционный слой (Activity, диалог, AI и т.п.).

## Runtime API

```kotlin
val runtime = LuaScriptRuntime(config = LuaScriptConfig(...), seed = 42L)
val script = runtime.loadOrThrow("npc/guard.lua", source)
val result = script.callOrThrow(
    "decide",
    arguments = listOf(ScriptValue.MapValue(...)),
    host = host,
)
```

`load` компилирует и валидирует исходник, возвращая `Result<LuaScript>`; `loadOrThrow` — удобная
обёртка. `call` создаёт свежую песочницу, выполняет top-level chunk, затем указанную функцию и
возвращает `Result<LuaScriptResult>`:

```kotlin
data class LuaScriptResult(
    val value: ScriptValue,
    val logs: List<String>,
    val commands: List<ScriptCommand>,
    val instructionsExecuted: Int,
)
```

Несколько возвращаемых значений экспортируются как `ListValue`, отсутствие значения — `Nil`.
Top-level chunk выполняется при каждом вызове, поэтому он должен содержать определения функций,
а не одноразовые side effects.

`LuaScriptConfig`:

| Поле | По умолчанию | Смысл |
|---|---:|---|
| `maxInstructions` | `100000` | Бюджет bytecode-инструкций на вызов, включая top-level chunk |
| `maxLogLines` | `64` | Максимум строк `print` |
| `maxStringLength` | `4096` | Максимум длины строки на границе, в логе и payload |
| `maxSourceLength` | `262144` | Максимум исходника |
| `maxResultEntries` | `1024` | Максимум узлов в аргументах/результате |
| `maxCommandPayloadEntries` | `32` | Максимум полей одной команды |
| `maxCommandsPerCall` | `256` | Максимум команд за вызов |
| `allowCommands` | пусто | Allowlist типов команд |

Все числовые лимиты должны быть `>= 1`; нарушение даёт `CONFIG_INVALID`.

## Детерминизм и бюджет

- Нет wall clock, `os.time`, `os.clock`, `Random.Default`, `kotlin.random`, hash-order в
  экспорте или параллельных потоков.
- Каждый вызов: новый `Globals`, новый SplitMix64-поток из `(seed, tick)`, свежий бюджет.
- Порядок команд — порядок вызовов `host.submit`; payload сортируется по ключу.
- Экспорт карт сортируется по ключу; списки сохраняют порядок.
- `maxInstructions` считается по bytecode-инструкциям через `DebugLib.onInstruction`. Хук
  установлен всегда, но сам `debug` скрипту не виден. Бюджет включает top-level chunk и
  entry-функцию; при исчерпании выбрасывается `BUDGET`.
- Глубина вызовов ограничена LuaJ (`LuaThread.MAX_CALLSTACK = 256`) и отдельно не настраивается.
- Память на скрипт не ограничивается: LuaJ не даёт heap-бюджет, JVM heap общий. Косвенно память
  ограничивают инструкции, длина строк, лог, размер результата и очередь команд.
- `pcall` может перехватить ошибку скрипта, но не отменяет бюджет: следующая инструкция снова
  упрётся в лимит. Перехват запрещённых глобалов не даёт доступа к ним.

## Ошибки

`LuaScriptException` несёт стабильный `code`:

| Код | Когда |
|---|---|
| `CONFIG_INVALID` | Некорректный `LuaScriptConfig` |
| `SYNTAX` | Исходник не компилируется |
| `RUNTIME` | Ошибка выполнения Lua (`error`, арифметика, индексация и т.п.) |
| `BUDGET` | Исчерпан `maxInstructions` |
| `FORBIDDEN_GLOBAL` | Чтение `os`/`io`/`debug`/`load` и других запрещённых имён |
| `INVALID_ARGUMENT` | Аргумент, payload или вызов хоста неверного типа/размера |
| `INVALID_RESULT` | Результат содержит функцию/userdata/thread, cyclic table, bad key |
| `FUNCTION_NOT_FOUND` | Скрипт не определяет entry-функцию |
| `COMMAND_INVALID` | Некорректный `ScriptCommand` |
| `COMMAND_NOT_ALLOWED` | Тип команды не входит в allowlist |
| `LIMIT_EXCEEDED` | Строка/лог/результат/payload/очередь больше лимита |
| `HOST_FAILED` | Исключение в `tick`/`snapshot`/`submit` или невалидный snapshot |

Сообщения санитизируются: берётся первая строка ошибки Lua, убирается `vm error:` и
traceback, ограничивается длина. Java-классы, stack traces и пути хоста в сообщения не попадают.
Коды — контракт; текст сообщения парсить нельзя.

## Сохранения и replay

Скрипты — версионируемый контент, а не runtime-состояние. Для воспроизведения нужно хранить:

1. версию/содержимое скрипта (content hash или явную версию);
2. `LuaScriptConfig`, включая allowlist;
3. seed и tick, а также версию формата `ScriptValue`/snapshot;
4. входные аргументы вызова и версию snapshot-схемы;
5. отправленные команды в порядке очереди (для аудита и повторного применения).

Wall clock в скриптах нет, поэтому replay не зависит от времени запуска. Один и тот же
`(script, seed, tick, args, snapshot)` даёт те же значение, лог, команды и число инструкций.
Изменение скрипта или seed — новое событие контента; старые replay не должны молча получать
другой результат. Скрипты и seed входят в версионируемый контент/сейв, а не в `GameSave v1`
напрямую: формат `GameSave` не меняется этим модулем.

## Интеграция с Activity и диалогами

Рекомендуемый путь:

1. Content loader загружает `.lua` из контента и валидирует его через `LuaScriptRuntime.load`
   на этапе загрузки контента (fail closed).
2. Интеграционный слой реализует `ScriptHost` поверх read-only view Activity/диалога:
   `tick` — игровое время, `snapshot` — флаги, `questStats`, выбранные узлы и параметры,
   `submit` — очередь команд.
3. Allowlist настраивается по источнику: например, `SET_FLAG`, `ADD_REPUTATION`,
   `ADVANCE_STEP`, `OPEN_DIALOGUE`, `ALERT`. Никаких `SET_STATE`/`MUTATE_ENGINE` команд.
4. После `call` интеграционный слой применяет `result.commands` через существующие
   Activity/dialogue API, соблюдая порядок и идемпотентность по `commandId`/tick.
5. Ошибки `LuaScriptException` логируются с `stableCode`; для контента это ошибка загрузки, а не
   silent fallback. Для runtime-ошибок допустим безопасный default (например, «ничего не
   делать»), но он должен быть явным и версионированным.

Скрипты не должны быть источником истины о состоянии: состояние остаётся в Activity/PlayerState,
а скрипт — чистая функция плюс команды.

## Ограничения и non-goals

- Нет прямого доступа к Kotlin/Java-объектам, `luajava`, файлам, сети, процессам, env.
- Нет `os`, `io`, `package`, `debug`, `require`, `load`, `dofile`, `loadfile`,
  `collectgarbage`, `coroutine`, `bit32`.
- Нет per-script memory cap и нет вытеснения по памяти; JVM heap общий.
- `maxStringLength` проверяется на границе (результат, аргументы, лог, payload), а не после каждой
  строковой операции. `string.rep` или конкатенация внутри Lua могут выделить больше памяти до
  экспорта; реальный предохранитель — instruction budget и heap процесса.
- Нет полноценной Lua 5.3 `utf8`; subset задокументирован выше.
- Нет автоматического применения команд и нет знания о доменных командах — это граница хоста.
- Нет hot reload внутри вызова: перезагрузка скрипта — новый `LuaScript`/новый контент-хэш.
- Нет production multiplayer-семантики: модуль не решает авторитетность команд и rollback.
- Вызовы не потокобезопасны: LuaJ имеет общий статический `MathLib.MATHLIB` и метатаблицу
  `LuaString`, поэтому один runtime/скрипт нельзя вызывать параллельно. В детерминированном
  игровом цикле вызовы и так последовательны.

## Проверки

```bash
./gradlew :lua-scripting:test :lua-scripting:check
```

Тесты покрывают sandbox (os/io/package/debug/loadfile/require, print, RNG, utf8), детерминизм,
синтаксис/runtime/budget/forbidden/oversized, конвертацию и отказ неподдерживаемых типов,
сортировку карт, allowlist/валидацию/порядок команд, read-only snapshot и точный пример
геймплейного скрипта.
