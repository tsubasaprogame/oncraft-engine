package org.oncraft.render.api

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class RenderModelInstanceJsonTest {
    @Test
    fun `model instance json round trip preserves optional fields and omits absent`() {
        val snapshot = RenderSnapshot(
            sequence = 1,
            tick = 1,
            systemId = "s",
            worldPhase = RenderWorldPhase.PLANNING,
            ships = emptyList(),
            bodies = emptyList(),
            modelInstances = listOf(
                RenderModelInstance(
                    id = "i1",
                    modelId = "m1",
                    tint = RenderColor(0.1f, 0.2f, 0.3f, 1.0f),
                )
            ),
        )
        val json = RenderJson.encode(snapshot)
        assertTrue(json.contains("\"modelInstances\""))
        assertTrue(json.contains("\"tint\""))
        assertFalse(json.contains("shaderMaterialId"))

        val decoded = RenderJson.decodeServerMessage(json)
        assertIs<RenderSnapshot>(decoded)
        assertEquals("i1", decoded.modelInstances.single().id)
        assertEquals(RenderColor(0.1f, 0.2f, 0.3f, 1.0f), decoded.modelInstances.single().tint)
    }
}
