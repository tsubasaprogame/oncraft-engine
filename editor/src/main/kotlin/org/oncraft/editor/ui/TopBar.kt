package org.oncraft.editor.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.oncraft.editor.data.EditorConnectionState
import org.oncraft.editor.data.EditorSourceMode
import org.oncraft.editor.data.EditorSourceStatus
import org.oncraft.editor.model.BuildState
import org.oncraft.editor.model.EditorScene
import org.oncraft.editor.model.TransportState

@Composable
fun EditorTopBar(
    scene: EditorScene,
    catalog: List<EditorScene>,
    sourceMode: EditorSourceMode,
    sourceStatus: EditorSourceStatus,
    dirtyCount: Int,
    sceneDirty: Boolean,
    editing: Boolean,
    sceneEditable: Boolean,
    canUndo: Boolean,
    canRedo: Boolean,
    canSave: Boolean,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onSave: () -> Unit,
    onRevert: () -> Unit,
    transport: TransportState,
    buildState: BuildState,
    onSceneSelected: (String) -> Unit,
    onSourceSelected: (EditorSourceMode) -> Unit,
    onTransport: (TransportState) -> Unit,
    onBuild: () -> Unit,
) {
    val colors = editorColors
    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .height(60.dp)
            .background(
                Brush.verticalGradient(listOf(Color(0xFF111C26), Color(0xFF0D161F)))
            )
            .border(width = 0.dp, color = Color.Transparent),
    ) {
        val compact = maxWidth < 1180.dp
        Row(
            Modifier.fillMaxSize().padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            BrandMark()
            Box(Modifier.width(1.dp).height(24.dp).background(colors.line))
            SceneIdentity(
                scene = scene,
                catalog = catalog,
                dirtyCount = dirtyCount,
                sceneDirty = sceneDirty,
                onSceneSelected = onSceneSelected,
            )
            SourceSwitch(mode = sourceMode, onSelected = onSourceSelected)
            PrototypeBadge(status = sourceStatus, sceneEditable = sceneEditable)
            if (editing) {
                EditToolbar(
                    canUndo = canUndo,
                    canRedo = canRedo,
                    canSave = canSave,
                    canRevert = sceneDirty,
                    onUndo = onUndo,
                    onRedo = onRedo,
                    onSave = onSave,
                    onRevert = onRevert,
                )
            }
            Spacer(Modifier.weight(1f))
            if (sourceMode != EditorSourceMode.DEMO) LiveStatusChip(status = sourceStatus)
            TransportGroup(transport = transport, onTransport = onTransport)
            BuildButton(buildState = buildState, onClick = onBuild)
            if (compact) {
                CompactStatusChip(scene = scene, status = sourceStatus)
            } else {
                StatusChip("BACKEND", scene.stats.backend ?: "not attached", scene.stats.backend != null)
                StatusChip("FRAME", scene.stats.frameMs ?: "—", scene.stats.frameMs != null)
                StatusChip("FPS", scene.stats.fps ?: "—", scene.stats.fps != null)
            }
        }
    }
}

@Composable
private fun BrandMark() {
    val colors = editorColors
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(
            Modifier
                .size(29.dp)
                .background(
                    Brush.linearGradient(listOf(colors.accent.copy(alpha = 0.18f), Color.Transparent)),
                    shape = androidx.compose.ui.graphics.RectangleShape,
                )
                .border(1.dp, colors.accent.copy(alpha = 0.45f)),
            contentAlignment = Alignment.Center,
        ) {
            Text("OC", color = colors.accent2, fontFamily = FontFamily.Monospace, fontSize = 9.sp, fontWeight = FontWeight.SemiBold)
        }
        Column {
            Text("ONCRAFT", color = colors.ink, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.6.sp)
            Text("ENGINE EDITOR", color = colors.faint, fontSize = 7.sp, letterSpacing = 1.4.sp)
        }
    }
}

