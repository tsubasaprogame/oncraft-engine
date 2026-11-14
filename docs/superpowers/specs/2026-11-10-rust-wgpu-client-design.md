# Design: единый Rust + wgpu клиент — protocol foundation и транспорт

- **Дата:** 2026-11-14
- **План-родитель:** [2026-11-10-multi-backend-render-optimization.md](../plans/2026-11-10-multi-backend-render-optimization.md)
- **Область:** Task 3 (`oncraft-protocol`) и транспортная часть Task 4
  (`oncraft-client-core`, `oncraft-native`). wgpu, winit и GPU-устройства
  сюда не входят — они начинаются с Task 5.
- **Контракт-источник:** `render-api/src/main/kotlin/org/oncraft/render/api/RenderContract.kt`, `RENDER_SCHEMA_VERSION = 1`.

## 1. Решение

Создаётся workspace `render-client-rs/` с одним crate `oncraft-protocol`. Crate —
совместимое по байтам зеркало Kotlin-контракта на serde: DTO, JSON Lines framing,
проверка `type`/`schemaVersion` и общий лимит сообщения 8 MiB. Все fixture-файлы —
реальные байты с провода существующего моста, не выдуманные примеры.

Имя каталога — `render-client-rs`, потому что `render-client/` уже занят
Kotlin-модулем `:render-snapshot-client` (переименование зафиксировано коммитом
`9eb73d72`).

## 2. Crate-структура и правило зависимостей

Пять crate-ов вводятся постепенно, по одному на задачу плана. В Task 3
материализуется только первый:

```text
render-client-rs/
  Cargo.toml                    # workspace, pinned deps, Cargo.lock в git
  rust-toolchain.toml           # stable
  fixtures/                     # versioned реальные сообщения с провода
  crates/
    protocol/                   # Task 3 — только serde/DTO/framing
    client-core/                # Task 4 — без wgpu
    wgpu-renderer/              # Task 5 — единственный crate с wgpu
    native/                     # Task 4 (TCP runtime), Task 5 (окно)
    web/                        # Task 8 — WASM/WebSocket
```

```text
protocol ◄── client-core ◄── wgpu-renderer ◄── native
      ▲            ▲               ▲
      └────────────┴───────────────┴──────── web
```

- `protocol` не зависит от `client-core` и не знает ни wgpu, ни winit, ни std::net.
- `native`/`web` — только shell: транспорт, окно/canvas, ввод, audio.
- Два распространяемых пакета: native executable и WASM package; это один исходный
  клиент, но не один бинарник.

## 3. Протокол: что именно зеркалим

### 3.1. Типы сообщений

`RenderMessageType` в Kotlin (по состоянию main 2026-11-14) — **пять** значений:
`SNAPSHOT`, `COMMAND`, `COMMAND_ACK`, `PROTOCOL_ERROR`, `SNAPSHOT_DELTA`.

> План Task 3 перечислял три серверных типа: `SNAPSHOT_DELTA` вошёл в контракт
> 2026-11-11 (`d775069f`), после написания плана, и мост его реально отправляет.
> Rust `RenderServerMessage` содержит **четыре** варианта; `COMMAND` остаётся
> только клиентским направлением и как серверное сообщение отклоняется — так же,
> как в `RenderJson.decodeServerMessage`.

### 3.2. Семантика полей

- Serde-имена и default-значения — 1:1 из `RenderContract.kt`. Отступление от
  data class — это баг совместимости, а не «деталь реализации».
- Jackson работает с `FAIL_ON_UNKNOWN_PROPERTIES = false`: serde по умолчанию
  игнорирует неизвестные поля — это и есть нужное поведение. Никаких
  `deny_unknown_fields`.
- Все опциональные поля Kotlin (`= null`, `= emptyList()`, `= 0`, `= false`, `= RenderReward()`)
  становятся `#[serde(default)]`. Отсутствие ключа в JSON — норма, не ошибка.
- Числа: `Long` → `i64`, `Int` → `i32`, `Float` → `f32`, `Double` → `f64`,
  позиция `RenderPoint { x, y }` — отдельная структура, не кортеж.
- Enum-ы сериализуются SCREAMING_SNAKE как в Kotlin (`START_TURN`,
  `READY_TO_TURN_IN`, `SNAPSHOT_DELTA`); serde rename не нужен, но тест обязан
  это зафиксировать, чтобы rename не появился молча.
