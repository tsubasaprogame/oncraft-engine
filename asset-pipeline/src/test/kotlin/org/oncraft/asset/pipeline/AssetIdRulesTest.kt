package org.oncraft.asset.pipeline

import org.junit.jupiter.api.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AssetIdRulesTest {

    @Test
    fun `accepts non-empty ids up to the u16 index limit`() {
        assertTrue(AssetIdRules.isValid("textures/checker"))
        assertTrue(AssetIdRules.isValid("a".repeat(AssetIdRules.MAX_BYTES)))
        assertFalse(AssetIdRules.isValid(""))
        assertFalse(AssetIdRules.isValid("a".repeat(AssetIdRules.MAX_BYTES + 1)))
    }

    @Test
    fun `requireValid returns the utf8 bytes used by the index`() {
        assertContentEquals(
            "textures/checker".toByteArray(Charsets.UTF_8),
            AssetIdRules.requireValid("textures/checker"),
        )
        assertFailsWith<AssetPackException> { AssetIdRules.requireValid("") }
        assertFailsWith<AssetPackException> {
            AssetIdRules.requireValid("a".repeat(AssetIdRules.MAX_BYTES + 1))
        }
    }

    @Test
    fun `compare follows unsigned utf8 bytes not utf16 code units`() {
        // U+FFFF encodes as EF BF BF, the emoji as F0 9F 98 80.
        val high = "\uFFFF"
        val emoji = "\uD83D\uDE00"

        assertTrue(AssetIdRules.compare(high, emoji) < 0)
        assertTrue(high > emoji, "naive String compare must disagree")
        assertEquals(0, AssetIdRules.compare("same", "same"))
    }

    @Test
    fun `writer rejects ids outside the stable id rules`() {
        val tooLong = AssetPackInput(
            id = "a".repeat(AssetIdRules.MAX_BYTES + 1),
            kind = AssetPackKind.RAW,
            bytes = byteArrayOf(1),
        )
        assertFailsWith<AssetPackException> { AssetPackWriter(listOf(tooLong)) }
    }
}
