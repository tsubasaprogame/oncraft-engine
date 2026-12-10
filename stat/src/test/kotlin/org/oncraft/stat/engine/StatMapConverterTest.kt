package org.oncraft.stat.engine

import org.junit.jupiter.api.Test
import org.oncraft.stat.model.StatId
import kotlin.test.assertEquals

class StatMapConverterTest {

    @Test
    fun roundtrip_toStatId_toRaw_equals_original() {
        val raw = mapOf(
            "stability" to 15,
            "speed" to 20,
            "energy" to 100
        )
        val roundtrip = StatMapConverter.toRaw(
            StatMapConverter.toStatId(raw)
        )
        assertEquals(raw, roundtrip)
    }

    @Test
    fun empty_map_roundtrips_to_empty() {
        val raw = emptyMap<String, Int>()
        val roundtrip = StatMapConverter.toRaw(
            StatMapConverter.toStatId(raw)
        )
        assertEquals(emptyMap<String, Int>(), roundtrip)
    }
}
