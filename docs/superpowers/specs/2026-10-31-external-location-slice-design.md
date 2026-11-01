# Внешний переход «космос ↔ планета/луна ↔ заведение»

- **Дата:** 2026-10-31
- **Статус:** следующий срез после `LocationTransitionService`; уточнены полный ход, host-side pending, стоимость и инвалидация
- **Предшественники:** `2026-10-31-location-transition-design.md`, ADR-002

## 1. Цель

Дать LWJGL-клиенту полный существующий цикл: выбрать планету/луну, подлететь, завершить посадку, войти/выйти из заведения и взлететь. Домен остаётся авторитетным: `LocationTransitionService` повторно проверяет дистанцию, бой и состояние на каждой команде.

**Правило владельца для обоих клиентов:** посадка занимает ровно один полный ход — 90 тиков, и корабль оказывается на планете только после его окончания. Этот полный ход **заменяет отдельную часовую стоимость посадки**, а не добавляется к ней. Полная петля «подлёт → взлёт» стоит 2 часа.

## 2. Границы

- Планеты, луны и их facilities. Станции, quest UI, текстовые диалоги, planet surfaces, LLM и полноценный replay location не входят.
- `render-api` получает только плоские additive DTO; схема остаётся 1.
- `GameLoop` и его не-suspend callbacks не переписываются; `runBlocking` внутри них не добавляется.
- `REQUEST_LANDING` принимается только в `PLANNING`, чтобы нельзя было сократить уже идущий ход. `COMPLETE_LANDING` также требует `PLANNING`.
- `LocationTransitionService.completeLanding` больше не вызывает `advanceTime`: час уже прошёл во время полного хода. `takeoff` по-прежнему добавляет один час.
- Compose `LandingCoordinator` мигрирует на тот же полный ход: 31-тиковая задержка удаляется. Pending начинается при запросе, завершение возможно не раньше 90-го тика и только в `PLANNING`.

## 3. Протокол

```kotlin
enum class RenderLocationKind { SPACE, PLANET, FACILITY }
enum class RenderCommandKind {
    // существующие +
    REQUEST_LANDING, COMPLETE_LANDING, TAKEOFF, ENTER_FACILITY, LEAVE_FACILITY,
}

data class RenderFacility(val id: String, val name: String, val kind: String)
data class RenderLanding(val targetId: String, val requestTick: Long)
data class RenderLocation(
    val kind: RenderLocationKind = RenderLocationKind.SPACE,
    val systemId: String = "",
    val planetId: String? = null,
    val facilityId: String? = null,
    val facilities: List<RenderFacility> = emptyList(),
    val landableTargetIds: List<String> = emptyList(),
    val pendingLanding: RenderLanding? = null,
)
```

`RenderSnapshot.location` имеет default `RenderLocation()`, поэтому старый JSON читается. `landableTargetIds` вычисляется заново на каждом снапшоте в SPACE через `FlightSession.canLand`. `pendingLanding` позволяет клиенту после reconnect восстановить host-authoritative target/requestTick, а не угадывать их локально.

Новые команды используют `targetId` для REQUEST/COMPLETE/ENTER. TAKEOFF и LEAVE не требуют payload.

## 4. Мост

`LocationSnapshotProvider` в `:render-bridge`:

- `suspend fun refresh(session: FlightSession): RenderProtocolError?` читает `GalaxyEngineAPI.current/currentCelestialBody` и facilities, возвращая ошибку вместо тихого fallback;
- `fun current(): RenderLocation` возвращает immutable cached projection;
- не кэширует `landableTargetIds`: их вычисляет `SnapshotMapper` на каждом снапшоте в SPACE.

`SnapshotMapper.map` получает `location: RenderLocation = RenderLocation()` и `pendingLanding: RenderLanding? = null`, добавляя их в snapshot. В SPACE mapper заполняет `landableTargetIds` из текущих планет/лун и `session.canLand`; в остальных режимах список пуст.

`CommandGate.drain` и `BridgeRuntime.drainCommands` становятся `suspend`, потому что LocationTransitionService и GalaxyEngineAPI suspend. BridgeMain вызывает их из существующей корутины, не из GameLoop callback. Старые вызовы оборачиваются в `runBlocking` только в JVM-тестах.

`CommandGate` принимает `LocationTransitionService? = null` для совместимости старых тестов. Он хранит один host-side `PendingLanding(targetId, requestTick)`:

- REQUEST разрешён только без pending и в `PLANNING`; после accepted сохраняет target и текущий `session.gameTime.tick`.
- Повторный REQUEST при pending отклоняется `LANDING_IN_PROGRESS`.
- COMPLETE требует совпадающий pending, `PLANNING` и `session.gameTime.tick - requestTick >= 90`; затем вызывает `LocationTransitionService.completeLanding`.
- Любой завершённый COMPLETE, успешный или отклонённый доменом, очищает pending. Повторный `commandId` использует существующий completed ACK и не меняет pending вторично.
- Pending публикуется в snapshot. Несуществующий/несовпадающий target получает `INVALID_LANDING_SEQUENCE`, преждевременный complete — `LANDING_NOT_READY`.

