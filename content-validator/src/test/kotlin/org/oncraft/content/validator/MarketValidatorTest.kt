package org.oncraft.content.validator

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.isDirectory
import kotlin.io.path.nameWithoutExtension
import kotlin.io.path.readText
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Валидатор рынка: оффер должен ссылаться на существующий шаблон.
 *
 * ## Зачем отдельный валидатор
 *
 * `templateId` — обычная строка. Опечатка не падает и не логируется:
 * полка просто пустая. Игрок считает, что «на этой станции ничего нет»,
 * а автор ищет баг в движке рынка.
 */
class MarketValidatorTest {

    private val known = setOf("laser_mk1", "hull_mk1", "ore")

    private fun offer(templateId: String?, tab: String = "modules") =
        MarketValidator.OfferRef(
            facilityId = "earth_market",
            tabId = tab,
            templateId = templateId,
        )

    @Test
    fun `known template produces no issues`() {
        val issues = MarketValidator.validate(listOf(offer("laser_mk1")), known)
        assertTrue(issues.isEmpty(), "ложное срабатывание: $issues")
    }

    @Test
    fun `unknown template produces an error`() {
        val issues = MarketValidator.validate(listOf(offer("laser_mk9")), known)
        assertEquals(1, issues.size)
        assertEquals(Severity.ERROR, issues.single().severity)
        assertTrue(issues.single().message.contains("laser_mk9"), "нет id в сообщении")
    }

    @Test
    fun `hulls and goods resolve alongside modules`() {
        // Рынок ссылается на три источника. Проверка только по модулям
        // дала бы ложные ошибки на корпусах и товарах.
        val issues = MarketValidator.validate(
            listOf(offer("hull_mk1"), offer("ore", tab = "goods")),
            known,
        )
        assertTrue(issues.isEmpty(), "ложное срабатывание на hull/товаре: $issues")
    }

    @Test
    fun `null and blank template ids are skipped`() {
        // Оффер без templateId — не ошибка: так задаются офферы-заглушки.
        val issues = MarketValidator.validate(
            listOf(offer(null), offer(""), offer("  ")),
            known,
        )
        assertTrue(issues.isEmpty(), "пустой templateId не должен давать ошибку")
    }

    @Test
    fun `empty known set warns instead of passing silently`() {
        // Пустой список — не «всё в порядке», а не собранные данные.
        // Без этого тест с пустым входом был бы зелёным всегда.
        val issues = MarketValidator.validate(listOf(offer("laser_mk1")), emptySet())
        assertEquals(1, issues.size)
        assertEquals(Severity.WARNING, issues.single().severity)
    }

}
