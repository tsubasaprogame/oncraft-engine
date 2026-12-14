# План: агентское управление UI, наблюдение и director-эффекты

Дата: 2026-12-14. Статус: **A0–A6, A8 выполнены**; A7 припаркован до решения владельца.
Фронт закрыт.
Целевой клиент этого фронта — Rust `oncraft-native` (PC-приоритет); Compose `ui-desktop` и
`ui-web` не трогаем до отдельного решения. Текущий контракт локального управления —
[UI-CONTROL.md](UI-CONTROL.md).

## 1. Зачем

Дать AI-агенту три независимые возможности, не смешивая их:

| Плоскость | Что даёт | Чего не даёт |
|---|---|---|
| **Наблюдение** | читать состояние клиента/сессии/экрана | менять что-либо |
| **UI automation** | нажимать то, что реально нарисовано в UI | игровую власть, произвольную инъекцию |
| **Director** | серверные эффекты по capability-токену | власть без токена, повтор эффекта, скрытые действия |

Инварианты фронта:

- Роль и права **никогда** не приходят от клиента: только сервер или локальный токен
  отображается в principal.
- Эффекты применяются на серверной границе тика (`CommandGate`), детерминированно,
  ровно один раз на `commandId`.
- Аудит append-only: кто, что, когда (тик), с каким результатом.
- Никаких wall clock, `HashMap`-порядка и параллельных потоков в детерминированных путях.
- Wire-схема расширяется аддитивно; старые клиенты продолжают работать.

## 2. Что уже есть (проверено по коду)

- `render-client-rs/crates/native/src/ui_control.rs` + `window.rs`: локальный loopback
  endpoint (`--ui-control`), line-JSON v1, обязательный токен, `list`/`state`/`invoke`;
  в список попадают только действия `oncraft.ui-document` и `close-selection`;
  запросы применяются на главном потоке winit через `EventLoopProxy`.
- `oncraft.ui-document` v2 (`docs/UI-DOCUMENT.md`): окна, панели, списки, кнопки,
  `action { id, payload }`, data-binding. Семантические id — `docs/UI-STYLE.md`.
- `:net-protocol`: handshake с `authToken`; `:net-mode`: `NetworkHost` с
  `handleReady`/`handleInput`/`tick`, host-authoritative `NetworkWorld`.
- `:net-render-demo`: `WorldSnapshot` → `RenderSnapshot` → render TCP; native-окно играбельно.
- `:input-actions` v4, `:mode-runtime`, `CommandGate` на границе игрового цикла.

## 3. Этапы

Отметки: `[ ]` — не начато, `[x]` — сделано. Один этап — один рабочий срез,
сборка и тесты затронутых модулей до перехода к следующему.

### A0. Локальный UI-control в thin client — `[x]`

Сделано: `e1d11f71`, `docs/UI-CONTROL.md`, 260 lib-тестов `oncraft-native`, fmt/clippy чистые.

### A1. Модуль `:ui-control` (Kotlin, чистый) — `[x]` 2026-12-14, `d2b182f5`

Сделано: `UiRole`, `Capability`, единая матрица `RoleCapabilities`, `Principal`,
`UiControlPolicy`, закрытый `EffectCatalog` (4 эффекта, строгая валидация ключей,
диапазонов и control-символов), `UiControlError` со стабильными кодами; 14 тестов,
`:ui-control:test` зелёный. Зависимостей нет.

Новый модуль без сети, Compose и Jackson-специфики в публичном API:

- `Principal { id, role }`, роли `PLAYER`, `SPECTATOR`, `DIRECTOR`, `TESTER`;
- `Capability` (закрытый enum: `UI_ACT`, `OBSERVE`, `EFFECT_*`), матрица role→capabilities;
- `EffectCatalog`: allowlist эффектов с типизированными параметрами и лимитами;
  ядро: `grant_credits`, `set_flag`, `spawn_patrol`, `broadcast_message`;
- `UiControlError` со стабильными кодами (`unauthorized`, `not_permitted`,
  `unknown_effect`, `bad_params`, `budget_exceeded`, `duplicate`);
- unit-тесты на матрицу прав, allowlist, валидацию параметров.

**Готово, когда:** модуль собран, тесты покрывают отказ для каждой роли и каждого
неизвестного эффекта, публичный API не тянет Compose/Jackson.

**Проверки:** `./gradlew :ui-control:test`.

### A2. Идемпотентность, бюджеты, аудит — `[x]` 2026-12-14, `8660877a`

