package org.oncraft.i18n

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MessagesTest {
    
    @Test
    fun `get returns message for existing key`() {
        val messages = MessagesRegistry.forLocale("en")
        assertEquals("OnCraft Quest Manager v1.0", messages.get("cli.welcome"))
    }
    
    @Test
    fun `get with arguments formats correctly`() {
        val messages = MessagesRegistry.forLocale("en")
        val result = messages.get("cli.saved", "test_slot")
        assertEquals("Saved: test_slot", result)
    }
    
    @Test
    fun `get returns key as fallback for missing key`() {
        val messages = MessagesRegistry.forLocale("en")
        val result = messages.get("non.existent.key")
        assertEquals("[non.existent.key]", result)
    }
    
    @Test
    fun `has returns true for existing key`() {
        val messages = MessagesRegistry.forLocale("en")
        assertTrue(messages.has("cli.welcome"))
    }
    
    @Test
    fun `has returns false for missing key`() {
        val messages = MessagesRegistry.forLocale("en")
        assertFalse(messages.has("non.existent.key"))
    }
    
    @Test
    fun `locale returns current locale`() {
        val messages = MessagesRegistry.forLocale("en")
        assertEquals("en", messages.locale())
        
        val messagesRu = MessagesRegistry.forLocale("ru")
        assertEquals("ru", messagesRu.locale())
    }
    
    @Test
    fun `MessagesRegistry caches instances`() {
        val messages1 = MessagesRegistry.forLocale("en")
        val messages2 = MessagesRegistry.forLocale("en")
        assertTrue(messages1 === messages2)
    }
    
    @Test
    fun `available returns list of locales`() {
        val available = MessagesRegistry.available()
        assertTrue(available.contains("en"))
        assertTrue(available.contains("ru"))
        assertEquals(10, available.size)
    }
}
