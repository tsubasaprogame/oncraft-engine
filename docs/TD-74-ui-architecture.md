# TD-74 — UI-архитектура: ассеты, экран системы, состояние

> **Статус (ревизия 2026-10-18):** ЧАСТИЧНО — `AssetResolver` есть, Шов 1 и 3 сделаны (`nav/`, `state/`, `render/`, `systemmap/`). Шов 2 (экран системы) — частично.

Дата: 2026-10-07
Статус: **in progress** — Шов 1 и Шов 3 сделаны, Шов 2 частично
Связанные: TD-73 (разбиение Main.kt), TD-65 (управление), TD-52-polish

## Сделано

**Шов 1 — Ассеты (полностью, `01093c8`, `d491ee5`)**

- `render/AssetResolver.kt` — единая точка получения спрайтов:
  `resolve(registry, ref, vararg types)`, `resolveByConvention(id, template)`,
  `resolveFrames(basePath, count)` для анимации. Есть кэш резолва.
- Хардкод путей убран из 5 файлов: SystemMapView (6 мест), MainMenu, PlanetScreen, FacilityScreen.
- Найдены и исправлены **сломанные дефолты**: `ship.json` (`ships/default` без расширения),
  `npc.json` (`npcs/default`). Добавлены `ship_player.json`, `planet_clouds.json`, `background_galaxy.json`.
- **Своя графика теперь = правка JSON, без кода.**

**Шов 3 — Состояние (`4ce1664`, `127f28f`, `1979974`, `815cd67`)**

32 поля вынесены в 4 класса (пакет `world/`):

| Класс | Полей | Что |
|---|---|---|
| `SystemViewState` | 10 | бой/мир: waypoint, target, shots, damage, autoContinue, pendingAbort |
| `NavigationState` | 9 | локация: planet/facility, посадка, взлёт |
| `QuestDialogueState` | 8 | диалоги, квесты, миссии |
| `AppShellState` | 5 | playerRefresh, hudTimeTick, unlockError, showSettings, appSettings |

**Шов 2 — Экран системы (частично, 7 коммитов)**

`SystemMapView.kt`: **1723 → 1160 строк**. Создан пакет `systemmap/`:

| Файл | Строк | Что |
|---|---|---|
| `SpriteDrawing.kt` | 42 | drawSpriteAt с пропорциями |
| `RmbMenuItems.kt` | 115 | 4 контекстных набора RMB |
| `HoverTooltip.kt` | 85 | resolveHoverTarget, buildShipTooltip |
| `SystemMapHud.kt` | 151 | RmbMenu, HoverTooltip компоненты |
| `CombatOverlay.kt` | 99 | фаза + панель цели |
| `MapCoordinates.kt` | 79 | toScreen, screenToWorld, shipColor, celestialPos |
| `MapInputController.kt` | 147 | логика жестов → InputEffect |
| `SystemMapStaticLayers.kt` | 136 | фон, звезда, jump points, станции |

## Осталось

**Шов 2, остаток (TD-76):** планеты, луны, корабли, траектории, эффекты (~600 строк)
внутри Canvas. Зависят от ~15 локальных переменных (анимации урона, trails, взрывы).
Требует сначала вынести состояние в класс, потом разбивать на DrawScope-слои.

**Спрайт-листы/атласы** — `resolveFrames` есть, но не используется нигде.

---

# TD-74 — исходный план (для истории)

Дата: 2026-10-07
Статус: design
Связанные: TD-73 (разбиение Main.kt), TD-65 (управление), TD-52-polish

## 0. Зачем этот документ

TD-73 расчленяет `Main.kt` (2253 → цель ~300 строк). Но разбиение файла —
не цель, а следствие. Цель — **три независимых шва**, чтобы:

1. Подключить любую графику **без правки кода** (через JSON).
2. Менять поведение экрана системы, не ломая рендер.
3. Менять рендер, не ломая ввод и логику.

Если сделать только TD-73, получим 8 файлов вместо одного, но с теми же
связями. Этот документ определяет **правильную нарезку** до начала работ.

## 1. Что уже есть (не изобретать)

Система ассетов **построена**, но UI её почти не использует.

| Слой | Файл | Состояние |
|---|---|---|
| `AssetRef(custom, standard)` | `:core/asset/AssetRef.kt` | ✅ есть |
| `AssetRegistry.resolvePath(ref, vararg types)` | `:blueprint-engine` | ✅ цепочка `custom → standard → defaults[type]`, возвращает `null` без исключения |
| `AssetLoader.load(path): ImageBitmap?` | `ui-desktop/render` | ✅ кэш по пути |
| `Planet.image`, `Moon.image`, `StarSystem.image`, `AsteroidField.image`, `ShipBlueprint.image`, `ModuleBlueprint.image` | модели | ✅ объявлены |

**Проблема:** `AssetRef` из UI **не читается** (кроме одного места — звезда).
Рендер хардкодит пути прямо в коде:

```kotlin
// SystemMapView.kt — так сейчас:
AssetLoader.load("backgrounds/galaxy.jpg")
AssetLoader.load("planets/clouds.png")
AssetLoader.loadPlayerShip()          // = load("ships/player.png")

// AssetLoader.kt — when по типу с путями ВНУТРИ КОДА:
fun loadPlanetSprite(type: PlanetType): ImageBitmap? {
    val path = when (type) {
        HABITABLE -> "planets/habitable.png"
        ICE       -> "kenney_planets/Planets/planet03.png"
        ...
    }
    return load(path)
}
```

**Следствие:** чтобы поставить свою планету — надо править Kotlin.
А `Planet.image: AssetRef` лежит без дела.

## 2. Шов 1 — Ассеты (графика)

### Решение: гибрид

UI **никогда** не хардкодит путь. Единственная точка входа:

```kotlin
AssetResolver.resolve(
    registry = assetRegistry,
    ref = celestial.image,              // AssetRef? из модели (может быть null)
    fallbackTypes = arrayOf("planet:HABITABLE", "planet", "celestial"),
): ImageBitmap?
```

Цепочка (уже реализована в `resolvePath`):
1. `ref.custom` — свой путь из JSON
2. `ref.standard` — общий стандарт
3. `defaults[type]` — дефолт по типу из `content/blueprints/defaults`
4. `null` → вызывающий рисует примитив (кружок)

### Что сделать

**1.1. Новый файл `ui-desktop/render/AssetResolver.kt`**

```kotlin
internal object AssetResolver {
    private val cache = mutableMapOf<String, ImageBitmap?>()

    /**
     * Единственная точка получения спрайта.
     * ref — из модели (Planet.image и т.п.), может быть null.
     * types — цепочка fallback по типу, от точного к общему.
     */
    fun resolve(
        registry: AssetRegistry,
        ref: AssetRef?,
        vararg types: String,
    ): ImageBitmap? {
        val path = registry.resolvePath(ref, *types) ?: return null
        return cache.getOrPut(path) { AssetLoader.load(path) }
    }
}
```

**1.2. Заменить все хардкод-вызовы в `SystemMapView.kt`** на `AssetResolver.resolve`:
- фон галактики → `resolve(ref = null, "background:galaxy")`
- звезда → `resolve(systemMap.image, "star", "celestial")`
- планета → `resolve(p.image, "planet:${p.type}", "planet", "celestial")`
- луна → `resolve(m.image, "moon", "celestial")`
- облака → `resolve(null, "planet:clouds")`
- корабль → `resolve(shipBlueprint.image, "ship:${templateId}", "ship")`

**1.3. `AssetLoader.loadPlanetSprite(type)` — удалить.**
Он дублирует реестр и держит пути в коде. Дефолты переехали в JSON.

**1.4. Проверить, что дефолты зарегистрированы.**
`content/blueprints/defaults/*.json` → `AssetRegistry.register(type, path)`.

### Результат

Поставить свою планету = добавить в JSON планеты `"image": { "custom": "planets/mine.png" }`.
**Кода не трогать.**

## 3. Шов 2 — Экран системы

### Проблема

`SystemMapView.kt` — **1709 строк**, одна `@Composable`-функция с ~20 параметрами.
Внутри смешаны три ответственности:

| Ответственность | Что | Строки (примерно) |
|---|---|---|
| **Ввод** | `pointerInput`: ЛКМ, ПКМ, drag, зум, hover | 620-800 |
| **Рендер** | `Canvas`: фон, звёзды, планеты, корабли, пути, эффекты | 800-1250 |
| **HUD** | оверлеи: фаза, цель, тултип, RMB-меню | 1250-1700 |

### Решение: три файла, три ответственности

**`systemmap/SystemMapRenderer.kt`** — что рисовать.
Принимает **только данные**: `SystemState`, `StarSystem`, `CameraState`, `RenderState`, `CelestialScreenInfo[]`.
Ничего не знает про клики и про то, кто такой `pendingLandId`.

**`systemmap/SystemMapInput.kt`** — как реагировать.
`pointerInput` целиком. Отдаёт наружу **семантические события**:
`onWaypointClick(world, celestial)`, `onMenuRequest(...)`, `onZoom(delta)`, `onPan(...)`.
Ничего не знает, как это рисуется.

**`systemmap/SystemMapHud.kt`** — что показать.
Индикатор фазы, панель цели, тултип, RMB-меню, кнопка Turn.
Ничего не знает про `pointerInput`.

**`systemmap/SystemMapView.kt`** — тонкая сборка (~150 строк):
принимает состояние, связывает три части, прокидывает колбэки.

### Почему это важно для «подключить любую графику»

Рендер изолирован → можно заменить Canvas на что угодно (Skia, шейдеры,
другой способ отрисовки), не трогая ввод и HUD.

