package org.oncraft.editor.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import org.oncraft.editor.data.EditorConnectionState
import org.oncraft.editor.data.EditorSourceMode
import org.oncraft.editor.data.EditorSourceStatus
import org.oncraft.editor.model.CameraMode
import org.oncraft.editor.model.EditorScene
import org.oncraft.editor.model.ViewportTool
import org.oncraft.editor.preview.PreviewCamera
import org.oncraft.editor.preview.PreviewController
import org.oncraft.editor.preview.PreviewState
import org.oncraft.editor.preview.ScenePreviewRenderer
import org.oncraft.editor.state.EditorUiState
import org.oncraft.scene.model.SceneDocument

@Composable
fun ViewportPanel(
    scene: EditorScene,
    state: EditorUiState,
    sourceStatus: EditorSourceStatus,
    previewRenderer: ScenePreviewRenderer,
    modifier: Modifier = Modifier,
) {
    val colors = editorColors
    Column(modifier.fillMaxSize().background(colors.panel3)) {
        ViewportBar(scene = scene, state = state, sourceStatus = sourceStatus)
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(colors.bg)
                .testTag("viewport")
                .semantics { contentDescription = "scene viewport" },
        ) {
            if (sourceStatus.mode == EditorSourceMode.SCENE) {
                ScenePreviewViewport(
                    document = state.editSession?.document,
                    revision = state.editRevision,
                    renderer = previewRenderer,
                    modifier = Modifier.fillMaxSize().testTag("viewport-preview"),
                )
            } else {
                TerrainPreview(
                    mode = state.cameraMode,
                    grid = state.gridOverlay,
                    gizmos = state.gizmoOverlay,
                    modifier = Modifier.fillMaxSize().testTag("viewport-preview"),
                )
                Text(
                    "STATIC PREVIEW",
                    color = colors.ink.copy(alpha = 0.16f),
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Medium,
                    letterSpacing = 6.sp,
                    modifier = Modifier.align(Alignment.Center).padding(bottom = 26.dp),
                )
            }
            if (sourceStatus.mode == EditorSourceMode.LIVE) {
                LiveSnapshotOverlay(
                    scene = scene,
                    status = sourceStatus,
                    modifier = Modifier.align(Alignment.TopStart).padding(start = 12.dp, top = 12.dp),
                )
            } else if (sourceStatus.mode == EditorSourceMode.SCENE) {
                SceneDocumentOverlay(
                    scene = scene,
                    status = sourceStatus,
                    modifier = Modifier.align(Alignment.TopStart).padding(start = 12.dp, top = 12.dp),
                )
            }
            ToolRail(state = state, modifier = Modifier.align(Alignment.CenterStart).padding(start = 10.dp))
            CameraMeta(state = state, modifier = Modifier.align(Alignment.BottomStart).padding(start = 12.dp, bottom = 12.dp))
            Compass(modifier = Modifier.align(Alignment.TopEnd).padding(top = 12.dp, end = 12.dp))
            ChunkTag(scene = scene, modifier = Modifier.align(Alignment.TopEnd).padding(top = 96.dp, end = 12.dp))
            if (state.statsOverlay) {
                ViewportStats(scene = scene, modifier = Modifier.align(Alignment.BottomEnd).padding(end = 12.dp, bottom = 12.dp))
            }
            ViewportBadge(
                status = sourceStatus,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 10.dp),
            )
        }
    }
}

