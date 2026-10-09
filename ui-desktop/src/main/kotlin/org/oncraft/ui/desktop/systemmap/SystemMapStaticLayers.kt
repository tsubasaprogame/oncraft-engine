package org.oncraft.ui.desktop.systemmap

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import org.oncraft.blueprint.engine.AssetRegistry
import org.oncraft.space.model.StarSystem
import org.oncraft.ui.desktop.render.AssetResolver
import org.oncraft.ui.desktop.render.CameraState
import org.oncraft.ui.desktop.render.RenderState

/**
 * TD-74 Шов 2: статические слои карты системы. Вынесено из SystemMapView.
 *
 * Сюда входит всё, что рисуется ДО интерактивных объектов:
 * фон галактики, звезда, jump points, станции.
 *
 * Каждая функция — расширение DrawScope и получает только нужные данные.
 */

/**
 * Фон галактики: cover-масштаб + параллакс от центра карты.
 * Рисуется первым, чтобы оказаться под всеми объектами.
 */
internal fun DrawScope.drawGalaxyBackground(
    bitmap: ImageBitmap,
    systemMap: StarSystem,
    cameraState: CameraState,
    playerInterp: Pair<Float, Float>?,
) {
    val imgW = bitmap.width.toFloat()
    val imgH = bitmap.height.toFloat()
    val scrW = size.width
    val scrH = size.height
    // cover: масштаб max, обрезая края
    val coverScale = maxOf(scrW / imgW, scrH / imgH)
    // Запас 1.8x от cover — чтобы параллакс-смещение не оголяло края.
    val drawW = imgW * coverScale * 1.8f
    val drawH = imgH * coverScale * 1.8f
    // Параллакс: сдвиг от центра карты, коэффициент 0.6.
    val mapCenterX = systemMap.width / 2f
    val mapCenterY = systemMap.height / 2f
    val parallaxFactor = 0.6f
    val (camX, camY) = cameraState.resolveCenter(playerInterp)
    val parallaxX = -(camX - mapCenterX) * parallaxFactor
    val parallaxY = -(camY - mapCenterY) * parallaxFactor
    val offsetX = (scrW - drawW) / 2f + parallaxX
    val offsetY = (scrH - drawH) / 2f + parallaxY
    drawImage(
        image = bitmap,
        dstOffset = IntOffset(offsetX.toInt(), offsetY.toInt()),
        dstSize = IntSize(drawW.toInt(), drawH.toInt())
    )
}

/**
 * Звезда в центре системы: ореол + спрайт (fallback — оранжевый круг).
 */
internal fun DrawScope.drawStar(
    systemMap: StarSystem,
    assetRegistry: AssetRegistry,
    cameraState: CameraState,
    starPos: Offset,
    widthPx: Float,
    heightPx: Float,
    playerInterp: Pair<Float, Float>?,
    pointScale: Float,
) {
    val starSprite = AssetResolver.resolve(
        registry = assetRegistry,
        ref = systemMap.image,
        "star",
        "celestial",
    )
    val starRadius = 90f * pointScale
    // c.6.3: мягкий ореол звезды (был слишком большой — уменьшили).
    drawCircle(
        brush = Brush.radialGradient(
            0f to Color(0xFFFFB74D).copy(alpha = 0.45f),
            0.35f to Color(0xFFFF9800).copy(alpha = 0.20f),
            1f to Color.Transparent,
            center = starPos,
            radius = starRadius * 1.35f
        ),
        radius = starRadius * 1.35f,
        center = starPos
    )
    if (starSprite != null) {
        drawSpriteAt(starSprite, starPos.x, starPos.y, starRadius * 2f)
    } else {
        drawCircle(Color(0xFFFF9800), radius = 32f * pointScale, center = starPos)
    }
}

/** Точки прыжка — фиолетовые круги. */
internal fun DrawScope.drawJumpPoints(
    systemMap: StarSystem,
    cameraState: CameraState,
    widthPx: Float,
    heightPx: Float,
    playerInterp: Pair<Float, Float>?,
    pointScale: Float,
) {
    systemMap.jumpPoints.forEach { jp ->
        val pos = toScreen(
            cameraState, systemMap,
            jp.coordinates.x, jp.coordinates.y,
            widthPx, heightPx, playerInterp
        )
        drawCircle(Color(0xFF9C27B0), radius = 10f * pointScale, center = pos)
    }
}

/** Станции — оранжевые квадраты. */
internal fun DrawScope.drawStations(
    systemMap: StarSystem,
    cameraState: CameraState,
    renderState: RenderState,
    tick: Long,
    widthPx: Float,
    heightPx: Float,
    playerInterp: Pair<Float, Float>?,
    pointScale: Float,
) {
    systemMap.stations.forEach { st ->
        val pos = celestialPos(
            cameraState, renderState, systemMap,
            "st:${st.stationId}", st.positionAtFloat(tick),
            widthPx, heightPx, playerInterp
        )
        drawRect(
            color = Color(0xFFFFA726),
            topLeft = Offset(pos.x - 10f * pointScale, pos.y - 10f * pointScale),
            size = Size(20f * pointScale, 20f * pointScale)
        )
    }
}
