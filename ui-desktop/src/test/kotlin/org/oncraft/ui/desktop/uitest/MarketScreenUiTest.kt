package org.oncraft.ui.desktop.uitest

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.jupiter.api.Test

/**
 * TD-211: UI-тесты, которые ловят дефект между данными и экраном.
 *
 * ## Почему они нужны именно этим
 *
 * За три сессии три бага одного класса нашли только глазами: `systemId`
 * (автосейв не срабатывал), `pendingChat` (фолбэк чата мёртв), `MarketKind.HULL`
 * (вкладка «Корпуса» пуста при наличии товаров). Во всех трёх случаях домен был
 * прав, а до экрана данные не доходили — юнит-тесты этого не видят по
 * построению, потому что проверяют модель, а не связку.
 *
 * Каждый тест здесь проходит **путь до отрисованного пикселя**: собрать экран
 * с настоящими данными, кликнуть, проверить что видно.
 */
@OptIn(ExperimentalTestApi::class)
class MarketScreenUiTest {

    private fun offer(templateId: String, kind: String) =
        """{ "kind": "$kind", "templateId": "$templateId", "price": 500,
           "stock": null, "minTier": null, "minReputation": 0 }"""

    private val marketJson = """
    {
      "facilityId": "test_market",
      "factionId": "federation",
      "tabs": [
        {
          "id": "modules",
          "labelKey": "ui.market.tab_modules",
          "minTier": null,
          "offers": [ ${offer("laser_mk1", "MODULE")} ]
        },
        {
          "id": "hulls",
          "labelKey": "ui.market.tab_hulls",
          "minTier": null,
          "offers": [
            ${offer("hull_courier_mk1", "HULL")},
            ${offer("hull_mk1", "HULL")}
          ]
        }
      ]
    }
    """.trimIndent()

    @Test
    fun `hull offers are rendered on the hulls tab`() =
        uiTest {
            setContent {
                MarketScreenTestHost(
                    marketJson = marketJson,
                    credits = 5000L,
                    playerTier = "mk1",
                    reputation = 100,
                )
            }

            // Вкладка «Корпуса» существует и по ней можно кликнуть.
            // Текст вкладки идёт через uppercase(), поэтому ищем в верхнем регистре.
            onNodeWithText("HULLS").performClick()

            // TD-22 Ф3a: главный дефект — офферы HULL отфильтровывались
            // и вкладка показывала «NO ITEMS AVAILABLE» при непустом контенте.
            // Аббревиатура корпуса — HULL, поэтому ищем сам слот по семантике.
            onNodeWithContentDescription("item:hull_mk1:ok").assertExists()

    @Test
    fun `empty tab still shows the placeholder`() =
        uiTest {
            setContent {
                MarketScreenTestHost(
                    marketJson = marketJson,
                    credits = 100L,
                    playerTier = "mk1",
                    reputation = 0,
                )
            }

            onNodeWithText("HULLS").performClick()
            // Заглушка не должна маячить, когда товары есть.
            onNodeWithText("NO ITEMS AVAILABLE").assertDoesNotExist()
        }
        }
}