@Composable
private fun ViewportBar(scene: EditorScene, state: EditorUiState, sourceStatus: EditorSourceStatus) {
    val colors = editorColors
    Row(
        Modifier
            .fillMaxWidth()
            .height(38.dp)
            .background(colors.panel)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(Modifier.height(26.dp), verticalAlignment = Alignment.CenterVertically) {
            CameraMode.entries.forEach { mode ->
                val active = state.cameraMode == mode
                Box(
                    Modifier
                        .fillMaxHeight()
                        .selectable(
                            selected = active,
                            role = Role.Tab,
                            onClick = { state.setCamera(mode) },
                        )
                        .semantics { contentDescription = "camera:${mode.label}" }
                        .background(if (active) colors.accentSoft else Color.Transparent)
                        .drawBehind {
                            if (active) {
                                drawLine(
                                    colors.accent,
                                    Offset(0f, size.height - 1f),
                                    Offset(size.width, size.height - 1f),
                                    1f,
                                )
                            }
                        }
                        .padding(horizontal = 9.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        mode.label,
                        color = if (active) colors.accent2 else colors.muted,
                        fontSize = 9.sp,
                    )
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            OverlayToggle("Grid", Glyph.GRID, state.gridOverlay) { state.updateGridOverlay(it) }
            OverlayToggle("Gizmos", Glyph.AXES, state.gizmoOverlay) { state.updateGizmoOverlay(it) }
            OverlayToggle("Stats", Glyph.GAUGE, state.statsOverlay) { state.updateStatsOverlay(it) }
        }
        Spacer(Modifier.weight(1f))
        Row(
            Modifier
                .border(1.dp, colors.warn.copy(alpha = 0.25f))
                .background(colors.warn.copy(alpha = 0.06f))
                .padding(horizontal = 7.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            val connected = sourceStatus.connection == EditorConnectionState.CONNECTED
            val static = sourceStatus.mode == EditorSourceMode.DEMO
            StatusDot(if (static || !connected) colors.warn else colors.ok)
            Text(
                when (sourceStatus.mode) {
                    EditorSourceMode.DEMO -> "STATIC PREVIEW"
                    EditorSourceMode.SCENE -> "SCENE DOCUMENT · ${sourceStatus.connection.name}"
                    EditorSourceMode.LIVE -> "SNAPSHOT OVERLAY · ${sourceStatus.connection.name}"
                },
                color = if (static || !connected) colors.warn else colors.ok,
                fontSize = 7.sp,
                letterSpacing = 0.7.sp,
            )
        }
        Text(
            scene.stats.triangles ?: "— tris",
            color = if (scene.stats.triangles != null) colors.muted else colors.faint,
            fontFamily = FontFamily.Monospace,
            fontSize = 8.sp,
        )
    }
    ThinDivider()
}

@Composable
private fun OverlayToggle(
    label: String,
    glyph: Glyph,
    active: Boolean,
    onChange: (Boolean) -> Unit,
) {
    val colors = editorColors
    Row(
        Modifier
            .height(26.dp)
            .selectable(
                selected = active,
                role = Role.Checkbox,
                onClick = { onChange(!active) },
            )
            .semantics { contentDescription = "overlay:$label" }
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        GlyphIcon(glyph, if (active) colors.accent else colors.faint, size = 10.dp)
        Text(label, color = if (active) colors.ink else colors.faint, fontSize = 8.5.sp)
    }
}

@Composable
private fun ToolRail(state: EditorUiState, modifier: Modifier = Modifier) {
    val colors = editorColors
    Column(
        modifier
            .background(colors.panel.copy(alpha = 0.88f))
            .border(1.dp, colors.lineSoft)
            .padding(3.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        ViewportTool.entries.forEach { tool ->
            if (tool == ViewportTool.FLATTEN) {
                Box(Modifier.width(22.dp).height(1.dp).background(colors.line))
            }
            val active = state.activeTool == tool
            Box(
                Modifier
                    .size(28.dp)
                    .selectable(
                        selected = active,
                        role = Role.RadioButton,
                        onClick = { state.setTool(tool) },
                    )
                    .semantics { contentDescription = "tool:${tool.label}" }
                    .background(if (active) colors.accentSoft else Color.Transparent)
                    .then(if (active) Modifier.border(1.dp, colors.accent.copy(alpha = 0.4f)) else Modifier),
                contentAlignment = Alignment.Center,
            ) {
                GlyphIcon(toolGlyph(tool), if (active) colors.accent2 else colors.muted, size = 13.dp)
            }
        }
    }
}

@Composable
private fun CameraMeta(state: EditorUiState, modifier: Modifier = Modifier) {
    val colors = editorColors
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                state.cameraMode.label.uppercase(),
                color = colors.accent2,
                fontFamily = FontFamily.Monospace,
                fontSize = 9.sp,
                fontWeight = FontWeight.Medium,
            )
            Text("CAM_01", color = colors.faint, fontFamily = FontFamily.Monospace, fontSize = 8.sp)
        }
        Text("X — · Y — · Z —", color = colors.faint, fontFamily = FontFamily.Monospace, fontSize = 8.sp)
        Text("Tool — ${state.activeTool.label}", color = colors.muted, fontFamily = FontFamily.Monospace, fontSize = 8.sp)
    }
}

@Composable
private fun Compass(modifier: Modifier = Modifier) {
    val colors = editorColors
    Canvas(modifier.size(72.dp)) {
        val center = Offset(size.width / 2f, size.height / 2f)
        drawCircle(colors.panel.copy(alpha = 0.76f), radius = size.minDimension * 0.39f, center = center)
        drawCircle(
            colors.ink.copy(alpha = 0.16f),
            radius = size.minDimension * 0.39f,
            center = center,
            style = Stroke(1f),
        )
        drawCircle(
            colors.accent2.copy(alpha = 0.3f),
            radius = size.minDimension * 0.29f,
            center = center,
            style = Stroke(1f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(2f, 4f))),
        )
        drawLine(colors.ink.copy(alpha = 0.4f), Offset(center.x, center.y - 30f), Offset(center.x, center.y - 24f), 1f)
        drawLine(colors.ink.copy(alpha = 0.4f), Offset(center.x, center.y + 24f), Offset(center.x, center.y + 30f), 1f)
        drawLine(colors.ink.copy(alpha = 0.4f), Offset(center.x - 30f, center.y), Offset(center.x - 24f, center.y), 1f)
        drawLine(colors.ink.copy(alpha = 0.4f), Offset(center.x + 24f, center.y), Offset(center.x + 30f, center.y), 1f)
        val north = Path().apply {
            moveTo(center.x, center.y - 22f)
            lineTo(center.x + 4f, center.y - 9f)
            lineTo(center.x, center.y - 12f)
            lineTo(center.x - 4f, center.y - 9f)
            close()
        }
        drawPath(north, colors.accent.copy(alpha = 0.9f))
        drawCircle(colors.accent2, radius = 2.2f, center = center)
    }
}

