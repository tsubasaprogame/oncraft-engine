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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Text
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
import org.oncraft.editor.data.EditorSourceMode
import org.oncraft.editor.model.AssetCategory
import org.oncraft.editor.model.ConsoleLevel
import org.oncraft.editor.model.EditorAsset
import org.oncraft.editor.model.EditorScene
import org.oncraft.editor.state.EditorUiState

@Composable
fun BottomDock(
    scene: EditorScene,
    state: EditorUiState,
    sourceMode: EditorSourceMode,
    modifier: Modifier = Modifier,
) {
    val colors = editorColors
    Column(
        modifier
            .fillMaxWidth()
            .background(colors.panel)
            .testTag("bottom-dock"),
    ) {
        ThinDivider()
        DockBar(state = state, sourceMode = sourceMode)
        if (state.showDock) {
            ThinDivider()
            PrefabBrowser(state = state, sourceMode = sourceMode)
            ThinDivider()
            Row(Modifier.fillMaxWidth().height(176.dp)) {
                AssetBrowser(
                    scene = scene,
                    state = state,
                    sourceMode = sourceMode,
                    modifier = Modifier.weight(1.6f).fillMaxHeight(),
                )
                Box(Modifier.width(1.dp).fillMaxHeight().background(colors.lineSoft))
                ConsolePane(
                    state = state,
                    sourceMode = sourceMode,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                )
            }
        }
    }
}

@Composable
private fun DockBar(state: EditorUiState, sourceMode: EditorSourceMode) {
    val colors = editorColors
    Row(
        Modifier
            .fillMaxWidth()
            .height(29.dp)
            .background(colors.panel3)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("WORKSPACE", color = colors.faint, fontSize = 7.sp, letterSpacing = 1.sp)
        Spacer(Modifier.width(8.dp))
        Text(
            "assets & console · ${
                when (sourceMode) {
                    EditorSourceMode.DEMO -> "static prototype"
                    EditorSourceMode.SCENE -> "scene document"
                    EditorSourceMode.LIVE -> "not attached"
                }
            }",
            color = colors.muted,
            fontSize = 8.sp,
        )
        Spacer(Modifier.weight(1f))
        Box(
            Modifier
                .size(22.dp)
                .clickable { state.updateDock(!state.showDock) }
                .semantics {
                    contentDescription = if (state.showDock) "collapse dock" else "expand dock"
                },
            contentAlignment = Alignment.Center,
        ) {
            GlyphIcon(
                if (state.showDock) Glyph.CHEVRON_DOWN else Glyph.CHEVRON_RIGHT,
                colors.muted,
                size = 11.dp,
            )
        }
    }
}

