package org.oncraft.world.engine

import com.fasterxml.jackson.databind.ObjectMapper
import org.junit.jupiter.api.Test
import org.oncraft.world.model.*
import org.oncraft.entity.model.Coordinates
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Тест на отсутствие утечки памяти в stateCache.
 * TD-78 Step 1 — memory leak fix.
 */
class InstanceRegistryCacheTest {

    @Test
    fun `remove() должен удалять из stateCache`() {
        // Arrange
        val registry = InstanceRegistry()
        val instance = PersistentInstance(
            instanceId = "test-npc-1",
            blueprintId = "trader",
            location = InstanceLocation.InSystem("sol", Coordinates(0, 0)),
            overrides = ObjectMapper().valueToTree(
                NpcState(role = NpcRole.TRADER, goal = NpcGoal.TravelTo("earth"))
            )
        )
        registry.add(instance)

        // Act: загружаем в кэш
        val state = registry.getState("test-npc-1")
        assertEquals(NpcRole.TRADER, state?.role)

        // Act: удаляем NPC
        registry.remove("test-npc-1")

        // Assert: кэш тоже очищен
        val stateAfterRemove = registry.getState("test-npc-1")
        assertNull(stateAfterRemove, "stateCache должен быть очищен после remove()")
    }

    @Test
    fun `flushDirty() не должен ломать кэш`() {
        // Arrange
        val registry = InstanceRegistry()
        val instance = PersistentInstance(
            instanceId = "test-npc-2",
            blueprintId = "patrol",
            location = InstanceLocation.InSystem("sol", Coordinates(100, 100)),
            overrides = ObjectMapper().valueToTree(
                NpcState(role = NpcRole.PATROL, goal = NpcGoal.Idle)
            )
        )
        registry.add(instance)

        // Act: изменяем состояние
        val state = registry.getState("test-npc-2")!!
        val newState = state.copy(goal = NpcGoal.TravelTo("mars"))
        registry.updateState("test-npc-2", newState)

        // Act: flush
        registry.flushDirty()

        // Assert: состояние осталось в кэше
        val stateAfterFlush = registry.getState("test-npc-2")
        assertEquals(NpcGoal.TravelTo("mars"), stateAfterFlush?.goal)
    }

    @Test
    fun `getState() должен кэшировать при повторных вызовах`() {
        // Arrange
        val registry = InstanceRegistry()
        val instance = PersistentInstance(
            instanceId = "test-npc-3",
            blueprintId = "civilian",
            location = InstanceLocation.InSystem("sol", Coordinates(200, 200)),
            overrides = ObjectMapper().valueToTree(
                NpcState(role = NpcRole.CIVILIAN, goal = NpcGoal.Idle)
            )
        )
        registry.add(instance)

        // Act: два вызова getState
        val state1 = registry.getState("test-npc-3")
        val state2 = registry.getState("test-npc-3")

        // Assert: оба раза один объект (кэш работает)
        assert(state1 === state2) { "getState() должен возвращать один и тот же объект из кэша" }
    }
}
