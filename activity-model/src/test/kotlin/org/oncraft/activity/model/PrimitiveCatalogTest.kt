package org.oncraft.activity.model

import org.junit.jupiter.api.Test
import org.oncraft.primitive.PrimitiveCatalog
import kotlin.test.assertTrue

/**
 * ACTIVITY Фаза 1: каталог примитивов генерируется KSP.
 *
 * ## Что здесь ловится
 *
 * Каталог собирается на этапе компиляции из `@PrimitiveDoc`. Если
 * процессор перестанет находить аннотацию (переименовали, сменили FQN,
 * сломали `META-INF/services`), каталог молча станет пустым — и LLM
 * получит промт без единого примитива, а квесты будут генерироваться
 * вслепую.
 *
 * Пустой каталог **валиден** для модуля без примитивов, но этот модуль
 * их содержит — поэтому здесь проверяется непустота.
 */
class PrimitiveCatalogTest {

    @Test
    fun `catalog is generated and not empty`() {
        assertTrue(
            PrimitiveCatalog.entries.isNotEmpty(),
            "KSP must collect @PrimitiveDoc entries; empty catalog means the processor did not run",
        )
    }

    @Test
    fun `all kinds are from the known set`() {
        val known = setOf("condition", "action", "choice")
        PrimitiveCatalog.entries.forEach { entry ->
            assertTrue(
                entry.kind in known,
                "unknown kind '${entry.kind}' for primitive '${entry.name}'",
            )
        }
    }

    @Test
    fun `entries carry name and summary`() {
        PrimitiveCatalog.entries.forEach { entry ->
            assertTrue(entry.name.isNotBlank(), "primitive must have a name")
            assertTrue(
                entry.summary.isNotBlank(),
                "primitive '${entry.name}' must have a summary — it goes into the LLM prompt",
            )
        }
    }

    @Test
    fun `quest inventory primitives are present`() {
        val names = PrimitiveCatalog.entries.map { it.name }.toSet()
        listOf("count", "items", "grant", "take").forEach { expected ->
            assertTrue(
                expected in names,
                "QuestInventory.$expected must be annotated with @PrimitiveDoc, got $names",
            )
        }
    }

    @Test
    fun `both condition and action kinds are represented`() {
        val kinds = PrimitiveCatalog.entries.map { it.kind }.toSet()
        assertTrue("condition" in kinds, "expected at least one condition primitive")
        assertTrue("action" in kinds, "expected at least one action primitive")
    }
}