@Composable
private fun AssetBrowser(
    scene: EditorScene,
    state: EditorUiState,
    sourceMode: EditorSourceMode,
    modifier: Modifier = Modifier,
) {
    val colors = editorColors
    val filtered = scene.assets.filter {
        state.assetCategory == AssetCategory.ALL || it.category == state.assetCategory
    }
    val selected = scene.assets.firstOrNull { it.id == state.selectedAssetId }
    Column(modifier) {
        Row(
            Modifier.fillMaxWidth().height(28.dp).padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("ASSET BROWSER", color = colors.muted, fontSize = 7.sp, letterSpacing = 1.sp)
            Spacer(Modifier.width(7.dp))
            Text(
                "${filtered.size} items",
                color = colors.faint,
                fontFamily = FontFamily.Monospace,
                fontSize = 7.5.sp,
            )
            Spacer(Modifier.weight(1f))
            Text(
                if (selected != null) "selected: ${selected.name}" else "no selection",
                color = if (selected != null) colors.accent2 else colors.faint,
                fontFamily = FontFamily.Monospace,
                fontSize = 7.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("asset-selection"),
            )
            Spacer(Modifier.width(8.dp))
            Row(
                Modifier
                    .clickable {
                        state.appendConsole(
                            ConsoleLevel.INFO,
                            "reveal folder is not wired — asset browser is demo/read-only",
                        )
                    }
                    .padding(horizontal = 3.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                GlyphIcon(Glyph.FOLDER, colors.muted, size = 10.dp)
                Text("Reveal", color = colors.muted, fontSize = 7.5.sp)
            }
        }
        Row(
            Modifier.fillMaxWidth().height(25.dp).padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            AssetCategory.entries.forEach { category ->
                val active = state.assetCategory == category
                Box(
                    Modifier
                        .selectable(
                            selected = active,
                            role = Role.Tab,
                            onClick = { state.filterAssets(category) },
                        )
                        .semantics { contentDescription = "asset-filter:${category.label}" }
                        .background(if (active) colors.accentSoft else Color.Transparent)
                        .border(1.dp, if (active) colors.accent.copy(alpha = 0.35f) else colors.lineSoft)
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Text(
                        category.label,
                        color = if (active) colors.accent2 else colors.faint,
                        fontSize = 7.5.sp,
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            Text(
                when (sourceMode) {
                    EditorSourceMode.DEMO -> "demo catalog"
                    EditorSourceMode.SCENE -> "scene document assets"
                    EditorSourceMode.LIVE -> "no live asset index"
                },
                color = colors.faint,
                fontSize = 6.5.sp,
            )
        }
        if (filtered.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text(
                    when {
                        sourceMode == EditorSourceMode.DEMO -> "No assets in this filter"
                        sourceMode == EditorSourceMode.SCENE -> "No assets in this scene document"
                        else -> "No live asset index attached"
                    },
                    color = colors.faint,
                    fontSize = 8.sp,
                )
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(190.dp),
                modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                items(filtered, key = { it.id }) { asset ->
                    AssetCard(
                        asset = asset,
                        selected = state.selectedAssetId == asset.id,
                        onClick = { state.selectAsset(asset.id) },
                    )
                }
            }
        }
    }
}

@Composable
private fun AssetCard(asset: EditorAsset, selected: Boolean, onClick: () -> Unit) {
    val colors = editorColors
    Row(
        Modifier
            .testTag("asset:${asset.id}")
            .selectable(selected = selected, role = Role.Button, onClick = onClick)
            .background(if (selected) colors.accentSoft.copy(alpha = 0.45f) else colors.panel2.copy(alpha = 0.5f))
            .border(
                1.dp,
                if (selected) colors.accent.copy(alpha = 0.7f) else colors.lineSoft,
            )
            .padding(horizontal = 5.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            Modifier
                .size(30.dp)
                .background(Color(asset.accent).copy(alpha = 0.5f))
                .border(1.dp, colors.line),
            contentAlignment = Alignment.Center,
        ) {
            GlyphIcon(assetGlyph(asset), colors.ink.copy(alpha = 0.8f), size = 14.dp)
        }
        Column(Modifier.weight(1f)) {
            Text(
                asset.name,
                color = colors.ink,
                fontFamily = FontFamily.Monospace,
                fontSize = 7.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                asset.meta,
                color = colors.faint,
                fontSize = 6.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private fun assetGlyph(asset: EditorAsset): Glyph = when (asset.category) {
    AssetCategory.TERRAIN -> Glyph.TERRAIN
    AssetCategory.NORMAL -> Glyph.LAYERS
    AssetCategory.FOLIAGE -> Glyph.TREE
    AssetCategory.MATERIAL -> if (asset.id.startsWith("water")) Glyph.WATER else Glyph.SKY
    AssetCategory.ALL -> Glyph.CUBE
}

@Composable
private fun ConsolePane(
    state: EditorUiState,
    sourceMode: EditorSourceMode,
    modifier: Modifier = Modifier,
) {
    val colors = editorColors
    val warn = state.console.count { it.level == ConsoleLevel.WARN }
    val error = state.console.count { it.level == ConsoleLevel.ERROR }
    Column(modifier) {
        Row(
            Modifier.fillMaxWidth().height(28.dp).padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("CONSOLE", color = colors.muted, fontSize = 7.sp, letterSpacing = 1.sp)
            Spacer(Modifier.width(7.dp))
            Text(
                "$warn warn · $error err",
                color = if (warn + error > 0) colors.warn else colors.faint,
                fontFamily = FontFamily.Monospace,
                fontSize = 7.5.sp,
            )
            Spacer(Modifier.weight(1f))
            Text(
                "Clear",
                color = colors.muted,
                fontSize = 7.5.sp,
                modifier = Modifier
                    .clickable { state.clearConsole() }
                    .padding(horizontal = 3.dp, vertical = 2.dp)
                    .semantics { contentDescription = "clear console" },
            )
        }
        if (state.console.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text("Console cleared — no engine logs attached", color = colors.faint, fontSize = 8.sp)
            }
        } else {
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth().padding(horizontal = 8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                items(state.console.size, key = { index -> index }) { index ->
                    val line = state.console[index]
                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text(line.time, color = colors.faint, fontFamily = FontFamily.Monospace, fontSize = 6.5.sp)
                        Text(
                            line.level.name.lowercase(),
                            color = consoleColor(line.level),
                            fontFamily = FontFamily.Monospace,
                            fontSize = 6.5.sp,
                            modifier = Modifier.width(30.dp),
                        )
                        Text(
                            line.message,
                            color = colors.muted,
                            fontSize = 7.sp,
                            lineHeight = 10.sp,
                        )
                    }
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().height(20.dp).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                when (sourceMode) {
                    EditorSourceMode.DEMO ->
                        "demo output — commands and engine logs are not wired"
                    EditorSourceMode.SCENE ->
                        "scene document output — read-only; no commands are sent"
                    EditorSourceMode.LIVE ->
                        "live output — connection and protocol events only; no commands are sent"
                },
                color = colors.faint,
                fontSize = 6.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun consoleColor(level: ConsoleLevel): Color = when (level) {
    ConsoleLevel.INFO -> editorColors.muted
    ConsoleLevel.WARN -> editorColors.warn
    ConsoleLevel.ERROR -> editorColors.danger
    ConsoleLevel.COOK -> editorColors.accent2
}
