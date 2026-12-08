package org.oncraft.editor.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import kotlin.math.roundToInt
import org.oncraft.editor.data.EditorConnectionState
import org.oncraft.editor.data.EditorSourceMode
import org.oncraft.editor.data.EditorSourceStatus
import org.oncraft.editor.model.ConsoleLevel
import org.oncraft.editor.model.EditorScene
import org.oncraft.editor.model.InspectorTab
import org.oncraft.editor.model.NodeKind
import org.oncraft.editor.model.NumberField
import org.oncraft.editor.model.SceneNode
import org.oncraft.editor.model.SplatLayer
import org.oncraft.editor.model.ToggleSetting
import org.oncraft.editor.state.EditorUiState

@Composable
fun InspectorPanel(
    scene: EditorScene,
    state: EditorUiState,
    sourceStatus: EditorSourceStatus,
    modifier: Modifier = Modifier,
) {
    val colors = editorColors
    Column(
        modifier
            .fillMaxHeight()
            .background(colors.panel)
            .testTag("inspector"),
    ) {
        PanelHead("Inspector", if (state.selectedNode != null) "1 selection" else "—")
        InspectorTabs(state)
        DemoBanner(scene, sourceStatus)
        SelectionNotice(state)
        when (state.inspectorTab) {
            InspectorTab.PROPERTIES -> PropertiesTab(scene, state, sourceStatus, Modifier.weight(1f))
            InspectorTab.RENDER_STATS -> RenderStatsTab(scene, sourceStatus, Modifier.weight(1f))
        }
        InspectorFooter(state, sourceStatus)
    }
}

