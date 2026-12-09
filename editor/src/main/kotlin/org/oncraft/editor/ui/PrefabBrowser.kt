package org.oncraft.editor.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.oncraft.editor.data.EditorSourceMode
import org.oncraft.editor.state.EditorUiState

/**
 * Prefab strip inside the bottom dock.
 *
 * The catalog is the bundled authoring prefab library. Selecting a prefab
 * seeds a deterministic instance id; Insert is one atomic undoable command in
 * the attached [org.oncraft.editor.edit.SceneEditSession]. In DEMO/LIVE or for
 * a read-only bundled scene the action is disabled and the reason is shown
 * verbatim.
 */
@Composable
fun PrefabBrowser(
    state: EditorUiState,
    sourceMode: EditorSourceMode,
    modifier: Modifier = Modifier,
) {
    val colors = editorColors
    val selected = state.selectedPrefab
    val blockedReason = state.prefabInsertBlockedReason
    val formIssues = state.prefabFormPlan.issues
    val instanceIssue = state.prefabFormPlan.issue("instance")
    Column(
        modifier
            .fillMaxWidth()
            .background(colors.panel)
            .testTag("prefab-browser"),
    ) {
        Row(
            Modifier.fillMaxWidth().height(25.dp).padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("PREFABS", color = colors.muted, fontSize = 7.sp, letterSpacing = 1.sp)
            Spacer(Modifier.width(7.dp))
            Text(
                "${state.prefabCatalog.size} bundled",
                color = colors.faint,
                fontFamily = FontFamily.Monospace,
                fontSize = 7.sp,
            )
            Spacer(Modifier.weight(1f))
            Text(
                when {
                    selected == null -> "no prefab library"
                    else -> "${selected.name} · ${selected.parameters.size} params · " +
                        "${selected.entities.size} entities · v${selected.version}"
                },
                color = if (selected != null) colors.accent2 else colors.faint,
                fontFamily = FontFamily.Monospace,
                fontSize = 7.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("prefab-selection"),
            )
        }
        Row(
            Modifier.fillMaxWidth().height(32.dp).padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            state.prefabCatalog.forEach { prefab ->
                val active = prefab.id == state.selectedPrefabId
                Box(
                    Modifier
                        .height(23.dp)
                        .testTag("prefab:${prefab.id}")
                        .selectable(
                            selected = active,
                            role = Role.Tab,
                            onClick = { state.choosePrefab(prefab.id) },
                        )
                        .semantics { contentDescription = "prefab:${prefab.id}" }
                        .background(if (active) colors.accentSoft else colors.panel2.copy(alpha = 0.5f))
                        .border(
                            1.dp,
                            if (active) colors.accent.copy(alpha = 0.6f) else colors.lineSoft,
                        )
                        .padding(horizontal = 7.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        prefab.name.ifBlank { prefab.id },
                        color = if (active) colors.accent2 else colors.muted,
                        fontSize = 8.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            Text("instance", color = colors.faint, fontSize = 7.sp)
            BasicTextField(
                value = state.prefabInstanceId,
                onValueChange = state::updatePrefabInstanceId,
                singleLine = true,
                textStyle = TextStyle(color = colors.ink, fontSize = 8.5.sp),
                cursorBrush = SolidColor(colors.accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { state.insertSelectedPrefab() }),
                modifier = Modifier
                    .width(150.dp)
                    .testTag("prefab-instance-id")
                    .semantics { contentDescription = "prefab instance id" },
                decorationBox = { inner ->
                    Box(
                        Modifier
                            .background(colors.panel3)
                            .border(1.dp, colors.lineSoft)
                            .padding(horizontal = 5.dp, vertical = 3.dp),
                    ) {
                        if (state.prefabInstanceId.isEmpty()) {
                            Text("instance-id", color = colors.faint, fontSize = 8.5.sp)
                        }
                        inner()
                    }
                },
            )
            Box(
                Modifier
                    .height(23.dp)
                    .testTag("prefab-reset")
                    .clickable(enabled = selected != null) { state.resetPrefabForm() }
                    .semantics { contentDescription = "reset prefab form" }
                    .border(1.dp, colors.lineSoft)
                    .padding(horizontal = 7.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    "Reset",
                    color = if (selected != null) colors.muted else colors.faint.copy(alpha = 0.6f),
                    fontSize = 8.sp,
                )
            }
            Box(
                Modifier
                    .height(23.dp)
                    .testTag("prefab-insert")
                    .clickable(enabled = state.prefabInsertEnabled) { state.insertSelectedPrefab() }
                    .semantics { contentDescription = "insert prefab" }
                    .background(
                        if (state.prefabInsertEnabled) {
                            colors.accentSoft.copy(alpha = 0.7f)
                        } else {
                            Color.Transparent
                        },
                    )
                    .border(
                        1.dp,
                        if (state.prefabInsertEnabled) {
                            colors.accent.copy(alpha = 0.55f)
                        } else {
                            colors.lineSoft
                        },
                    )
                    .padding(horizontal = 9.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    "Insert",
                    color = if (state.prefabInsertEnabled) {
                        colors.accent2
                    } else {
                        colors.faint.copy(alpha = 0.6f)
                    },
                    fontSize = 8.sp,
                )
            }
        }
        if (instanceIssue != null) {
            Row(
                Modifier.fillMaxWidth().height(15.dp).padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    instanceIssue,
                    color = colors.danger,
                    fontSize = 6.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("prefab-error:instance"),
                )
            }
        }
        if (selected != null && state.prefabForm != null) {
            ThinDivider()
            PrefabOverrideForm(state = state, enabled = blockedReason == null)
        }
        Row(
            Modifier.fillMaxWidth().height(17.dp).padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                blockedReason ?: when {
                    formIssues.isNotEmpty() ->
                        "fix ${formIssues.size} form issue(s) before insert"
                    sourceMode == EditorSourceMode.SCENE -> "insertion is one undoable command"
                    sourceMode == EditorSourceMode.DEMO -> "open a scene document to insert a prefab"
                    else -> "live snapshots are read-only"
                },
                color = if (blockedReason != null || formIssues.isNotEmpty()) {
                    colors.warn
                } else {
                    colors.faint
                },
                fontSize = 6.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("prefab-blocked-reason"),
            )
        }
    }
}
