package org.oncraft.procgen

import kotlin.math.min

/** Dungeon tile kinds. Only [WALL] is non-walkable. */
enum class Tile(val symbol: Char) {
    WALL('#'),
    FLOOR('.'),
    DOOR('+'),
    ;

    val isWalkable: Boolean
        get() = this != WALL
}

/** Room footprint styles. Overlap checks always use the room's bounding rectangle. */
enum class RoomShape {
    /** Full `width x height` rectangle. */
    RECTANGLE,

    /** Ellipse inscribed in the bounding rectangle; room centres are always carved. */
    ROUND,

    /** Rectangle with a deterministic notch cut from the top-right quadrant. */
    L_SHAPED,
}

/** Integer grid coordinate, with `x` growing right and `y` growing down. */
data class GridPosition(val x: Int, val y: Int)

/**
 * A placed room. Rooms are stored in placement order; [id] is that order.
 *
 * [centerX] and [centerY] use integer division. The chosen room shapes always carve their centre,
 * so the centre is guaranteed to be walkable.
 */
data class Room(
    val id: Int,
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
    val shape: RoomShape,
) {
    init {
        require(id >= 0) { "Room id must be non-negative, got $id" }
        require(width > 0) { "Room width must be positive, got $width" }
        require(height > 0) { "Room height must be positive, got $height" }
        require(x >= 0) { "Room x must be non-negative, got $x" }
        require(y >= 0) { "Room y must be non-negative, got $y" }
    }

    val centerX: Int
        get() = x + width / 2

    val centerY: Int
        get() = y + height / 2

    val right: Int
        get() = x + width - 1

    val bottom: Int
        get() = y + height - 1

    fun contains(px: Int, py: Int): Boolean =
        px in x..right && py in y..bottom

    fun contains(position: GridPosition): Boolean = contains(position.x, position.y)
}

/**
 * Configuration of one deterministic dungeon.
 *
 * Validation rules:
 * * map dimensions are at least `5` (one wall on each side plus a `3`-cell interior);
 * * `roomAttempts >= 1`;
 * * `3 <= roomMinSize <= roomMaxSize <= min(width, height) - 2`;
 * * `roomPadding >= 0` is the minimum number of empty cells between room bounding boxes;
 * * `corridorWidth` is in `1..3`.
 *
 * The seed is part of the config, so equality of configs implies equality of generated dungeons
 * for a given procgen module version.
 */
data class DungeonConfig(
    val width: Int,
    val height: Int,
    val roomAttempts: Int,
    val roomMinSize: Int,
    val roomMaxSize: Int,
    val seed: Long,
    val roomPadding: Int = 1,
    val corridorWidth: Int = 1,
    val roomShape: RoomShape = RoomShape.RECTANGLE,
    val doors: Boolean = true,
) {
    init {
        require(width >= 5) { "width must be at least 5, got $width" }
        require(height >= 5) { "height must be at least 5, got $height" }
        require(roomAttempts >= 1) { "roomAttempts must be at least 1, got $roomAttempts" }
        require(roomMinSize >= 3) { "roomMinSize must be at least 3, got $roomMinSize" }
        require(roomMaxSize >= roomMinSize) {
            "roomMaxSize must be >= roomMinSize ($roomMinSize), got $roomMaxSize"
        }
        val maxRoomSize = min(width, height) - 2
        require(roomMaxSize <= maxRoomSize) {
            "roomMaxSize must be <= $maxRoomSize for a ${width}x$height map, got $roomMaxSize"
        }
        require(roomPadding >= 0) { "roomPadding must be non-negative, got $roomPadding" }
        require(corridorWidth in 1..3) {
            "corridorWidth must be in 1..3, got $corridorWidth"
        }
    }
}

/**
 * Deterministic generation diagnostics.
 *
 * `floorTiles` counts [Tile.FLOOR] cells after door marking; `doorTiles` counts [Tile.DOOR].
 * `walkableTiles` is their sum and is therefore also the count used by connectivity checks.
 */
data class ProcgenStats(
    val seed: Long,
    val width: Int,
    val height: Int,
    val roomAttempts: Int,
    val roomsPlaced: Int,
    val rejectedOverlap: Int,
    val floorTiles: Int,
    val doorTiles: Int,
) {
    val walkableTiles: Int
        get() = floorTiles + doorTiles

    /** Stable one-line summary suitable for logs and test assertions. */
    fun summary(): String =
        "seed=$seed size=${width}x$height attempts=$roomAttempts rooms=$roomsPlaced " +
            "rejectedOverlap=$rejectedOverlap floor=$floorTiles doors=$doorTiles " +
            "walkable=$walkableTiles"
}

/**
 * Immutable result of [DungeonGenerator.generate].
 *
 * [tiles] is indexed `tiles[y][x]` and is a defensive copy of the generator grid. [rooms] is in
 * placement order. [start] is the centre of the first room; [exit] is the centre of the last room,
 * or for a single-room dungeon the farthest walkable tile from the start.
 */
data class DungeonResult(
    val config: DungeonConfig,
    val tiles: List<List<Tile>>,
    val rooms: List<Room>,
    val start: GridPosition,
    val exit: GridPosition,
    val stats: ProcgenStats,
) {
    init {
        require(tiles.size == config.height) {
            "tile rows must be ${config.height}, got ${tiles.size}"
        }
        require(tiles.all { it.size == config.width }) {
            "every tile row must have ${config.width} columns"
        }
        require(rooms.isNotEmpty()) { "dungeon must contain at least one room" }
    }

    val width: Int
        get() = config.width

    val height: Int
        get() = config.height

    fun tileAt(x: Int, y: Int): Tile {
        require(x in 0 until width && y in 0 until height) {
            "tile coordinate out of bounds: ($x, $y) for ${width}x$height"
        }
        return tiles[y][x]
    }

    fun isWalkable(x: Int, y: Int): Boolean = tileAt(x, y).isWalkable

    /** True when [position] is inside the map and walkable. */
    fun isWalkable(position: GridPosition): Boolean =
        position.x in 0 until width &&
            position.y in 0 until height &&
            tiles[position.y][position.x].isWalkable

    /**
     * Renders the map as one line per row using `#` (wall), `.` (floor), `+` (door), `S` (start)
     * and `E` (exit). Start wins if start and exit are the same tile.
     */
    fun ascii(): String {
        val builder = StringBuilder(width * height + height)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val position = GridPosition(x, y)
                val symbol = when {
                    position == start -> 'S'
                    position == exit -> 'E'
                    else -> tiles[y][x].symbol
                }
                builder.append(symbol)
            }
            if (y != height - 1) builder.append('\n')
        }
        return builder.toString()
    }
}