@Composable
private fun InspectorTabs(state: EditorUiState) {
    val colors = editorColors
    Row(Modifier.fillMaxWidth().height(31.dp).background(colors.panel)) {
        InspectorTab.entries.forEach { tab ->
            val active = state.inspectorTab == tab
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clickable { state.chooseInspectorTab(tab) }
                    .semantics { contentDescription = "inspector-tab:${tab.label}" }
                    .background(if (active) colors.accentSoft.copy(alpha = 0.08f) else Color.Transparent),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    tab.label,
                    color = if (active) colors.ink else colors.muted,
                    fontSize = 9.sp,
                )
                if (active) {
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
    ThinDivider()
}

@Composable
private fun DemoBanner(scene: EditorScene, status: EditorSourceStatus) {
    val colors = editorColors
    val demo = status.mode == EditorSourceMode.DEMO
    val tint = if (demo) colors.warn else colors.accent
    Row(
        Modifier
            .fillMaxWidth()
            .background(tint.copy(alpha = 0.06f))
            .border(0.dp, Color.Transparent)
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .testTag("demo-banner"),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            when (status.mode) {
                EditorSourceMode.DEMO -> "PROTOTYPE"
                EditorSourceMode.SCENE -> "SCENE · READ-ONLY"
                EditorSourceMode.LIVE -> "LIVE · READ-ONLY"
            },
            color = tint,
            fontSize = 7.sp,
            letterSpacing = 0.8.sp,
            fontWeight = FontWeight.Medium,
        )
        Text(
            when {
                demo -> "demo data — not bound to FlightSession"
                status.mode == EditorSourceMode.SCENE ->
                    if (status.connection == EditorConnectionState.CONNECTED) {
                        "versioned scene document — unavailable values render as —"
                    } else {
                        "${status.detail} — unavailable values render as —"
                    }
                status.connection == EditorConnectionState.CONNECTED ->
                    "render contract v1 — unavailable values render as —"
                else -> "${status.detail} — unavailable values render as —"
            },
            color = colors.faint,
            fontSize = 7.5.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
    ThinDivider()
}

@Composable
private fun SelectionNotice(state: EditorUiState) {
    val colors = editorColors
    val node = state.selectedNode
    Row(
        Modifier
            .fillMaxWidth()
            .height(26.dp)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            if (node != null) "Selected: ${node.name}" else "No selection",
            color = colors.muted,
            fontSize = 8.sp,
            modifier = Modifier.testTag("inspector-selection"),
        )
        Spacer(Modifier.weight(1f))
        Text("read-only slice", color = colors.faint, fontSize = 7.sp)
    }
    ThinDivider()
}

@Composable
private fun PropertiesTab(
    scene: EditorScene,
    state: EditorUiState,
    sourceStatus: EditorSourceStatus,
    modifier: Modifier = Modifier,
) {
    val colors = editorColors
    val sceneDocument = sourceStatus.mode == EditorSourceMode.SCENE
    Column(
        modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 2.dp),
    ) {
        EntityHead(scene, state.selectedNode, sourceStatus.mode)
        when {
            sceneDocument -> {
                SceneNodeProperties(state.selectedNode)
                SceneDocumentSummary(scene)
            }
            !scene.demo -> {
                LiveNodeProperties(state.selectedNode)
                LiveSnapshotSummary(scene)
            }
        }
        SectionHeader("LOD & streaming", if (scene.demo) "demo" else if (sceneDocument) "scene" else "unknown")
        NumberSlider(scene.terrain.lodDistance, state)
        NumberSlider(scene.terrain.chunkBudget, state)
        StatGrid(
            stats = listOf(
                "Chunk size" to scene.terrain.chunkSize,
                "LOD rings" to scene.terrain.lodRings,
                "Heightmap" to scene.terrain.heightmap,
                "Splat cache" to scene.terrain.splatCache,
            )
        )

        SectionHeader("Splat layers", if (scene.demo) "5 layers · 100%" else if (sceneDocument) "scene" else "—")
        scene.splatLayers.forEach { layer ->
            SplatRow(layer, state)
        }

        SectionHeader("Surface", if (scene.demo) "demo" else if (sceneDocument) "scene" else "—")
        scene.surface.values.forEach { setting ->
            ToggleRow(setting, state)
        }

        SectionHeader("Shadows", "CSM")
        ToggleRow(scene.shadows.csm, state)
        NumberSlider(scene.shadows.cascadeDistance, state)

        SectionHeader("Water", if (scene.demo) "demo" else if (sceneDocument) "scene" else "—")
        NumberSlider(scene.water.level, state)
        NumberSlider(scene.water.waveScale, state)
        ToggleRow(scene.water.planarReflections, state)

        SectionHeader("Vegetation", "instanced")
        NumberSlider(scene.vegetation.density, state)
        NumberSlider(scene.vegetation.lod, state)
        NumberSlider(scene.vegetation.wind, state)
        ToggleRow(scene.vegetation.imposters, state)

        SectionHeader("Atmosphere & fog", if (scene.demo) "demo" else if (sceneDocument) "scene" else "—")
        NumberSlider(scene.atmosphere.fogDensity, state)
        NumberSlider(scene.atmosphere.fogHeight, state)
        NumberSlider(scene.atmosphere.sunAzimuth, state)
        NumberSlider(scene.atmosphere.exposure, state)
        ToggleRow(scene.atmosphere.volumetricFog, state)

        Text(
            when {
                scene.demo ->
                    "Demo values only. Live values will come from the editor API; unknown values render as —."
                sceneDocument ->
                    "Values come from the versioned scene document. Fields not present in the document or its descriptors render as —."
                else ->
                    "Live snapshot values are read-only. Fields not present in the render contract render as —."
            },
            color = colors.faint,
            fontSize = 7.5.sp,
            lineHeight = 11.sp,
            modifier = Modifier.padding(top = 8.dp, bottom = 16.dp),
        )
    }
}

@Composable
private fun EntityHead(scene: EditorScene, node: SceneNode?, mode: EditorSourceMode) {
    val colors = editorColors
    Row(
        Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        Box(
            Modifier
                .size(31.dp)
                .background(colors.panel2)
                .border(1.dp, colors.accent.copy(alpha = 0.3f)),
            contentAlignment = Alignment.Center,
        ) {
            GlyphIcon(
                if (node == null) Glyph.GAUGE else Glyph.TERRAIN,
                colors.accent2,
                size = 16.dp,
            )
        }
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    node?.name ?: "Scene",
                    color = colors.ink,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    modifier = Modifier.testTag("entity-name"),
                )
                Text(
                    when (mode) {
                        EditorSourceMode.DEMO -> "demo"
                        EditorSourceMode.SCENE -> "scene"
                        EditorSourceMode.LIVE -> "live"
                    },
                    color = if (mode == EditorSourceMode.DEMO) colors.warn else colors.accent,
                    fontSize = 6.5.sp,
                    modifier = Modifier
                        .border(1.dp, colors.warn.copy(alpha = 0.3f))
                        .padding(horizontal = 3.dp, vertical = 1.dp),
                )
            }
            Text(
                entityType(node, scene),
                color = colors.faint,
                fontSize = 8.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private fun entityType(node: SceneNode?, scene: EditorScene): String {
    if (node == null) return "scene-level settings · read-only"
    return when (node.kind) {
        NodeKind.TERRAIN -> "TerrainComponent · ${scene.terrain.chunkSize ?: "—"} grid"
        NodeKind.WATER -> "WaterComponent · scene volume"
        NodeKind.VEGETATION -> "VegetationComponent · instanced"
        NodeKind.LIGHTING -> "LightingComponent · atmosphere"
        NodeKind.SKY -> "SkyComponent · skybox"
        NodeKind.ENTITY -> "Entity · ${node.type} · read-only"
        NodeKind.FOLDER -> "Group · ${node.type} nodes"
        NodeKind.DATA -> "Data component · ${node.type}"
        NodeKind.SCENE -> "Scene root · read-only"
    }
}

@Composable
private fun SceneNodeProperties(node: SceneNode?) {
    val properties = node?.properties.orEmpty()
    if (properties.isEmpty()) return
    SectionHeader("Scene entity", "reflection metadata")
    properties.groupBy { it.group ?: "General" }.forEach { (group, rows) ->
        SectionHeader(group, "${rows.size} fields")
        StatGrid(rows.map { it.label to it.value })
    }
}

@Composable
private fun SceneDocumentSummary(scene: EditorScene) {
    SectionHeader("Scene document", scene.file)
    StatGrid(
        listOf(
            "Scene" to scene.name,
            "Document id" to scene.id,
            "World size" to scene.worldSize,
            "Nodes" to scene.totalNodes().toString(),
        ),
    )
}

@Composable
private fun LiveNodeProperties(node: SceneNode?) {
    val properties = node?.properties.orEmpty()
    if (properties.isEmpty()) return
    SectionHeader("Live entity", "render contract")
    StatGrid(properties.map { it.label to it.value })
}

@Composable
private fun LiveSnapshotSummary(scene: EditorScene) {
    SectionHeader(
        "Snapshot",
        scene.stats.sequence?.let { "seq $it" } ?: "not attached",
    )
    StatGrid(
        listOf(
            "Sequence" to scene.stats.sequence,
            "Tick" to scene.stats.tick,
            "Phase" to scene.stats.phase,
            "Ships" to scene.stats.ships,
            "Bodies" to scene.stats.bodies,
            "Backend" to scene.stats.backend,
        ),
    )
}

@Composable
private fun NumberSlider(field: NumberField, state: EditorUiState) {
    val colors = editorColors
    val value = state.numberValue(field)
    val known = value != null
    Column(Modifier.fillMaxWidth().padding(bottom = 2.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(field.label, color = colors.muted, fontSize = 8.5.sp)
            Spacer(Modifier.weight(1f))
            Text(
                if (value == null) NumberField.UNKNOWN else field.format(value),
                color = if (known) colors.ink else colors.faint,
                fontFamily = FontFamily.Monospace,
                fontSize = 8.5.sp,
            )
        }
        Slider(
            value = value ?: field.min,
            onValueChange = { state.setNumber(field, it) },
            valueRange = field.min..field.max,
            steps = sliderSteps(field),
            enabled = known && state.editable,
            colors = SliderDefaults.colors(
                thumbColor = colors.accent2,
                activeTrackColor = colors.accent,
                inactiveTrackColor = colors.line,
                activeTickColor = Color.Transparent,
                inactiveTickColor = Color.Transparent,
                disabledThumbColor = colors.faint,
                disabledActiveTrackColor = colors.line,
                disabledInactiveTrackColor = colors.lineSoft,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .height(26.dp)
                .testTag("slider:${field.key}")
                .semantics { contentDescription = "slider:${field.label}" },
        )
    }
}

private fun sliderSteps(field: NumberField): Int {
    val stepCount = ((field.max - field.min) / field.step).roundToInt() - 1
    return stepCount.coerceAtLeast(0)
}

@Composable
private fun ToggleRow(setting: ToggleSetting, state: EditorUiState) {
    val colors = editorColors
    val value = state.toggleValue(setting)
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(setting.label, color = colors.ink, fontSize = 9.sp)
            Text(setting.detail, color = colors.faint, fontSize = 7.5.sp)
        }
        if (value == null) {
            Text("—", color = colors.faint, fontFamily = FontFamily.Monospace, fontSize = 9.sp)
        }
        Switch(
            checked = value == true,
            onCheckedChange = { state.setToggle(setting, it) },
            enabled = value != null && state.editable,
            colors = editorSwitchColors(),
            modifier = Modifier
                .semantics { contentDescription = "switch:${setting.label}" }
                .testTag("switch:${setting.key}"),
        )
    }
}

@Composable
private fun SplatRow(layer: SplatLayer, state: EditorUiState) {
    val colors = editorColors
    val enabled = state.splatEnabled(layer)
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Box(
            Modifier
                .size(11.dp)
                .background(Color(layer.color), RoundedCornerShape(1.dp))
                .border(1.dp, colors.line),
        )
        Column(Modifier.weight(1f)) {
            Text(layer.name, color = colors.ink, fontSize = 8.5.sp)
            Text(layer.detail, color = colors.faint, fontSize = 7.sp)
        }
        Text(
            layer.weight ?: "—",
            color = if (layer.weight != null) colors.muted else colors.faint,
            fontFamily = FontFamily.Monospace,
            fontSize = 8.sp,
        )
        Switch(
            checked = enabled == true,
            onCheckedChange = { state.setSplatEnabled(layer, it) },
            enabled = enabled != null && state.editable,
            colors = editorSwitchColors(),
            modifier = Modifier
                .semantics { contentDescription = "switch:${layer.name}" }
                .testTag("switch:splat:${layer.id}"),
        )
    }
}