Сделано: `DirectorLedger` (решение `Apply`/`Replayed`/`Reject`), окно идемпотентности
«principal+commandId» на 4096 записей с вытеснением старых, бюджеты `perTick`/`perSession`
(8/256 по умолчанию) без расхода на отклонённых командах, append-only `AuditEntry`
(`sequence`, `tick`, principal, role, `commandId`, `wireId`, `outcome`, `error`),
`EffectBudget`, `AuditOutcome`, код `stale_tick` для команд из прошлого тика.
25 тестов `:ui-control:test` зелёные (11 новых).

- `IdempotencyStore` (bounded, детерминированный): ключ `principal+commandId` →
  результат; повтор возвращает прежний результат и **не** применяет эффект;
- бюджеты: N эффектов на principal в тик и на сессию; превышение —
  `budget_exceeded`, без частичного применения;
- `AuditLog`: append-only, поля `tick`, `principal`, `effectId`, `commandId`, `outcome`;
  без wall clock; сериализуемый для тестов и приёмки.

**Готово, когда:** тесты доказывают ровно-однократность при дубле `commandId`,
срабатывание бюджета и неизменность аудита после отказа.

**Проверки:** `./gradlew :ui-control:test`.

### A3. Протокол: capability-claims и `effect` — `[x]` 2026-12-14, `c17589b8`

Сделано: `ClientHello.capabilityToken` (аддитивное непрозрачное поле, та же проверка
`NetAuth`: ≤512 символов, без control-символов, пустая строка отклоняется, значение не
попадает в диагностику); `NetCommand.effectId` / `commandId` / `params` для
`type="effect"` с ограничениями shape (id ≤64, params ≤16 записей ×512, плоские строки);
эффект-поля на неэффектной команде отклоняются, неизвестный `effectId` протокол
пропускает — его решает контрольный слой. Канонический JSON старой команды и hello без
токена не изменился (golden-тест). `NetSession`/`LoopbackSession.pair` принимают
capability-токен. `:net-protocol:test` — 41 тест, `:net-mode:test` — 45, падений нет.

- В handshake (`:net-protocol`) аддитивно: `capabilityToken` (opaque bearer);
  сервер сам резолвит `Principal`/роль, клиентская роль игнорируется;
- Новый generic `NetCommand` с `type = "effect"`, `effectId`, `params` (JSON-object),
  `commandId`; схема остаётся v1 (неизвестные поля старых клиентов не ломают);
- Golden/round-trip тесты сериализации: старый клиент без `effect` парсится,
  новый `effect` не ломает старый сервер (игнорируется с диагностикой).

**Готово, когда:** round-trip тесты зелёные, неизвестный `effectId` даёт
`unknown_effect`, а не панику; `authToken` и `capabilityToken` не логируются.

**Проверки:** `./gradlew :net-protocol:test :net-mode:test`.

### A4. `:net-mode` DirectorHost — `[x]` 2026-12-14, `a79732f0`

- На сервере: резолв capability-токена → principal; отказ без токена;
- Применение `effect` на границе тика через существующий `CommandGate`, ровно один раз;
- Отказы: `not_permitted`, `unknown_effect`, `budget_exceeded`, `duplicate` (идемпотентный
  повтор — успех без применения);
- Аудит в памяти хоста + доступ read-only для тестов/приёмки;
- Spectator-соединение не может слать `SET_*` (отказ, состояние не меняется).

**Готово, когда:** интеграционные тесты host↔client доказывают: director меняет мир,
spectator — нет, повтор команды не меняет мир второй раз, аудит совпадает с числом
применённых эффектов.

**Проверки:** `./gradlew :net-mode:test :net-render-demo:test`.

Сделано: `CapabilityRegistry` (token → `Principal`, проверка формы `NetAuth`, без выдачи
токенов наружу) и `DirectorControl` (реестр + `DirectorLedger` + sink) в `:net-mode`.
`NetworkHost` резолвит токен на handshake, неизвестный токен закрывает соединение с
`AUTH_FAILED` без эха значения. Effect-кадры принимаются только целиком, ставятся в
очередь и применяются на границе тика в стабильном порядке `(principalId, sequence)`;
смешанный кадр эффектов и мировых команд, кадр без capability и кадр без включённого
director отклоняются, мир не меняется. Применяется только `EffectDecision.Apply`;
`not_permitted` / `unknown_effect` / `budget_exceeded` и идемпотентный повтор
(`Replayed`, без применения) остаются в аудите хоста, доступном read-only через
`directorAudit()`. `NetworkClient.connect` получил аддитивный `capabilityToken`.
`DirectorHostTest` — 7 интеграционных сценариев host↔client. `:net-mode:test` — 52 теста,
`:net-render-demo:test` — без падений; `:net-protocol:test` — 41, падений нет.

### A5. Наблюдение (spectator) — `[x]` 2026-12-14

