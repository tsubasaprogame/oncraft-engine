# План: агентское управление UI, наблюдение и director-эффекты

Дата: 2026-12-14. Статус: **A0 выполнен**, остальное запланировано.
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

### A1. Модуль `:ui-control` (Kotlin, чистый) — `[ ]`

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

### A2. Идемпотентность, бюджеты, аудит — `[ ]`

- `IdempotencyStore` (bounded, детерминированный): ключ `principal+commandId` →
  результат; повтор возвращает прежний результат и **не** применяет эффект;
- бюджеты: N эффектов на principal в тик и на сессию; превышение —
  `budget_exceeded`, без частичного применения;
- `AuditLog`: append-only, поля `tick`, `principal`, `effectId`, `commandId`, `outcome`;
  без wall clock; сериализуемый для тестов и приёмки.

**Готово, когда:** тесты доказывают ровно-однократность при дубле `commandId`,
срабатывание бюджета и неизменность аудита после отказа.

**Проверки:** `./gradlew :ui-control:test`.

### A3. Протокол: capability-claims и `effect` — `[ ]`

- В handshake (`:net-protocol`) аддитивно: `capabilityToken` (opaque bearer);
  сервер сам резолвит `Principal`/роль, клиентская роль игнорируется;
- Новый generic `NetCommand` с `type = "effect"`, `effectId`, `params` (JSON-object),
  `commandId`; схема остаётся v1 (неизвестные поля старых клиентов не ломают);
- Golden/round-trip тесты сериализации: старый клиент без `effect` парсится,
  новый `effect` не ломает старый сервер (игнорируется с диагностикой).

**Готово, когда:** round-trip тесты зелёные, неизвестный `effectId` даёт
`unknown_effect`, а не панику; `authToken` и `capabilityToken` не логируются.

**Проверки:** `./gradlew :net-protocol:test :net-mode:test`.

### A4. `:net-mode` DirectorHost — `[ ]`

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

### A5. Наблюдение (spectator) — `[ ]`

- Opt-in spectator join: только снапшоты, без input; сервер не принимает команды;
- `net-render-demo`: флаг spectator, окно рисует мир без возможности управлять;
- Метрики: отставание снапшотов, число отказов.

**Готово, когда:** демо запускается spectator-режимом, любая попытка ввода даёт отказ,
мир у хоста не меняется.

**Проверки:** `./gradlew :net-mode:test :net-render-demo:test`; ручная приёмка — только
в Windows Sandbox (см. §5).

### A6. Наблюдение в thin client — `[ ]`

- Read-only op `overlay` в `ui_control`: полный текущий `oncraft.ui-document` кадр
  (экраны, окна, действия, rect) без права менять;
- `invoke` по `id`+`screen` (а не только по индексу) с тем же guard'ом «действие есть в
  текущем кадре»; индекс остаётся;
- `state` расширяется версией документа и id экрана.

**Готово, когда:** агент может прочитать кадр и нажать действие по id; при смене кадра
устаревший id даёт `stale_action`; игровые действия по-прежнему не листятся.

**Проверки:** `cargo test -p oncraft-native --lib`, `cargo clippy -p oncraft-native
--all-targets --no-deps -- -D warnings`, `cargo fmt --check`.

### A7. Compose/web parity — `[ ]` (припарковано)

Не начинать без явного решения владельца: `ui-desktop` и `ui-web` получают тот же
семантический контракт действий, но это отдельная плоскость и отдельный риск.

### A8. Документация и приёмка — `[ ]`

- `docs/UI-CONTROL.md` → director/spectator разделы или отдельный `docs/AGENT-AGENCY.md`;
- строка в `docs/INDEX.md`, обновление `AGENTS.md` (границы, коды ошибок);
- античит-ревью: список того, что агент **не** может (экономика, бой, прогресс) и почему;
- чек-лист приёмки: что проверено вживую, что только unit.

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

Подпиныватель: будни 10:00 (Europe/Moscow), промпт на текущую сессию — перечитать план,
доложить следующий незакрытый этап и его блокеры; код без подтверждения владельца не
менять. Автоматизация: `aut_27352e175001Yn775rYnSPnA7s`, срок до 2027-01-31.
Управление — `automation.list` / `automation.pause` / `automation.delete`.
