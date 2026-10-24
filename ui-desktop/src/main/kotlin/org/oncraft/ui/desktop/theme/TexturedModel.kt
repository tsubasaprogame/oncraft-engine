package org.oncraft.ui.desktop.theme

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toPixelMap
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.FilterTileMode
import org.jetbrains.skia.Image
import org.jetbrains.skia.Matrix33
import org.jetbrains.skia.Paint
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.VertexMode

/**
 * Текстурированная 3D-модель: вершины с UV и треугольники.
 *
 * ## Чем отличается от `WireModel`
 *
 * `WireModel` — каркас: только рёбра, `drawLine`. Здесь нужны **грани**,
 * чтобы натянуть на них картинку, поэтому хранится триангуляция
 * (`indices`, длина кратна 3) и UV-координаты каждой вершины.
 */
internal data class TexturedVertex(val pos: Vertex3D, val u: Float, val v: Float)

internal data class TexturedModel(
    val vertices: List<TexturedVertex>,
    /** Индексы вершин, по три на треугольник. */
    val indices: List<Int>,
)

/**
 * Гранёный силуэт корабля для натягивания спрайта.
 *
 * ## Почему не куб
 *
 * `hull_mk1.png` — вид корабля **сверху**, одна картинка. Натянуть её на
 * шесть граней куба значит получить зеркало сзади и растянутую полосу
 * сверху: это хуже текущего спрайта. Поэтому модель — «плоский силуэт
 * с толщиной»:
 *
 * - передняя грань повторяет контур спрайта (нос, скулы, крылья, корма),
 *   на неё натягивается текстура;
 * - задняя — тот же контур со сдвигом по Z, без текстуры;
 * - боковые рёбра соединяют контуры и рисуются линиями.
 *
 * Контур задан 10 вершинами, триангуляция — веером от центра (8
 * треугольников). Больше не нужно: слот 96dp, мельче уже не читается.
 */
internal fun shipTexturedModel(): TexturedModel {
    // Контур в долях −1..1: нос сверху (по Y+), корма снизу.
    // Форма «стрела»: узкий нос, широкие крылья, срез кормы.
    val outline = listOf(
        0.00f to 1.00f,   // нос
        0.35f to 0.55f,   // правая скула
        0.30f to 0.10f,   // правое крыло перед
        0.95f to -0.15f,  // правое крыло кончик
        0.40f to -0.35f,  // правое крыло зад
        0.35f to -0.95f,  // правая корма
        -0.35f to -0.95f, // левая корма
        -0.40f to -0.35f, // левое крыло зад
        -0.95f to -0.15f, // левое крыло кончик
        -0.30f to 0.10f,  // левое крыло перед
        -0.35f to 0.55f,  // левая скула
    )

    val n = outline.size
    val vertices = mutableListOf<TexturedVertex>()

    // Центр для веера; UV — середина текстуры.
    vertices += TexturedVertex(Vertex3D(0f, 0f, 0.18f), 0.5f, 0.5f)

    // Контур передней грани: UV по краям картинки.
    outline.forEach { (x, y) ->
        // Перевод из −1..1 в 0..1: Sprite в Skia берёт начало в левом
        // верхнем углу, а модель центрирована в нуле, Y вверх.
        val u = (x + 1f) / 2f
        val v = (1f - y) / 2f
        vertices += TexturedVertex(Vertex3D(x, y, 0.18f), u, v)
    }

    // Триангуляция веером: центр (индекс 0) + пары соседних контурных.
    val indices = mutableListOf<Int>()
    for (i in 0 until n) {
        val a = 1 + i
        val b = 1 + (i + 1) % n
        indices += 0
        indices += a
        indices += b
    }

    return TexturedModel(vertices, indices)
}

/**
 * Рисует модель с натянутой текстурой.
 *
 * ## Почему `drawVertices`, а не `drawBitmapMesh`
 *
 * `drawBitmapMesh` — это Android API, в Skia его нет. Ближайший аналог —
 * `Canvas.drawVertices(VertexMode, positions, colors, texCoords, indices,
 * BlendMode, Paint)`: он принимает позиции, UV и индексы, а картинка
 * приходит через `Shader` в `Paint`.
 *
 * UV в Skia нормированы 0..1 и **умножаются на размеры шейдера**, если
 * задать локальную матрицу. Поэтому матрица шейдера масштабирует
 * текстуру до пикселей картинки.
 *
 * @param angleRad поворот вокруг Y
 * @param size сторона квадрата, в который вписывается модель
 */
