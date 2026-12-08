package org.oncraft.editor.state

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.oncraft.editor.model.AssetCategory
import org.oncraft.editor.model.BuildState
import org.oncraft.editor.model.CameraMode
import org.oncraft.editor.model.ConsoleLevel
import org.oncraft.editor.model.ConsoleLine
import org.oncraft.editor.model.EditorScene
import org.oncraft.editor.model.InspectorTab
import org.oncraft.editor.model.NumberField
import org.oncraft.editor.model.SceneNode
import org.oncraft.editor.model.SplatLayer
import org.oncraft.editor.model.ToggleSetting
import org.oncraft.editor.model.TransportState
import org.oncraft.editor.model.ViewportTool

/**
 * Observable UI state for the editor shell.
 *
 * This is deliberately local: nothing here writes gameplay, scene files or the
 * render bridge. Values are seeded from the read-only [EditorScene] snapshot;
 * overrides only live for the lifetime of the window and are counted as local
 * demo changes.
 */
class EditorUiState(val scene: EditorScene) {

    var cameraMode by mutableStateOf(CameraMode.PERSPECTIVE)
        private set

    var inspectorTab by mutableStateOf(InspectorTab.PROPERTIES)
        private set

    var selectedNodeId by mutableStateOf(scene.node("terrain")?.id ?: scene.nodes.firstOrNull()?.id)
        private set

    var expandedNodeIds by mutableStateOf(setOf("world", "terrain", "entities"))
        private set

    var treeFilter by mutableStateOf("")
        private set

    var selectedAssetId by mutableStateOf<String?>(null)
        private set

    var assetCategory by mutableStateOf(AssetCategory.ALL)
        private set

    var transport by mutableStateOf(TransportState.PLAY)
        private set

    var buildState by mutableStateOf(BuildState.IDLE)
        private set

    var showDock by mutableStateOf(true)
        private set

    var gridOverlay by mutableStateOf(true)
        private set

    var gizmoOverlay by mutableStateOf(true)
        private set

    var statsOverlay by mutableStateOf(true)
        private set

    var activeTool by mutableStateOf(ViewportTool.SELECT)
        private set

    var dirtyKeys by mutableStateOf<Set<String>>(emptySet())
        private set

    val console = mutableStateListOf(*scene.console.toTypedArray())

    private val numberOverrides = mutableStateMapOf<String, Float>()
    private val toggleOverrides = mutableStateMapOf<String, Boolean>()
    private val splatOverrides = mutableStateMapOf<String, Boolean>()
    private val nodeVisibility = mutableStateMapOf<String, Boolean>()

    val selectedNode: SceneNode? get() = selectedNodeId?.let(scene::node)

    val dirtyCount: Int get() = dirtyKeys.size

    private val numberFields: List<NumberField> = buildList {
        add(scene.terrain.lodDistance)
        add(scene.terrain.chunkBudget)
        add(scene.shadows.cascadeDistance)
        add(scene.water.level)
        add(scene.water.waveScale)
        add(scene.vegetation.density)
        add(scene.vegetation.lod)
        add(scene.vegetation.wind)
        add(scene.atmosphere.fogDensity)
        add(scene.atmosphere.fogHeight)
        add(scene.atmosphere.sunAzimuth)
        add(scene.atmosphere.exposure)
    }

    private val toggleSettings: List<ToggleSetting> = buildList {
        addAll(scene.surface.values)
        add(scene.shadows.csm)
        add(scene.water.planarReflections)
        add(scene.vegetation.imposters)
        add(scene.atmosphere.volumetricFog)
    }

    fun numberValue(field: NumberField): Float? = numberOverrides[field.key] ?: field.value

    fun toggleValue(setting: ToggleSetting): Boolean? =
        toggleOverrides[setting.key] ?: setting.value

    fun splatEnabled(layer: SplatLayer): Boolean? =
        splatOverrides[layer.id] ?: layer.enabled

    fun nodeVisible(node: SceneNode): Boolean? =
        nodeVisibility[node.id] ?: node.visible

    fun setCamera(mode: CameraMode) {
        cameraMode = mode
    }

    fun chooseInspectorTab(tab: InspectorTab) {
        inspectorTab = tab
    }

    fun selectNode(nodeId: String) {
        if (scene.node(nodeId) != null) selectedNodeId = nodeId
    }

    fun toggleNodeExpanded(nodeId: String) {
        expandedNodeIds = if (nodeId in expandedNodeIds) {
            expandedNodeIds - nodeId
        } else {
            expandedNodeIds + nodeId
        }
    }

    fun filterTree(value: String) {
        treeFilter = value
    }

    fun selectAsset(assetId: String) {
        selectedAssetId = assetId
        appendConsole(ConsoleLevel.INFO, "asset selected — $assetId (demo, read-only)")
    }

    fun filterAssets(category: AssetCategory) {
        assetCategory = category
    }

    fun chooseTransport(state: TransportState) {
        transport = state
        appendConsole(ConsoleLevel.INFO, "transport ${state.name.lowercase()} — demo only, no tick is started")
    }

    fun buildAndCook() {
        buildState = BuildState.COOKING
        appendConsole(ConsoleLevel.COOK, "build & cook is not wired — demo button, no assets written")
    }

    fun updateDock(value: Boolean) {
        showDock = value
    }

    fun updateGridOverlay(value: Boolean) {
        gridOverlay = value
    }

    fun updateGizmoOverlay(value: Boolean) {
        gizmoOverlay = value
    }

    fun updateStatsOverlay(value: Boolean) {
        statsOverlay = value
    }

    fun setTool(tool: ViewportTool) {
        activeTool = tool
    }

    fun setNumber(field: NumberField, value: Float) {
        val clamped = value.coerceIn(field.min, field.max)
        numberOverrides[field.key] = clamped
        markDirty(field.key)
    }

    fun setToggle(setting: ToggleSetting, value: Boolean) {
        toggleOverrides[setting.key] = value
        markDirty(setting.key)
    }

    fun setSplatEnabled(layer: SplatLayer, value: Boolean) {
        splatOverrides[layer.id] = value
        markDirty(layer.id)
    }

    fun setNodeVisible(node: SceneNode, value: Boolean) {
        nodeVisibility[node.id] = value
        markDirty("visibility.${node.id}")
    }

    fun resetDemoValues() {
        if (dirtyCount == 0) return
        numberOverrides.clear()
        toggleOverrides.clear()
        splatOverrides.clear()
        nodeVisibility.clear()
        dirtyKeys = emptySet()
        appendConsole(ConsoleLevel.INFO, "demo values reset")
    }

    fun clearConsole() {
        console.clear()
    }

    fun appendConsole(level: ConsoleLevel, message: String) {
        console += ConsoleLine("—", level, message)
    }

    private fun markDirty(key: String) {
        val wasDirty = key in dirtyKeys
        dirtyKeys = dirtyKeys + key
        if (!wasDirty) appendConsole(ConsoleLevel.INFO, "demo value changed — $key")
    }

    /** Reset helper for tests and for a future live re-seed. */
    fun resetAllLocalState() {
        numberOverrides.clear()
        toggleOverrides.clear()
        splatOverrides.clear()
        nodeVisibility.clear()
        dirtyKeys = emptySet()
    }
}
