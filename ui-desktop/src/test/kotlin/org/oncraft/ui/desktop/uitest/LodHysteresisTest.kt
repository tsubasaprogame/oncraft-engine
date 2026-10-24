package org.oncraft.ui.desktop.uitest

import org.oncraft.ui.desktop.render.LodConfig
import org.oncraft.ui.desktop.render.ShipLod
import org.oncraft.ui.desktop.render.isVisibleOnScreen
import org.oncraft.ui.desktop.render.lodFor
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Гистерезис LOD и куллинг с учётом зума.
 *
 * Основная проверка — **корабль не мерцает на границе**: при колебании
 * дистанции вокруг порога уровень не должен переключаться каждый кадр.
 */
class LodHysteresisTest {

    private val w = 1000f
    private val h = 1000f
    private val cx = w / 2f
    private val cy = h / 2f

    private fun lodAt(dist: Float, previous: ShipLod? = null): ShipLod =
        lodFor(cx + dist, cy, w, h, playerShipId = "player", shipId = "npc", previous = previous)

    @Test
    fun `first frame picks level by distance`() {
        assertEquals(ShipLod.FULL, lodAt(LodConfig.FULL_ENTER_PX - 1f))
        assertEquals(ShipLod.SPRITE, lodAt(LodConfig.FULL_ENTER_PX + 1f))
        assertEquals(ShipLod.DOT, lodAt(LodConfig.SPRITE_ENTER_PX + 1f))
    }

    @Test
    fun `player is always full regardless of distance`() {
        val far = lodFor(w - 1f, h - 1f, w, h, playerShipId = "p", shipId = "p")
        assertEquals(ShipLod.FULL, far)
    }

    @Test
    fun `no flicker when camera jitters around the FULL boundary`() {
        // Корабль на границе FULL/SPRITE, камера колеблется ±30px.
        var level = lodAt(LodConfig.FULL_ENTER_PX + 10f)
        assertEquals(ShipLod.SPRITE, level)

        repeat(20) { i ->
            val jitter = if (i % 2 == 0) -30f else 30f
            val next = lodAt(LodConfig.FULL_ENTER_PX + 10f + jitter, previous = level)
            // Внутри зоны гистерезиса уровень обязан остаться SPRITE.
            assertEquals(ShipLod.SPRITE, next, "уровень мигнул на кадре $i")
            level = next
        }
    }

    @Test
    fun `no flicker at the SPRITE-DOT boundary`() {
        var level = lodAt(LodConfig.SPRITE_ENTER_PX + 10f)
        assertEquals(ShipLod.DOT, level)

        repeat(20) { i ->
            val jitter = if (i % 2 == 0) -30f else 30f
            val next = lodAt(LodConfig.SPRITE_ENTER_PX + 10f + jitter, previous = level)
            assertEquals(ShipLod.DOT, next, "уровень мигнул на кадре $i")
            level = next
        }
    }

    @Test
    fun `returning to FULL requires passing the exit threshold`() {
        // Из SPRITE в FULL — только ближе FULL_EXIT_PX.
        assertEquals(
            ShipLod.SPRITE,
            lodAt(LodConfig.FULL_EXIT_PX + 1f, previous = ShipLod.SPRITE),
            "слишком ранний возврат в FULL",
        )
        assertEquals(
            ShipLod.FULL,
            lodAt(LodConfig.FULL_EXIT_PX - 1f, previous = ShipLod.SPRITE),
        )
    }

    @Test
    fun `returning from DOT to SPRITE requires passing the exit threshold`() {
        assertEquals(
            ShipLod.DOT,
            lodAt(LodConfig.SPRITE_EXIT_PX + 1f, previous = ShipLod.DOT),
            "слишком ранний возврат в SPRITE",
        )
        assertEquals(
            ShipLod.SPRITE,
            lodAt(LodConfig.SPRITE_EXIT_PX - 1f, previous = ShipLod.DOT),
        )
    }

    @Test
    fun `thresholds are ordered and leave a hysteresis band`() {
        assertTrue(LodConfig.FULL_EXIT_PX < LodConfig.FULL_ENTER_PX, "нет запаса у FULL")
        assertTrue(LodConfig.SPRITE_EXIT_PX < LodConfig.SPRITE_ENTER_PX, "нет запаса у SPRITE")
        assertTrue(
            LodConfig.FULL_ENTER_PX < LodConfig.SPRITE_EXIT_PX,
            "зоны FULL и SPRITE пересекаются",
        )
    }

    @Test
    fun `culling accounts for zoom`() {
        // Объект далеко за краем: при zoom=1 и нулевом радиусе отсекается.
        val farOutside = w + LodConfig.CULL_MARGIN_PX + 10f
        assertFalse(
            isVisibleOnScreen(farOutside, cy, w, h, radiusPx = 0f, zoom = 1f),
            "отсечение промахнулось при zoom=1",
        )
        // Тот же объект с большим радиусом при сильном приближении — видим:
        // его край заходит в экран.
        assertTrue(
            isVisibleOnScreen(farOutside, cy, w, h, radiusPx = 100f, zoom = 2f),
            "зум не учтён: видимый объект отсечён",
        )
    }

    @Test
    fun `culling keeps objects well inside the viewport`() {
        assertTrue(isVisibleOnScreen(w / 2f, h / 2f, w, h))
    }
}