@Composable
private fun editorSwitchColors() = SwitchDefaults.colors(
    checkedThumbColor = editorColors.bg,
    checkedTrackColor = editorColors.accent,
    checkedBorderColor = editorColors.accent,
    uncheckedThumbColor = editorColors.muted,
    uncheckedTrackColor = editorColors.panel3,
    uncheckedBorderColor = Color(0xFF2A4363),
    disabledUncheckedThumbColor = editorColors.faint,
    disabledUncheckedTrackColor = editorColors.panel3,
    disabledUncheckedBorderColor = editorColors.line,
)

@Composable
private fun StatGrid(stats: List<Pair<String, String?>>) {
    val colors = editorColors
    Column(Modifier.fillMaxWidth().padding(top = 5.dp, bottom = 3.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        stats.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                row.forEach { (label, value) ->
                    Column(
                        Modifier
                            .weight(1f)
                            .background(colors.panel3)
                            .border(1.dp, colors.lineSoft)
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                    ) {
                        Text(label, color = colors.faint, fontSize = 6.5.sp, letterSpacing = 0.4.sp)
                        Text(
                            value ?: "—",
                            color = if (value != null) colors.ink else colors.faint,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 8.5.sp,
                        )
                    }
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun RenderStatsTab(
    scene: EditorScene,
    status: EditorSourceStatus,
    modifier: Modifier = Modifier,
) {
    val colors = editorColors
    Column(
        modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 2.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            Box(
                Modifier
                    .size(31.dp)
                    .background(colors.panel2)
                    .border(1.dp, colors.accent.copy(alpha = 0.3f)),
                contentAlignment = Alignment.Center,
            ) {
                GlyphIcon(Glyph.GAUGE, colors.accent2, size = 16.dp)
            }
            Column {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Frame breakdown", color = colors.ink, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    Text(
                        when (status.mode) {
                            EditorSourceMode.DEMO -> "demo"
                            EditorSourceMode.SCENE -> "scene"
                            EditorSourceMode.LIVE -> "live"
                        },
                        color = if (status.mode == EditorSourceMode.DEMO) colors.warn else colors.accent,
                        fontSize = 6.5.sp,
                        modifier = Modifier
                            .border(1.dp, colors.warn.copy(alpha = 0.3f))
                            .padding(horizontal = 3.dp, vertical = 1.dp),
                    )
                }
                Text("no GPU timings attached", color = colors.faint, fontSize = 8.sp)
            }
        }
        if (status.mode == EditorSourceMode.LIVE) {
            SectionHeader("Live snapshot", status.detail)
            StatGrid(
                listOf(
                    "Sequence" to scene.stats.sequence,
                    "Tick" to scene.stats.tick,
                    "Phase" to scene.stats.phase,
                    "Ships" to scene.stats.ships,
                    "Bodies" to scene.stats.bodies,
                    "GPU frame" to scene.stats.frameMs,
                ),
            )
        }
        SectionHeader("Render passes", if (scene.demo) "static sample" else "not measured")
        listOf("Shadow CSM", "Depth prepass", "Opaque terrain", "Water", "Vegetation", "Post & fog").forEach { pass ->
            Row(
                Modifier.fillMaxWidth().padding(vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                StatusDot(colors.accent.copy(alpha = 0.5f))
                Text(pass, color = colors.muted, fontSize = 8.5.sp, modifier = Modifier.weight(1f))
                Text("—", color = colors.faint, fontFamily = FontFamily.Monospace, fontSize = 8.5.sp)
            }
        }
        SectionHeader("Frame budget", "16.6 ms target")
        BudgetBar("Frame total", "— / 16.6 ms", null)
        BudgetBar("VRAM", "— / 16 GB", null)
        Text(
            "Frame stats are not measured in this slice. The live editor will read them from the render bridge and show unknown values honestly.",
            color = colors.faint,
            fontSize = 7.5.sp,
            lineHeight = 11.sp,
            modifier = Modifier.padding(top = 8.dp, bottom = 16.dp),
        )
    }
}

@Composable
private fun BudgetBar(label: String, value: String, fraction: Float?) {
    val colors = editorColors
    Column(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, color = colors.muted, fontSize = 8.5.sp)
            Spacer(Modifier.weight(1f))
            Text(value, color = if (fraction != null) colors.ink else colors.faint, fontFamily = FontFamily.Monospace, fontSize = 8.5.sp)
        }
        Box(Modifier.fillMaxWidth().height(4.dp).background(colors.panel3).border(1.dp, colors.lineSoft)) {
            if (fraction != null) {
                Box(
                    Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(fraction)
                        .background(colors.accent),
                )
            }
        }
    }
}

@Composable
private fun InspectorFooter(state: EditorUiState, status: EditorSourceStatus) {
    val colors = editorColors
    ThinDivider()
    Row(
        Modifier
            .fillMaxWidth()
            .height(32.dp)
            .background(colors.panel)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            when {
                state.editable -> "Local demo changes: ${state.dirtyCount}"
                status.mode == EditorSourceMode.SCENE -> "Read-only scene document"
                else -> "Read-only live values"
            },
            color = colors.muted,
            fontSize = 8.sp,
            modifier = Modifier.testTag("dirty-state"),
        )
        Spacer(Modifier.weight(1f))
        if (state.editable) {
            TextButton(
                onClick = { state.resetDemoValues() },
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 0.dp, vertical = 0.dp),
                modifier = Modifier.semantics { contentDescription = "reset demo values" },
            ) {
                Text("Reset demo values", color = colors.accent, fontSize = 8.sp)
            }
        }
    }
}