@Composable
private fun ChunkTag(scene: EditorScene, modifier: Modifier = Modifier) {
    val colors = editorColors
    Row(
        modifier
            .background(colors.panel.copy(alpha = 0.8f))
            .border(1.dp, colors.lineSoft)
            .padding(horizontal = 6.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        StatusDot(colors.accent)
        Text(
            if (scene.demo) "CHUNK 12 · LOD 1" else "CHUNK — · LOD —",
            color = colors.muted,
            fontFamily = FontFamily.Monospace,
            fontSize = 7.5.sp,
        )
    }
}

@Composable
private fun ViewportStats(scene: EditorScene, modifier: Modifier = Modifier) {
    val colors = editorColors
    Column(modifier, horizontalAlignment = Alignment.End) {
        if (scene.stats.sequence != null) {
            Text(
                "seq ${scene.stats.sequence} · tick ${scene.stats.tick ?: "—"}",
                color = colors.muted,
                fontFamily = FontFamily.Monospace,
                fontSize = 8.sp,
            )
            Text(
                "${scene.stats.ships ?: "—"} ships · ${scene.stats.bodies ?: "—"} bodies · " +
                    "${scene.stats.phase ?: "—"}",
                color = colors.faint,
                fontFamily = FontFamily.Monospace,
                fontSize = 8.sp,
            )
        } else {
            Text(
                "${scene.stats.triangles ?: "—"} visible",
                color = colors.muted,
                fontFamily = FontFamily.Monospace,
                fontSize = 8.sp,
            )
            Text(
                "${scene.stats.lodRings ?: "—"} LOD rings · ${scene.stats.vram ?: "—"} VRAM",
                color = colors.faint,
                fontFamily = FontFamily.Monospace,
                fontSize = 8.sp,
            )
        }
    }
}

@Composable
private fun LiveSnapshotOverlay(
    scene: EditorScene,
    status: EditorSourceStatus,
    modifier: Modifier = Modifier,
) {
    val colors = editorColors
    val connected = status.connection == EditorConnectionState.CONNECTED
    Column(
        modifier
            .testTag("live-overlay")
            .background(colors.panel.copy(alpha = 0.86f))
            .border(1.dp, colors.lineSoft)
            .padding(horizontal = 8.dp, vertical = 5.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            StatusDot(if (connected) colors.ok else colors.warn)
            Text("LIVE SNAPSHOT", color = if (connected) colors.ok else colors.warn, fontSize = 7.sp, letterSpacing = 0.7.sp)
        }
        Text(
            if (scene.stats.sequence != null) {
                "seq ${scene.stats.sequence} · tick ${scene.stats.tick ?: "—"}"
            } else {
                status.detail
            },
            color = colors.ink,
            fontFamily = FontFamily.Monospace,
            fontSize = 8.sp,
        )
        Text(
            "${scene.stats.bodies ?: "—"} bodies · ${scene.stats.ships ?: "—"} ships",
            color = colors.faint,
            fontFamily = FontFamily.Monospace,
            fontSize = 7.5.sp,
        )
        Text(
            "values not supplied by the render contract render as —",
            color = colors.faint,
            fontSize = 7.sp,
        )
    }
}

@Composable
private fun SceneDocumentOverlay(
    scene: EditorScene,
    status: EditorSourceStatus,
    modifier: Modifier = Modifier,
) {
    val colors = editorColors
    val connected = status.connection == EditorConnectionState.CONNECTED
    Column(
        modifier
            .testTag("scene-overlay")
            .background(colors.panel.copy(alpha = 0.86f))
            .border(1.dp, colors.lineSoft)
            .padding(horizontal = 8.dp, vertical = 5.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            StatusDot(if (connected) colors.ok else colors.warn)
            Text(
                "SCENE DOCUMENT",
                color = if (connected) colors.ok else colors.warn,
                fontSize = 7.sp,
                letterSpacing = 0.7.sp,
            )
        }
        Text(
            scene.file,
            color = colors.ink,
            fontFamily = FontFamily.Monospace,
            fontSize = 8.sp,
        )
        Text(
            "${scene.totalNodes()} entities · read-only",
            color = colors.faint,
            fontFamily = FontFamily.Monospace,
            fontSize = 7.5.sp,
        )
        Text(
            "fields not present in the document render as —",
            color = colors.faint,
            fontSize = 7.sp,
        )
    }
}

@Composable
private fun ViewportBadge(status: EditorSourceStatus, modifier: Modifier = Modifier) {
    val colors = editorColors
    Row(
        modifier
            .testTag("viewport-source-badge")
            .background(colors.panel.copy(alpha = 0.82f))
            .border(1.dp, colors.lineSoft)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        StatusDot(
            if (status.mode == EditorSourceMode.DEMO) {
                colors.warn
            } else if (status.connection == EditorConnectionState.CONNECTED) {
                colors.ok
            } else {
                colors.warn
            },
        )
        Text(
            when (status.mode) {
                EditorSourceMode.DEMO -> "Viewport: static terrain preview"
                EditorSourceMode.SCENE -> "Viewport: rendered scene preview"
                EditorSourceMode.LIVE -> "Viewport: live snapshot overlay"
            },
            color = colors.ink,
            fontSize = 8.sp,
        )
        Text(
            when (status.mode) {
                EditorSourceMode.DEMO -> "bridge not attached"
                EditorSourceMode.SCENE -> "headless preview process"
                EditorSourceMode.LIVE -> "no GPU surface"
            },
            color = colors.faint,
            fontSize = 7.5.sp,
        )
    }
}

@Composable
private fun ScenePreviewViewport(
    document: SceneDocument?,
    revision: Long,
    renderer: ScenePreviewRenderer,
    modifier: Modifier = Modifier,
) {
    val colors = editorColors
    val controller = remember(renderer) { PreviewController(renderer) }
    DisposableEffect(controller) {
        onDispose { controller.close() }
    }
    val previewState by controller.state.collectAsState()
    var camera by remember { mutableStateOf(PreviewCamera.DEFAULT) }

    BoxWithConstraints(modifier.background(colors.bg)) {
        val density = LocalDensity.current
        val renderWidth = with(density) { maxWidth.roundToPx() }
            .coerceIn(MIN_PREVIEW_SIZE_PX, MAX_PREVIEW_SIZE_PX)
        val renderHeight = with(density) { maxHeight.roundToPx() }
            .coerceIn(MIN_PREVIEW_SIZE_PX, MAX_PREVIEW_SIZE_PX)

        fun requestRender(next: PreviewCamera, cameraUpdate: Boolean = false) {
            if (document == null) {
                controller.clear()
            } else {
                val debounce = if (cameraUpdate) CAMERA_PREVIEW_DEBOUNCE_MILLIS else null
                if (debounce != null) {
                    controller.request(document, next, renderWidth, renderHeight, debounce)
                } else {
                    controller.request(document, next, renderWidth, renderHeight)
                }
            }
        }

        LaunchedEffect(document, revision, renderWidth, renderHeight) {
            requestRender(camera)
        }

        (previewState as? PreviewState.Ready)?.let { ready ->
            Image(
                bitmap = ready.image.bitmap,
                contentDescription = "rendered scene preview",
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().testTag("viewport-preview-image"),
            )
        }

        // Drag orbits the camera visually and requests one camera-only render
        // on release; the wheel zooms and streams through the same short
        // camera debounce, coalescing rapid ticks and never queueing stale
        // revisions. Scene edits and resizes keep the controller's longer
        // debounce.
        Box(
            Modifier
                .fillMaxSize()
                .testTag("viewport-orbit")
                .pointerInput(document, renderWidth, renderHeight) {
                    detectDragGestures(
                        onDrag = { change, drag ->
                            change.consume()
                            camera = camera.orbit(
                                deltaYawDeg = drag.x * PreviewCamera.DRAG_DEGREES_PER_PIXEL,
                                deltaPitchDeg = -drag.y * PreviewCamera.DRAG_DEGREES_PER_PIXEL,
                            )
                        },
                        onDragEnd = { requestRender(camera, cameraUpdate = true) },
                    )
                }
                .pointerInput(document, renderWidth, renderHeight) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent()
                            if (event.type != PointerEventType.Scroll) continue
                            val delta = event.changes.firstOrNull()?.scrollDelta?.y ?: 0f
                            if (delta == 0f) continue
                            camera = camera.zoomBy(if (delta > 0f) WHEEL_ZOOM_OUT else WHEEL_ZOOM_IN)
                            requestRender(camera, cameraUpdate = true)
                            event.changes.forEach { it.consume() }
                        }
                    }
                },
        )

        val (statusLabel, statusTone) = when {
            document == null -> "NO SCENE DOCUMENT" to colors.warn
            previewState is PreviewState.Rendering -> "RENDERING" to colors.accent2
            previewState is PreviewState.Ready -> "PREVIEW READY" to colors.ok
            previewState is PreviewState.Unavailable -> "PREVIEW UNAVAILABLE" to colors.warn
            else -> "PREVIEW IDLE" to colors.faint
        }
        Column(
            Modifier
                .align(Alignment.TopStart)
                .padding(start = 12.dp, top = 76.dp)
                .background(colors.panel.copy(alpha = 0.86f))
                .border(1.dp, colors.lineSoft)
                .padding(horizontal = 8.dp, vertical = 5.dp)
                .testTag("preview-status"),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                StatusDot(statusTone)
                Text(statusLabel, color = statusTone, fontSize = 7.sp, letterSpacing = 0.7.sp)
            }
            Text(
                cameraSummary(camera),
                color = colors.faint,
                fontFamily = FontFamily.Monospace,
                fontSize = 7.5.sp,
                modifier = Modifier.testTag("preview-camera"),
            )
        }

        val errorReason = when (val current = previewState) {
            is PreviewState.Unavailable -> current.reason
            else -> if (document == null) {
                "no scene document loaded — open a scene file to preview"
            } else {
                null
            }
        }
        if (errorReason != null) {
            Column(
                Modifier
                    .align(Alignment.Center)
                    .padding(24.dp)
                    .background(colors.panel.copy(alpha = 0.94f))
                    .border(1.dp, colors.warn.copy(alpha = 0.45f))
                    .padding(14.dp)
                    .testTag("preview-error"),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    "PREVIEW UNAVAILABLE",
                    color = colors.warn,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Medium,
                    letterSpacing = 1.4.sp,
                )
                Text(
                    errorReason,
                    color = colors.ink,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 8.5.sp,
                    modifier = Modifier.padding(top = 6.dp),
                )
                Text(
                    "read-only preview — the editor stays usable",
                    color = colors.faint,
                    fontSize = 7.5.sp,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
    }
}

