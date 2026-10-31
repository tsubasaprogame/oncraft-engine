# Единый переход «космос ↔ планета/луна ↔ заведение»

- **Дата:** 2026-10-31
- **Статус:** выбран следующий движковый срез; реализация разрешена владельцем
- **Цель:** одна реализация посадки, взлёта и входа/выхода заведения для Compose и будущего внешнего клиента

## 1. Почему этот срез

Сейчас полный переход размазан по `LandingCoordinator`, `Main.kt` и `SystemScreenHost`. Внешний клиент вынужден был бы копировать UI-код. Дополнительно подтверждены два дефекта: обычный взлёт стоит два часа, а посадка может продолжиться после отказа `endCombat()`.

Срез создаёт `LocationTransitionService` в `:slices-session` и переводит Compose на него. `GalaxyState` остаётся единственным persistent источником текущей системы/планеты/заведения.

## 2. Границы

### Входит

- `LandingPlan(systemId, targetId, parentPlanetId, approach)`;
- `plan(targetId)`, `completeLanding(targetId)`, `takeoff()`, `enterFacility(facilityId)`, `leaveFacility()`;
- поле `root.session.locationTransitions`;
- перевод Compose request/complete/takeoff/facility transitions на сервис;
- движковые тесты планирования, отказов, боя, времени и полной петли;
- начисление часа гиперпрыжка только при реальной смене системы.

### Не входит

- станции как dockable bodies: текущая модель станций не имеет facilities и требует отдельной миграции;
- render-api/render-bridge/Jackson/BenchmarkScene и работа параллельного форка;
- новый текстовый UI, планетарные поверхности, LLM и quest UI;
- новый `LocationState` в `PlayerState`, новый Gradle-модуль и новый формат сейва;
- изменение ActivityEngine/quest rewards — следующий application-фасад после location.

## 3. Контракт

```kotlin
data class LandingPlan(
    val systemId: String,
    val targetId: String,
    val parentPlanetId: String?,
    val approach: Coordinates,
)

class LocationTransitionService(
    private val galaxy: GalaxyEngineAPI,
    private val sessionLoader: (String) -> FlightSession?,
) {
    suspend fun plan(targetId: String): Result<LandingPlan>
    suspend fun completeLanding(targetId: String): Result<GalaxyState>
    suspend fun takeoff(): Result<GalaxyState>
    suspend fun enterFacility(facilityId: String): Result<Facility>
    suspend fun leaveFacility(): Result<GalaxyState>
}
```

Сервис stateless: pending/progress анимации остаются UI-проекцией. `completeLanding` повторно проверяет условия, поэтому устаревший plan безопасен. Методы вызываются на игровой корутине/границе тика.

## 4. Правила переходов

### plan

1. Прочитать `galaxy.current`; игрок должен быть в космосе без facility.
2. Загрузить текущую `FlightSession`; отсутствие — Failure.
3. `nearestLandingPoint(targetId)` обязателен. Неизвестная цель — Failure без pending.
4. Вычислить `parentPlanetId` для луны из `session.map`.
5. Установить автопилот на возвращённую точку с проверкой Result.
6. В `PLANNING` успешно вызвать `startTurn`; в `RESOLVING` продолжить текущий подлёт.
7. Вернуть план, не меняя GalaxyState/PlayerState/GameTime.

### completeLanding

1. Повторно проверить состояние, сессию и `canLand(targetId)`.
2. Если бой активен, вызвать `endCombat`; Failure возвращается, посадка прекращается. В `RESOLVING` нельзя игнорировать отказ.
3. Проверить `clearAutopilot` до смены локации. Это допустимый откатный побочный эффект при последующем отказе `land`, но не потеря часа.
4. Вызвать `galaxy.land(targetId)`; при Failure не телепортировать и не начислять время.
5. Проверить `teleportPlayerTo` после успешной посадки.
6. Только после успешных мутаций начислить ровно один час через `advanceTime`.
7. Вернуть новый GalaxyState.

`SystemState.tick` отдельно от `GameTime.tick` не изменяется. Повторный complete отклоняется GalaxyEngine и не добавляет час. Полного rollback не существует: если неожиданный отказ телепорта произойдёт уже после успешного `land`, сервис вернёт Failure без часа, но не обещает откат GalaxyState/combat. Предварительная проверка target делает такой отказ неожиданным, а не обычным сценарием.

Любой Failure из `completeLanding` отменяет pending/progress в Compose. Автоматического повтора после смены фазы боя нет: новая посадка требует явного действия игрока.

### takeoff

1. Получить текущую сессию до мутации.
2. Успешно вызвать `galaxy.takeOff()`; сохранить существующее разрешение взлёта из facility.
3. Начислить ровно один час, не выполняя world tick.
4. Не телепортировать корабль повторно.

Compose удаляет старое начисление взлёта. `SystemScreenHost` начисляет час только когда `fromSystemId != systemId`, то есть при настоящем гиперпрыжке, а не при возврате с планеты.

### facility

`enterFacility` и `leaveFacility` делегируют GalaxyEngine без временной стоимости. UI навигируется/очищает NavigationState только после `Result.Success`; ошибки не маскируются.

## 5. Проверки

- plan: дальняя цель, луна, unknown/no-session/no-ship; нет мутаций времени/локации.
- complete: преждевременный, успешный без боя, бой PLANNING, бой RESOLVING, ошибка land, повторный complete.
- Время: посадка +90 ticks; взлёт ровно +90; полная петля +180, не +270; land failure +0; гиперпрыжок +90; повторный вход в ту же систему +0.
- Состояние: fuel/system/visited сохранены, autopilot/velocity сброшены, facility transitions не меняют время.
- События GalaxyEngine происходят ровно один раз на успешный переход.
- Существующие `LandingZoneTest`, `AdvanceTimeRegressionTest`, `LandingCoordinatorTest`, GalaxyEngine и UI tests остаются зелёными.
- Полный `./gradlew test` после интеграции; независимое ревью перехода и Compose-вызовов.

## 6. Приёмка

Единый сервис выполняет `plan → completeLanding → enterFacility → leaveFacility → takeoff` без участия Compose. Compose вызывает тот же сервис и не содержит собственных начислений времени/мутаций GalaxyEngine для этих действий. Ошибки боя/цели/land не создают ложной посадки или потери часа. Работа форка над Jackson/render остаётся нетронутой.
