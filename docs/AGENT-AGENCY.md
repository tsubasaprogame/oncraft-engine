# Agent agency — наблюдение, UI-автоматизация и director-эффекты

Контракт трёх агентских плоскостей OnCraft. Это **не** один канал с разными правами:
плоскости разделены по транспорту, владельцу прав и последствиям.

| Плоскость | Транспорт | Что может | Чего не может |
|---|---|---|---|
| Наблюдение (spectator) | `:net-mode` TCP, `ClientHello.spectator` | получать снапшоты мира и читать их | любой input, эффекты, занимать слот мира |
| UI-автоматизация | `oncraft-native --ui-control`, loopback line-JSON | читать кадр UI и нажимать **нарисованные** действия UI-документа | игровые действия, сетевые команды, менять мир |
| Director | `:net-mode` TCP, `ClientHello.capabilityToken` + `type=effect` | применять allowlist-эффекты к миру | UI-действия клиента, произвольные эффекты, обход бюджета/аудита |

Ключевой инвариант всех трёх: **роль и права назначает сервер**, клиентское поле `role`
игнорируется. Spectator-заявка может только **ограничить** права, capability-токен — единственный
мандат на director-эффекты, и он резолвится исключительно в `CapabilityRegistry` хоста.

---

## 1. Наблюдение (spectator)

Клиент добавляет в hello аддитивную заявку `"spectator": true` (`NetworkClient.connect(spectator = true)`,
демо — `--spectator`). Поле пишется в канонический JSON только при `true`, поэтому hello обычного
клиента байт-идентичен hello без этого поля.

Что делает хост:

- не добавляет спектатора в мир и не занимает им слот игрока;
- отдаёт снапшоты в обычном порядке;
- отклоняет **любой** `InputFrame` (мировые команды и director-эффекты) кодом
  `SPECTATOR_READ_ONLY`, соединение при этом остаётся открытым;
- не пополняет director-аудит отказами спектатора;
- при reconnect сбрасывает `peerSpectator`: заявка действует на соединение, а не на игрока.

Ограничения демо (`--spectator`): только с `--solo`/`--client`, несовместим с `--net-input` и
`--prediction`; локальный input-скрипт не отправляется, камера ставится в `ORBIT`, диагностика
печатает `spectator lag=<тики> refusals=<N>` (для удалённого хоста `lag` честно `-`).

## 2. UI-автоматизация (thin client)

Локальный opt-in endpoint `--ui-control` (loopback `127.0.0.1`, обязательный токен, line-JSON v1).
Он отдаёт `list`/`overlay`/`state` и применяет `invoke` тем же диспетчером, что и клик мышью.
В список попадают только действия активного `oncraft.ui-document` (и `close-selection`); игровые
действия (`BuyItem`, `SellItem`, `ChooseDialogue`, `AcceptActivity`, `TurnInActivity`,
`EnterFacility`, `Takeoff`, `Refuel`, выбор слотов) не листятся и не вызываются.

Полный контракт, коды ошибок и модель угроз — [UI-CONTROL.md](UI-CONTROL.md). Здесь важно одно:
это плоскость **чтения и нажатия того, что уже нарисовано**, а не канал игровых решений.

## 3. Director-эффекты

### 3.1 Мандат

1. Хост создаёт `CapabilityRegistry` (token → `Principal`) и включает `DirectorControl`.
2. Клиент присылает `ClientHello.capabilityToken` — непрозрачный bearer, те же ограничения, что у
   `authToken` (`NetAuth`: ≤512 символов, без control-символов, пустая строка отклоняется).
3. Хост резолвит токен в `Principal(id, role)` на handshake. Неизвестный токен закрывает соединение
   с `AUTH_FAILED`; значение токена не попадает ни в диагностику, ни в сообщения.
4. Соединение без токена остаётся обычным игроком: effect-кадр от него отклоняется
   (`AUTH_REQUIRED`), мир не меняется.

Роль клиента — только серверная: `PLAYER`, `SPECTATOR`, `DIRECTOR`, `TESTER`. Матрица прав
(`RoleCapabilities`) — единственный источник прав:

| Роль | Права |
|---|---|
| `PLAYER` | `UI_ACT`, `OBSERVE` |
| `SPECTATOR` | `OBSERVE` |
| `DIRECTOR` | `OBSERVE` + все четыре `EFFECT_*` |
| `TESTER` | `UI_ACT`, `OBSERVE`, `EFFECT_BROADCAST_MESSAGE` |