- Opt-in spectator join: только снапшоты, без input; сервер не принимает команды;
- `net-render-demo`: флаг spectator, окно рисует мир без возможности управлять;
- Метрики: отставание снапшотов, число отказов.

**Готово, когда:** демо запускается spectator-режимом, любая попытка ввода даёт отказ,
мир у хоста не меняется.

**Проверки:** `./gradlew :net-mode:test :net-render-demo:test`; ручная приёмка — только
в Windows Sandbox (см. §5).

Сделано (`8af47732`, `8362fecf`, `95e834f5`): `ClientHello.spectator` — аддитивная заявка,
которая только ограничивает права; в канонический JSON пишется лишь при `true`, поэтому hello
обычного клиента байт-идентичен старому (`NetJsonTest` не менялся). `NetSession.peerSpectator`
сбрасывается на reconnect. `NetworkHost` не добавляет спектатора в мир и не занимает им слот,
но отдаёт ему снапшоты; любой `InputFrame` (мировые команды и director-эффекты) отклоняется
с `SPECTATOR_READ_ONLY`, соединение остаётся открытым, аудит director не пополняется.
`NetworkClient.connect(spectator = true)` и `--spectator` в demo (только `--solo`/`--client`,
несовместим с `--net-input`/`--prediction`): локальный скрипт не отправляется, камера ORBIT,
диагностика печатает `spectator lag=<тики> refusals=<N>` (для удалённого хоста честно `-`).
Тесты: `NetSpectatorTest` — 3 (провод + отказ на не-булево значение), `SpectatorHostTest` — 3
(снапшоты без world-игрока, отказ ввода с неизменным миром, отказ effect-кадра),
demo smoke + CLI-валидация флагов. `:net-protocol:test` — 44, `:net-mode:test` — 55,
`:net-render-demo:test` — 47, падений нет. Живое окно не запускалось (§5).

### A6. Наблюдение в thin client — `[x]` 2026-12-14

- Read-only op `overlay` в `ui_control`: полный текущий `oncraft.ui-document` кадр
  (экраны, окна, действия, rect) без права менять;
- `invoke` по `id`+`screen` (а не только по индексу) с тем же guard'ом «действие есть в
  текущем кадре»; индекс остаётся;
- `state` расширяется версией документа и id экрана.

**Готово, когда:** агент может прочитать кадр и нажать действие по id; при смене кадра
устаревший id даёт `stale_action`; игровые действия по-прежнему не листятся.

**Проверки:** `cargo test -p oncraft-native --lib`, `cargo clippy -p oncraft-native
--all-targets --no-deps -- -D warnings`, `cargo fmt --check`.

**Итог:** коммит `9ecc82d9`. `OverlaySnapshot { frame, screen, document, actions }` +
`UiDocument::snapshot()` с подстановкой `{{key}}` тем же `bind`, что у кадра, и тем же
`MAX_DEPTH`; `resolve_action()` — чистая функция (id и screen сверяются с текущим кадром,
чужой экран → `stale_action`); `ClientState.document_version`; `ui_document_data()` общий
для `ui_frame` и `overlay`, поэтому текст снапшота не расходится с нарисованным.
`cargo test -p oncraft-native --lib` — 265, падений нет; fmt/clippy чистые. Окно не
запускалось (§5).

### A7. Compose/web parity — `[ ]` (припарковано)

Не начинать без явного решения владельца: `ui-desktop` и `ui-web` получают тот же
семантический контракт действий, но это отдельная плоскость и отдельный риск.

### A8. Документация и приёмка — `[x]` 2026-12-14

- `docs/UI-CONTROL.md` → director/spectator разделы или отдельный `docs/AGENT-AGENCY.md`;
- строка в `docs/INDEX.md`, обновление `AGENTS.md` (границы, коды ошибок);
- античит-ревью: список того, что агент **не** может (экономика, бой, прогресс) и почему;
- чек-лист приёмки: что проверено вживую, что только unit.

**Итог:** коммит `a329a797`. Новый `docs/AGENT-AGENCY.md` — контракт трёх плоскостей:
спектатор (read-only снапшоты, `SPECTATOR_READ_ONLY` на любой input), UI-контур thin client
(ссылка на `UI-CONTROL.md`) и director (capability-токен → `Principal`, матрица
`RoleCapabilities`, allowlist четырёх эффектов с диапазонами, идемпотентность `commandId`,
бюджеты 8/256, append-only аудит, правила кадров и порядок `(principalId, sequence)`),
таблица кодов отказа, античит-ревью (экономика, бой, прогресс, границы поверхности) и
чек-лист приёмки с разделением «unit/headless проверено» / «вживую не проверено».
Обновлены `docs/INDEX.md` (строка + `overlay` в описании UI-CONTROL), `AGENTS.md` (маршруты
`--ui-control`, разделение плоскостей, director-кадры) и `docs/UI-CONTROL.md` (ссылка на
общий контракт).

