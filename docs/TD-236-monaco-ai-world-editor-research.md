# TD-236: Monaco + AI World Editor — исследование

Дата: 2026-11-07
Тип: исследование архитектуры, без реализации
Статус реализации: см. `TD-REGISTRY.md`
Связь: `ARCHITECTURE.md`, `AI_CONTEXT.md`, `ui-web/README.md`, `content/README.md`, `docs/GALAXY.md`, `docs/adr/002-render-bridge-and-llm.md`

> Документ фиксирует предварительную архитектурную оценку. Код и документация
> изучены, но OnCraft в рамках этого исследования не запускался. Число тестов,
> успешность полного build и фактическая работоспособность существующих entry
> points здесь не подтверждались новым запуском.

## 1. Короткий вывод

**MVP выглядит умеренно сложным: значительная часть основания уже существует.**

Для первого полезного среза не нужно встраивать VS Code, писать новый движок или
сразу делать визуальный 3D-редактор. Достаточно соединить уже существующие
`ui-web`, JSON-контент, валидаторы, игровой запуск и Gradle-сборку через новый
безопасный editor API.

Субъективная оценка сложности:

| Объём | Сложность | Комментарий |
|---|---:|---|
| Monaco + чтение/запись разрешённых файлов + diff/undo | 4/10 | в основном web UI и дисциплина файлового API |
| AI World Builder поверх JSON + validation + restart | 5–6/10 | главная работа — typed operations и проверка результата |
| Play/logs/tests/build + snapshots + автономное исправление | 6–7/10 | нужна надёжная оркестрация процессов и диагностика |
| Полноценный 3D Scene Editor + gizmos + hot reload | 8–9/10 | отдельный большой проект, не блокер AI MVP |

Это не оценка сроков. Сроки зависят от качества существующих запусков,
покрытия content validation и требуемой автономности агента.

## 2. Что уже даёт OnCraft

| Основание | Почему это важно |
|---|---|
| `ui-web`: React + TypeScript + Vite | Monaco добавляется как компонент существующего web UI; полноценный VS Code не нужен |
| `ui-web/server/runtime-server.mjs` | уже существует loopback-адаптер между браузером и локальными процессами |
| `content/` и data-driven JSON | агент может создавать миры как типизированные изменения контента |
| `content/galaxy`, `content/systems`, `content/activities` и остальные реестры | первый MVP может покрывать системы, маршруты, объекты, NPC и Activity |
| `content-validator` | часть ошибок можно отклонять до запуска игры |
| `render-api`, `render-bridge`, `render-lwjgl` | транспорт игрового состояния и команд уже отделён от домена |
| Версионированные DTO и `CommandGate` | хороший прецедент для отдельного версионированного editor protocol |
| Gradle tasks и packaging | build orchestration можно сделать над существующими задачами |
| ADR 002, канал B (LLM/chat) | архитектурное развитие в сторону LLM уже предусмотрено |

Важно: текущий HUD layout editor редактирует интерфейс, но не является World
Editor. Существующий model editor также не заменяет scene/world editing, хотя
может быть полезен как самостоятельный инструмент.

## 3. Граница ответственности Monaco

Monaco даёт текстовый редактор: подсветку, completion, diagnostics, diff,
minimap, мультикурсор и поиск в модели документа.

Monaco **не даёт автоматически**:

- проводник по проекту и разрешения файловой системы;
- запуск/остановку игры и управление процессами;
- терминал, debugger и расширения VS Code;
- понимание связей контента OnCraft;
- права агента на изменение мира;
- транзакции, историю, откат и build pipeline.

Следовательно, Monaco — только view для редактирования и diff. Значение появляется
из editor backend и typed content operations.

## 4. Предлагаемая архитектура

