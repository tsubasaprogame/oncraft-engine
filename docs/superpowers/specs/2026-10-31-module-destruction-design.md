# Прочность и разрушение модулей игрока

- **Дата:** 2026-10-31
- **Статус:** выбран следующий движковый срез; реализация разрешена серией «делай дальше движок»
- **Roadmap:** `docs/3D-ROADMAP.md` §5.12, задачи 0.4–0.6

## 1. Цель

Сделать боевые повреждения модулей реальной игровой механикой: попадание по игроку детерминированно выбирает установленный instance-backed модуль, уменьшает его `ItemInstance.durability`, а переход `> 0 → 0` публикует ровно одно `ModuleDestroyedEvent`. Износ форсажем и бой используют один путь. Реплей воспроизводит тот же инвентарь, события и журнал без повторного применения урона.

## 2. Обязательная основа: владение предметами

Простая подмена `moduleId` на `moduleInstanceId` не работает: текущий install удаляет предмет из инвентаря, а resolver ищет прочность там же. Поэтому сначала вводится единая модель владения:

- один `Inventory` содержит и груз, и установленные предметы;
- `installedInstanceIds: Set<String>` с default `emptySet()` помечает зарезервированные предметы;
- `find(instanceId)` разрешает любой предмет, включая установленный;
- `all()`, `findByTemplate()`, `totalCount()` и cargo/market/storage-операции видят только доступные, не установленные предметы;
- `add()` не сливает стак в установленный предмет; `remove()`/`reduceInstance()` не удаляют его;
- `detachOne()` резервирует предмет: count 1 сохраняет ID, стак делится с новым ID;
- `release()` снимает только резервирование, не создаёт предмет;
- `initializeDurability()` заполняет только `null` из `ModuleBlueprint.maxDurability`;
- `putInstalled()` заменяет предмет по точному ID и помечает его, не выполняя stacking.

Это не второй источник прочности: durability остаётся только в `ItemInstance`.

## 3. Лоадаут, рынок и сейвы

- `Slot` временно хранит и `moduleInstanceId`, и `moduleId` как template cache, чтобы не переписывать stats/UI/render. `withModuleInstance(instanceId, templateId = null)` сохраняет совместимость.
- install инициализирует прочность, делает `detachOne()` и сохраняет обе ссылки; swap делает detach нового и release старого атомарно; uninstall/make-room/overflow освобождает существующий предмет, а не создаёт дубль.
- move переносит обе ссылки. removeHull/installHull/syncSlotsToHull не дублируют instance-backed предметы; overflow возвращает structured `(templateId, instanceId)` вместо потери ссылки.
- `MarketEngine.sell`, storage transfers и доступные count-операции не принимают установленные предметы. UI не является единственным guard.
- Нормализатор `normalizePlayerModules(player, modules)` создаёт instance-backed ссылки и предметы для legacy-слотов, инициализирует null durability и пересобирает `installedInstanceIds`. Он вызывается для загруженного игрока и отдельно для нового starter ship. ID legacy-предмета детерминирован: `<shipId>:module:<slotIndex>`.
- Новое поле инвентаря и ссылки сериализуются с defaults; старые сейвы читаются без отдельной миграции формата.
- `ItemFactory` остаётся generic: blueprint HP известен только install/normalizer.

## 4. Границы среза

- Полноценно поддерживаются instance-backed модули игрока, включая стартовые после нормализации.
- NPC и legacy-слоты вне player inventory остаются без боевой прочности. Их персистентная прочность — отдельная задача владения NPC-инвентарём.
- Сломанное оружие уже отключается через `ModuleWeaponResolver`; UI может показать поломку. Пересчёт всех не-weapon stats при нуле не входит в этот срез и не должен выдаваться за реализованный.
- Новые брони, шансы крита, отдельный module-damage balance и DoT-урон модулей не добавляются.
- Очередь залпа не перестраивается: модуль, сломанный ранним выстрелом, не исчезает из уже построенного залпа; следующий resolution его не получит.

## 5. Маршрутизация и боевой урон

