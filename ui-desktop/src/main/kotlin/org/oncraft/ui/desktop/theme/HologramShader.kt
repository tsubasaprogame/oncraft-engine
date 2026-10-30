package org.oncraft.ui.desktop.theme

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas

/**
 * Прототип SkSL-шейдера для голограмм (Skiko `RuntimeEffect`).
 *
 * ## Зачем
 *
 * `Wire3D` рисует **форму** (каркас + грани). Шейдер добавляет **материю**:
 * скан-линии, пульсацию, свечение — то, чего `DrawScope` не умеет.
 * Шейдер не меняет геометрию, он заливает прямоугольник за ней.
 *
 * ## Как это работает
 *
 * Compose `DrawScope` не даёт положить произвольный Skia-шейдер в `drawPath`:
 * тип `Shader` — `expect class` без публичного конструктора. Единственный путь —
 * спуститься на уровень Skia через `drawIntoCanvas { it.nativeCanvas }` и нарисовать
 * прямоугольник с `Paint`, у которого в `shader` лежит `RuntimeShader`.
 *
 * ## Ограничения (проверено по API Skiko 0.8.18)
 *
 * - **Только фрагментный шейдер.** SkSL в Skia — `half4 main(float2 fragCoord)`,
 *   без вершинных шейдеров. Значит полигоны он не ускорит — только пиксели.
 * - **Заливает область, а не фигуру.** Всё, что нарисовано под ним,
 *   перекрывается цветом шейдера (если у него есть альфа).
 * - **Требует `uniform` для анимации.** Время передаётся как `Float`.
 */
object HologramShader {

    /**
     * Скрипт шейдера на SkSL (диалект GLSL для Skia).
     *
     * Рисует голографическую маску:
     * - горизонтальные скан-линии — «проекция работает»;
     * - медленный вертикальный дрейф — «нестабильность»;
     * - пульсация яркости от времени;
     * - сильное затухание к краям — рамка не обрезается по прямоугольнику.
     *
     * `uv` приходит нормализованным в `0..1` через `localMatrix`-независимый
     * расчёт от размера области: Skia передаёт координаты в пикселях.
     */
    const val SKSL = """
        uniform float2 u_size;
        uniform float2 u_origin;
        uniform float2 u_area;
        uniform float  u_time;
        uniform float  u_scanDensity;
        uniform float3 u_color;

        half4 main(float2 fragCoord) {
            // `fragCoord` — в пикселях КАНВАСА (Skia не сдвигает систему
            // координат в drawRect). Поэтому сначала вычитаем `u_origin`,
            // затем нормализуем по `u_area`.
            float2 local = fragCoord - u_origin;
            float2 uv = local / max(u_area, float2(1.0, 1.0));

            // За пределами области — прозрачно. Без этой ветки шейдер рисует
            // за границами, и вигнетка считается от угла экрана.
            if (uv.x < 0.0 || uv.x > 1.0 || uv.y < 0.0 || uv.y > 1.0) {
                return half4(0.0, 0.0, 0.0, 0.0);
            }

            // Скан-линии: частые горизонтальные полосы, медленно ползущие вверх.
            float scan = sin((uv.y * u_scanDensity) + (u_time * 1.6));
            scan = smoothstep(0.55, 1.0, scan);

            // Неровная пульсация — «голограмма нестабильна».
            float pulse = 0.75 + 0.25 * sin(u_time * 2.3);

            // Затухание к краям: без него видно границу прямоугольника.
            float2 c = uv - 0.5;
            float vignette = 1.0 - smoothstep(0.30, 0.5, length(c));

            // Альфа сознательно слабая: этот слой ложится ПОД заливку граней.
            //
            // ВАЖНО: Skia ожидает PREMULTIPLIED alpha — цвет обязан быть
            // уже умножен на альфу. Без этого получалась сплошная бирюзовая
            // заливка: RGB шёл в полную яркость (1.0), а альфа игнорировалась
            // при смешивании, и круглый прямоугольник закрывал модель.
            float alpha = (0.04 + scan * 0.10) * pulse * vignette;
            float3 rgb = half3(u_color.r, u_color.g, u_color.b) * alpha;
            return half4(rgb.r, rgb.g, rgb.b, half(alpha));
        }
    """

    /**
     * Нарисовать шейдерную подсветку в области [topLeft] размера [size].
     *
     * @param time секунды с начала анимации (детерминированно от `tick`)
     * @param color RGB 0..1
     */
    fun draw(
        scope: DrawScope,
        topLeft: Offset,
        size: Size,
        time: Float,
        color: Triple<Float, Float, Float> = Triple(0.25f, 0.85f, 1f),
        scanDensity: Float = 120f,
    ) {
        if (size.width <= 0f || size.height <= 0f) return

        scope.drawIntoCanvas { canvas ->
            val skia = canvas.nativeCanvas
            val effect = runtimeEffect
            val builder = org.jetbrains.skia.RuntimeShaderBuilder(effect)
            // ВАЖНО: `fragCoord` в SkSL — координаты КАНВАСА в пикселях.
            // Раньше передавался размер области (620×620), но Skia не сдвигает
            // систему координат в drawRect — только задаёт границы заливки.
            // При другом размере окна `uv` выходил за `1`, вигнетка гасила всё,
            // и шейдер «пропадал» при ресайзе.
            // Теперь передаётся размер всего канваса из `DrawScope.size`.
            builder.uniform("u_size", scope.size.width, scope.size.height)
            builder.uniform("u_origin", topLeft.x, topLeft.y)
            builder.uniform("u_area", size.width, size.height)
            builder.uniform("u_time", time)
            builder.uniform("u_scanDensity", scanDensity)
            builder.uniform("u_color", color.first, color.second, color.third)
            val shader = builder.makeShader()
            val paint = org.jetbrains.skia.Paint().apply {
                this.shader = shader
            }
            skia.drawRect(
                org.jetbrains.skia.Rect.makeXYWH(
                    topLeft.x,
                    topLeft.y,
                    size.width,
                    size.height,
                ),
                paint,
            )
            paint.close()
        }
    }

    /**
     * Компиляция SkSL в `RuntimeEffect`.
     *
     * Лениво и один раз: компиляция шейдера — дорогая операция, а результат
     * неизменен. Ошибка SkSL вернёт исключение на первом кадре — это лучше,
     * чем молчаливая пустая картинка.
     */
    private val runtimeEffect: org.jetbrains.skia.RuntimeEffect by lazy {
        org.jetbrains.skia.RuntimeEffect.makeForShader(SKSL)
    }
}
