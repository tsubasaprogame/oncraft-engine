# UI Control — локальный контур управления Rust thin client

Локальный endpoint для агентов и автотестов в `oncraft-native` (Rust/wgpu). Он позволяет
прочитать, какие действия сейчас нарисованы в `oncraft.ui-document` overlay, и вызвать
одно из них тем же диспетчером, что и клик мышью.

**Границы среза:** реализован только Rust thin client. Compose `ui-desktop` и web HUD не
трогаются; серверные роли (spectator/director), сетевые capability-токены и эффекты в
этот срез не входят.

---

## 1. Модель угроз и инварианты

- Endpoint **opt-in**: без `--ui-control` listener не создаётся.
- Bind только `127.0.0.1`; LAN и внешние интерфейсы недоступны.
- До любой операции обязательна аутентификация общим токеном; сравнение
  constant-time, токен не логируется.
- Токен в `--ui-control-token` виден локальным процессам в списке аргументов. Для
  постоянной работы использовать `ONCRAFT_UI_CONTROL_TOKEN`.
- Протокол — сырой TCP + JSON Lines, без HTTP/WebSocket: страница в браузере не может
  обратиться к порту через `fetch`/`WebSocket`. Локальный процесс, знающий токен, может.
- **Нет игровой власти.** Endpoint отдаёт только действия UI-документа и
  `close-selection`. `BuyItem`, `SellItem`, `ChooseDialogue`, `AcceptActivity`,
  `TurnInActivity`, `EnterFacility`, `Takeoff`, `Refuel` и выбор слотов/строк в список
  не попадают и вызвать их нельзя.
- Действие валидируется по **текущему кадру**: индекс, `id`, `screen` и `payload`
  сверяются с заново построенным списком. Устаревший индекс или чужой экран не
  применяются.
- Сетевые команды в bridge endpoint не отправляет; это отдельный канал.
- `save-scene` — исключение по побочному эффекту: это штатное действие редактора,
  которое пишет scene-edit в заранее заданный `--export-scene` путь. Endpoint его
  наследует, потому что оно уже было кликабельным.

---

## 2. Запуск

```powershell
$env:ONCRAFT_UI_CONTROL_TOKEN = "local-dev-token"
oncraft-native.exe --window --ui-document ui.json --ui-control
# ui-control: 127.0.0.1:4750 protocol 1 (token required)
```

| Флаг | Смысл |
|---|---|
| `--ui-control` | включить loopback endpoint; требует `--window` |
| `--ui-control-port <PORT>` | порт, по умолчанию `4750`; `0` — эфемерный, печатается при старте |
| `--ui-control-token <T>` | токен 8–128 байт, без пробелов и control-символов |
| env `ONCRAFT_UI_CONTROL_TOKEN` | fallback, если флаг не задан |

Порт управления не должен совпадать с `--port` render-моста на loopback-хосте. Флаги порта/токена
без `--ui-control` — ошибка запуска, а не молчаливое игнорирование.

Endpoint полезен и без внешнего документа: встроенный selection-экран отдаёт
`close-selection`, а действия редактора появляются, когда есть выделение.

---

## 3. Протокол v1

Одна строка — один JSON-объект. Ответ содержит тот же `id`, что и запрос (или `null`).

### Аутентификация

```json
-> {"op":"auth","token":"local-dev-token"}
<- {"ok":true,"protocol":1,"role":"local-ui"}
```

Неверный или отсутствующий токен:

```json
<- {"ok":false,"error":"unauthorized"}
```

Соединение после этого закрывается. На аутентификацию даётся 5 секунд.

### `list`

```json
-> {"id":1,"op":"list"}
<- {"id":1,"ok":true,"frame":42,"actions":[
     {"index":0,"id":"nudge","payload":"x","rect":[812.0,540.0,900.0,566.0],"source":"document"},
     {"index":1,"id":"close-selection","payload":null,"rect":[1200.0,80.0,1240.0,104.0],"source":"builtin"}
   ]}
```