private fun cameraSummary(camera: PreviewCamera): String = String.format(
    Locale.US,
    "yaw %.0f° · pitch %.0f° · %.0f m",
    camera.yawDeg,
    camera.pitchDeg,
    camera.distance,
)

private const val MIN_PREVIEW_SIZE_PX = 32
private const val MAX_PREVIEW_SIZE_PX = 1920
private const val CAMERA_PREVIEW_DEBOUNCE_MILLIS = 48L
private const val WHEEL_ZOOM_IN = 0.9f
private const val WHEEL_ZOOM_OUT = 1.1f

private fun toolGlyph(tool: ViewportTool): Glyph = when (tool) {
    ViewportTool.SELECT -> Glyph.SELECT
    ViewportTool.RAISE -> Glyph.RAISE
    ViewportTool.SMOOTH -> Glyph.SMOOTH
    ViewportTool.PAINT -> Glyph.PAINT
    ViewportTool.FLATTEN -> Glyph.FLATTEN
    ViewportTool.CAMERA -> Glyph.CAMERA
}

@Composable
private fun TerrainPreview(
    mode: CameraMode,
    grid: Boolean,
    gizmos: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = editorColors
    Canvas(modifier) {
        when (mode) {
            CameraMode.PERSPECTIVE -> drawPerspectivePreview(colors, grid, gizmos)
            CameraMode.TOP -> drawTopPreview(colors, grid, gizmos)
            CameraMode.FRONT -> drawFrontPreview(colors, grid, gizmos)
        }
        drawRect(
            Brush.radialGradient(
                colors = listOf(Color.Transparent, Color(0xFF050A0E).copy(alpha = 0.58f)),
                center = Offset(size.width * 0.5f, size.height * 0.45f),
                radius = size.maxDimension * 0.72f,
            )
        )
    }
}