- `type` — дискриминатор верхнего уровня; `schemaVersion` обязателен и равен 1
  у всех сообщений, включая ошибку протокола.
- Kotlin-аннотации `@JsonInclude(NON_EMPTY/NON_DEFAULT/NON_NULL)` влияют только
  на кодирование Kotlin-стороны. Rust-декодер обязан принимать поля как с этими
  значениями, так и с отсутствующими. Rust-кодирование команд не обязано
  воспроизводить NON_*-пропуски (мост декодирует толерантно), но обязано не
  посылать значений вне enum-ов.

### 3.3. Framing и границы

- Транспорт — JSON Lines: одно сообщение = одна строка без `\n` внутри, UTF-8.
- Общий лимит сообщения — `MAX_RENDER_MESSAGE_BYTES = 8 * 1024 * 1024`, симметрично
  `LimitedLineReader` моста. Лимит считается по байтам строки, не по символам:
  кириллица в `title`/`body` диалогов занимает больше одного байта.
- `JsonLinesDecoder` — инкрементальный: `push(&[u8]) -> Vec<RenderServerMessage>`.
  Хранит частичный буфер, переживает разрыв UTF-8 codepoint между read-ами,
  разбиение `\n` между read-ами, пустые строки (пропуск), CRLF не производится
  (мост пишет `\n`; `\r` перед `\n` считается частью строки и валит JSON-парс —
  это фиксируется тестом, чтобы поведение было явным).
- Сообщение сверх лимита — `ProtocolError::MessageTooLarge`; соединение после
  этого считается непригодным (задача Task 4 — connection generation), буфер
  сбрасывается, частичный снапшот наружу не отдаётся. Аллокации ограничены
  самим лимитом.
- CRLF: мост пишет `\n`, но хвостовой `\r` — JSON-whitespace и для serde_json,
  и для Jackson моста, поэтому CRLF-строка декодируется нормально. Поведение
  зафиксировано тестом, а не оставлено на усмотрение реализации.

### 3.4. Порядок и идемпотентность

- `sequence` монотонен внутри соединения. Транспорт-level проверка монотонности —
  не задача `protocol` (у протокола нет состояния соединения); это контракт
  Task 4 (`client-core`/`native`), фиксируется здесь, чтобы не реализовать дважды.
- Переподключение сбрасывает порядок через connection generation; устаревшие
  снапшоты отклоняются владельцем состояния, не декодером.
- `RenderCommand.commandId` уникален; дедупликация повторов — на стороне моста
  (`CommandGate`), Rust только не переиспользует id (Task 4).
- Дельта (`SNAPSHOT_DELTA`) применяется только к `baseSequence`, который клиент
  уже держит; дельта на неизвестную базу не применяется, а запрашивает полный
  снапшот. Само правило применения — Task 4; `protocol` только декодирует.

## 4. Fixture-политика

- `fixtures/snapshot-v1.json` — уже снятые с живого моста байты (коммиты
  `d0952f65`, `ea0d9458`); копируется в `render-client-rs/fixtures/` как есть.
- `command-v1.json`, `command-ack-v1.json`, `protocol-error-v1.json` — тоже
  реальные сообщения: команда кодируется shared Kotlin-энкодером
  (`RenderJson.encode`), ACK и ошибка снимаются с живого моста. Руками JSON не
  пишется: fixture, написанный по схеме, проверяет фантазию автора.
- Тест `schema_v1` обязан провалиться при рассинхроне с Kotlin-контрактом:
  тест читает fixture как строку и сравнивает декодированные значения, а не
  «примерно похожие» структуры.

## 5. Выбор backend-а и retirement gates (фиксация на будущее)

Реализации нет до Task 5/7/8; фиксируются границы, чтобы Task 3 не вырос:

- Native: `--backend auto|dx12|vulkan|gl`. Основные на RX 9070 XT — DX12 и
  Vulkan; GL — downlevel/best-effort fallback, ограничения записываются честно.
  `auto` обязан репортить фактический backend, а не запрошенный.
- Browser: `?gpu=auto|webgpu|webgl2`; auto пробует WebGPU и явно падает на
  WebGL2 с видимым диагностическим сообщением, не чёрным canvas.
- `:render-lwjgl` и `render-dx12` не удаляются до прохождения native parity
  (Task 6), backend matrix + soak (Task 7) и WASM parity (Task 8). Удаление —
  отдельное изменение с записанным gate, не побочный эффект.

