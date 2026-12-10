package org.oncraft.template

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class TemplatePersistenceTest {

    @Test
    fun `save reopen load and continue matches an uninterrupted run`() {
        val dbPath = TestDirs.database("persistence")
        TestDirs.deleteDatabase(dbPath)
        try {
            val uninterrupted = TemplateSimulation.new(seed = TemplateWorld.DEFAULT_SEED)
            repeat(600) { uninterrupted.stepTick() }
            val expected = uninterrupted.diagnostics()

            val first = TemplateSimulation.new(seed = TemplateWorld.DEFAULT_SEED)
            val splitTick = 240L
            TemplateStore.open(dbPath).use { store ->
                store.resetAndCreate(first.world, TemplateWorld.DEFAULT_SEED)
                while (first.tickCount < splitTick) {
                    first.stepTick()
                    if (first.tickCount % 60L == 0L) {
                        store.save(first.tickCount, first.world)
                    }
                }
                assertEquals(splitTick, store.latestSnapshot()?.tick)
            }

            val actual = TemplateStore.open(dbPath).use { store ->
                val loaded = assertNotNull(store.loadLatest())
                assertEquals(splitTick, loaded.tick)
                assertEquals(
                    listOf(0L, 60L, 120L, 180L, 240L),
                    store.info().snapshotTicks,
                )

                val restored = TemplateSimulation.restore(loaded.world)
                assertEquals(splitTick, restored.tickCount)
                assertEquals(first.stateChecksum(), restored.stateChecksum())

                while (restored.tickCount < 600L) {
                    restored.stepTick()
                }
                restored.diagnostics()
            }

            assertEquals(expected, actual)
        } finally {
            TestDirs.deleteDatabase(dbPath)
        }
    }

    @Test
    fun `restore rejects a world without template components`() {
        val world = org.oncraft.ecs.EcsWorld()
        world.create()
        val error = kotlin.runCatching { TemplateSimulation.restore(world) }.exceptionOrNull()
        assertNotNull(error)
    }
}