```text
┌──────────────────────────── ui-web ────────────────────────────┐
│ World Editor / Monaco / Agent chat / Diff / Validation / Logs │
└──────────────────────────────┬─────────────────────────────────┘
                               │ /api/editor/* или /ws-editor
                               ▼
                    Local Editor Adapter (Node)
                               │
              ┌────────────────┼─────────────────┐
              ▼                ▼                 ▼
       Workspace Service  Content Service  Process Orchestrator
       allowlisted FS     typed JSON ops    play/stop/restart
       read/write/lock    schema/refs       logs/tests/build
       diff/snapshots     validation        fixed task allowlist
              │                │                 │
              └────────────────┴─────────────────┘
                               │
                    existing OnCraft content/runtime

Gameplay path remains separate:
ui/game client → render commands → render bridge → tick boundary → simulation
```

### Ключевое решение

**Editor protocol не должен стать расширением gameplay `render-api v1`.**

Запись файла, запуск Gradle, restore snapshot и чтение логов — операции
рабочей среды разработки, а не игровые команды. Их не надо пропускать через
`CommandGate` и tick boundary. Наоборот, детерминированная симуляция должна
остаться изолированной от недетерминированного LLM и файловых изменений.

Связь с ADR 002 сохраняется: LLM остаётся внешним асинхронным адаптером.
Если агент в будущем сможет влиять на живую игровую сессию, игровые действия
должны пройти отдельное преобразование в разрешённые game commands и обычную
tick-границу.

## 5. Минимальный editor/agent contract

Ниже — смысловой контракт, а не окончательный список HTTP endpoints.

```text
project.root
project.files
project.read
project.write

content.describe
content.create
content.update
content.delete
content.validate
content.references

editor.diff
editor.history
editor.undo
snapshot.create
snapshot.restore

play.start
play.stop
play.restart
logs.read
tests.run
build.configure
build.run
```

Для агента предпочтительны операции уровня предметной области:

```text
galaxy.createSystem
system.addPlanet
system.addStation
system.addRoute
blueprint.createNpc
activity.createDraft
```

Такой слой надёжнее свободной генерации JSON: он может заполнять обязательные
поля, контролировать ID, проверять ссылки и возвращать структурированные ошибки.
Monaco остаётся доступным для ручной правки и просмотра diff.

## 6. Безопасность и разрешения

Нельзя превращать localhost web server в универсальный файловый и shell API.
Даже loopback-интерфейс требует защиты от случайных/вредных запросов из
браузерного контекста.

Минимальные требования:

1. Один явно выбранный workspace root; канонизация путей и запрет выхода через
   `..`, symlink и alternate path forms.
2. Allowlist расширений и каталогов; отдельные запреты для secrets, user settings,
   `.git` internals и произвольных бинарников.
3. Нет `agent → arbitrary shell`. Разрешены только заранее описанные команды
   вроде конкретных Gradle tasks с фиксированными аргументами.
4. Лимиты размера файлов, числа операций, времени процесса и размера логов.
5. Явная классификация операций: read-only, reversible write, process execution,
   destructive. Опасные операции требуют подтверждения пользователя.
6. Каждая AI-операция получает ID, причину, список затронутых файлов и результат.
7. API keys только в пользовательских настройках/хранилище, никогда в content,
   Git, логах, snapshots или prompt context.
8. Защита WebSocket/HTTP от нежелательных Origin и одновременных клиентов;
   loopback alone не считается авторизацией.

## 7. Изменения, diff и откат

Нужна транзакция изменений редактора, отдельная от replay игровой симуляции.

```text
User intent
  → agent plan
  → content transaction
  → workspace changes
  → validation
  → diff
  → accept / reject
  → snapshot or Git commit
  → restart/playtest
```

Правила:

- до первой записи сохраняется базовая ревизия;
- optimistic concurrency: файл изменился вне транзакции → не перезаписывать молча;
- failed validation не должна незаметно оставлять половину изменений;
- undo возвращает всю транзакцию, а не последний случайный файл;
- Git полезен как долговременная история, но не заменяет временный preview/staging;
- игровой autosave/replay нельзя использовать как backup исходников контента.

## 8. Почему сначала restart, а не hot reload

