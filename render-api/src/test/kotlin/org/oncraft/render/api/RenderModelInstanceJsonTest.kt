package org.oncraft.render.api

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RenderModelInstanceJsonTest {
    @Test
    fun `model instance shaderMaterialId round trips and omits absent`() {
        val withId = RenderSnapshot(
            sequence = 1,
            tick = 1,
            systemId = "s",
            worldPhase = RenderWorldPhase.PLANNING,
            ships = emptyList(),
            bodies = emptyList(),
            modelInstances = listOf(RenderModelInstance(id = "i1", modelId = "m1", shaderMaterialId = "mat_a")),
        )
        val json = RenderJson.encode(withId)
        assertTrue(json.contains("\"shaderMaterialId\":\"mat_a\""))
        val decoded = assertIs<RenderSnapshot>(RenderJson.decodeServerMessage(json))
        assertEquals("mat_a", decoded.modelInstances.single().shaderMaterialId)

        val absent = withId.copy(modelInstances = listOf(RenderModelInstance(id = "i1", modelId = "m1")))
        val absentJson = RenderJson.encode(absent)
        assertFalse(absentJson.contains("shaderMaterialId"))
        val decodedAbsent = assertIs<RenderSnapshot>(RenderJson.decodeServerMessage(absentJson))
        assertNull(decodedAbsent.modelInstances.single().shaderMaterialId)
    }

    @Test
    fun `model instance shaderMaterialId rejects invalid token on decode`() {
        val bad = """{"schemaVersion":1,"sequence":1,"tick":1,"systemId":"s","worldPhase":"PLANNING","ships":[],"bodies":[],"modelInstances":[{"id":"i1","modelId":"m1","shaderMaterialId":"bad/id"}],"type":"SNAPSHOT"}"""
        assertFailsWith<Exception> { RenderJson.decodeServerMessage(bad) }
    }
}