### 3.2 Allowlist эффектов

Каждый эффект — `wireId` + ровно ожидаемый набор строковых параметров (`EffectCatalog`). Лишний или
недостающий ключ — `bad_params`, а не молчаливое игнорирование.

| `effectId` | Параметры | Ограничения | Право |
|---|---|---|---|
| `grant_credits` | `amount` | целое `1..1_000_000` | `EFFECT_GRANT_CREDITS` |
| `set_flag` | `key`, `value` | ключ `[a-z][a-z0-9_.-]{0,63}`, значение `1..128` символов без control-символов | `EFFECT_SET_FLAG` |
| `spawn_patrol` | `count` | целое `1..8` | `EFFECT_SPAWN_PATROL` |
| `broadcast_message` | `text` | trimmed `1..280` символов без control-символов | `EFFECT_BROADCAST_MESSAGE` |

Новый эффект попадает в allowlist только вместе с тестом отказа и записью в аудит. Каталог не знает
про мир: он разбирает и валидирует, применение — на серверной границе тика.

### 3.3 Кадры и порядок применения

Effect-команда — `NetCommand` с `type = "effect"`, `effectId`, `commandId`, `params`
(плоские строки; `commandId` ≤64, `params` ≤16 записей ×512). Схема остаётся v1: старый клиент без
effect-полей парсится как раньше, новый `effect` на старом сервере игнорируется с диагностикой.

Хост принимает effect-кадр только целиком и только при включённом director:

- смешанный кадр (эффекты + мировые команды) — `UNEXPECTED_MESSAGE`, мир не меняется;
- больше 8 эффектов на кадр — `INVALID_FIELD`;
- director не включён — `UNEXPECTED_MESSAGE`;
- нет capability-принципала — `AUTH_REQUIRED`.

Эффекты никогда не применяются в момент чтения кадра: кадр ставится в очередь и исполняется на
границе тика в стабильном порядке `(principalId, frame sequence)`. Подтверждение кадра —
транспортное: оно не означает, что эффект был разрешён. Отказы и идемпотентные повторы видны только
в аудите хоста.

### 3.4 Идемпотентность, бюджеты, аудит

`DirectorLedger`:

- `commandId` уникален в пределах принципала; повтор возвращает **исходный** эффект и
  `appliedSequence`, но не применяет его второй раз (`Replayed` в аудите, sink не вызывается);
- отклонённая команда не тратит бюджет и не создаёт запись идемпотентности;
- бюджет по умолчанию — 8 эффектов на тик и 256 за сессию **на принципала** (`EffectBudget`);
- хранилище идемпотентности ограничено 4096 записями и вытесняет самые старые;
- аудит append-only, без wall clock: `sequence` (монотонный номер события), `tick`, `principalId`,
  `role`, `commandId`, `wireId`, `outcome` (`Applied`/`Replayed`/`Rejected`) и `error`;
- уменьшение тика — `stale_tick`; отрицательный тик, пустой/длинный `commandId` — `bad_params`.

Доступ к аудиту read-only (`DirectorControl.audit()`, `NetworkHost.directorAudit()`), включая отказы.

### 3.5 Коды отказа director-плоскости

| Код | Когда |
|---|---|
| `unauthorized` | нет принципала (внутренний слой `:ui-control`) |
| `not_permitted` | у принципала нет права на этот эффект |
| `unknown_effect` | `effectId` отсутствует в allowlist |
| `bad_params` | параметры отсутствуют, лишние или вне диапазона; плохой `commandId`/тик |
| `budget_exceeded` | исчерпан тик- или сессионный бюджет принципала |
| `duplicate` | зарезервированный код повтора (на проводе повтор — успех `Replayed`) |
| `stale_tick` | тик меньше уже обработанного |
| `AUTH_FAILED` | неизвестный capability-токен на handshake; соединение закрывается |
| `AUTH_REQUIRED` | effect-кадр от соединения без принципала |
| `SPECTATOR_READ_ONLY` | любая попытка input от спектатора |

---

## 4. Античит-ревью: чего агент **не** может и почему

Экономика:

- нет эффекта «выдать предмет/корабль/модуль», «установить цену», «изменить склад»; `grant_credits`
  ограничен диапазоном, требует права `DIRECTOR` (его нет у `PLAYER`/`SPECTATOR`/`TESTER`), тратит
  бюджет и попадает в аудит;
