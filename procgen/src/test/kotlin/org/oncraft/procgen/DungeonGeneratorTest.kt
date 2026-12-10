package org.oncraft.procgen

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class DungeonGeneratorTest {

    private val baseConfig = DungeonConfig(
        width = 24,
        height = 16,
        roomAttempts = 50,
        roomMinSize = 4,
        roomMaxSize = 7,
        seed = 1234L,
        roomPadding = 1,
        corridorWidth = 1,
        roomShape = RoomShape.RECTANGLE,
        doors = true,
    )

    @Test
    fun `fixed seed produces the exact documented snapshot`() {
        val result = DungeonGenerator.generate(baseConfig)
        // Keep this value in sync only with an intentional procgen version bump.
        assertEquals(EXPECTED_ASCII, result.ascii())
    }

    @Test
    fun `generation is deterministic across repeated calls`() {
        val first = DungeonGenerator.generate(baseConfig)
        val second = DungeonGenerator.generate(baseConfig)
        assertEquals(first.ascii(), second.ascii())
        assertEquals(first.rooms, second.rooms)
        assertEquals(first.start, second.start)
        assertEquals(first.exit, second.exit)
        assertEquals(first.stats, second.stats)
        assertEquals(first.tiles, second.tiles)
    }

    @Test
    fun `every walkable tile is reachable from start`() {
        val result = DungeonGenerator.generate(baseConfig)
        val reachable = floodFill(result)
        val walkable = walkableTiles(result)
        assertEquals(walkable, reachable)
        assertTrue(result.exit in reachable, "exit must be reachable")
    }

    @Test
    fun `rooms do not overlap and respect padding`() {
        val result = DungeonGenerator.generate(baseConfig)
        val rooms = result.rooms
        assertTrue(rooms.size > 1, "snapshot config should place multiple rooms")
        for (i in rooms.indices) {
            for (j in i + 1 until rooms.size) {
                assertTrue(
                    separated(rooms[i], rooms[j], baseConfig.roomPadding),
                    "rooms ${rooms[i].id} and ${rooms[j].id} are too close",
                )
            }
        }
        for (room in rooms) {
            assertTrue(room.x >= 1 && room.y >= 1)
            assertTrue(room.right <= result.width - 2)
            assertTrue(room.bottom <= result.height - 2)
            assertTrue(result.isWalkable(room.centerX, room.centerY), "centre of ${room.id}")
        }
    }

    @Test
    fun `stats are internally consistent`() {
        val result = DungeonGenerator.generate(baseConfig)
        val stats = result.stats
        assertEquals(baseConfig.seed, stats.seed)
        assertEquals(baseConfig.roomAttempts, stats.roomAttempts)
        assertEquals(result.rooms.size, stats.roomsPlaced)
        assertEquals(baseConfig.roomAttempts - result.rooms.size, stats.rejectedOverlap)
        assertEquals(stats.floorTiles + stats.doorTiles, stats.walkableTiles)
        assertTrue(stats.doorTiles > 0, "doors should be marked for a multi-room map")
        assertTrue(stats.summary().contains("seed=1234"))
    }

    @Test
    fun `doors can be disabled`() {
        val result = DungeonGenerator.generate(baseConfig.copy(doors = false))
        assertEquals(0, result.stats.doorTiles)
        assertEquals(walkableTiles(result), floodFill(result))
    }

    @Test
    fun `tiny map places one room and stays connected`() {
        val config = DungeonConfig(
            width = 5,
            height = 5,
            roomAttempts = 5,
            roomMinSize = 3,
            roomMaxSize = 3,
            seed = 1L,
        )
        val result = DungeonGenerator.generate(config)
        assertEquals(1, result.rooms.size)
        assertEquals(4, result.stats.rejectedOverlap)
        assertEquals(walkableTiles(result), floodFill(result))
        assertNotEquals(result.start, result.exit)
        assertTrue(result.isWalkable(result.exit))
    }

    @Test
    fun `too many room attempts are bounded and deterministic`() {
        val config = DungeonConfig(
            width = 20,
            height = 20,
            roomAttempts = 2_000,
            roomMinSize = 3,
            roomMaxSize = 3,
            seed = 7L,
        )
        val first = DungeonGenerator.generate(config)
        val second = DungeonGenerator.generate(config)
        assertTrue(first.rooms.size < config.roomAttempts)
        assertTrue(first.stats.rejectedOverlap > 0)
        assertEquals(first.ascii(), second.ascii())
        assertEquals(walkableTiles(first), floodFill(first))
    }

    @Test
    fun `room shapes are connected and alter the snapshot`() {
        val rectangle = DungeonGenerator.generate(baseConfig)
        val round = DungeonGenerator.generate(baseConfig.copy(roomShape = RoomShape.ROUND))
        val lShaped = DungeonGenerator.generate(baseConfig.copy(roomShape = RoomShape.L_SHAPED))

        for (result in listOf(round, lShaped)) {
            assertEquals(walkableTiles(result), floodFill(result))
            assertTrue(result.rooms.all { it.shape != RoomShape.RECTANGLE })
        }
        assertNotEquals(rectangle.ascii(), round.ascii())
        assertNotEquals(rectangle.ascii(), lShaped.ascii())
    }

    @Test
    fun `wide corridors stay inside the map and connected`() {
        val result = DungeonGenerator.generate(baseConfig.copy(corridorWidth = 3))
        for (x in 0 until result.width) {
            assertEquals(Tile.WALL, result.tileAt(x, 0))
            assertEquals(Tile.WALL, result.tileAt(x, result.height - 1))
        }
        for (y in 0 until result.height) {
            assertEquals(Tile.WALL, result.tileAt(0, y))
            assertEquals(Tile.WALL, result.tileAt(result.width - 1, y))
        }
        assertEquals(walkableTiles(result), floodFill(result))
    }

    @Test
    fun `invalid configs are rejected`() {
        assertFailsWith<IllegalArgumentException> {
            baseConfig.copy(width = 4)
        }
        assertFailsWith<IllegalArgumentException> {
            baseConfig.copy(height = 4)
        }
        assertFailsWith<IllegalArgumentException> {
            baseConfig.copy(roomAttempts = 0)
        }
        assertFailsWith<IllegalArgumentException> {
            baseConfig.copy(roomMinSize = 2)
        }
        assertFailsWith<IllegalArgumentException> {
            baseConfig.copy(roomMinSize = 8, roomMaxSize = 7)
        }
        assertFailsWith<IllegalArgumentException> {
            baseConfig.copy(roomMaxSize = 30)
        }
        assertFailsWith<IllegalArgumentException> {
            baseConfig.copy(roomPadding = -1)
        }
        assertFailsWith<IllegalArgumentException> {
            baseConfig.copy(corridorWidth = 0)
        }
        assertFailsWith<IllegalArgumentException> {
            baseConfig.copy(corridorWidth = 4)
        }
    }

    private fun walkableTiles(result: DungeonResult): Set<GridPosition> {
        val set = linkedSetOf<GridPosition>()
        for (y in 0 until result.height) {
            for (x in 0 until result.width) {
                if (result.tileAt(x, y).isWalkable) set += GridPosition(x, y)
            }
        }
        return set
    }

    private fun floodFill(result: DungeonResult): Set<GridPosition> {
        val start = result.start
        assertTrue(result.isWalkable(start), "start must be walkable")
        val visited = linkedSetOf(start)
        val queue = ArrayDeque<GridPosition>()
        queue.addLast(start)
        val neighbours = listOf(
            GridPosition(0, -1),
            GridPosition(1, 0),
            GridPosition(0, 1),
            GridPosition(-1, 0),
        )
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            for (delta in neighbours) {
                val next = GridPosition(current.x + delta.x, current.y + delta.y)
                if (!result.isWalkable(next)) continue
                if (visited.add(next)) queue.addLast(next)
            }
        }
        return visited
    }

    private fun separated(a: Room, b: Room, padding: Int): Boolean =
        a.x + a.width + padding <= b.x ||
            b.x + b.width + padding <= a.x ||
            a.y + a.height + padding <= b.y ||
            b.y + b.height + padding <= a.y

    companion object {
        private val EXPECTED_ASCII = """
            ########################
            ##.......###....########
            ##.......###....########
            ##...E...###....########
            ##.+.....###....########
            ###.########..+.########
            ###.##########.#########
            ###.#######...+...######
            #..+.######.......######
            #....######...S...######
            #....######++++...######
            #...+..........#########
            #....###################
            #....###################
            #....###################
            ########################
        """.trimIndent()
    }
}