Сейчас content загружается при bootstrap и проходит через registries/engines.
Поэтому первый надёжный вариант:

```text
validate → stop session → write accepted content → bootstrap → smoke check
```

Hot reload потребует отдельной модели жизненного цикла:

- какие registries можно заменить;
- что делать с активными ссылками и удалёнными ID;
- как пересоздать runtime состояние без потери save;
- как откатиться, если новый content не прошёл bootstrap;
- как не нарушить детерминизм replay.

Это полезная поздняя фаза, но плохой входной блокер для MVP.

## 9. Этапы реализации

### Этап A — Editor shell

- Monaco dependency и вкладка редактора;
- дерево только разрешённого workspace;
- read/write через editor API;
- JSON diagnostics и базовый diff;
- локальная история транзакций и undo;
- тесты path traversal, concurrency и запрещённых путей.

**Выход:** человек безопасно редактирует content и видит изменения.

### Этап B — JSON World Builder

- typed operations поверх galaxy/systems и 1–2 дополнительных реестров;
- генератор стабильных ID и referential checks;
- agent tools вместо неограниченного shell;
- preview plan/diff и accept/reject;
- validation + restart + чтение ошибок bootstrap.

**Выход:** агент создаёт небольшой играбельный кусок мира.

### Этап C — Closed-loop разработка

- play/stop/restart как управляемые процессы;
- структурированные logs и сопоставление ошибки с файлом;
- разрешённые test/build tasks;
- ограниченный repair loop с максимальным числом попыток;
- snapshots перед каждым автономным циклом;
- итоговый отчёт: изменения, проверки, оставшиеся ошибки.

**Выход:** агент не только генерирует, но и проверяет результат.

### Этап D — Визуальный World Editor

- scene graph и selection;
- визуальное размещение объектов;
- gizmos, property inspector и asset picker;
- preview без небезопасной записи;
- только после этого рассматривать selective hot reload.

**Выход:** работа с миром не требует понимания JSON.

## 10. Первый вертикальный срез

Предлагаемый acceptance scenario:

> Пользователь просит: «Создай новую систему с планетой, станцией и NPC».
>
> Агент показывает план → создаёт typed content transaction → проверяет JSON
> и ссылки → показывает diff → пользователь принимает изменения → создаётся
> snapshot/commit → сессия перезапускается → агент читает результат запуска →
> выполняет узкие проверки → по команде запускает существующий build.

Минимальный DoD:

1. Все новые ID уникальны и все обязательные ссылки разрешаются.
2. До accept файлы проекта не изменены либо находятся в отдельном staging.
3. Reject не оставляет изменений.
4. Ошибка validation возвращается структурированно, а не только текстом LLM.
5. Повторная попытка не дублирует уже созданные сущности.
6. Build/test failure не маскируется под успех.
7. Полный restore возвращает исходное содержимое всех затронутых файлов.

## 11. Проверки, которые понадобятся

| Область | Проверки |
|---|---|
| Workspace | traversal, symlink escape, запрет secrets, размер файла, внешняя модификация |
| Transactions | atomicity, partial failure, undo, repeat/idempotency, concurrent editors |
| Content | JSON schema, references, duplicate IDs, unreachable Activity paths |
| Process | repeated start/stop, stale process, timeout, большой log, nonzero exit |
| Agent | запрещённый tool call, malformed arguments, лимит repair attempts |
| UI | Monaco load/save, diff, reject, потеря соединения, восстановление после restart |
| Integration | созданный мир проходит реальный bootstrap и существующий content validation |

Важно расширить validator там, где сейчас формально корректный JSON может
оставлять битые `imageId`, `locationId` или игровую недостижимость. Валидный JSON
сам по себе не означает играбельный мир.

## 12. Основные риски