### Вспомогательные функции

Из `SystemMapView.kt` уже выделяются:
- `DrawScope.drawSpriteAt` → в `SystemMapRenderer`
- `buildRmbMenuItems` → в `SystemMapHud` (или отдельный `RmbMenu.kt`)
- `resolveHoverTarget`, `buildShipTooltip` → в `SystemMapHud`
- `CombatOverlay` → в `SystemMapHud`

## 4. Шов 3 — Состояние экрана

### Проблема

11 состояний UI живут прямо в `OnCraftApp` и видны **всему** — от tick loop
до роутинга. Любая правка требует понимания 2000 строк.

Список (из `Main.kt`):
`playerRefresh`, `hudTimeTick`, `renderState`, `cameraState`, `timeScale`,
`paused`, `combatWaypointSnapshot`, `combatTargetSnapshot`, `combatShotsSnapshot`,
`combatLastDamageSnapshot`, `damageEventCounter`, `damagePopupIsShield`,
`combatShotsPlayedCount`, `combatTargetHpSnapshot`, `autoContinue`,
`pendingAbort`, `player`, `unlockError`, `screen`, `screenFade`.

### Решение: `WorldScreenState`

**Не holder-класс с мутабельным состоянием** (это создаст новый God Object,
как было с `CameraState`/`RenderState` — их пришлось развязывать).

**Правильно:** `data class` с явными полями + отдельные `MutableState`
для того, что меняется извне.

```kotlin
// world/WorldScreenState.kt
internal class WorldScreenState {
    // Tick-зависимое (меняется из tick loop)
    var hudTimeTick by mutableLongStateOf(0L)
    var combatWaypoint by mutableStateOf<Coordinates?>(null)
    var combatTarget by mutableStateOf<String?>(null)
    // ...остальные снапшоты

    // Управление
    var autoContinue by mutableStateOf(false)
    var pendingAbort by mutableStateOf(false)

    // Фаза
    var paused by mutableStateOf(true)
}
```

Передавать **явно** в `WorldTickLoop`, `SystemMapView`, `PlayerHud`.
Тогда каждый компонент видит ровно то, что ему нужно.

### Порядок (важно)

Шов 3 делать **до** выноса tick loop (TD-73 шаг 7). Иначе tick loop придётся
выносить с 15 параметрами, а потом переделывать.

## 5. Итоговый порядок работ

Порядок выбран так, чтобы **каждый шаг был самостоятелен**, а сложное не
переделывалось.

| # | Шаг | Зависит от | Риск | Коммит |
|---|---|---|---|---|
| 1 | `AssetResolver` + замена хардкода | — | низкий | `TD-74-1: asset resolver, drop hardcoded paths` |
| 2 | Дефолты ассетов в JSON | 1 | низкий | `TD-74-2: asset defaults to JSON` |
| 3 | `WorldScreenState` | — | средний | `TD-74-3: extract WorldScreenState` |
| 4 | Разбить `SystemMapView` на renderer/input/hud | 1, 3 | **высокий** | `TD-74-4: split SystemMapView` |
| 5 | TD-73 шаг 7 (tick loop) | 3 | высокий | `TD-73-7: extract world tick loop` |
| 6 | TD-73 шаг 8 (роутинг) | — | средний | `TD-73-8: extract screen router` |

Шаги 1-2 — **сначала**, потому что они трогают только рендер и не конфликтуют
с остальным. Шаг 3 — фундамент для 4 и 5.

## 6. Что НЕ делать

- Не делать holder-класс с 20 мутабельными полями (новый God Object)
- Не смешивать вынос кода и смену поведения в одном коммите
- Не выносить tick loop до `WorldScreenState` (переделывать придётся)
- Не удалять `AssetLoader` — он остаётся как низкоуровневый кэш под `AssetResolver`

## 7. Открытые вопросы

- `WorldScreenState` — класс с `MutableState` или `data class` + отдельные `remember`?
  Класс удобнее, но создаёт разделяемое мутабельное состояние.
- Спрайты с анимацией (несколько кадров) — как в `AssetRef`? Сейчас только один путь.
- Атласы/спрайт-листы — поддержать сразу или потом?
- Приоритет: `defaults[type]` по строке типа или по `PlanetType` enum?
  Строка гибче (мододелы), enum типобезопаснее.

## 8. Оценка

| Шаг | Оценка |
|---|---|
| 1. AssetResolver | 1-1.5 ч |
| 2. Дефолты в JSON | 1 ч |
| 3. WorldScreenState | 2-3 ч |
| 4. Split SystemMapView | 4-5 ч |
| 5. Tick loop | 3-4 ч |
| 6. Роутинг | 2 ч |
| **Итого** | **~13-17 ч** (3-4 сессии) |

Шаги 1-2 дают **немедленную** ценность: своя графика через JSON.
Их можно сделать первыми и отдельно.
