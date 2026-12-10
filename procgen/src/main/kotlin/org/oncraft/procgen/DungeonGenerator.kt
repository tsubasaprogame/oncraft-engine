package org.oncraft.procgen

import kotlin.math.abs

/**
 * Deterministic dungeon generator.
 *
 * ### Algorithm
 *
 * 1. Fill the map with [Tile.WALL]. The border is never carved.
 * 2. Run exactly [DungeonConfig.roomAttempts] placement attempts in ascending order. Each attempt
 *    draws width, height, x and y from the seed, in that order, then rejects the candidate if its
 *    bounding rectangle (expanded by [DungeonConfig.roomPadding]) intersects a previously placed
 *    room. Accepted rooms are appended in placement order. Rejection is bounded by the attempt
 *    count, so generation always terminates.
 * 3. Carve corridors between consecutive rooms in placement order: room 0 -> room 1 -> ... This
 *    chain guarantees that every room is connected to room 0. Each corridor is one L-shaped path
 *    through room centres; a single boolean per corridor chooses horizontal-first or
 *    vertical-first.
 * 4. Optionally mark room-perimeter floor tiles that touch walkable cells outside the room as
 *    [Tile.DOOR].
 * 5. Place [DungeonResult.start] at the first room centre and [DungeonResult.exit] at the last
 *    room centre (or the farthest walkable tile for a single-room map).
 *
 * Tile writes are idempotent and performed in a fixed order, so the result is identical for the
 * same config and module version. There is no deduplication of rooms: every accepted candidate is
 * kept in placement order.
 */
object DungeonGenerator {

    /**
     * Generates a dungeon. The config is fully validated in its constructor.
     *
     * Complexity: room placement is `O(roomAttempts * roomsPlaced)` in the worst case (rectangle
     * intersection tests), corridor carving is `O(total corridor length)`, and final counting is
     * `O(width * height)`.
     */
    fun generate(config: DungeonConfig): DungeonResult {
        val rng = SeededRandom(config.seed)
        val grid = Array(config.height) { CharArray(config.width) { Tile.WALL.symbol } }
        val rooms = ArrayList<Room>()
        var rejectedOverlap = 0

        repeat(config.roomAttempts) {
            val roomWidth = config.roomMinSize +
                rng.nextInt(config.roomMaxSize - config.roomMinSize + 1)
            val roomHeight = config.roomMinSize +
                rng.nextInt(config.roomMaxSize - config.roomMinSize + 1)
            val roomX = 1 + rng.nextInt(config.width - 1 - roomWidth)
            val roomY = 1 + rng.nextInt(config.height - 1 - roomHeight)

            val candidate = Room(
                id = rooms.size,
                x = roomX,
                y = roomY,
                width = roomWidth,
                height = roomHeight,
                shape = config.roomShape,
            )

            if (rooms.any { !separatedByPadding(it, candidate, config.roomPadding) }) {
                rejectedOverlap++
            } else {
                rooms += candidate
                carveRoom(grid, candidate)
            }
        }

        check(rooms.isNotEmpty()) {
            "Dungeon generation placed no rooms; the config should guarantee at least one"
        }

        for (index in 1 until rooms.size) {
            val previous = rooms[index - 1]
            val current = rooms[index]
            carveCorridor(
                grid = grid,
                config = config,
                fromX = previous.centerX,
                fromY = previous.centerY,
                toX = current.centerX,
                toY = current.centerY,
                rng = rng,
            )
        }

        if (config.doors) {
            markDoors(grid, rooms)
        }

        val start = GridPosition(rooms.first().centerX, rooms.first().centerY)
        val exit = if (rooms.size == 1) {
            farthestWalkableFrom(grid, start) ?: start
        } else {
            GridPosition(rooms.last().centerX, rooms.last().centerY)
        }

        var floorTiles = 0
        var doorTiles = 0
        for (row in grid) {
            for (symbol in row) {
                when (symbol) {
                    Tile.FLOOR.symbol -> floorTiles++
                    Tile.DOOR.symbol -> doorTiles++
                }
            }
        }

        val stats = ProcgenStats(
            seed = config.seed,
            width = config.width,
            height = config.height,
            roomAttempts = config.roomAttempts,
            roomsPlaced = rooms.size,
            rejectedOverlap = rejectedOverlap,
            floorTiles = floorTiles,
            doorTiles = doorTiles,
        )

        return DungeonResult(
            config = config,
            tiles = grid.map { row -> row.map { symbol -> symbol.toTile() } },
            rooms = rooms.toList(),
            start = start,
            exit = exit,
            stats = stats,
        )
    }

    /**
     * Returns true when the two room bounding boxes have at least [padding] empty cells between
     * them on a separating axis.
     */
    private fun separatedByPadding(a: Room, b: Room, padding: Int): Boolean =
        a.x + a.width + padding <= b.x ||
            b.x + b.width + padding <= a.x ||
            a.y + a.height + padding <= b.y ||
            b.y + b.height + padding <= a.y