`BridgeRuntime` получает provider. После accepted location-команды сначала `provider.refresh(session)`, затем единый snapshot. Обычные accepted команды не вызывают refresh.

Если COMPLETE отклонён доменом, pending уже очищен, поэтому runtime обязан опубликовать инвалидирующий snapshot **несмотря на rejected-only batch**. Реализация сравнивает pending до/после drain: его изменение само по себе является state dirty и вызывает публикацию. Иначе reconnect получил бы устаревший pending. Rejected-only пакет без изменения pending не публикуется.

Если refresh завершился ошибкой, `BridgeRuntime` отправляет `RenderProtocolError` через `RenderTcpServer.sendError` и **не публикует cached location**. Следующий drain повторяет refresh, чтобы клиент мог получить актуальное состояние после восстановления. Старое состояние не выдаётся за новое.

## 5. Клиентская последовательность

### SPACE

- `L` в `PLANNING` выбирает ближайшую планету/луну игрока, отправляет `REQUEST_LANDING` и запоминает target/requestTick из host snapshot.
- Во время `RESOLVING` клиент показывает прогресс `snapshot.tick - requestTick` до 90, не используя wall clock. Повторный `L` не создаёт второй request.
- На 90-м тике `worldPhase` становится `PLANNING`. Только при `landableTargetIds.contains(target)` клиент отправляет один `COMPLETE_LANDING`.
- Если target ещё вне зоны на границе хода, следующий ход явно запускается игроком через Space; автоматического второго хода нет. Pending сохраняется, но complete по-прежнему возможен только в `PLANNING` после 90 тиков.
- При успешном PLANET-снапшоте pending очищается. Ошибка команды также отменяет pending и сопровождается инвалидирующим snapshot. Reconnect восстанавливает host pending из snapshot.

### PLANET

- В заголовке — планета и нумерованный список facilities.
- `1…9` отправляет `ENTER_FACILITY` для соответствующего списка.
- `T` отправляет `TAKEOFF`.

### FACILITY

- В заголовке — текущее заведение; quest/shop UI ещё не открывается.
- `Esc` отправляет `LEAVE_FACILITY`.
- `T` отправляет `TAKEOFF`, сохраняя существующее разрешение сервиса.

Все location keys игнорируются вне подходящего режима. Боевой ввод продолжает использовать существующий PLANNING gate.

## 6. Визуал

- SPACE остаётся текущей сценой; во время посадки отображается `tick / 90`.
- PLANET: увеличенная сфера планеты и геометрические facility-pips с цифрами; названия в заголовке.
- FACILITY: тёмный экран с текущим facility-pip и подсказкой выхода/взлёта в заголовке.
- Новый `LocationGlOverlay` использует существующие overlay shaders и reusable exact-limit native buffer; никаких новых зависимостей и GL вне render-потока.
- Чистые `LocationInputController`, `LandingTargetSelector` и `LocationPresentation` тестируются без GL.

## 7. Проверки

- JSON round-trip/defaults новых DTO и команд, включая pending landing.
- Provider: SPACE/PLANET/FACILITY и facilities без доменных типов в render-api; mapper обновляет canLand targets на каждом снапшоте.
- Gate: каждая команда, blank target, unavailable service, domain failure, duplicate commandId, REQUEST в RESOLVING, COMPLETE без pending/на 89-м/в RESOLVING, accepted publication after refresh, rejected-only no publish без state dirty, pending clear и reconnect projection.
- Rejected COMPLETE очищает pending и публикует инвалидирующий snapshot, чтобы reconnect не восстановил его.
- Refresh failure: protocol error вместо cached location и успешный retry без ложной локации.
- Client: nearest planet/moon, ровно 90 тиков по snapshot.tick, отсутствие complete на 89-м и в RESOLVING, один COMPLETE в PLANNING на 90-м, canLand gate, failure/reconnect recovery, mode-specific keys и sparse facilities.
- TCP E2E: request в PLANNING → 90 тиков до PLANNING → complete → enter → leave → takeoff; суммарно +2 часа, один event на переход, нет pending. Отдельно: complete на 89-м и без request отклоняется.
- Compose `LandingCoordinator` и существующие transition/UI тесты обновляются под общее правило 90 тиков; `completeLanding` не добавляет час сам.
- Полный `./gradlew test`, render checks и живой визуальный smoke с остановкой процессов.

## 8. Приёмка

Внешний клиент выполняет полный цикл без Compose и без повторной реализации бизнес-правил. LocationTransitionService остаётся единственным исполнителем посадки/взлёта; GalaxyState — единственный persistent location state. Корабль появляется на планете только после полного 90-тикового хода, проверенного и клиентом, и CommandGate. Критические ошибки не оставляют pending или ложной локации, включая stale pending после reconnect.
