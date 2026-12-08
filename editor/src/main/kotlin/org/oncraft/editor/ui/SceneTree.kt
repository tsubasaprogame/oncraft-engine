package org.oncraft.editor.ui

import androidx.compose.foundation.background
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.oncraft.editor.data.EditorConnectionState
import org.oncraft.editor.data.EditorSourceMode
import org.oncraft.editor.data.EditorSourceStatus
import org.oncraft.editor.model.EditorScene
import org.oncraft.editor.model.NodeKind
import org.oncraft.editor.model.SceneNode
import org.oncraft.editor.state.EditorUiState

@Composable
fun SceneTreePanel(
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
            .testTag("scene-tree"),
    ) {
        PanelHead("Scene tree", "${scene.totalNodes()} nodes")
        TreeFilter(state)
        val query = state.treeFilter.trim()
        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(top = 6.dp, bottom = 10.dp),
        ) {
            scene.nodes.forEach { node ->
                TreeNode(
                    node = node,
                    depth = 0,
                    query = query,
                    state = state,
                )
            }
        }
        Row(
            Modifier
                .fillMaxWidth()
                .height(26.dp)
                .background(colors.panel3)
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            StatusDot(
                when {
                    sourceStatus.mode == EditorSourceMode.DEMO -> colors.warn
                    sourceStatus.mode == EditorSourceMode.SCENE ->
                        if (sourceStatus.connection == EditorConnectionState.CONNECTED) {
                            colors.ok
                        } else {
                            colors.warn
                        }
                    scene.stats.sequence != null -> colors.ok
                    else -> colors.faint
                },
            )
            Text(
                when {
                    sourceStatus.mode == EditorSourceMode.DEMO ->
                        "Demo graph — FlightSession not connected"
                    sourceStatus.mode == EditorSourceMode.SCENE ->
                        "Scene document · ${scene.file} · ${scene.totalNodes()} nodes"
                    scene.stats.sequence != null ->
                        "Live render contract · seq ${scene.stats.sequence} · ${scene.totalNodes()} nodes"
                    else -> "No live snapshot — ${sourceStatus.detail}"
                },
                color = colors.faint,
                fontSize = 7.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("tree-source-status"),
            )
        }
    }
}

@Composable
private fun TreeFilter(state: EditorUiState) {
    val colors = editorColors
    Row(
        Modifier
            .fillMaxWidth()
            .height(30.dp)
            .background(colors.panel)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        GlyphIcon(Glyph.SEARCH, colors.faint, size = 11.dp)
        BasicTextField(
            value = state.treeFilter,
            onValueChange = state::filterTree,
            singleLine = true,
            textStyle = TextStyle(color = colors.ink, fontSize = 9.5.sp),
            cursorBrush = SolidColor(colors.accent),
            modifier = Modifier
                .weight(1f)
                .testTag("tree-filter")
                .semantics { contentDescription = "filter scene tree" },
            decorationBox = { inner ->
                Box {
                    if (state.treeFilter.isEmpty()) {
                        Text("Filter nodes…", color = Color(0xFF4D5D6D), fontSize = 9.5.sp)
                    }
                    inner()
                }
            },
        )
    }
    ThinDivider()
}

@Composable
private fun TreeNode(
    node: SceneNode,
    depth: Int,
    query: String,
    state: EditorUiState,
) {
    val colors = editorColors
    val matches = query.isEmpty() || node.name.contains(query, ignoreCase = true)
    val descendantMatches = query.isNotEmpty() && node.children.any { it.containsQuery(query) }
    if (!matches && !descendantMatches) return

    val expanded = query.isNotEmpty() || node.id in state.expandedNodeIds
    val selected = state.selectedNodeId == node.id
    val rowBackground = if (selected) {
        Brush.horizontalGradient(
            listOf(colors.accent.copy(alpha = 0.145f), colors.accent.copy(alpha = 0.015f))
        )
    } else {
        Brush.horizontalGradient(listOf(Color.Transparent, Color.Transparent))
    }
    Row(
        Modifier
            .fillMaxWidth()
            .height(25.dp)
            .background(rowBackground)
            .drawBehind {
                if (selected) {
                    drawRect(
                        color = colors.accent,
                        topLeft = androidx.compose.ui.geometry.Offset.Zero,
                        size = androidx.compose.ui.geometry.Size(2.dp.toPx(), size.height),
                    )
                }
            }
            .testTag("tree-node:${node.id}")
            .clickable { state.selectNode(node.id) }
            .padding(start = (5 + depth * 13).dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (node.children.isNotEmpty()) {
            Box(
                Modifier
                    .size(14.dp)
                    .clickable { state.toggleNodeExpanded(node.id) },
                contentAlignment = Alignment.Center,
            ) {
                GlyphIcon(
                    if (expanded) Glyph.CHEVRON_DOWN else Glyph.CHEVRON_RIGHT,
                    colors.faint,
                    size = 9.dp,
                )
            }
        } else {
            Spacer(Modifier.width(14.dp))
        }
        Box(Modifier.size(14.dp), contentAlignment = Alignment.Center) {
            GlyphIcon(nodeGlyph(node.kind), nodeTint(node.kind), size = 12.dp)
        }
        Text(
            node.name,
            color = if (selected) colors.ink else colors.muted,
            fontSize = 10.5.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            node.type,
            color = colors.faint,
            fontFamily = FontFamily.Monospace,
            fontSize = 7.5.sp,
            maxLines = 1,
        )
        val visibility = state.nodeVisible(node)
        if (visibility != null) {
            val visible = visibility
            Box(
                Modifier
                    .size(16.dp)
                    .clickable { state.setNodeVisible(node, !visible) }
                    .semantics { contentDescription = "visibility:${node.name}" },
                contentAlignment = Alignment.Center,
            ) {
                GlyphIcon(
                    Glyph.EYE,
                    if (visible) colors.faint else colors.faint.copy(alpha = 0.3f),
                    size = 11.dp,
                )
            }
        }
    }
    if (expanded) {
        node.children.forEach { child ->
            TreeNode(child, depth + 1, query, state)
        }
    }
}

private fun SceneNode.containsQuery(query: String): Boolean =
    name.contains(query, ignoreCase = true) || children.any { it.containsQuery(query) }

private fun nodeGlyph(kind: NodeKind): Glyph = when (kind) {
    NodeKind.SCENE -> Glyph.CUBE
    NodeKind.TERRAIN -> Glyph.TERRAIN
    NodeKind.WATER -> Glyph.WATER
    NodeKind.VEGETATION -> Glyph.TREE
    NodeKind.LIGHTING -> Glyph.SUN
    NodeKind.SKY -> Glyph.SKY
    NodeKind.FOLDER -> Glyph.FOLDER
    NodeKind.ENTITY -> Glyph.ENTITY
    NodeKind.DATA -> Glyph.LAYERS
}

@Composable
private fun nodeTint(kind: NodeKind): Color {
    val colors = editorColors
    return when (kind) {
        NodeKind.SCENE, NodeKind.TERRAIN -> colors.accent
        NodeKind.WATER -> Color(0xFF6FA9C9)
        NodeKind.VEGETATION -> Color(0xFF7FAE84)
        NodeKind.LIGHTING -> colors.warn
        NodeKind.SKY -> Color(0xFF9CB9CE)
        NodeKind.FOLDER -> colors.faint
        NodeKind.ENTITY -> Color(0xFF8FA6BF)
        NodeKind.DATA -> colors.faint
    }
}
