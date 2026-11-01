# TD-94: Поверхность планеты (real-time)

> **Статус (ревизия 2026-10-18):** ФИЧА НА БУДУЩЕЕ — `SurfaceScene` — 0 вхождений; сознательно после кор-лупа.

**Приоритет:** 🟢 (после кор-лупа)
**Оценка:** 2-4 месяца

## Суть

Высадка. Управление персонажем. NPC гуляют.

Мир становится многослойным: орбита → поверхность → недра.

## Решение

### Архитектура

```
:surface-engine     — игровой движок поверхности
:surface-model      — модели сущностей поверхности
:surface-renderer   — рендеринг (2D top-down)
```

### SurfaceEntity

```kotlin
/**
 * Сущность на поверхности планеты.
 * Не корабль — персонаж/объект.
 */
sealed interface SurfaceEntity {
    val entityId: String
    val position: Coordinates2D
    val velocity: Velocity2D
    val health: Int
    val maxHealth: Int
}

/** Игрок на поверхности. */
data class SurfacePlayer(
    override val entityId: String,
    override val position: Coordinates2D,
    override val velocity: Velocity2D,
    override val health: Int,
    override val maxHealth: Int,
    val inventory: List<InventoryItem>,
    val equippedItem: Equippable?,
    val speed: Float
) : SurfaceEntity

/** NPC на поверхности. */
data class SurfaceNpc(
    override val entityId: String,
    override val position: Coordinates2D,
    override val velocity: Velocity2D,
    override val health: Int,
    override val maxHealth: Int,
    val npcId: String,  // ссылка на NpcSlot
    val behavior: SurfaceNpcBehavior,
    val role: NpcRole
) : SurfaceEntity

enum class SurfaceNpcBehavior {
    PATROL,    // патрулирует зону
    IDLE,      // стоит на месте
    FOLLOW,    // следует за игроком
    FLEE,      // убегает
    COMBAT     // сражается
}
```

### Coordinates2D + Velocity2D

```kotlin
/** 2D координаты на поверхности. */
data class Coordinates2D(
    val x: Float,
    val y: Float
) {
    fun distanceTo(other: Coordinates2D): Float =
        sqrt((x - other.x) * (x - other.x) + (y - other.y) * (y - other.y))
}

data class Velocity2D(
    val vx: Float,
    val vy: Float
)
```

### SurfaceEngine

```kotlin
/**
 * Движок поверхности.
 * Аналог SystemSession для орбиты.
 */
class SurfaceEngine(
    private val planetId: String,
    private val facilityId: String?,
    private val entities: MutableList<SurfaceEntity> = mutableListOf(),
    private val tickRate: Int = 30  // FPS
) {
    /** Тик движка. */
    fun tick(dt: Float) {
        for (entity in entities) {
            updateEntity(entity, dt)
        }
        updateAI(dt)
        checkCollisions()
    }

    private fun updateEntity(entity: SurfaceEntity, dt: Float) {
        when (entity) {
            is SurfacePlayer -> updatePlayer(entity, dt)
            is SurfaceNpc -> updateNpc(entity, dt)
        }
    }

    private fun updatePlayer(player: SurfacePlayer, dt: Float) {
        // Input → velocity
        player.position = player.position + player.velocity * dt
    }

    private fun updateNpc(npc: SurfaceNpc, dt: Float) {
        when (npc.behavior) {
            SurfaceNpcBehavior.PATROL -> patrolBehavior(npc, dt)
            SurfaceNpcBehavior.IDLE -> {}
            SurfaceNpcBehavior.FOLLOW -> followBehavior(npc, dt)
            SurfaceNpcBehavior.FLEE -> fleeBehavior(npc, dt)
            SurfaceNpcBehavior.COMBAT -> combatBehavior(npc, dt)
        }
    }

    private fun patrolBehavior(npc: SurfaceNpc, dt: Float) {
        // Патруль по заданным точкам
    }

    private fun followBehavior(npc: SurfaceNpc, dt: Float) {
        // Следование за игроком
    }

    private fun fleeBehavior(npc: SurfaceNpc, dt: Float) {
        // Убегание от игрока
    }

    private fun combatBehavior(npc: SurfaceNpc, dt: Float) {
        // Боевое поведение (упрощённое)
    }

    private fun checkCollisions() {
        // AABB collision detection
    }
}
```

### SurfaceMap

```kotlin
/**
 * Карта поверхности планеты.
 * Tile-based (как roguelike).
 */
data class SurfaceMap(
    val planetId: String,
    val width: Int,
    val height: Int,
    val tiles: Array<Array<Tile>>,
    val facilities: List<FacilityPlacement>
) {
    fun getTile(x: Int, y: Int): Tile =
        tiles[y.coerceIn(0, height - 1)][x.coerceIn(0, width - 1)]
}

data class Tile(
    val type: TileType,
    val walkable: Boolean,
    val cover: Int  // 0-3, уровень укрытия
)

enum class TileType {
    GROUND, WALL, DOOR, LAVA, WATER, COVER_LOW, COVER_HIGH
}

data class FacilityPlacement(
    val facilityId: String,
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int
)
```

### SurfaceRenderer

```kotlin
/**
 * Рендерер поверхности.
 * 2D top-down, tile-based.
 */
class SurfaceRenderer(
    private val surfaceMap: SurfaceMap,
    private val camera: Camera2D
) {
    fun draw(batch: SpriteBatch) {
        // 1. Отрисовать тайлы в видимой области
        val view = camera.visibleRegion
        for (y in view.yInt until view.yInt + view.heightInt) {
            for (x in view.xInt until view.xInt + view.widthInt) {
                val tile = surfaceMap.getTile(x, y)
                tile.draw(batch, x, y)
            }
        }

        // 2. Отрисовать сущности
        for (entity in entities) {
            entity.draw(batch, camera)
        }
    }
}
```

### SurfaceScreen

```kotlin
/**
 * UI экран поверхности.
 * Аналог SystemScreen/PlanetScreen.
 */
data class SurfaceScreen(
    val planetId: String,
    val facilityId: String?,
    val returnTo: Screen = Screen.Planet
) : Screen {
    override fun render(game: Game) {
        surfaceEngine.tick(game.deltaTime)
        surfaceRenderer.render()
        surfaceUI.render()
    }
}
```

## Файлы

- `:surface-model/src/.../SurfaceEntity.kt`
- `:surface-model/src/.../Coordinates2D.kt`
- `:surface-model/src/.../SurfaceMap.kt`
- `:surface-model/src/.../Tile.kt`
- `:surface-engine/src/.../SurfaceEngine.kt`
- `:surface-renderer/src/.../SurfaceRenderer.kt`
- Обновить `:ui-desktop/src/.../SurfaceScreen.kt`
- `docs/TD-94-surface.md`