internal fun DrawScope.drawTexturedModel(
    image: ImageBitmap,
    model: TexturedModel,
    angleRad: Float,
    size: Float,
    inset: Float = 0.10f,
) {
    if (model.vertices.isEmpty() || model.indices.isEmpty()) return

    // Тот же конвейер, что в buildFrame: поворот → перспектива → вписывание.
    val rotated = model.vertices.map { rotateY(it.pos, angleRad) }
    val flat = rotated.map { project(it, cameraDistance = 3.2f) }

    val minX = flat.minOf { it.x }
    val maxX = flat.maxOf { it.x }
    val minY = flat.minOf { it.y }
    val maxY = flat.maxOf { it.y }

    val spanX = (maxX - minX).takeIf { it > 1e-4f } ?: 1f
    val spanY = (maxY - minY).takeIf { it > 1e-4f } ?: 1f
    val usable = size * (1f - inset * 2f)
    // Общий масштаб по обеим осям — иначе пропорции корабля исказятся.
    val scale = minOf(usable / spanX, usable / spanY)

    val midX = (minX + maxX) / 2f
    val midY = (minY + maxY) / 2f
    val cx = size / 2f
    val cy = size / 2f

    fun place(p: Offset) = Offset(
        cx + (p.x - midX) * scale,
        cy + (p.y - midY) * scale,
    )

    val placed = flat.map(::place)

    // Позиции — плоский массив x,y,x,y...
    val positions = FloatArray(placed.size * 2)
    placed.forEachIndexed { i, p ->
        positions[i * 2] = p.x
        positions[i * 2 + 1] = p.y
    }

    // UV — плоский массив u,v,u,v...
    val texCoords = FloatArray(model.vertices.size * 2)
    model.vertices.forEachIndexed { i, vt ->
        texCoords[i * 2] = vt.u
        texCoords[i * 2 + 1] = vt.v
    }

    val idxArray = ShortArray(model.indices.size) { model.indices[it].toShort() }

    val skiaImage = image.toSkiaImage() ?: run {
        System.err.println("[tex] toSkiaImage returned null")
        return
    }
    val shader = runCatching {
        // БЕЗ Matrix33: `texCoords` уже нормированы 0..1, а Skia для
        // `drawVertices` ожидает именно нормированные координаты.
        // Масштаб на размеры картинки (был в первой версии) умножал UV
        // на 99×75, уводя выборку далеко за границы текстуры — отсюда
        // нулевой результат при валидной модели.
        skiaImage.makeShader(FilterTileMode.CLAMP, FilterTileMode.CLAMP)
    }.getOrElse {
        System.err.println("[tex] makeShader failed: ${it.message}")
        return
    }

    drawIntoCanvas { canvas: Canvas ->
        val paint = Paint().apply { this.shader = shader }
        try {
            System.err.println(
                "[tex] drawVertices pos=${positions.size} uv=${texCoords.size} idx=${idxArray.size} " +
                    "shader=${shader != null} sample=${positions.take(4)}",
            )
            runCatching {
                canvas.nativeCanvas.drawVertices(
                    VertexMode.TRIANGLES,
                    positions,
                    null,          // colors — не нужны, работает шейдер
                    texCoords,
                    idxArray,
                    org.jetbrains.skia.BlendMode.SRC_OVER,
                    paint,
                )
            }.onFailure {
                System.err.println("[tex] drawVertices threw: ${it::class.simpleName}: ${it.message}")
            }
        } finally {
            paint.close()
            shader.close()
        }
    }
}

/**
 * `ImageBitmap` → `org.jetbrains.skia.Image`.
 *
 * Прямого обратного преобразования после `toComposeImageBitmap()` нет,
 * поэтому идём через пиксели: `toPixelMap` → `Bitmap.installPixels` →
 * `Image.makeFromBitmap`. Дорого, поэтому результат кэшируется снаружи.
 */
internal fun ImageBitmap.toSkiaImage(): Image? = runCatching {
    val pixelMap = toPixelMap()
    val w = width
    val h = height
    val bytes = ByteArray(w * h * 4)
    for (y in 0 until h) {
        for (x in 0 until w) {
            val c = pixelMap[x, y]
            val i = (y * w + x) * 4
            // Skia ждёт BGRA (N32) на little-endian.
            bytes[i] = (c.blue * 255f).toInt().toByte()
            bytes[i + 1] = (c.green * 255f).toInt().toByte()
            bytes[i + 2] = (c.red * 255f).toInt().toByte()
            bytes[i + 3] = (c.alpha * 255f).toInt().toByte()
        }
    }
    val bitmap = Bitmap()
    bitmap.allocN32Pixels(w, h, false)
    bitmap.installPixels(bytes)
    Image.makeFromBitmap(bitmap)
}.getOrNull()
