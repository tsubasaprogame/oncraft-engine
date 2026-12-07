package org.oncraft.item.model

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class ItemFactoryTest {

    @Test
    fun `newInstanceId returns unique values`() {
        val ids = (1..100).map { ItemFactory.newInstanceId() }
        assertEquals(100, ids.toSet().size)
    }

    @Test
    fun `create with default customName has name equals templateId`() {
        val item = ItemFactory.create("sword")
        assertEquals("sword", item.templateId)
        assertEquals("sword", item.name)
        assertNull(item.customName)
        assertEquals(1, item.count)
        assertNotNull(item.id)
    }

    @Test
    fun `create with customName sets customName`() {
        val item = ItemFactory.create("sword", "Клинок")
        assertEquals("Клинок", item.customName)
        assertEquals("Клинок", item.name)
    }

    @Test
    fun `create with count returns correct count`() {
        val item = ItemFactory.create("gold", count = 50)
        assertEquals(50, item.count)
        assertEquals("gold", item.templateId)
    }
}