| Риск | Последствие | Смягчение |
|---|---|---|
| Агент пишет произвольный JSON | скрытые битые ссылки и неиграбельный мир | typed operations + validators + smoke test |
| Editor API смешан с render protocol | размывание игровых границ и угроза детерминизму | отдельный versioned editor protocol |
| LLM получает shell/filesystem без границ | потеря файлов или secrets | allowlist, approvals, transactions, fixed tasks |
| Автоматический repair loop | бесконечные изменения и ложный «успех» | attempt budget, snapshots, проверяемые exit codes |
| Hot reload слишком рано | рассинхрон registries/runtime/replay | restart в MVP |
| 3D editor в первом scope | MVP откладывается надолго | JSON-first workflow |
| README/датированные docs расходятся с кодом | неверные entry points и ожидания | перед реализацией проверить актуальный код и запуски |

## 13. Личные архитектурные заметки

1. **Самое сильное место OnCraft — data-driven контент.** Его надо использовать,
   а не начинать с редактора координат и красивых gizmos.
2. **VS Code целиком встраивать не нужно.** Monaco покрывает editing surface;
   остальное всё равно должно быть предметным API OnCraft.
3. **Главная единица работы агента — транзакция, а не сообщение в чате.**
   У неё есть plan, files, diff, validation, result и rollback.
4. **Сначала закрыть петлю «изменил → проверил → запустил».** Без неё ИИ будет
   только генератором текста рядом с редактором.
5. **Автономность должна наращиваться постепенно.** Сначала read-only и preview,
   затем обратимые записи, потом fixed tests/build. Деструктивные операции не
   нужны для World Builder MVP.
6. **Editor snapshots и game replay — разные механизмы.** Общие идеи полезны,
   но объединять форматы и жизненный цикл не следует.
7. **Не обещать «ИИ сам собирает любые миры» по первому JSON.** Нужен узкий
   проверяемый вертикальный срез, затем расширение реестров и операций.

## 14. Вне scope первого MVP

- полный VS Code extension host;
- произвольный terminal/shell для LLM;
- hot reload всех content registries;
- универсальный 3D scene editor;
- visual scripting и отладчик скриптов;
- сетевой/multiplayer editor;
- автоматический commit/push без явной политики пользователя;
- самостоятельное исправление произвольного Kotlin-кода движка.

## 15. Что проверить перед реализацией

1. Актуальные команды запуска `ui-web`, bridge и desktop на целевой машине.
2. Существующие validators и список ссылок, которые они ещё не проверяют.
3. Возможность отдельного headless bootstrap/smoke test без полного UI.
4. Минимальный набор Gradle tasks для build и test orchestration.
5. Формат editor transaction и место хранения snapshots.
6. Первая предметная операция: рекомендуется `galaxy.createSystem` с вложенными
   объектами, потому что она сразу проверяет ценность JSON-first подхода.

## 16. Языковая архитектура редактора и мира

### Решение

**Не делать мультиязычную scripting-платформу сразу.** Основным языком мира
остаётся декларативный JSON. Скриптовый runtime не входит в World Editor MVP.
Если позже декларативной модели станет недостаточно, добавляется один
изолированный язык — предпочтительно Lua.

| Слой | Язык/формат | Роль |
|---|---|---|
| Мир, сущности, корабли, NPC, предметы | JSON | канонический data-driven content |
| Условия, задания, переходы | существующие Activity Conditions/Actions | типизированная логика без общего скриптового runtime |
| Команды агента | versioned typed JSON operations | безопасное создание и изменение контента |
| Редактор и его плагины | TypeScript | UI, Monaco и editor adapter; не runtime игрового мира |
| Движок | Kotlin | домен, симуляция, validation и host API |
| Сложная пользовательская логика | Lua, только отдельной поздней фазой | sandbox для модов и event handlers |

Это не «мультиязычный зоопарк»: JSON остаётся единственным сериализуемым
источником истины для content MVP. TypeScript и Kotlin уже существуют в своих
слоях и не становятся языками модов.

### Почему не JavaScript внутри симуляции