## 6. Тесты Task 3

| Тест | Что фиксирует |
|---|---|
| `schema_v1` | каждый enum каждого текущего сообщения SPACE/PLANET/FACILITY/комбат-потоков; defaults; аддитивные неизвестные поля не ломают декод; malformed JSON; неверный `schemaVersion`; неверный `type`; `COMMAND` как серверное сообщение отклонён |
| `json_lines` | split UTF-8 codepoint; несколько сообщений в одном read; пустые строки; ровно 8 MiB; сверх лимита; CRLF-поведение |
| `commands` | round-trip всех 19 `RenderCommandKind`, id команд, optional-поля `null`-able |

Критерий готовности: `cargo fmt --check`, `cargo test -p oncraft-protocol`,
`cargo clippy -p oncraft-protocol --all-targets -- -D warnings` — зелёные;
fixture-тесты читают файлы из `render-client-rs/fixtures/`.

## 7. Что не входило в Task 3

- Никаких wgpu/winit/бэкендов — первый GPU-контакт только в Task 5.
- Никакого TCP-клиента и потоков — сделано в Task 4 (§8).
- Никакого применения дельт и интерполяции — сделано в Task 4 (§8).
- Никаких изменений в Kotlin-контракте: направление совместимости одно,
  Rust подстраивается под `RenderContract.kt`, не наоборот.

## 8. Task 4: client-core и native TCP-транспорт

### 8.1. `oncraft-client-core` — состояние без GPU

`SnapshotState` хранит снапшот вместе с номером `sequence`, от которого он
посчитан. `apply_delta` возвращает `false` на чужую `baseSequence` и не меняет
состояние: молчаливое применение показало бы неверный мир без следа в логах.

`ClientRuntime` — единственное место, где решается «применять сообщение или
нет». Поколение соединения увеличивается на каждом `begin_connection`;
`sequence` сервера начинается заново после переподключения, и без поколения
старая дельта применилась бы к новому состоянию.

Интерполяция сглаживает только позицию, курс и скорость. Курс идёт по
кратчайшей дуге: переход `2π → 0` иначе дал бы полный оборот за кадр.
Авторитетные поля (`id`, hull, модули) не сглаживаются.

Отсечение кадра (`prepare_frame`) возвращает стабильный порядок: игрок первым,
остальные по `id`. Инвариант `visible + culled == input` проверяется тестом.

### 8.2. `oncraft-native` — сокет и CLI

- Один поток-читатель владеет чтением; состояние меняется под короткой
  блокировкой `Mutex<ClientRuntime>`. Запись команд идёт из вызывающего потока.
- Команды получают id с префиксом поколения, поэтому ACK старого соединения
  не подтвердит команду нового. Очередь ожиданий ограничена
  `MAX_PENDING_ACKS = 1024`, симметрично `CommandGate` моста.
- `shutdown` сначала закрывает сокет, затем `join` читателя: иначе `join`
  ждал бы следующего пакета от моста.
- CLI разбирается вручную, без `clap`: шесть флагов не окупают дерево
  зависимостей. Неизвестный флаг — ошибка, а не молчаливый пропуск.
- `--dump-snapshot` пишет **нормализованный** JSON (поля с default-значениями),
  а не байты с провода. Байтовая точность проверяется fixture-тестами;
  дамп нужен для сравнения полей и диагностики.
- CLI не отправляет команды: отправка в живой мост меняет игровое состояние
  (автопилот, ход), а Task 4 не требует этого для parity. Команда и ACK
  проверяются тестом против локального TCP-сервера и живым fixture-снятием.

### 8.3. Ограничение: база интерполяции при включённых дельтах

`ClientRuntime.previous` обновляется только полным снапшотом. Пока мост
запускается с `deltaEnabled = false` (значение по умолчанию в `BridgeMain`),
это корректно: каждый мир-апдейт приходит полным снапшотом. Если дельты
включить для 40k-бенчмарка, `previous` останется на последнем полном
снапшоте, и интерполяция растянет движение через все дельты.

Правильное решение — хранить предыдущие визуальные значения только для
изменившихся кораблей (`O(changed)` на дельту), а не копировать состояние
целиком (`O(ships)`). Это отдельная задача перед включением `SNAPSHOT_DELTA`
в клиенте, а не часть Task 4: сейчас путь недостижим в рабочем запуске.

### 8.4. Проверено