`rect` — логические HUD-пиксели `[x0, y0, x1, y1]` (CSS-подобные точки, те же единицы,
что у `oncraft.ui-document` и B8 HUD; физические пиксели = логические × display scale),
y растёт вниз. `index` валиден только для этого кадра; между `list` и `invoke` UI может
измениться.

Общая карта трёх агентских плоскостей (наблюдение, этот UI-контур, director-эффекты) — в
[AGENT-AGENCY.md](AGENT-AGENCY.md).

Если overlay ещё не построен (нет первого кадра, атласа или документа):

```json
<- {"id":1,"ok":false,"error":"ui_not_ready"}
```

### `overlay`

Полный read-only кадр: семантическое описание активного экрана `oncraft.ui-document`
(с уже подставленными `{{key}}`) плюс hit regions в порядке отрисовки.

```json
-> {"id":4,"op":"overlay"}
<- {"id":4,"ok":true,"frame":42,"screen":"selection",
    "document":{
      "format":"oncraft.ui-document","version":2,"screen":"selection",
      "screens":["selection"],
      "windows":[{"id":"panel","title":"Selection","anchor":"top-right",
        "width":340.0,"offset":[0.0,0.0],
        "rows":[
          {"kind":"label","text":"Hull: 42%","style":"warning"},
          {"kind":"button","text":"Nudge","action":{"id":"nudge","payload":"x"}},
          {"kind":"list","items":["alpha","beta"]},
          {"kind":"panel","text":"Nested","rows":[{"kind":"separator"}]}
        ]}]},
    "actions":[{"index":0,"id":"nudge","payload":"x",
      "rect":[812.0,540.0,900.0,566.0],"source":"document"}]}
```

`document` описывает ровно тот экран, который нарисован: тот же разбор, те же биндинги и
тот же лимит вложенности, что у `ui-frame`. `kind` — `label|button|list|separator|spacer|image|panel`;
`style` — `normal|title|muted|accent|warning`; `anchor` — `top-left|top-right|bottom-left|bottom-right|center`.
Поля, не относящиеся к строке (`items`, `action`, `rows`, `style`), опускаются.

`overlay` ничего не меняет и ничего не инвокaет; это единственный способ прочитать кадр
без окна. Ошибка та же, что у `list`: `ui_not_ready`.

### `invoke`

```json
-> {"id":2,"op":"invoke","action":{"index":0,"id":"nudge","payload":"x"}}
<- {"id":2,"ok":true,"applied":true}
```

`id` и `payload` в `action` необязательны, но если переданы — должны совпасть с текущим
действием по этому индексу. `"payload": null` означает «ожидается действие без payload»;
отсутствие поля — «payload не проверять».

Вместо индекса можно адресовать действие стабильно — по `id`, добавив `screen` из
`state`/`overlay`:

```json
-> {"id":5,"op":"invoke","action":{"id":"nudge","screen":"selection"}}
<- {"id":5,"ok":true,"applied":true}
```

Хотя бы один из `index` и `id` обязателен. Если `screen` передан и не совпадает с текущим
экраном overlay, это `stale_action` даже когда `id` снова существует — вызывающий видел
другой кадр. `index` + `id` вместе разрешены: `id` тогда дополнительно сверяется.

Ошибки:

| Код | Когда |
|---|---|
| `stale_action` | индекс вне списка, `id` не найден, `screen` не совпал или `id`/`payload` не совпали |
| `not_allowed` | builtin-действие, не входящее в разрешённый набор |
| `ui_not_ready` | overlay ещё не готов |
| `bad_request` | нет ни `action.index`, ни `action.id`; неверные типы |
| `queue_full` | 128 запросов уже ждут main thread |
| `timeout` | main thread не ответил за 2 секунды |
| `client_closed` | окно закрывается / event loop недоступен |
| `rate_limited` | больше 240 запросов в секунду с одного соединения |
| `line_too_long` | строка больше 64 KiB; соединение закрывается |
| `unknown_op` | неизвестная операция |