private fun DrawScope.drawPerspectivePreview(
    colors: EditorColors,
    grid: Boolean,
    gizmos: Boolean,
) {
    val w = size.width
    val h = size.height
    drawRect(
        Brush.verticalGradient(
            listOf(Color(0xFF091420), Color(0xFF102432), Color(0xFF1B3640), Color(0xFF294B4D), Color(0xFF31574F))
        )
    )
    drawCircle(
        brush = Brush.radialGradient(
            listOf(Color(0xFFD6EAD9).copy(alpha = 0.32f), Color.Transparent),
            center = Offset(w * 0.72f, h * 0.29f),
            radius = h * 0.34f,
        ),
        radius = h * 0.34f,
        center = Offset(w * 0.72f, h * 0.29f),
    )
    drawCircle(Color(0xFFD8E9DC).copy(alpha = 0.5f), radius = h * 0.038f, center = Offset(w * 0.72f, h * 0.29f))

    val far = Path().apply {
        moveTo(0f, h * 0.56f)
        lineTo(w * 0.07f, h * 0.49f)
        lineTo(w * 0.14f, h * 0.53f)
        lineTo(w * 0.21f, h * 0.45f)
        lineTo(w * 0.285f, h * 0.51f)
        lineTo(w * 0.36f, h * 0.44f)
        lineTo(w * 0.45f, h * 0.50f)
        lineTo(w * 0.53f, h * 0.41f)
        lineTo(w * 0.612f, h * 0.49f)
        lineTo(w * 0.70f, h * 0.43f)
        lineTo(w * 0.79f, h * 0.50f)
        lineTo(w * 0.872f, h * 0.44f)
        lineTo(w * 0.96f, h * 0.51f)
        lineTo(w, h * 0.46f)
        lineTo(w, h * 0.78f)
        lineTo(0f, h * 0.78f)
        close()
    }
    drawPath(far, Color(0xFF284B58))
    drawPath(far, Color(0xFF9EC4CC).copy(alpha = 0.16f), style = Stroke(1.2f))

    val mid = Path().apply {
        moveTo(0f, h * 0.66f)
        lineTo(w * 0.10f, h * 0.59f)
        lineTo(w * 0.19f, h * 0.64f)
        lineTo(w * 0.27f, h * 0.56f)
        lineTo(w * 0.36f, h * 0.62f)
        lineTo(w * 0.45f, h * 0.55f)
        lineTo(w * 0.55f, h * 0.62f)
        lineTo(w * 0.64f, h * 0.55f)
        lineTo(w * 0.74f, h * 0.62f)
        lineTo(w * 0.835f, h * 0.56f)
        lineTo(w * 0.93f, h * 0.63f)
        lineTo(w, h * 0.58f)
        lineTo(w, h * 0.85f)
        lineTo(0f, h * 0.85f)
        close()
    }
    drawPath(mid, Color(0xFF173039))

    val lake = Path().apply {
        moveTo(w * 0.33f, h * 0.73f)
        quadraticTo(w * 0.55f, h * 0.69f, w, h * 0.71f)
        lineTo(w, h)
        lineTo(w * 0.39f, h)
        quadraticTo(w * 0.35f, h * 0.85f, w * 0.33f, h * 0.73f)
        close()
    }
    drawPath(
        lake,
        Brush.verticalGradient(listOf(Color(0xFF1D3D44), Color(0xFF122C35), Color(0xFF0A1D26))),
    )
    drawPath(lake, Color(0xFF8FBDB6).copy(alpha = 0.28f), style = Stroke(1.4f))

    val ground = Path().apply {
        moveTo(0f, h * 0.70f)
        quadraticTo(w * 0.18f, h * 0.68f, w * 0.33f, h * 0.75f)
        quadraticTo(w * 0.37f, h * 0.86f, w * 0.39f, h)
        lineTo(0f, h)
        close()
    }
    drawPath(ground, Color(0xFF081417))
    drawPath(
        Path().apply {
            moveTo(0f, h * 0.70f)
            quadraticTo(w * 0.18f, h * 0.68f, w * 0.33f, h * 0.75f)
        },
        Color(0xFF51796D).copy(alpha = 0.28f),
        style = Stroke(1.4f),
    )

    drawPines(w, h)
    drawRect(
        Brush.verticalGradient(
            listOf(Color.Transparent, Color(0xFFA9CFD4).copy(alpha = 0.10f), Color.Transparent),
            startY = h * 0.48f,
            endY = h * 0.8f,
        )
    )

    if (grid) drawPerspectiveGrid(colors, w, h)
    if (gizmos) drawSelectionGizmo(colors, w, h)
}