Сначала исправляется существующий дефект: `InMemoryEventBus` отдаёт `ModulesWorn -> "modules.worn"`, а Jackson `GameEvent` получает subtype `"modules.worn"`. Без этого подписчик не вызывается.

`CombatEngine.resolveFire` получает необязательный `moduleDurability: (String) -> Int? = { null }`; `SystemSession` передаёт существующий resolver. После обычного `DamagePipeline`, при `hullDamage > 0`:

- кандидаты — не-HULL слоты фактической цели с `moduleInstanceId` и известной прочностью `> 0`, сортированные по `slot.index`;
- выбор детерминирован хешем `(systemState.tick, shooterId, weaponSlotIndex, actualTargetId, volleyIndex)`;
- публикуется один `ModulesWorn` с одним slotIndex и `wearPerModule = hullDamage`;
- auto-retarget использует фактическую цель, не исходный `shot.targetId`;
- корпус получает урон как прежде; прочность — дополнительно, не вместо;
- miss/out-of-range/zero damage/no durable candidates не создают wear;
- отсутствующий instance, null durability и legacy moduleId — no-op, без ложного разрушения;
- `ShipInstance.takeDamage` и `DamagePipeline` не меняются: инвентарь не протекает в ship-model.

## 6. Единый wear/destruction applier

`SessionSlices` использует выделенный `ModuleWearApplier`, чтобы тестировать путь на реальных `PlayerEngine` и `InMemoryEventBus` без полного bootstrap.

Для каждого выбранного слота активного корабля игрока:

1. Прочитать `before = durability` через `moduleInstanceId`.
2. Применить immutable `Inventory.wear` к установленным предметам в порядке slotIndex.
3. Успешно выполнить один `playerEngine.restore` с обновлённым inventory/version.
4. Для каждого `before > 0 && after == 0` опубликовать `ModuleDestroyedEvent(shipId, moduleId=templateId, slotIndex, tick)` в порядке slotIndex.

Повторный wear по нулю, null/missing instance, чужой shipId, предмет вне слота и склад — no-op. Неуспешный restore не создаёт событие. Два разрушения в одном wear — два события, по одному на слот.

## 7. Реплей

`CommandKind.MODULE_DESTROYED` добавляется в конец enum как **маркер ожидаемого факта**, а не входная команда повторного разрушения. После фактического перехода applier:

- публикует событие;
- добавляет в общий `CommandLog` запись с `tick` из `ModulesWorn` и payload `ModuleDestroyedEvent`.

`SessionCommandExecutor` только валидирует payload и возвращает `true`: он не меняет durability и не публикует событие. Естественный replay боевых тиков заново создаёт wear, разрушение и marker. Это исключает двойной урон, событие и обломок.

Сквозной тест сравнивает live и replay из одинакового `PlayerState`, `SystemState` и command log:

- итоговые `SystemState` и `PlayerState.Active.inventory`;
- конкретный слот и `durability == 0`;
- ровно одно одинаковое `(shipId, moduleId, slotIndex, tick)` разрушение на прогон;
- отсутствие дублей на следующих тиках;
- command log round-trip и отсутствие мутации исходного лога при повторном replay.

## 8. Проверки

- Inventory: reserve/split/release, no stacking into installed, available counts, sale/transfer rejection, null durability init, old/new save round-trip.
- Loadout: install/stack split, swap/uninstall/move/hull overflow сохраняют identity и прочность, нет дублей или установленного груза в продаже.
- Event bus: typed delivery и polymorphic serialization `ModulesWorn`/`ModuleDestroyedEvent`.
- Combat: deterministic slot, actual auto-retarget, другой слот/корпус не меняются сверх правил, miss/zero/no candidates no-op.
- Applier: бой и форсаж `1 → 0`, overkill, два слота, повторный zero, failed restore, cargo/storage no-op.
- Replay: inventory/SystemState/events/log совпадают, marker executor ничего не дублирует.
- Полный `./gradlew test` и отдельные ревью каждого блока; Critical/Important исправляются через failing-first тесты.
