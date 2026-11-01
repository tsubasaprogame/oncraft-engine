package org.oncraft.ui.desktop.theme

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * РќРµРїСЂРѕР·СЂР°С‡РЅР°СЏ Р·Р°Р»РёРІРєР° Р»РѕРјР°РµС‚СЃСЏ С‚Р°Рј, РіРґРµ РїСЂРѕР·СЂР°С‡РЅР°СЏ РїСЂРѕС‰Р°Р»Р° РѕС€РёР±РєРё.
 *
 * РџСЂРё alpha 0.28 РЅРµРїСЂР°РІРёР»СЊРЅС‹Р№ РїРѕСЂСЏРґРѕРє РіСЂР°РЅРµР№ РЅРµР·Р°РјРµС‚РµРЅ: СЃР»РѕРё
 * СЃРєР»Р°РґС‹РІР°СЋС‚СЃСЏ, СЃРёР»СѓСЌС‚ С‡РёС‚Р°РµС‚СЃСЏ. РџСЂРё alpha 1.0 РєР°Р¶РґР°СЏ РіСЂР°РЅСЊ
 * **Р·Р°РєСЂС‹РІР°РµС‚** РІСЃС‘, С‡С‚Рѕ РЅР°СЂРёСЃРѕРІР°РЅРѕ РґРѕ РЅРµС‘, РїРѕСЌС‚РѕРјСѓ РѕС€РёР±РєР° СЃРѕСЂС‚РёСЂРѕРІРєРё
 * СЃСЂР°Р·Сѓ РІРёРґРЅР° РєР°Рє РґРµС‚Р°Р»СЊ, В«РїСЂРѕРІР°Р»РёРІС€Р°СЏСЃСЏВ» СЃРєРІРѕР·СЊ РєРѕСЂРїСѓСЃ.
 *
 * Р­С‚Рё С‚РµСЃС‚С‹ РїСЂРѕРІРµСЂСЏСЋС‚ РїРѕСЂСЏРґРѕРє С‡РёСЃРµР», Р° РЅРµ РєСЂР°СЃРѕС‚Сѓ РєР°СЂС‚РёРЅРєРё: painter's
 * algorithm РѕР±СЏР·Р°РЅ СЂРёСЃРѕРІР°С‚СЊ РѕС‚ РґР°Р»СЊРЅРёС… Рє Р±Р»РёР¶РЅРёРј.
 */
class SolidFillOrderTest {

    @Test
    fun `faces are sorted far to near`() {
        val model = interceptorModel()
        val frame = buildFrame(model, angleRad = 0.9f, size = 400f)

        val depths = frame.faces.map { it.depth }
        assertEquals(
            depths.sorted(),
            depths,
            "Р“СЂР°РЅРё РґРѕР»Р¶РЅС‹ РёРґС‚Рё РѕС‚ СЃР°РјС‹С… РѕР±СЂР°С‰С‘РЅРЅС‹С… РѕС‚ РєР°РјРµСЂС‹ Рє СЃР°РјС‹Рј РѕР±СЂР°С‰С‘РЅРЅС‹Рј Рє РЅРµР№",
        )
    }

    @Test
    fun `all drawn faces look at the camera`() {
        val model = interceptorModel()
        val frame = buildFrame(model, angleRad = 1.3f, size = 400f)

        assertTrue(frame.faces.isNotEmpty(), "РЈ РєРѕСЂР°Р±Р»СЏ РѕР±СЏР·Р°РЅС‹ Р±С‹С‚СЊ РІРёРґРёРјС‹Рµ РіСЂР°РЅРё")
        assertTrue(
            frame.faces.all { it.normal.z >= -1e-4f },
            "Р—Р°РґРЅРёРµ РіСЂР°РЅРё РґРѕР»Р¶РЅС‹ Р±С‹С‚СЊ РѕС‚СЃРµСЏРЅС‹ Р”Рћ РѕС‚СЂРёСЃРѕРІРєРё, РёРЅР°С‡Рµ РїСЂРё alpha=1 РёР·РЅР°РЅРєР° Р·Р°РєСЂРѕРµС‚ РєРѕСЂРїСѓСЃ",
        )
    }

    @Test
    fun `tilt keeps sorting valid`() {
        val model = interceptorModel()
        val frame = buildFrame(model, angleRad = 0.4f, tiltRad = 0.7f, size = 400f)

        val depths = frame.faces.map { it.depth }
        assertEquals(depths.sorted(), depths, "РќР°РєР»РѕРЅ РјС‹С€СЊСЋ РЅРµ РґРѕР»Р¶РµРЅ Р»РѕРјР°С‚СЊ РїРѕСЂСЏРґРѕРє РѕС‚СЂРёСЃРѕРІРєРё")
    }

    @Test
    fun `bomber also keeps far to near`() {
        val model = bomberModel()
        val frame = buildFrame(model, angleRad = 2.1f, size = 400f)

        val depths = frame.faces.map { it.depth }
        assertEquals(depths.sorted(), depths)
    }

    @Test
    fun `faces never go behind the camera plane`() {
        // РџРѕР»РЅС‹Р№ РѕР±РѕСЂРѕС‚: РЅРё РЅР° РѕРґРЅРѕРј СѓРіР»Рµ РЅРµ РґРѕР»Р¶РЅРѕ РїРѕСЏРІРёС‚СЊСЃСЏ РіСЂР°РЅРё,
        // СЃРјРѕС‚СЂСЏС‰РµР№ РЅР°Р·Р°Рґ. РРЅР°С‡Рµ РЅРµРїСЂРѕР·СЂР°С‡РЅР°СЏ Р·Р°Р»РёРІРєР° В«РІС‹РІРµСЂРЅРµС‚СЃСЏВ».
        val model = interceptorModel()
        val bad = (0 until 24).map { i -> i * (2.0 * Math.PI / 24).toFloat() }
            .map { angle -> buildFrame(model, angleRad = angle, size = 300f) }
            .flatMap { it.faces }
            .filter { it.normal.z < -1e-4f }

        assertTrue(bad.isEmpty(), "РќР°Р№РґРµРЅРѕ ${bad.size} Р·Р°РґРЅРёС… РіСЂР°РЅРµР№ СЃСЂРµРґРё РѕС‚СЂРёСЃРѕРІР°РЅРЅС‹С…")
    }
}
