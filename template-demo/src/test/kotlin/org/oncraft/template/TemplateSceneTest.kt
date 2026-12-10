package org.oncraft.template

import org.junit.jupiter.api.Test
import org.oncraft.render.api.RenderCameraMode
import org.oncraft.render.api.RenderMeshKind
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class TemplateSceneTest {

    @Test
    fun `initial snapshot has stable ids order and camera`() {
        val simulation = TemplateSimulation.new()
        val snapshot = TemplateScene.snapshot(sequence = 1L, tick = 0L, world = simulation.world)

        assertEquals(TemplateScene.SYSTEM_ID, snapshot.systemId)
        assertEquals(1L, snapshot.sequence)
        assertEquals(0L, snapshot.tick)
        assertEquals(EXPECTED_INITIAL_IDS, snapshot.entities.map { it.id })

        val camera = assertNotNull(snapshot.camera)
        assertEquals(RenderCameraMode.CHASE, camera.mode)
        assertEquals(TemplateScene.PLAYER_ID, camera.targetId)

        assertEquals(RenderMeshKind.BOX, snapshot.entities.last().mesh)
        assertTrue(
            snapshot.entities
                .filter { it.id.startsWith(TemplateScene.PICKUP_ID_PREFIX) }
                .all { it.mesh == RenderMeshKind.SPHERE },
        )
        assertTrue(
            snapshot.entities
                .filter { it.id.startsWith(TemplateScene.ARENA_MARKER_ID_PREFIX) }
                .all { it.mesh == RenderMeshKind.BOX },
        )
    }

    @Test
    fun `scene remains deterministic after respawns`() {
        val first = TemplateSimulation.new()
        val second = TemplateSimulation.new()
        repeat(240) {
            first.stepTick()
            second.stepTick()
        }

        val firstEntities = TemplateScene.entitiesFor(first.world)
        val secondEntities = TemplateScene.entitiesFor(second.world)
        assertEquals(firstEntities, secondEntities)
        assertEquals(firstEntities.map { it.id }, secondEntities.map { it.id })

        val pickupIds = firstEntities
            .map { it.id }
            .filter { it.startsWith(TemplateScene.PICKUP_ID_PREFIX) }
        val serials = pickupIds.map {
            it.removePrefix(TemplateScene.PICKUP_ID_PREFIX).toLong()
        }
        assertEquals(serials.sorted(), serials)
        assertEquals(serials.distinct(), serials)
    }

    private companion object {
        val EXPECTED_INITIAL_IDS: List<String> = buildList {
            add(TemplateScene.ARENA_FLOOR_ID)
            for (index in 0 until TemplateScene.ARENA_MARKER_COUNT) {
                add(TemplateScene.ARENA_MARKER_ID_PREFIX + index.toString().padStart(2, '0'))
            }
            add(TemplateScene.PICKUP_ID_PREFIX + "1")
            add(TemplateScene.PICKUP_ID_PREFIX + "2")
            add(TemplateScene.PICKUP_ID_PREFIX + "3")
            add(TemplateScene.PLAYER_ID)
        }
    }
}
