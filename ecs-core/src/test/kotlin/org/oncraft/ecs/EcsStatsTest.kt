package org.oncraft.ecs

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class EcsStatsTest {

    @Test
    fun `component counts are sorted by stable key name`() {
        val world = EcsWorld()
        val first = world.create()
        val second = world.create()
        val uiPosition = ComponentKey.named<Position>("ui")

        world.add(first, velocityKey, Velocity(1))
        world.add(second, velocityKey, Velocity(2))
        world.add(first, healthKey, Health(10))
        world.add(second, uiPosition, Position(3))

        val stats = world.stats()

        assertEquals(2, stats.aliveEntities)
        assertEquals(
            listOf(
                "org.oncraft.ecs.Health",
                "org.oncraft.ecs.Position#ui",
                "org.oncraft.ecs.Velocity",
            ),
            stats.componentCounts.map { it.key },
        )
        assertEquals(listOf(1, 1, 2), stats.componentCounts.map { it.count })
        assertTrue(stats.registeredSystems.isEmpty())
    }

    @Test
    fun `stats omit keys with no remaining components`() {
        val world = EcsWorld()
        val entity = world.create()
        val uiPosition = ComponentKey.named<Position>("ui")
        world.add(entity, uiPosition, Position(1))
        world.add(entity, healthKey, Health(2))

        assertEquals(
            listOf("org.oncraft.ecs.Health", "org.oncraft.ecs.Position#ui"),
            world.stats().componentCounts.map { it.key },
        )

        world.remove(entity, uiPosition)
        assertFalse(world.stats().componentCounts.any { it.key.contains("Position") })
        assertEquals(0, world.componentCount(uiPosition))
    }

    @Test
    fun `runner stats preserve system registration order and text is stable`() {
        val world = EcsWorld()
        val schedule = EcsSchedule()
        schedule.add("zeta") { }
        schedule.add("alpha") { }
        val runner = EcsRunner(world, schedule)

        val stats = runner.stats()
        assertEquals(listOf("zeta", "alpha"), stats.registeredSystems)
        assertEquals(0, stats.aliveEntities)
        assertTrue(stats.componentCounts.isEmpty())

        val text = stats.toText()
        assertEquals(text, runner.stats().toText())
        assertTrue(text.contains("alive entities: 0"))
        assertTrue(text.contains("systems: 2"))
        assertTrue(text.contains("  zeta"))
        assertTrue(text.contains("  alpha"))
    }

    @Test
    fun `empty world stats have a deterministic text form`() {
        val world = EcsWorld()

        val text = world.stats().toText()

        assertEquals("alive entities: 0\ncomponents: 0\nsystems: 0", text)
    }
}
