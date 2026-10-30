package org.oncraft.ui.desktop.theme

import org.junit.jupiter.api.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Прототип SkSL: проверяем, что шейдер **компилируется** и что uniform-имена
 * совпадают с тем, что передаёт рендер.
 *
 * ## Почему это главный тест прототипа
 *
 * Ошибка в SkSL или опечатка в имени `uniform` не падает при сборке —
 * она даёт **чёрный прямоугольник** в рантайме. Тест ловит это раньше:
 * `RuntimeEffect.makeForShader` бросает исключение на невалидном скрипте.
 *
 * Второй риск — рассинхрон: `builder.uniform("u_time", ...)` молча ничего
 * не сделает, если в шейдере объявлено `u_tme`. Поэтому имена проверяются
 * явно.
 */
class HologramShaderTest {

    @Test
    fun `sksl compiles into a runtime effect`() {
        // Если SkSL синтаксически неверен — здесь будет исключение.
        val effect = org.jetbrains.skia.RuntimeEffect.makeForShader(HologramShader.SKSL)
        assertNotNull(effect, "SkSL не скомпилировался")
    }

    @Test
    fun `builder accepts all uniforms used by the renderer`() {
        // Ровно те вызовы, что делает HologramShader.draw.
        val effect = org.jetbrains.skia.RuntimeEffect.makeForShader(HologramShader.SKSL)
        val builder = org.jetbrains.skia.RuntimeShaderBuilder(effect)

        // Неизвестное имя uniform в Skia не бросает исключение при сборке,
        // поэтому падение здесь означало бы фатальную несовместимость API.
        builder.uniform("u_size", 1280f, 720f)
        builder.uniform("u_origin", 0f, 0f)
        builder.uniform("u_area", 620f, 620f)
        builder.uniform("u_time", 0.5f)
        builder.uniform("u_scanDensity", 120f)
        builder.uniform("u_color", 0.25f, 0.85f, 1f)

        val shader = builder.makeShader()
        assertNotNull(shader, "шейдер не собрался из uniform-ов")
    }

    @Test
    fun `shader declares every uniform the renderer sets`() {
        // Страховка от опечатки: имена в SkSL и в коде должны совпадать.
        val sksl = HologramShader.SKSL
        listOf("u_size", "u_origin", "u_area", "u_time", "u_scanDensity", "u_color").forEach { name ->
            assertTrue(
                sksl.contains("uniform") && sksl.contains(name),
                "в SkSL нет uniform-а '$name' — рендер передаёт его вхолостую",
            )
        }
    }

    @Test
    fun `shader returns a color so the area is visibly painted`() {
        // Защита от «скомпилировался, но всегда прозрачный».
        assertTrue(
            HologramShader.SKSL.contains("half4("),
            "шейдер должен возвращать half4 — иначе рисует пустоту",
        )
        assertTrue(
            HologramShader.SKSL.contains("alpha"),
            "у результата должна быть вычисляемая альфа",
        )
    }
}
