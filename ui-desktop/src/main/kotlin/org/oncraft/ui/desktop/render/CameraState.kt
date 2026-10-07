package org.oncraft.ui.desktop.render

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import org.oncraft.entity.model.Coordinates

/**
 * Состояние камеры: центр, zoom, follow.
 *
 * Считает screen<->world конверсии. При followPlayer=true — центр берётся
 * из интерполированных координат игрока (передаётся в resolveCenter).
 */
class CameraState {

    var freeCenterX: Float by mutableStateOf(0f)
    var freeCenterY: Float by mutableStateOf(0f)

    var zoom: Float by mutableStateOf(1f)
        private set

    var followPlayer: Boolean by mutableStateOf(true)

    /**
     * Актуальный центр. Если followPlayer — использует playerInterp,
     * иначе — freeCenterX/Y.
     */
    fun resolveCenter(playerInterp: Pair<Float, Float>?): Pair<Float, Float> {
        if (followPlayer && playerInterp != null) {
            return playerInterp
        }
        return freeCenterX to freeCenterY
    }

    fun applyZoom(deltaY: Float) {
        zoom = (zoom * kotlin.math.exp(-deltaY * 0.15f)).coerceIn(0.3f, 30f)
    }

    /**
     * TD-65 §4: центрировать камеру на игроке.
     * Возвращает follow-режим — камера снова «прилипает» к кораблю.
     */
    fun centerOnPlayer() {
        followPlayer = true
    }

    /**
     * TD-65 §4: центрировать камеру на произвольной точке мира.
     * Выключает follow, чтобы pan не перезаписал позицию игроком.
     */
    fun centerOn(worldX: Float, worldY: Float) {
        followPlayer = false
        freeCenterX = worldX
        freeCenterY = worldY
    }

    /** TD-65 §4: центрировать на celestial / объекте по его координатам. */
    fun centerOnObject(coords: Coordinates) {
        centerOn(coords.x.toFloat(), coords.y.toFloat())
    }

    fun panBy(
        deltaX: Float,
        deltaY: Float,
        scale: Float,
        playerInterp: Pair<Float, Float>?,
        panSpeed: Float = 3.0f
    ) {
        // При первом pan из режима follow — инициализируем freeCenter позицией игрока.
        if (followPlayer && playerInterp != null) {
            freeCenterX = playerInterp.first
            freeCenterY = playerInterp.second
            followPlayer = false
        }
        freeCenterX -= deltaX / scale * panSpeed
        freeCenterY -= deltaY / scale * panSpeed
    }

    fun worldToScreen(
        world: Coordinates,
        widthPx: Float,
        heightPx: Float,
        mapWidth: Int,
        mapHeight: Int,
        playerInterp: Pair<Float, Float>?
    ): Offset {
        val (cx, cy) = resolveCenter(playerInterp)
        val fitScale = minOf(widthPx / mapWidth.toFloat(), heightPx / mapHeight.toFloat())
        val baseScale = fitScale * 1.5f
        val scale = baseScale * zoom
        val sx = widthPx / 2f + (world.x.toFloat() - cx) * scale
        val sy = heightPx / 2f + (world.y.toFloat() - cy) * scale
        return Offset(sx, sy)
    }

    /**
     * Float-версия worldToScreen. Принимает Float-координаты мира.
     * Используется для celestial (планеты/луны/станции) с интерполяцией.
     */
    fun worldToScreenFloat(
        worldX: Float,
        worldY: Float,
        widthPx: Float,
        heightPx: Float,
        mapWidth: Int,
        mapHeight: Int,
        playerInterp: Pair<Float, Float>?
    ): Offset {
        val (cx, cy) = resolveCenter(playerInterp)
        val fitScale = minOf(widthPx / mapWidth.toFloat(), heightPx / mapHeight.toFloat())
        val baseScale = fitScale * 1.5f
        val scale = baseScale * zoom
        val sx = widthPx / 2f + (worldX - cx) * scale
        val sy = heightPx / 2f + (worldY - cy) * scale
        return Offset(sx, sy)
    }

    fun screenToWorld(
        screen: Offset,
        widthPx: Float,
        heightPx: Float,
        mapWidth: Int,
        mapHeight: Int,
        playerInterp: Pair<Float, Float>?
    ): Coordinates {
        val (cx, cy) = resolveCenter(playerInterp)
        val fitScale = minOf(widthPx / mapWidth.toFloat(), heightPx / mapHeight.toFloat())
        val baseScale = fitScale * 1.5f
        val scale = baseScale * zoom
        val wx = ((screen.x - widthPx / 2f) / scale + cx).toInt()
        val wy = ((screen.y - heightPx / 2f) / scale + cy).toInt()
        return Coordinates(wx, wy)
    }

    fun currentScale(widthPx: Float, heightPx: Float, mapWidth: Int, mapHeight: Int): Float {
        val fitScale = minOf(widthPx / mapWidth.toFloat(), heightPx / mapHeight.toFloat())
        val baseScale = fitScale * 1.5f
        return baseScale * zoom
    }

    fun pointScale(): Float = zoom.coerceIn(0.5f, 30f)
}
