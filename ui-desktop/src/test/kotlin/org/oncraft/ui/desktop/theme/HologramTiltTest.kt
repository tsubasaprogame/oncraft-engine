package org.oncraft.ui.desktop.theme

import kotlin.math.PI
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.oncraft.entity.model.SlotType

/**
 * ACTIVITY Фаза 6 / 3D-ROADMAP: наклон по X для мышиного вращения.
 *
 * ## Зачем тест
 *
 * `tiltRad` добавляет вторую ось поворота. Если нормаль грани повернуть
 * только по Y (как было до мыши), то при наклоне culling отсечёт
 * не те грани — модель «вывернется». Ошибка невидима в коде, но
 * заметна глазом как странная прозрачность.
 */
class HologramTiltTest {

    private val quarter = (PI / 2).toFloat()

    @Test
    fun `zero tilt keeps the model unchanged`() {
        val model = wireModel(SlotType.REACTOR, tier = 1)

        val flat = buildFrame(model, angleRad = 0f, size = 96f)
        val tilted = buildFrame(model, angleRad = 0f, size = 96f, tiltRad = 0f)

        assertEquals(flat.edges, tilted.edges)
        assertEquals(flat.faces.size, tilted.faces.size)
    }

    @Test
    fun `tilt changes the projection`() {
        val model = wireModel(SlotType.REACTOR, tier = 1)

        val flat = buildFrame(model, angleRad = 0f, size = 96f)
        val tilted = buildFrame(model, angleRad = 0f, size = 96f, tiltRad = quarter / 2f)

        // С наклоном проекция обязана измениться, иначе мышь «не работает».
        assertTrue(flat.edges != tilted.edges, "Наклон должен менять картинку")
    }

    @Test
    fun `tilt keeps the model inside its box`() {
        // Вписывание в квадрат считается после поворота — значит
        // при любом наклоне габариты не должны вылезти за size.
        val model = wireModel(SlotType.REACTOR, tier = 1)

        listOf(-1.4f, -0.7f, 0f, 0.7f, 1.4f).forEach { tilt ->
            val frame = buildFrame(model, angleRad = 0.9f, size = 96f, tiltRad = tilt)
            frame.edges.flatMap { listOf(it.first.x, it.first.y, it.second.x, it.second.y) }
                .forEach { coord ->
                    assertTrue(
                        coord in -0.5f..96.5f,
                        "Координата $coord вышла за квадрат при наклоне $tilt",
                    )
                }
        }
    }

    @Test
    fun `face normals follow the tilt`() {
        // Если нормали повернуть только по Y, при наклоне 90° куб
        // потерял бы все видимые грани: culling смотрит на normal.z.
        val model = wireModel(SlotType.REACTOR, tier = 1)

        val frame = buildFrame(model, angleRad = 0f, size = 96f, tiltRad = quarter)

        assertTrue(frame.faces.isNotEmpty(), "Грани обязаны остаться видимыми при наклоне")
        assertTrue(frame.faces.size <= model.faces.size, "Видимых не больше, чем всех")
    }

    @Test
    fun `rotateX round trip returns the original vertex`() {
        val v = Vertex3D(0.3f, -0.7f, 1.1f)

        val back = rotateX(rotateX(v, quarter / 2f), -quarter / 2f)

        assertEquals(v.x, back.x, 1e-4f)
        assertEquals(v.y, back.y, 1e-4f)
        assertEquals(v.z, back.z, 1e-4f)
    }
}