private fun DrawScope.drawPines(w: Float, h: Float) {
    val pines = listOf(
        Triple(0.055f, 0.79f, 1.2f),
        Triple(0.09f, 0.78f, 0.9f),
        Triple(0.125f, 0.81f, 1.45f),
        Triple(0.175f, 0.77f, 0.85f),
        Triple(0.21f, 0.80f, 1.25f),
        Triple(0.265f, 0.83f, 1.05f),
        Triple(0.315f, 0.86f, 1.4f),
        Triple(0.36f, 0.89f, 0.9f),
        Triple(0.15f, 0.87f, 0.65f),
        Triple(0.245f, 0.89f, 0.6f),
    )
    pines.forEach { (x, y, scale) ->
        val cx = w * x
        val base = h * y
        val height = h * 0.075f * scale
        val half = height * 0.38f
        val path = Path().apply {
            moveTo(cx, base - height)
            lineTo(cx + half, base)
            lineTo(cx - half, base)
            close()
        }
        drawPath(path, Color(0xFF0A1719))
        drawLine(Color(0xFF071214), Offset(cx, base), Offset(cx, base + h * 0.018f * scale), 2f)
    }
}

private fun DrawScope.drawPerspectiveGrid(colors: EditorColors, w: Float, h: Float) {
    val horizon = h * 0.56f
    val tone = colors.accent.copy(alpha = 0.18f)
    for (i in -5..5) {
        val endX = w * 0.5f + i * w * 0.16f
        drawLine(tone, Offset(w * 0.5f, horizon), Offset(endX, h), 1f)
    }
    var y = horizon
    var step = h * 0.018f
    while (y < h) {
        drawLine(tone.copy(alpha = 0.12f), Offset(0f, y), Offset(w, y), 1f)
        y += step
        step *= 1.28f
    }
    drawLine(colors.accent.copy(alpha = 0.24f), Offset(0f, horizon), Offset(w, horizon), 1f)
}