@Composable
private fun SceneIdentity(
    scene: EditorScene,
    catalog: List<EditorScene>,
    dirtyCount: Int,
    sceneDirty: Boolean,
    onSceneSelected: (String) -> Unit,
) {
    val colors = editorColors
    var menuOpen by remember { mutableStateOf(false) }
    Column(Modifier.width(218.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            Text(
                scene.name,
                color = colors.ink,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (sceneDirty) {
                Text(
                    "*",
                    color = colors.warn,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.testTag("dirty-marker"),
                )
            }
            if (dirtyCount > 0 || sceneDirty) {
                Text(
                    "MODIFIED",
                    color = colors.warn,
                    fontSize = 6.5.sp,
                    letterSpacing = 0.8.sp,
                    modifier = Modifier
                        .border(1.dp, colors.warn.copy(alpha = 0.35f))
                        .padding(horizontal = 4.dp, vertical = 1.dp),
                )
            }
        }
        Box {
            Row(
                Modifier
                    .testTag("scene-selector")
                    .clickable(enabled = catalog.size > 1) { menuOpen = true }
                    .semantics { contentDescription = "scene selector" }
                    .padding(vertical = 1.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    scene.file,
                    color = colors.muted,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 8.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                GlyphIcon(Glyph.CHEVRON_DOWN, colors.faint, size = 10.dp)
                Text(
                    scene.worldSize ?: "—",
                    color = colors.faint,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 7.5.sp,
                )
            }
            DropdownMenu(
                expanded = menuOpen,
                onDismissRequest = { menuOpen = false },
                modifier = Modifier.background(colors.panel),
            ) {
                catalog.forEach { option ->
                    DropdownMenuItem(
                        text = {
                            Column {
                                Text(option.name, color = colors.ink, fontSize = 11.sp)
                                Text(option.file, color = colors.faint, fontFamily = FontFamily.Monospace, fontSize = 8.sp)
                            }
                        },
                        onClick = {
                            menuOpen = false
                            onSceneSelected(option.id)
                        },
                        modifier = Modifier.testTag("scene-option:${option.id}"),
                    )
                }
            }
        }
    }
}

@Composable
private fun SourceSwitch(
    mode: EditorSourceMode,
    onSelected: (EditorSourceMode) -> Unit,
) {
    val colors = editorColors
    Row(
        Modifier
            .height(24.dp)
            .border(1.dp, colors.line)
            .background(colors.panel3),
    ) {
        listOf(EditorSourceMode.DEMO, EditorSourceMode.SCENE, EditorSourceMode.LIVE).forEach { option ->
            val active = mode == option
            Box(
                Modifier
                    .fillMaxHeight()
                    .selectable(
                        selected = active,
                        role = Role.Tab,
                        onClick = { onSelected(option) },
                    )
                    .semantics { contentDescription = "source:${option.name.lowercase()}" }
                    .background(if (active) colors.accentSoft else Color.Transparent)
                    .padding(horizontal = 7.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    option.name,
                    color = if (active) colors.accent2 else colors.faint,
                    fontSize = 7.sp,
                    letterSpacing = 0.6.sp,
                )
            }
        }
    }
}

@Composable
private fun PrototypeBadge(status: EditorSourceStatus, sceneEditable: Boolean) {
    val colors = editorColors
    val tint = when (status.mode) {
        EditorSourceMode.DEMO -> colors.warn
        else -> when (status.connection) {
            EditorConnectionState.CONNECTED -> colors.ok
            EditorConnectionState.ERROR -> colors.danger
            EditorConnectionState.CONNECTING -> colors.accent
            else -> colors.faint
        }
    }
    val label = when (status.mode) {
        EditorSourceMode.DEMO -> "PROTOTYPE · DEMO DATA"
        EditorSourceMode.SCENE -> when (status.connection) {
            EditorConnectionState.CONNECTED ->
                if (sceneEditable) "SCENE · EDITABLE" else "SCENE · READ-ONLY"
            EditorConnectionState.CONNECTING -> "SCENE · LOADING"
            EditorConnectionState.ERROR -> "SCENE · ERROR"
            else -> "SCENE · OFFLINE"
        }
        EditorSourceMode.LIVE -> when (status.connection) {
            EditorConnectionState.CONNECTED -> "LIVE · CONNECTED"
            EditorConnectionState.CONNECTING -> "LIVE · CONNECTING"
            EditorConnectionState.ERROR -> "LIVE · ERROR"
            EditorConnectionState.DISCONNECTED -> "LIVE · OFFLINE"
            else -> "LIVE · UNBOUND"
        }
    }
    Row(
        Modifier
            .border(1.dp, tint.copy(alpha = 0.42f))
            .background(tint.copy(alpha = 0.075f))
            .padding(horizontal = 7.dp, vertical = 4.dp)
            .testTag("source-badge"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        StatusDot(tint)
        Text(label, color = tint, fontSize = 7.sp, letterSpacing = 0.7.sp)
    }
}

@Composable
private fun LiveStatusChip(status: EditorSourceStatus) {
    val colors = editorColors
    val known = status.connection == EditorConnectionState.CONNECTED
    Row(
        Modifier
            .height(32.dp)
            .border(1.dp, colors.lineSoft)
            .background(colors.panel.copy(alpha = 0.65f))
            .padding(horizontal = 9.dp)
            .testTag("live-status")
            .semantics { contentDescription = "live source status" },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        StatusDot(if (known) colors.ok else colors.warn)
        Column {
            Text("SOURCE", color = colors.faint, fontSize = 6.5.sp, letterSpacing = 0.8.sp)
            Text(
                status.detail,
                color = if (known) colors.ink else colors.faint,
                fontFamily = FontFamily.Monospace,
                fontSize = 8.sp,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun EditToolbar(
    canUndo: Boolean,
    canRedo: Boolean,
    canSave: Boolean,
    canRevert: Boolean,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onSave: () -> Unit,
    onRevert: () -> Unit,
) {
    val colors = editorColors
    Row(
        Modifier
            .height(26.dp)
            .border(1.dp, colors.line)
            .background(colors.panel3)
            .testTag("edit-toolbar"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        EditAction("Undo", "undo edit", canUndo, colors.muted, onUndo)
        EditAction("Redo", "redo edit", canRedo, colors.muted, onRedo)
        Box(Modifier.width(1.dp).height(16.dp).background(colors.line))
        EditAction("Save", "save scene", canSave, colors.accent2, onSave)
        EditAction("Revert", "revert scene", canRevert, colors.warn, onRevert)
    }
}

@Composable
private fun EditAction(
    label: String,
    description: String,
    enabled: Boolean,
    tint: Color,
    onClick: () -> Unit,
) {
    val colors = editorColors
    Box(
        Modifier
            .fillMaxHeight()
            .clickable(enabled = enabled, onClick = onClick)
            .semantics { contentDescription = description }
            .padding(horizontal = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = if (enabled) tint else colors.faint.copy(alpha = 0.55f),
            fontSize = 8.sp,
        )
    }
}

@Composable
private fun TransportGroup(
    transport: TransportState,
    onTransport: (TransportState) -> Unit,
) {
    val colors = editorColors
    Row(
        Modifier
            .height(30.dp)
            .border(1.dp, colors.line)
            .background(colors.panel3),
    ) {
        val buttons = listOf(
            Triple(TransportState.PLAY, Glyph.PLAY, "play"),
            Triple(TransportState.PAUSE, Glyph.PAUSE, "pause"),
            Triple(TransportState.STOP, Glyph.STOP, "stop"),
        )
        buttons.forEachIndexed { index, (state, glyph, name) ->
            Box(
                Modifier
                    .fillMaxHeight()
                    .width(29.dp)
                    .then(if (index > 0) Modifier.border(0.dp, Color.Transparent) else Modifier)
                    .background(if (transport == state) colors.accentSoft else Color.Transparent)
                    .selectable(
                        selected = transport == state,
                        role = Role.Button,
                        onClick = { onTransport(state) },
                    )
                    .semantics { contentDescription = "transport:$name" },
                contentAlignment = Alignment.Center,
            ) {
                GlyphIcon(glyph, if (transport == state) colors.accent else colors.muted, size = 11.dp)
                if (transport == state) {
                    Box(
                        Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(1.dp)
                            .background(colors.accent),
                    )
                }
            }
        }
    }
}

@Composable
private fun BuildButton(buildState: BuildState, onClick: () -> Unit) {
    val colors = editorColors
    val cooking = buildState == BuildState.COOKING
    val tint = if (cooking) colors.warn else colors.accent2
    Row(
        Modifier
            .height(30.dp)
            .border(1.dp, tint.copy(alpha = 0.42f))
            .background(tint.copy(alpha = if (cooking) 0.08f else 0.11f))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp)
            .semantics { contentDescription = "build and cook" },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        GlyphIcon(Glyph.BUILD, tint, size = 12.dp)
        Text(
            if (cooking) "Cooking… (demo)" else "Build & Cook",
            color = tint,
            fontSize = 9.5.sp,
        )
    }
}

@Composable
private fun CompactStatusChip(scene: EditorScene, status: EditorSourceStatus) {
    val colors = editorColors
    val online = if (scene.demo) {
        scene.stats.backend != null
    } else {
        status.connection == EditorConnectionState.CONNECTED
    }
    Row(
        Modifier
            .border(1.dp, colors.lineSoft)
            .background(colors.panel.copy(alpha = 0.65f))
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        StatusDot(if (online) colors.ok else colors.warn)
        Column {
            Text(if (scene.demo) "RENDER" else "SOURCE", color = colors.faint, fontSize = 6.5.sp, letterSpacing = 0.8.sp)
            Text(
                if (!scene.demo) status.detail else scene.stats.backend ?: "bridge offline",
                color = if (online) colors.ink else colors.warn,
                fontFamily = FontFamily.Monospace,
                fontSize = 8.sp,
            )
        }
    }
}

@Composable
private fun StatusChip(label: String, value: String, known: Boolean) {
    val colors = editorColors
    Row(
        Modifier
            .height(32.dp)
            .border(1.dp, colors.lineSoft)
            .background(colors.panel.copy(alpha = 0.65f))
            .padding(horizontal = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (label == "BACKEND") StatusDot(if (known) colors.ok else colors.warn)
        Column {
            Text(label, color = colors.faint, fontSize = 6.5.sp, letterSpacing = 0.8.sp)
            Text(value, color = if (known) colors.ink else colors.faint, fontFamily = FontFamily.Monospace, fontSize = 8.5.sp)
        }
    }
}
