package org.oncraft.editor.state

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.oncraft.editor.data.SceneDocumentMapper
import org.oncraft.editor.edit.SceneEditCommand
import org.oncraft.editor.edit.SceneEditOutcome
import org.oncraft.editor.edit.SceneEditSession
import org.oncraft.editor.edit.SceneSaveOutcome
import org.oncraft.editor.edit.TransformChannel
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
import org.oncraft.editor.prefab.PrefabInsertForm
import org.oncraft.editor.prefab.PrefabInsertPlan
import org.oncraft.editor.prefab.PrefabOverrideTarget
import org.oncraft.scene.model.ScenePropertyValue
import org.oncraft.scene.model.SceneVector3
import org.oncraft.scene.model.SceneIds
import org.oncraft.scene.prefab.PrefabIds
import org.oncraft.scene.prefab.ScenePrefab

/**
 * Observable UI state for the editor shell.
 *
 * This is deliberately local: nothing here writes gameplay, scene files or the
 * render bridge. Values are seeded from the read-only [EditorScene] snapshot;
 * overrides only live for the lifetime of the window and are counted as local
 * demo changes.
 */
class EditorUiState(
    initialScene: EditorScene,
    prefabs: List<ScenePrefab> = emptyList(),
) {

    /** Bundled prefab library; insertion still requires an editable document. */
    val prefabCatalog: List<ScenePrefab> = prefabs

    var scene by mutableStateOf(initialScene)
        private set

    /** Only demo snapshots are locally tweakable; live snapshots stay read-only. */
    val editable: Boolean get() = scene.demo

    var cameraMode by mutableStateOf(CameraMode.PERSPECTIVE)
        private set

    var inspectorTab by mutableStateOf(InspectorTab.PROPERTIES)
        private set

    var selectedNodeId by mutableStateOf(initialScene.node("terrain")?.id ?: initialScene.nodes.firstOrNull()?.id)
        private set

    var expandedNodeIds by mutableStateOf(
        setOf("world", "terrain", "entities", "bodies", "ships", "jumpPoints"),
    )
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

    /**
     * Copy-on-write SCENE editing. Null for DEMO and LIVE snapshots, both of
     * which stay local/read-only respectively.
     */
    var editSession by mutableStateOf<SceneEditSession?>(null)
        private set

    /** Last rejected edit or save message; cleared by a successful operation. */
    var editError by mutableStateOf<String?>(null)
        private set

    var selectedPrefabId by mutableStateOf(prefabs.firstOrNull()?.id)
        private set

    /**
     * Insert-time parameter/transform/override form for the selected prefab.
     * Immutable updates are published through this observable state.
     */
    var prefabForm by mutableStateOf(
        prefabs.firstOrNull()?.let { prefab ->
            PrefabInsertForm.defaults(prefab, prefabDefaultInstanceId(prefab))
        },
    )
        private set

    /**
     * Observable counter bumped whenever the immutable document snapshot is
     * remapped. Inspector composables read this value so a document-only change
     * (undo/redo/save) cannot be skipped as an unchanged parameter set.
     */
    var editRevision by mutableStateOf(0L)
        private set

    private var editMapper: SceneDocumentMapper? = null
    private var editSourceLabel: String = scene.file

    val console = mutableStateListOf(*scene.console.toTypedArray())

    private val numberOverrides = mutableStateMapOf<String, Float>()
    private val toggleOverrides = mutableStateMapOf<String, Boolean>()
    private val splatOverrides = mutableStateMapOf<String, Boolean>()
    private val nodeVisibility = mutableStateMapOf<String, Boolean>()

    val selectedNode: SceneNode? get() = selectedNodeId?.let(scene::node)

    val dirtyCount: Int get() = dirtyKeys.size

    /** True when the SCENE edit session has unsaved changes. */
    val sceneDirty: Boolean get() = editSession?.dirty == true

    /** Writable SCENE fields are editable only for a non-bundled document. */
    val sceneEditable: Boolean get() = editSession?.editable == true

    val canUndoEdit: Boolean get() = editSession?.canUndo == true

    val canRedoEdit: Boolean get() = editSession?.canRedo == true

    val canSaveScene: Boolean get() = editSession?.let { it.editable && it.saveEnabled && it.dirty } == true

    /** Explanation shown next to a disabled Save action. */
    val saveBlockedReason: String? get() = editSession?.saveBlockedReason

    val selectedPrefab: ScenePrefab?
        get() = prefabCatalog.firstOrNull { it.id == selectedPrefabId }

    /** Current instance id text; backed by [prefabForm]. */
    val prefabInstanceId: String
        get() = prefabForm?.instanceId.orEmpty()

    /** Parsed command input plus inline issues for the current document. */
    val prefabFormPlan: PrefabInsertPlan
        get() = prefabForm?.plan(editSession?.document)
            ?: PrefabInsertPlan(spec = null, issues = emptyList())

    /** Insert is enabled only when the source is editable and the form is valid. */
    val prefabInsertEnabled: Boolean
        get() = prefabInsertBlockedReason == null && prefabFormPlan.valid

    /**
     * Why the Insert action is disabled; null when a prefab can be inserted.
     * Mirrors the edit/save rules: DEMO has no document and bundled/read-only
     * scenes reject authoring changes.
     */
    val prefabInsertBlockedReason: String?
        get() = when {
            prefabCatalog.isEmpty() -> "no prefabs bundled with the editor"
            editSession == null -> "prefab insertion requires an editable scene document"
            !editSession!!.editable ->
                "read-only scene — prefab insertion follows the same rules as edits; " +
                    "open a writable scene file"
            else -> null
        }

    private val numberFields: List<NumberField>
        get() = buildList {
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

    private val toggleSettings: List<ToggleSetting>
        get() = buildList {
            addAll(scene.surface.values)
            add(scene.shadows.csm)
            add(scene.water.planarReflections)
            add(scene.vegetation.imposters)
            add(scene.atmosphere.volumetricFog)
        }

    /**
     * Replace the read-only snapshot while keeping the current selection when
     * possible. Live snapshots are authoritative, so local demo overrides are
     * dropped rather than allowed to mask fresh live values.
     */
    fun applyScene(next: EditorScene) {
        val systemChanged = next.id != scene.id
        scene = next
        if (next.node(selectedNodeId ?: "") == null) {
            selectedNodeId = next.node("terrain")?.id ?: next.nodes.firstOrNull()?.id
        }
        if (systemChanged) {
            expandedNodeIds = setOf("world", "terrain", "entities", "bodies", "ships", "jumpPoints")
        }
        if (!next.demo) resetAllLocalState()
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
        if (!editable) return
        val clamped = value.coerceIn(field.min, field.max)
        numberOverrides[field.key] = clamped
        markDirty(field.key)
    }

    fun setToggle(setting: ToggleSetting, value: Boolean) {
        if (!editable) return
        toggleOverrides[setting.key] = value
        markDirty(setting.key)
    }

    fun setSplatEnabled(layer: SplatLayer, value: Boolean) {
        if (!editable) return
        splatOverrides[layer.id] = value
        markDirty(layer.id)
    }

    fun setNodeVisible(node: SceneNode, value: Boolean) {
        editSession?.let { session ->
            if (session.editable) {
                applyEdit(session.execute(SceneEditCommand.SetEntityActive(node.id, value)))
            }
            return
        }
        if (!editable) return
        nodeVisibility[node.id] = value
        markDirty("visibility.${node.id}")
    }

    // === SCENE editing ===

    /**
     * Attach the immutable document session that backs SCENE mode. The session
     * owns the only mutable document state; this UI state mirrors it into the
     * read-only [EditorScene] snapshot the shell renders.
     */
    fun attachSceneEditSession(
        session: SceneEditSession,
        mapper: SceneDocumentMapper,
        sourceLabel: String,
    ) {
        editSession = session
        editMapper = mapper
        editSourceLabel = sourceLabel
        editError = null
        selectedPrefab?.let { prefabForm = PrefabInsertForm.defaults(it, prefabDefaultInstanceId(it)) }
        syncEditedScene()
    }

    fun setTransform(entityId: String, channel: TransformChannel, value: SceneVector3) {
        val session = editSession ?: return
        applyEdit(session.execute(SceneEditCommand.SetTransform(entityId, channel, value)))
    }

    fun setProperty(
        entityId: String,
        componentId: String,
        propertyName: String,
        value: ScenePropertyValue,
    ) {
        val session = editSession ?: return
        applyEdit(
            session.execute(
                SceneEditCommand.SetProperty(entityId, componentId, propertyName, value),
            ),
        )
    }

    fun renameEntity(entityId: String, name: String) {
        val session = editSession ?: return
        applyEdit(session.execute(SceneEditCommand.RenameEntity(entityId, name)))
    }

    fun setEntityActive(entityId: String, active: Boolean) {
        val session = editSession ?: return
        applyEdit(session.execute(SceneEditCommand.SetEntityActive(entityId, active)))
    }

    // === prefab insertion ===

    fun choosePrefab(prefabId: String) {
        val prefab = prefabCatalog.firstOrNull { it.id == prefabId } ?: return
        selectedPrefabId = prefab.id
        prefabForm = PrefabInsertForm.defaults(prefab, prefabDefaultInstanceId(prefab))
        editError = null
    }

    fun updatePrefabInstanceId(value: String) {
        prefabForm = prefabForm?.withInstanceId(value)
    }

    fun updatePrefabParameter(name: String, text: String) {
        prefabForm = prefabForm?.withParameterText(name, text)
    }

    fun setPrefabParameterBoolean(name: String, value: Boolean) {
        prefabForm = prefabForm?.withParameterBoolean(name, value)
    }

    fun updatePrefabParameterAxis(name: String, axis: String, text: String) {
        prefabForm = prefabForm?.withParameterAxis(name, axis, text)
    }

    fun updatePrefabTransform(channel: String, axis: String, text: String) {
        prefabForm = prefabForm?.withTransformAxis(channel, axis, text)
    }

    fun setPrefabOverrideEnabled(target: PrefabOverrideTarget, enabled: Boolean) {
        prefabForm = prefabForm?.withOverrideEnabled(target, enabled)
    }

    fun updatePrefabOverride(target: PrefabOverrideTarget, text: String) {
        prefabForm = prefabForm?.withOverrideText(target, text)
    }

    fun setPrefabOverrideBoolean(target: PrefabOverrideTarget, value: Boolean) {
        prefabForm = prefabForm?.withOverrideBoolean(target, value)
    }

    fun updatePrefabOverrideAxis(target: PrefabOverrideTarget, axis: String, text: String) {
        prefabForm = prefabForm?.withOverrideAxis(target, axis, text)
    }

    /** Restore parameter, transform and override inputs to prefab defaults. */
    fun resetPrefabForm() {
        val prefab = selectedPrefab ?: return
        prefabForm = PrefabInsertForm.defaults(prefab, prefabDefaultInstanceId(prefab))
        editError = null
    }

    /**
     * First deterministic instance id whose entity-id prefix is free.
     * No wall clock, random or document-order dependence.
     */
    fun prefabDefaultInstanceId(prefab: ScenePrefab): String {
        val document = editSession?.document
        if (document == null) return prefab.id
        var ordinal = 0
        while (true) {
            val candidate = SceneIds.deterministic(prefab.id, ordinal)
            val prefix = SceneIds.slug(candidate) + "/"
            if (document.entities.none { it.id.startsWith(prefix) }) return candidate
            ordinal += 1
        }
    }

    /**
     * Insert the selected prefab as one atomic command. The session owns
     * validation, undo/redo and dirty tracking; this method only mirrors the
     * result into the UI snapshot and console.
     */
    fun insertSelectedPrefab() {
        val session = editSession
        prefabInsertBlockedReason?.let { reason ->
            editError = reason
            return
        }
        if (session == null) {
            editError = "prefab insertion requires an editable scene document"
            return
        }
        val prefab = selectedPrefab
        if (prefab == null) {
            editError = "no prefab selected"
            return
        }
        val form = prefabForm
        if (form == null) {
            editError = "no prefab form is active"
            return
        }
        val plan = form.plan(session.document)
        if (!plan.valid) {
            editError = plan.issues.firstOrNull()?.message ?: "prefab form is invalid"
            return
        }
        val baseSpec = plan.spec ?: run {
            editError = "prefab form produced no instance spec"
            return
        }
        val instanceId = baseSpec.instanceId
        // Prefer the conventional `entities` folder so inserted props do not
        // become extra scene roots; fall back to the scene root when absent.
        val parentId = session.document.entity(ENTITIES_FOLDER_ID)?.id
        val nextOrder = (session.document.childrenOf(parentId).maxOfOrNull { it.order } ?: -1) + 1
        val spec = baseSpec.copy(parentId = parentId, order = nextOrder)
        when (val outcome = session.execute(SceneEditCommand.InsertPrefab(prefab, spec))) {
            is SceneEditOutcome.Applied -> {
                editError = null
                syncEditedScene()
                prefab.rootEntityId?.let { localRoot ->
                    val rootId = PrefabIds.entityId(instanceId, localRoot)
                    if (session.document.entity(rootId) != null) {
                        selectedNodeId = rootId
                        expandedNodeIds = expandedNodeIds + rootId
                    }
                }
                prefabForm = PrefabInsertForm.defaults(prefab, prefabDefaultInstanceId(prefab))
                appendConsole(
                    ConsoleLevel.INFO,
                    "prefab inserted — ${prefab.name.ifBlank { prefab.id }} · " +
                        "$instanceId · ${prefab.entities.size} entities · " +
                        "${baseSpec.parameterValues.size} params · " +
                        "${baseSpec.overrides.size} overrides",
                )
            }

            is SceneEditOutcome.Rejected -> editError = outcome.error.message
        }
    }

    fun undoEdit() {
        val session = editSession ?: return
        applyEdit(session.undo())
    }

    fun redoEdit() {
        val session = editSession ?: return
        applyEdit(session.redo())
    }

    fun revertScene() {
        val session = editSession ?: return
        applyEdit(session.revertAll())
    }

    fun saveScene() {
        val session = editSession ?: return
        when (val outcome = session.save()) {
            is SceneSaveOutcome.Saved -> {
                editError = null
                syncEditedScene()
                appendConsole(
                    ConsoleLevel.INFO,
                    "scene saved — ${outcome.path.fileName} · ${session.document.entities.size} entities",
                )
            }

            is SceneSaveOutcome.Failed -> editError = outcome.error.message
        }
    }

    /** Surface a local parse error (for example a non-numeric text field). */
    fun reportEditError(message: String) {
        editError = message
    }

    fun clearEditError() {
        editError = null
    }

    private fun applyEdit(outcome: SceneEditOutcome): SceneEditOutcome {
        when (outcome) {
            is SceneEditOutcome.Applied -> {
                editError = null
                syncEditedScene()
            }

            is SceneEditOutcome.Rejected -> editError = outcome.error.message
        }
        return outcome
    }

    private fun syncEditedScene() {
        val session = editSession ?: return
        val next = (editMapper ?: SceneDocumentMapper()).map(session.document, editSourceLabel)
        scene = next
        if (next.node(selectedNodeId ?: "") == null) {
            selectedNodeId = next.nodes.firstOrNull()?.id
        }
        editRevision = session.revision
    }

    fun resetDemoValues() {
        if (!editable || dirtyCount == 0) return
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

    companion object {
        /** Conventional scene folder the editor inserts prefabs into. */
        const val ENTITIES_FOLDER_ID: String = "entities"
    }
}