    private fun carveRoom(grid: Array<CharArray>, room: Room) {
        when (room.shape) {
            RoomShape.RECTANGLE -> {
                for (y in room.y..room.bottom) {
                    for (x in room.x..room.right) {
                        grid[y][x] = Tile.FLOOR.symbol
                    }
                }
            }

            RoomShape.ROUND -> {
                val radiusX = (room.width - 1) / 2.0
                val radiusY = (room.height - 1) / 2.0
                for (dy in 0 until room.height) {
                    for (dx in 0 until room.width) {
                        val nx = (dx - radiusX) / radiusX
                        val ny = (dy - radiusY) / radiusY
                        if (nx * nx + ny * ny <= 1.0 + 1e-9) {
                            grid[room.y + dy][room.x + dx] = Tile.FLOOR.symbol
                        }
                    }
                }
            }

            RoomShape.L_SHAPED -> {
                val cutWidth = room.width / 2
                val cutHeight = room.height / 2
                for (dy in 0 until room.height) {
                    for (dx in 0 until room.width) {
                        val inNotch = dx >= room.width - cutWidth && dy < cutHeight
                        if (!inNotch) {
                            grid[room.y + dy][room.x + dx] = Tile.FLOOR.symbol
                        }
                    }
                }
            }
        }
    }

    private fun carveCorridor(
        grid: Array<CharArray>,
        config: DungeonConfig,
        fromX: Int,
        fromY: Int,
        toX: Int,
        toY: Int,
        rng: SeededRandom,
    ) {
        if (rng.nextBoolean()) {
            carveHorizontal(grid, config, fromX, toX, fromY)
            carveVertical(grid, config, fromY, toY, toX)
        } else {
            carveVertical(grid, config, fromY, toY, fromX)
            carveHorizontal(grid, config, fromX, toX, toY)
        }
    }

    private fun carveHorizontal(
        grid: Array<CharArray>,
        config: DungeonConfig,
        fromX: Int,
        toX: Int,
        y: Int,
    ) {
        val start = minOf(fromX, toX)
        val end = maxOf(fromX, toX)
        for (x in start..end) {
            carveBrush(grid, config, x, y)
        }
    }

    private fun carveVertical(
        grid: Array<CharArray>,
        config: DungeonConfig,
        fromY: Int,
        toY: Int,
        x: Int,
    ) {
        val start = minOf(fromY, toY)
        val end = maxOf(fromY, toY)
        for (y in start..end) {
            carveBrush(grid, config, x, y)
        }
    }

    /**
     * Carves a square brush centred on `(x, y)`, clipped to the interior so the outer wall is
     * never opened by a wide corridor.
     */
    private fun carveBrush(
        grid: Array<CharArray>,
        config: DungeonConfig,
        x: Int,
        y: Int,
    ) {
        val offset = config.corridorWidth / 2
        for (dy in 0 until config.corridorWidth) {
            val py = (y - offset + dy).coerceIn(1, config.height - 2)
            for (dx in 0 until config.corridorWidth) {
                val px = (x - offset + dx).coerceIn(1, config.width - 2)
                grid[py][px] = Tile.FLOOR.symbol
            }
        }
    }

    private fun markDoors(grid: Array<CharArray>, rooms: List<Room>) {
        for (room in rooms) {
            for (y in room.y..room.bottom) {
                for (x in room.x..room.right) {
                    if (grid[y][x] != Tile.FLOOR.symbol) continue
                    if (!isPerimeter(room, x, y)) continue
                    if (touchesWalkableOutside(grid, room, x, y)) {
                        grid[y][x] = Tile.DOOR.symbol
                    }
                }
            }
        }
    }

    private fun isPerimeter(room: Room, x: Int, y: Int): Boolean =
        x == room.x || x == room.right || y == room.y || y == room.bottom

    private fun touchesWalkableOutside(
        grid: Array<CharArray>,
        room: Room,
        x: Int,
        y: Int,
    ): Boolean {
        if (x > 0 && !room.contains(x - 1, y) && grid[y][x - 1] != Tile.WALL.symbol) return true
        if (x < grid[0].size - 1 && !room.contains(x + 1, y) &&
            grid[y][x + 1] != Tile.WALL.symbol
        ) {
            return true
        }
        if (y > 0 && !room.contains(x, y - 1) && grid[y - 1][x] != Tile.WALL.symbol) return true
        if (y < grid.size - 1 && !room.contains(x, y + 1) &&
            grid[y + 1][x] != Tile.WALL.symbol
        ) {
            return true
        }
        return false
    }

    private fun farthestWalkableFrom(
        grid: Array<CharArray>,
        start: GridPosition,
    ): GridPosition? {
        var best: GridPosition? = null
        var bestDistance = -1
        for (y in 1 until grid.size - 1) {
            for (x in 1 until grid[0].size - 1) {
                if (grid[y][x] == Tile.WALL.symbol) continue
                val distance = abs(x - start.x) + abs(y - start.y)
                if (distance > bestDistance) {
                    bestDistance = distance
                    best = GridPosition(x, y)
                }
            }
        }
        return best
    }

    private fun Char.toTile(): Tile = when (this) {
        Tile.WALL.symbol -> Tile.WALL
        Tile.FLOOR.symbol -> Tile.FLOOR
        Tile.DOOR.symbol -> Tile.DOOR
        else -> error("Unknown dungeon tile symbol '$this'")
    }
}