### `state`

```json
-> {"id":3,"op":"state"}
<- {"id":3,"ok":true,"state":{
     "connected":true,"frames":128,"screen":"selection",
     "external_ui":true,"selection":"scene-draw","ready":true,"actions":2,
     "document_version":2
   }}
```

Только чтение: состояние соединения, счётчик кадров, текущий экран overlay, тип
выделения, число доступных действий и версия схемы активного `oncraft.ui-document`
(`document_version` — то же поле `version`, что в `overlay.document`).

### `ping` и `quit`

```json
-> {"op":"ping"}
<- {"ok":true,"protocol":1}
-> {"id":9,"op":"quit"}
<- {"id":9,"ok":true}
```

`ping` тоже требует авторизации: auth обязателен для всех операций, включая `ping`.

---

## 4. Клиент на PowerShell

```powershell
$client = [System.Net.Sockets.TcpClient]::new("127.0.0.1", 4750)
$stream = $client.GetStream()
$writer = [System.IO.StreamWriter]::new($stream, [System.Text.UTF8Encoding]::new($false))
$reader = [System.IO.StreamReader]::new($stream)

$writer.WriteLine('{"op":"auth","token":"local-dev-token"}'); $writer.Flush()
$reader.ReadLine()

$writer.WriteLine('{"id":1,"op":"list"}'); $writer.Flush()
$reader.ReadLine()

$client.Close()
```

`StreamWriter` создаётся без BOM: BOM перед первым `{` сломает разбор JSON.

---

## 5. Лимиты и поведение

| Параметр | Значение |
|---|---|
| Строка запроса/ответа | 64 KiB |
| Одновременных соединений | 8 |
| Очередь к main thread | 128 запросов |
| Запросов на соединение | 240 в секунду |
| Ожидание auth | 5 с |
| Ожидание ответа main thread | 2 с |

Все запросы перекладываются в bounded-очередь и применяются в `user_event` на главном
потоке winit. Потоки endpoint не касаются окна, рендерера и bridge. Медленный клиент
получает `timeout`, а не подвешивает кадр.

---

## 6. Проверки

```powershell
cd render-client-rs
$env:TEMP = "$PWD\.tmp-tests"; $env:TMP = "$PWD\.tmp-tests"
cargo test -p oncraft-native --lib
cargo fmt --check
cargo clippy -p oncraft-native --all-targets --no-deps -- -D warnings
```

Живой GPU-прогон окна на хосте запрещён правилом проекта (`dxgmms2.sys`); endpoint
проверяется unit-тестами на loopback-сокетах без окна и рендерера.

---

## 7. Что дальше (не реализовано)

- Серверные роли `PLAYER`/`SPECTATOR`/`DIRECTOR`/`TESTER` и capability-токены в
  `:net-mode`; в Rust-клиенте сейчас одна локальная роль.
- Наблюдение за игрой друга и director-эффекты: требуют серверного контура, этот
  endpoint намеренно не даёт ни того, ни другого.
- UI-автоматизация Compose/web клиентов.
- WebSocket/HTTP-обёртка: при необходимости появится отдельным адаптером, не заменой
  протокола.

---

## 8. Файлы

| Что | Где |
|---|---|
| Endpoint, лимиты, wire-формат | `render-client-rs/crates/native/src/ui_control.rs` |
| Очередь в event loop, список действий, invoke | `render-client-rs/crates/native/src/window.rs` |
| Флаги и валидация | `render-client-rs/crates/native/src/cli.rs` |
| Визуальный язык и семантика нажатий | [UI-STYLE.md](UI-STYLE.md) |
| Контракт overlay-документа | [UI-DOCUMENT.md](UI-DOCUMENT.md) |