`cargo test --workspace` — 67 тестов (protocol 29, client-core 26, native 12).
`cargo clippy --workspace --all-targets -- -D warnings` и `cargo fmt --check`
зелёные. Живая проверка: `oncraft-native --connect-seconds 5` против
`:render-bridge` получил `sol/PLANNING/SPACE`, 1 корабль, 11 тел, игрока
`Ranger` 200/200 и записал дамп. В `PLANNING` мир заморожен, поэтому за
5 секунд пришёл один снапшот — это поведение моста, а не остановка чтения.

`render-client-rs/tests/protocol_parity.py` из плана не запускался: Python
на машине отсутствует (только заглушка Microsoft Store). Живая проверка
выполнена самим Rust-клиентом, что для parity сильнее скрипта: он разбирает
те же байты тем же кодом, который пойдёт в рендерер.

## 9. Task 5: wgpu-renderer

### 9.1. Что реализовано

`oncraft-wgpu-renderer` — единственный crate с `wgpu = "=30.0.2"`. В него входят:

- выбор backend-а (`auto|dx12|vulkan|gl`), instance/adapter/device/queue,
  surface для окна и offscreen-цель для headless;
- два пайплайна: сцена (инстансные корабли, depth `Less`) и небо
  (fullscreen-triangle, три слоя одним draw call, `fract` против шва);
- упаковка `ShipInstance` (20 float / 80 байт: матрица 4×4 + цвет) и
  ортографическая проекция по видимому прямоугольнику камеры;
- `RenderLifecycle`: 1..=3 кадра в полёте, запрет нулевого размера,
  монотонный номер кадра, поколение истории, идемпотентный shutdown;
- `native::render_loop`: снапшот → визуальные корабли → камера на игроке →
  `PreparedFrame` через `prepare_frame`.

### 9.2. Как это проверено без GPU

На хосте после сбоя `dxgmms2.sys` создание D3D12 device запрещено, а GPU-приёмка
разрешена только в Windows Sandbox с `<VGpu>Disable</VGpu>` и `--adapter warp`.
Поэтому использован CPU-бэкенд `wgpu` 30 — **NOOP**:

- он включается только через `NoopBackendOptions::enabled()`, в `auto` не
  выбирается и в production-сборку не попадает (`noop` есть только
  в dev-dependencies);
- wgpu-core прогоняет реальную валидацию: WGSL-модули, layouts, пайплайны,
  bind groups и render passes;
- тесты рисуют пустой кадр, кадр с кораблями, кадр после resize и после
  роста инстансного буфера сверх начальной ёмкости.

Итог: 103 теста в workspace, clippy `-D warnings` и `fmt --check` чистые.
Пиксели не проверялись: NOOP их не производит, и выдавать это за визуальную
приёмку нельзя.

### 9.3. Что осталось до закрытия Task 5

- `crates/native/src/window.rs`: winit 0.30 shell и живой surface. Код можно
  компилировать на хосте, но запускать — только в песочнице;
- захваты `capture_native.py` и сравнение композиции с DX12/OpenGL;
- прогон DX12 → Vulkan → GL, запись фактического backend-а и fallback-ов.

Эти пункты не отмечены выполненными: без живого устройства они не проверяемы,
а объявлять их пройденными по компиляции нельзя.

### 9.4. Границы среза

- Рисуются корабли и небо; тела планет, джойнт-поинты и HUD появятся
  следующими срезами. Игровых правил в рендерере нет.
- GPU-таймеры не подключены: `gpu_pass_ms` пуст, а не заполнен нулями.
- `compare`-код и upscale отсутствуют; `ViewDescription.render_size` уже
  отделён от `display_size`, чтобы не менять контракт позже.

## 10. Task 6: команды и модель представления (CPU-часть)

### 10.1. `CommandRuntime` — единственный источник команд

`client-core::commands` выдаёт id вида `<generation>-<sequence>`, поэтому
ACK старого соединения не может подтвердить команду нового. Очередь
ограничена `MAX_PENDING_COMMANDS = 1024`, повторный id отклоняется:
два одинаковых id делают ACK неоднозначным.

`ClientRuntime` больше не хранит очередь сам — он делегирует её
`CommandRuntime`. `issue_command(kind, now_ms)` создаёт и регистрирует
команду одним вызовом; `expire_commands(now_ms, timeout_ms)` снимает
просроченные. Время передаёт вызывающий: тест проверяет истечение без
`sleep`, а игровая симуляция эти часы не видит.