## 4. Порядок и зависимости

```text
A0 (done)
 └─ A1 → A2 → A3 → A4 → A5
                 └─ A6 (независимо от A4/A5, только Rust)
                                  └─ A8
A7 — отдельным решением, после A6
```

Оценка: 6–8 рабочих сессий; A1–A2 — один срез, A3–A4 — один, A5 и A6 — по срезу.

## 5. Блокеры и риски

- **Живой GPU-прогон окна на хосте запрещён** (`dxgmms2.sys`): всё, что требует окна,
  проверяется в Windows Sandbox с `--adapter warp`; unit/headless — на хосте.
- **Приватный CI `tsubasaprogame/oncraft` не запускается** (биллинг аккаунта) — внешний
  блокер, на локальные прогоны не влияет.
- `:net-mode` — LAN/demo-транспорт: нет NAT traversal, relay и dedicated server.
  Director-эффекты не должны опираться на «интернет-мультиплеер».
- Рост власти агента: каждый этап расширяет поверхность. Новый эффект попадает в
  allowlist только вместе с тестом на отказ и записью в аудит.

## 6. Как вести план

1. Перед работой прочитать этот файл и `docs/UI-CONTROL.md`.
2. Взять первый `[ ]` этап, реализовать, прогнать его проверки, отметить `[x]` и
   дописать дату/коммит в строку этапа.
3. Не смешивать этапы в одном коммите; не трогать A7 без решения.
4. После каждого этапа — коммит в `main` и синхронизация `oncraft-engine`, если этап
   меняет движковые модули.
5. Пока этап в работе, держать в шапке файла строку `СЕЙЧАС: A<n>` и убирать её по
   закрытии; это единственный признак «работа идёт» для конвейера.

## 7. Конвейер (подпиныватель)

Работа не останавливается между этапами: закрыл этап → сам запустил следующий.
Два механизма, оба пишут в эту же сессию:

- **Звено конвейера** (основной). На закрытии этапа, сразу после `git push`, создать
  one-off автоматизацию на +2 минуты с промптом конвейера (шаблон ниже). Она и начинает
  следующий этап. Так проходит цепочка A1 → A2 → … → A8.
- **Страховка** (fallback). Повторяющаяся автоматизация раз в 2 часа (09:00–23:00):
  если этап закрыт, а следующего запуска нет, или если сессия умерла посреди этапа —
  конвейер продолжается с первого `[ ]`; если `СЕЙЧАС: A<n>` стоит и свежих коммитов нет —
  этап продолжается, а не начинается заново.

Правила конвейера:

- этап делается целиком: код → проверки этапа → `[x]` с датой и коммитом → commit → push
  → при движковых модулях engine-sync → запуск следующего звена;
- без подтверждений и вопросов по ходу: решения, уже записанные в этом плане, не
  переспрашивать;
- живое окно/GPU на хосте не запускать (Windows Sandbox + `--adapter warp` — единственный
  путь); `cargo`-тесты с `TEMP/TMP` в `render-client-rs/.tmp-tests`, каталог удалять;
- без новых зависимостей, `unsafe`, Compose/web и игровых действий в UI-контуре;
- после A8: удалить обе автоматизации, доложить итог (что проверено вживую, что unit).

Шаблон промпта звена (подставляется номер этапа):

> Конвейер `docs/PLAN-UI-AGENCY.md`: выполни этап A<n> целиком по плану. Сначала
> прочитай §3 (этап и его проверки) и §5 (блокеры). Работай в
> `C:\Users\User\IdeaProjects\oncraft`. Закрой этап: код, проверки, `[x]` с датой и
> коммитом, commit, push, engine-sync при движковых модулях. Затем создай one-off
> автоматизацию на +2 минуты (`at: "in 2 minutes"`) с этим же шаблоном для A<n+1>
> в сессию `ses_db4ceaa5fffe0Fbrsuobfx7ug5`. Если A8 закрыт — удали
> `aut_273553608001J03RDVcJGcXvAy` и звено, доложи итог. Не спрашивай подтверждений,
> не запускай окно/GPU на хосте.

Идентификаторы: звено создаётся на каждом этапе заново (одноразовое). Страховка —
`aut_273553608001J03RDVcJGcXvAy`, каждые 2 часа с 09:00 до 23:00 (Europe/Moscow),
срок до 2027-01-31. Управление — `automation.list` / `automation.pause` /
`automation.delete`; остановка конвейера = пауза страховки и удаление звеньев.
