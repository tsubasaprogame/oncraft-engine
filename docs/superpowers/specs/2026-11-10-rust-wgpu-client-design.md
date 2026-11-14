# Design: единый Rust + wgpu клиент — protocol foundation (Task 3)

- **Дата:** 2026-11-14
- **План-родитель:** [2026-11-10-multi-backend-render-optimization.md](../plans/2026-11-10-multi-backend-render-optimization.md)
- **Область:** только Task 3 — Rust workspace и `oncraft-protocol`. Ни wgpu, ни winit, ни TCP-клиента в этой задаче нет.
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

## 7. Что НЕ входит в Task 3

- Никаких wgpu/winit/бэкендов — первый GPU-контакт только в Task 5.
- Никакого TCP-клиента и потоков — Task 4.
- Никакого применения дельт и интерполяции — Task 4.
- Никаких изменений в Kotlin-контракте: направление совместимости одно,
  Rust подстраивается под `RenderContract.kt`, не наоборот.