private fun DrawScope.drawSelectionGizmo(colors: EditorColors, w: Float, h: Float) {
    if (w < 280f || h < 220f) return
    val left = w * 0.24f
    val right = w * 0.49f
    val top = h * 0.72f
    val bottom = h * 0.85f
    val quad = Path().apply {
        moveTo(left, top)
        lineTo(right, top + h * 0.01f)
        lineTo(right + w * 0.04f, bottom)
        lineTo(left + w * 0.02f, bottom - h * 0.005f)
        close()
    }
    drawPath(
        quad,
        colors.accent.copy(alpha = 0.055f),
    )
    drawPath(
        quad,
        colors.accent2.copy(alpha = 0.62f),
        style = Stroke(1.2f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 5f))),
    )
    val tick = 7f
    listOf(
        Offset(left, top), Offset(right, top + h * 0.01f),
        Offset(right + w * 0.04f, bottom), Offset(left + w * 0.02f, bottom - h * 0.005f),
    ).forEach { p ->
        drawLine(colors.accent2.copy(alpha = 0.9f), Offset(p.x - tick, p.y), Offset(p.x + tick, p.y), 1.4f)
        drawLine(colors.accent2.copy(alpha = 0.9f), Offset(p.x, p.y - tick), Offset(p.x, p.y + tick), 1.4f)
    }
    drawCircle(colors.accent2.copy(alpha = 0.45f), radius = 3f, center = Offset((left + right) / 2f, (top + bottom) / 2f))
}

