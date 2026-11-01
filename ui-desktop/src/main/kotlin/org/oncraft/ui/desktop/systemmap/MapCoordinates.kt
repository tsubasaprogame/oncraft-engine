package org.oncraft.ui.desktop.systemmap

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import org.oncraft.entity.model.Coordinates
import org.oncraft.space.model.StarSystem
import org.oncraft.system.state.ShipInSpace
import org.oncraft.ui.desktop.render.CameraState
import org.oncraft.ui.desktop.render.RenderState

/**
 * TD-74 Шов 2: преобразования координат и цвета кораблей.
 * Вынесено из SystemMapView (были локальными функциями внутри композабла).
 *
 * Чистые функции без доступа к Compose-состоянию — отрисовка карты
 * не должна знать про pointerInput и HUD.
 */

/** Мировые клетки -> экранные пиксели (целочисленный вход). */
internal fun toScreen(
    cameraState: CameraState,
    systemMap: StarSystem,
    x: Int,
    y: Int,
    widthPx: Float,
    heightPx: Float,
    playerInterp: Pair<Float, Float>?,
): Offset = cameraState.worldToScreen(
    Coordinates(x, y),
    widthPx, heightPx, systemMap.width, systemMap.height,
    playerInterp
)

/** Экранные пиксели -> мировые клетки. */
internal fun screenToWorldCoords(
    cameraState: CameraState,
    systemMap: StarSystem,
    offset: Offset,
    widthPx: Float,
    heightPx: Float,
    playerInterp: Pair<Float, Float>?,
): Coordinates = cameraState.screenToWorld(
    offset, widthPx, heightPx, systemMap.width, systemMap.height,
    playerInterp
)

/**
 * Цвет корабля по фракции. Игрок всегда жёлтый,
 * пираты/корсары — красные, торговцы — зелёные, остальные — серые.
 */
internal fun shipColor(s: ShipInSpace, playerShipId: String?): Color {
    val isPlayer = s.shipId == playerShipId
    return when {
        isPlayer -> Color(0xFFFFEB3B)
        s.faction == "pirates" || s.faction == "corsairs" -> Color(0xFFEF5350)
        s.faction == "traders" -> Color(0xFF26A69A)
        else -> Color(0xFF9E9E9E)
    }
}

/**
 * Позиция celestial на экране с интерполяцией.
 * Интерполяция сглаживает движение между тиками (см. RenderState).
 */
internal fun celestialPos(
    cameraState: CameraState,
    renderState: RenderState,
    systemMap: StarSystem,
    id: String,
    curFloat: Pair<Float, Float>,
    widthPx: Float,
    heightPx: Float,
    playerInterp: Pair<Float, Float>?,
): Offset {
    val interp = renderState.interpolateCelestial(id, curFloat)
    return cameraState.worldToScreenFloat(
        interp.first,
        interp.second,
        widthPx,
        heightPx,
        systemMap.width,
        systemMap.height,
        playerInterp
    )
}