JavaScript удобен Monaco и уже используется в web-слое, но его встраивание в
игровой runtime добавляет вторую среду исполнения, отдельную модульную систему,
сложный sandbox и дополнительные риски для детерминизма. Наличие Node в editor
adapter не является причиной исполнять JS внутри JVM/игрового цикла.

**TypeScript остаётся языком редактора, а не поведения NPC и симуляции.**

### Почему не Kotlin Script как язык модов

Kotlin Script близок к движку, но для пользовательских модов даёт слишком
широкую поверхность доступа к JVM, требует compilation/classloading policy и
сложной изоляции. Он не должен становиться способом выполнения сгенерированного
LLM кода с правами движка.

### Почему Lua как возможный будущий вариант

Lua компактен, предназначен для встраивания и позволяет предоставить узкий host
API. Пример желаемого пользовательского кода:

```lua
function on_station_entered(ctx)
    if ctx.player.reputation("miners") >= 20 then
        ctx.dialogue.start("miners_welcome_friendly")
    else
        ctx.dialogue.start("miners_welcome_neutral")
    end
end
```

Это только иллюстрация будущего контракта, а не существующий OnCraft API.
До выбора конкретной Lua-библиотеки требуется отдельная проверка поддержки
JVM 17, ограничений инструкций/памяти, сериализации и приостановки выполнения.

### Обязательный sandbox

Если Lua появится, скрипт получает только allowlisted API:

```text
ctx.world
ctx.player
ctx.npc
ctx.dialogue
ctx.activity
ctx.random — только seeded и привязанный к simulation state
ctx.log
```

Запрещены по умолчанию:

- `os`, `io`, сеть, FFI и загрузка нативных библиотек;
- произвольный доступ к Java/Kotlin-классам и reflection;
- wall clock, не seeded random и внешние источники недетерминизма;
- прямая запись файлов и изменение runtime state в обход game commands;
- бесконечное выполнение без instruction/time/memory budget.

Все мутации преобразуются в разрешённые game commands и применяются на обычной
tick boundary. Replay сохраняет либо детерминированные результаты решений, либо
воспроизводит их по тем же versioned script/content inputs — конкретная модель
требует отдельного TD до реализации scripting.

### JSON Schema и DX в Monaco

До появления скриптов редактор должен получить:

- JSON Schema для каждого поддерживаемого content-типа;
- completion полей, enum values и существующих ID;
- diagnostics обязательных полей и типов;
- referential diagnostics поверх обычной JSON Schema;
- hover documentation и ссылки на документацию;
- go-to-definition/find-references для ID там, где это реализуемо;
- diff и единый форматированный output, чтобы AI не создавал шум перестановками.

JSON Schema проверяет форму документа, но не заменяет доменный validator:
уникальность ID, существование ссылок и достижимость Activity графа остаются
отдельными проверками.

### Язык агента

Агент не должен генерировать произвольные скрипты как основной способ работы.
Он вызывает предметные операции:

```json
{
  "schemaVersion": 1,
  "operation": "system.addStation",
  "systemId": "aurora",
  "station": {
    "id": "aurora_port",
    "name": "Aurora Port",
    "factionId": "miners"
  }
}
```

Editor backend валидирует аргументы, создаёт канонический JSON и включает
результат в транзакцию. Это уменьшает синтаксические ошибки, позволяет проверять
права на каждую операцию и делает изменения воспроизводимыми.

### Условие появления второго языка

Lua не добавляется «на будущее» без потребности. Старт отдельного scripting TD
оправдан только когда есть повторяющиеся пользовательские сценарии, которые:

1. невозможно или заметно неудобно выразить Activity Conditions/Actions;
2. действительно нужны моддерам, а не только агенту;
3. можно ограничить детерминированным host API;
4. имеют acceptance tests для sandbox, replay и производительности.

**Итог:** MVP — JSON + typed operations + JSON Schema. TypeScript для редактора,
Kotlin для движка. JavaScript/Kotlin Script не использовать как язык игровых
модов; Lua рассматривать позже как единственный отдельный scripting layer.