- UI-контур не листит `BuyItem`/`SellItem`/`Refuel`/выбор слотов: покупка остаётся решением игрока
  в игровом UI, а не вызовом агента.

Бой и мир:

- allowlist не содержит урона, уничтожения, телепорта, управления кораблём; director-эффекты не
  трогают `ShipInSpace` и не подменяют input;
- spectator не может отправить ни мировую команду, ни эффект — отказ `SPECTATOR_READ_ONLY` при
  неизменном мире;
- сервер не доверяет клиентской роли: даже `"role": "DIRECTOR"` в hello ничего не даёт без
  capability-токена, которого у клиента нет.

Прогресс:

- `set_flag` — единственный эффект, касающийся флагов: ключ ограничен шаблоном, значение длиной
  ≤128 без control-символов, эффект аудируется; правки репутации, выдачи Activity, наград и
  завершения шагов в allowlist нет;
- повтор команды идемпотентен, поэтому «долбить» эффект нельзя: бюджет на тик/сессию и запись
  `Replayed` в аудите.

Границы поверхности:

- director выключен по умолчанию: без сконфигурированного `DirectorControl` эффекты отклоняются;
- `:net-mode` — LAN/demo-транспорт без NAT traversal, relay и dedicated server, то есть контур не
  выставлен в интернет по умолчанию;
- UI-контур — только loopback с обязательным токеном и без HTTP/WebSocket, поэтому браузерная
  страница до него не достучится;
- токены (auth и capability) не эхо-ются и не логируются.

## 5. Чек-лист приёмки

Проверено локально (host, headless/unit), 2026-12-14:

| Проверка | Результат |
|---|---|
| `./gradlew :net-protocol:test` | 44 теста, падений нет (A5) |
| `./gradlew :net-mode:test` | 55 тестов, падений нет (A5); включая `SpectatorHostTest`, `DirectorHostTest` |
| `./gradlew :net-render-demo:test` | 47 тестов, падений нет (A5) |
| `./gradlew :ui-control:test` | 25 тестов (14 после A1, +11 леджера в A2), падений нет |
| `cargo test -p oncraft-native --lib` | 265 тестов, падений нет (A6) |
| `cargo fmt --check`, `cargo clippy -p oncraft-native --all-targets --no-deps -- -D warnings` | чисто (A6) |

Не проверено вживую и почему:

- окно `oncraft-native` и spectator-картинка в нём — живой GPU-прогон на хосте запрещён
  (`dxgmms2.sys`), единственный путь — Windows Sandbox с `--adapter warp`; прогон не выполнялся;
- реальный `--ui-control` клиент против живого окна — проверен только unit-тестами endpoint'а
  (фейковый main-thread), живой кадр не читался;
- живой director-сценарий host↔client на двух процессах — покрыт интеграционными тестами
  `DirectorHostTest` (in-process TCP), но не ручной приёмкой.

Остаточные ограничения:

- приватный CI `tsubasaprogame/oncraft` не запускается (биллинг аккаунта) — цифры выше только из
  локальных прогонов;
- demo-транспорт не является production multiplayer; prediction/discovery/TLS — opt-in;
- A7 (Compose/web parity) припаркован: `ui-desktop` и `ui-web` этот контракт пока не реализуют.

## 6. Где смотреть код

| Слой | Файлы |
|---|---|
| Роли, права, каталог, леджер | `ui-control/src/main/kotlin/org/oncraft/uicontrol/` (`Principal.kt`, `EffectCatalog.kt`, `DirectorLedger.kt`, `UiControlError.kt`) |
| Резолв токена и применение на тике | `net-mode/src/main/kotlin/org/oncraft/net/mode/DirectorControl.kt`, `NetworkHost.kt` |
| Поля протокола | `net-protocol/.../NetPayload.kt`, `NetJson.kt`, `NetSession.kt` |
| Наблюдение и demo-флаги | `net-mode/.../NetworkClient.kt`, `net-render-demo/.../NetRenderCli.kt` |
| Локальный UI-контур | `render-client-rs/crates/native/src/ui_control.rs`, `window.rs`; контракт — [UI-CONTROL.md](UI-CONTROL.md) |
| Схема UI-документа | [UI-DOCUMENT.md](UI-DOCUMENT.md) |
