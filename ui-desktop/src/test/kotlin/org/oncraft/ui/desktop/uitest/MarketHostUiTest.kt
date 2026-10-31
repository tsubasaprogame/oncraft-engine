package org.oncraft.ui.desktop.uitest

import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.oncraft.app.slices.root.RootSlices
import org.oncraft.i18n.MessagesRegistry
import org.oncraft.ui.desktop.market.MarketHost
import org.oncraft.ui.desktop.nav.Screen
import org.oncraft.ui.desktop.world.NavigationState
import kotlin.test.assertEquals
import kotlin.test.assertNull

@OptIn(ExperimentalTestApi::class)
class MarketHostUiTest {
    @Test
    fun `market back failure preserves facility state and does not navigate`() {
        val root = marketRoot()
        try {
            runBlocking {
                root.domain.galaxyEngine.exitFacility().getOrThrow()
            }
            val navigation = NavigationState().apply { currentFacilityId = "earth_market" }
            var destination: Screen? = null

            uiTest {
                setContent {
                    MarketHost(
                        root = root,
                        scope = rememberCoroutineScope(),
                        messages = MessagesRegistry.forLocale("en"),
                        player = TestPlayer.state(),
                        returnTo = Screen.Planet("earth"),
                        marketId = "earth_market",
                        navState = navigation,
                        navigateTo = { destination = it },
                    )
                }
                onNodeWithText("◄ Back").performClick()
                waitForIdle()
            }

            assertEquals("earth_market", navigation.currentFacilityId)
            assertNull(destination)
            assertNull(
                runBlocking { root.domain.galaxyEngine.current().getOrThrow() }.currentFacilityId,
            )
        } finally {
            root.session.close()
        }
    }

    @Test
    fun `market back success leaves facility and navigates to planet`() {
        val root = marketRoot()
        try {
            val navigation = NavigationState().apply { currentFacilityId = "earth_market" }
            var destination: Screen? = null

            uiTest {
                setContent {
                    MarketHost(
                        root = root,
                        scope = rememberCoroutineScope(),
                        messages = MessagesRegistry.forLocale("en"),
                        player = TestPlayer.state(),
                        returnTo = Screen.Planet("earth"),
                        marketId = "earth_market",
                        navState = navigation,
                        navigateTo = { destination = it },
                    )
                }
                onNodeWithText("◄ Back").performClick()
                waitForIdle()
            }

            assertNull(navigation.currentFacilityId)
            assertEquals(Screen.Planet("earth"), destination)
            assertNull(
                runBlocking { root.domain.galaxyEngine.current().getOrThrow() }.currentFacilityId,
            )
        } finally {
            root.session.close()
        }
    }

    private fun marketRoot(): RootSlices {
        val content = "../content"
        mapOf(
            "oncraft.templates.dir" to "$content/templates",
            "oncraft.items.dir" to "$content/items",
            "oncraft.markets.dir" to "$content/markets",
            "oncraft.galaxy.dir" to "$content/galaxy",
            "oncraft.blueprints.dir" to "$content/blueprints",
            "oncraft.dialogues.dir" to "$content/dialogues",
            "oncraft.activities.dir" to "$content/activities",
            "oncraft.systems.dir" to "$content/systems",
            "oncraft.factions.dir" to "$content/factions",
            "oncraft.assets.dir" to "$content/assets",
            "oncraft.assetDefaults.dir" to "$content/blueprints/defaults",
            "oncraft.modules.dir" to "$content/modules",
            "oncraft.hulls.dir" to "$content/hulls",
            "oncraft.aiProfiles.dir" to "$content/ai_profiles",
            "oncraft.stats.dir" to "$content/stats",
            "oncraft.social.dir" to "$content/social",
        ).forEach { (key, value) -> System.setProperty(key, value) }
        val root = runBlocking { RootSlices.bootstrap(emptyArray()) }
        runBlocking {
            val galaxy = root.content.galaxySource.load().getOrThrow()
            root.domain.galaxyEngine.start(galaxy).getOrThrow()
            root.domain.galaxyEngine.land("earth").getOrThrow()
            root.domain.galaxyEngine.enterFacility("earth_market").getOrThrow()
        }
        return root.copy(
            registry = root.registry.copy(
                market = mapOf(
                    "earth_market" to org.oncraft.market.model.Market(facilityId = "earth_market"),
                ),
            ),
        )
    }
}