ACK на неизвестную команду даёт отдельное событие `AckUnknown`, а не
«успех»: UI не должен показывать подтверждение тому, чего он не отправлял.
`native::BridgeClient::send` переведён на `issue_command`.

### 10.2. `PresentationModel` — что показывать

`client-core::presentation` выводит из снапшота:

- экран `SPACE/PLANET/FACILITY` из `location.kind`;
- диалог с репликами ровно в том виде, в каком их прислало ядро;
- активности со статусом, прогрессом и наградами;
- рынок с офферами и продаваемыми экземплярами;
- `empty_activities()` — явный признак пустого списка.

Выдуманный `choiceId` возвращает `None`: UI не создаёт кнопку, которой
не было в снапшоте. Пустой список активностей не подменяется демо-карточкой —
макет не протекает в живой клиент.

CLI получил `--presentation`: печатает модель и для файла (`--snapshot`),
и для живого моста.

### 10.3. Проверено

120 тестов в workspace (client-core 43, native 17, protocol 29,
wgpu-renderer 32), clippy `-D warnings` и `fmt --check` чистые.
Живой прогон против `:render-bridge` напечатал
`screen=SPACE credits=1000 player=Ranger activities=1 empty_activities=false`
и активность `mechanics_showcase` со статусом `ACTIVE`. Мост остановлен,
порт 4747 закрыт.

### 10.4. Что осталось

- winit-shell (`native/window.rs`), ввод и `native/audio.rs`;
- текстовые оверлеи (`wgpu-renderer/overlay.rs`, `text.rs`) — нужен
  atlas шрифта и проверка русского текста;
- живые сценарии `live_commands.py` / `live_interactions.py` — Python
  на машине отсутствует, а окно требует GPU-приёмки в песочнице.

## 11. Task 6: слой ввода (CPU-часть)

### 11.1. Намерение вместо готовой команды

`client-core::input` вводит `Action` — то, что хочет сделать игрок, без
командного id и без полей протокола. `command_for(action, snapshot, id)`
строит `RenderCommand` и до отправки сверяет его с последним снапшотом:

- `START_TURN`, `REQUEST_LANDING`, `COMPLETE_LANDING`, `START_COMBAT` —
  только в `PLANNING`;
- `ENTER_FACILITY`/`TAKEOFF` — только на планете, `LEAVE_FACILITY`/
  `START_HUB_DIALOGUE` — только на станции;
- jump point, facility, weapon slot, activity и choice должны существовать
  в снапшоте; выдуманный id не превращается в команду;
- отключённая реплика и недоступные `canAccept`/`canTurnIn` отклоняются;
- покупка проверяет `stock`, `canBuy` и кредиты, продажа — что экземпляр
  действительно в `sellableInstanceIds`;
- `targetId` у activity и market, `sessionId`+`choiceId` у диалога —
  ровно те поля, которые читают `CommandGate` и `InteractionBoundary`.

`ClientRuntime::issue_action` проверяет намерение, не клонируя снапшот:
состояние и очередь команд — разные поля одного владельца. `native`-клиент
получил `send_action`, который пишет команду в сокет после проверки.

### 11.2. Проверено

- тест `every_command_kind_is_reachable_from_an_action` проходит все
  **20** `RenderCommandKind` на четырёх контекстах (космос, бой, планета,
  станция) и падает, если два действия ведут к одной команде;
- тесты отказов: чужая фаза, чужой экран, неизвестный jump point/slot/
  choice/activity/instance, disabled choice, `canAccept=false`,
  `canTurnIn=false`, нехватка кредитов, нехватка stock, `quantity <= 0`,
  повторная посадка;
- два TCP-теста `oncraft-native`: `send_action` отправляет
  `sessionId`+`choiceId` и получает поколение в id; выдуманный choice
  отклоняется до записи в сокет и не попадает в очередь.

Итог: **128 тестов** в workspace, clippy `-D warnings` и `fmt --check`
чистые.

### 11.3. Что осталось из ввода

- Раскладка клавиш и мыши под winit (`native/input.rs`): какой код клавиши
  даёт какое `Action`. Это зависит от окна и проверяется в песочнице;
- hit-testing: экранные координаты → мировые, выбор цели кликом. Требует
  обратной матрицы камеры и проверки на живом окне;
- текстовые оверлеи и аудио, как и раньше, ждут GPU-сессии.