private fun DrawScope.drawTopPreview(colors: EditorColors, grid: Boolean, gizmos: Boolean) {
    val w = size.width
    val h = size.height
    drawRect(Brush.verticalGradient(listOf(Color(0xFF0C1A22), Color(0xFF091218))))
    if (grid) {
        val tone = colors.accent.copy(alpha = 0.13f)
        var x = 0f
        while (x <= w) {
            drawLine(tone, Offset(x, 0f), Offset(x, h), 1f)
            x += w / 12f
        }
        var y = 0f
        while (y <= h) {
            drawLine(tone, Offset(0f, y), Offset(w, y), 1f)
            y += h / 8f
        }
    }
    for (i in 0 until 7) {
        val inset = i * 14f
        drawOval(
            colors.accent.copy(alpha = 0.10f + i * 0.02f),
            topLeft = Offset(w * 0.24f + inset, h * 0.28f + inset * 0.7f),
            size = Size(w * 0.34f - inset * 2f, h * 0.38f - inset * 1.4f),
            style = Stroke(1f),
        )
    }
    val lake = Path().apply {
        moveTo(w * 0.60f, h * 0.56f)
        quadraticTo(w * 0.76f, h * 0.46f, w * 0.92f, h * 0.55f)
        quadraticTo(w * 0.84f, h * 0.74f, w * 0.56f, h * 0.68f)
        close()
    }
    drawPath(lake, Color(0xFF102C36))
    drawPath(lake, Color(0xFF6FA9C9).copy(alpha = 0.35f), style = Stroke(1f))
    if (grid) {
        drawLine(colors.accent.copy(alpha = 0.25f), Offset(0f, h * 0.5f), Offset(w, h * 0.5f), 1f)
        drawLine(colors.accent.copy(alpha = 0.25f), Offset(w * 0.5f, 0f), Offset(w * 0.5f, h), 1f)
    }
    if (gizmos) {
        drawRect(
            colors.accent2.copy(alpha = 0.08f),
            topLeft = Offset(w * 0.24f, h * 0.26f),
            size = Size(w * 0.36f, h * 0.42f),
        )
        drawRect(
            colors.accent2.copy(alpha = 0.65f),
            topLeft = Offset(w * 0.24f, h * 0.26f),
            size = Size(w * 0.36f, h * 0.42f),
            style = Stroke(1.2f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 5f))),
        )
    }
}

private fun DrawScope.drawFrontPreview(colors: EditorColors, grid: Boolean, gizmos: Boolean) {
    val w = size.width
    val h = size.height
    drawRect(
        Brush.verticalGradient(listOf(Color(0xFF101F2A), Color(0xFF0D1B23), Color(0xFF071015)))
    )
    for (i in 0 until 5) {
        val y = h * (0.3f + i * 0.1f)
        drawLine(colors.accent.copy(alpha = 0.12f), Offset(0f, y), Offset(w, y), 1f)
    }
    if (grid) {
        var x = 0f
        while (x <= w) {
            drawLine(colors.accent.copy(alpha = 0.10f), Offset(x, h * 0.22f), Offset(x, h), 1f)
            x += w / 14f
        }
    }
    val ridge = Path().apply {
        moveTo(0f, h * 0.52f)
        lineTo(w * 0.10f, h * 0.40f)
        lineTo(w * 0.18f, h * 0.48f)
        lineTo(w * 0.28f, h * 0.34f)
        lineTo(w * 0.38f, h * 0.46f)
        lineTo(w * 0.50f, h * 0.30f)
        lineTo(w * 0.61f, h * 0.45f)
        lineTo(w * 0.72f, h * 0.36f)
        lineTo(w * 0.84f, h * 0.48f)
        lineTo(w * 0.93f, h * 0.41f)
        lineTo(w, h * 0.47f)
        lineTo(w, h)
        lineTo(0f, h)
        close()
    }
    drawPath(ridge, Color(0xFF13262E))
    drawPath(ridge, Color(0xFF9EC4CC).copy(alpha = 0.18f), style = Stroke(1.2f))
    val water = Path().apply {
        moveTo(0f, h * 0.74f)
        lineTo(w, h * 0.71f)
        lineTo(w, h)
        lineTo(0f, h)
        close()
    }
    drawPath(water, Brush.verticalGradient(listOf(Color(0xFF17343C), Color(0xFF0A1C25))))
    drawLine(colors.accent2.copy(alpha = 0.28f), Offset(0f, h * 0.74f), Offset(w, h * 0.71f), 1.2f)
    if (gizmos) {
        drawRect(
            colors.accent2.copy(alpha = 0.62f),
            topLeft = Offset(w * 0.28f, h * 0.36f),
            size = Size(w * 0.38f, h * 0.33f),
            style = Stroke(1.2f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 5f))),
        )
    }
}
