package org.oncraft.save.model

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SaveRegistryTest {

    private val mapper = ObjectMapper()
        .registerModule(KotlinModule.Builder().build())

    private class FakeSection(
        override val sectionId: String,
        override val sectionVersion: Int = 1,
        private val payload: Any
    ) : SaveSection {
        override fun serialize(): Any = payload
    }

    @Test
    fun `register single section`() {
        val registry = SaveRegistry()
        registry.register(FakeSection("player", payload = mapOf("credits" to 1000L)))

        assertTrue(registry.has("player"))
        assertEquals(1, registry.registered().size)
    }

    @Test
    fun `register replaces same sectionId`() {
        val registry = SaveRegistry()
        registry.register(FakeSection("player", payload = mapOf("credits" to 100L)))
        registry.register(FakeSection("player", payload = mapOf("credits" to 200L)))

        assertEquals(1, registry.registered().size)
        val json = registry.buildSectionsJson(mapper)
        assertEquals(200L, json["player"]!!.get("credits").asLong())
    }

    @Test
    fun `register blank sectionId throws`() {
        val registry = SaveRegistry()
        assertFailsWith<IllegalArgumentException> {
            registry.register(FakeSection("", payload = emptyMap<String, Any>()))
        }
    }

    @Test
    fun `has returns false for unknown`() {
        val registry = SaveRegistry()
        assertFalse(registry.has("nothing"))
    }

    @Test
    fun `buildSectionsJson produces JsonNode per section`() {
        val registry = SaveRegistry()
        registry.register(FakeSection("player", payload = mapOf("credits" to 1000L)))
        registry.register(FakeSection("quest", payload = mapOf("questId" to "example")))

        val json = registry.buildSectionsJson(mapper)

        assertEquals(2, json.size)
        assertEquals(1000L, json["player"]!!.get("credits").asLong())
        assertEquals("example", json["quest"]!!.get("questId").asText())
    }
}
