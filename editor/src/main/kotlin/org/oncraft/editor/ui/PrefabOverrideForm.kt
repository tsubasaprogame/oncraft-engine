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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.oncraft.editor.prefab.PrefabInsertForm
import org.oncraft.editor.prefab.PrefabOverrideTarget
import org.oncraft.editor.state.EditorUiState
import org.oncraft.scene.model.SceneValueType
import org.oncraft.scene.prefab.ScenePrefabParameter
import org.oncraft.scene.reflection.ScenePropertyDescriptor

/**
 * Insert-time authoring surface above the prefab strip.
 *
 * The form never owns a document. Every edit updates [EditorUiState.prefabForm];
 * Insert builds one [org.oncraft.scene.prefab.PrefabInstanceSpec] and executes
 * exactly one undoable `InsertPrefab` command. Read-only DEMO/LIVE or bundled
 * scenes keep the fields visible but disabled, with the reason in the strip.
 */
@Composable
fun PrefabOverrideForm(
    state: EditorUiState,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = editorColors
    val form = state.prefabForm ?: return
    val plan = state.prefabFormPlan
    Row(
        modifier
            .fillMaxWidth()
            .height(150.dp)
            .background(colors.panel2.copy(alpha = 0.22f))
            .testTag("prefab-form"),
    ) {
        FormColumn(
            title = "PARAMETERS",
            meta = "${form.parameters.size} typed",
            modifier = Modifier.weight(1.15f),
        ) {
            form.prefab.canonical().parameters.forEach { parameter ->
                ParameterField(state, form, parameter, enabled)
            }
            if (form.prefab.parameters.isEmpty()) {
                EmptyHint("prefab has no parameters")
            }
        }
        FormDivider()
        FormColumn(
            title = "ROOT TRANSFORM",
            meta = "insertion offset",
            modifier = Modifier.weight(0.95f),
        ) {
            listOf("position", "rotation", "scale").forEach { channel ->
                TransformField(state, form, channel, enabled)
            }
        }
        FormDivider()
        FormColumn(
            title = "COMPONENT OVERRIDES",
            meta = "${form.overrides.values.count { it.enabled }}/${form.overrides.size} on",
            modifier = Modifier.weight(1.35f),
        ) {
            if (form.overrides.isEmpty()) {
                EmptyHint("no writable properties exposed")
            }
            form.overrides.values.forEach { input ->
                val field = form.overrideFields[input.target] ?: return@forEach
                OverrideField(state, form, input.target, field, enabled)
            }
        }
    }
}

@Composable
private fun FormColumn(
    title: String,
    meta: String,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val colors = editorColors
    Column(
        modifier
            .fillMaxHeight()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        Row(Modifier.fillMaxWidth().height(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, color = colors.muted, fontSize = 6.5.sp, letterSpacing = 0.8.sp)
            Spacer(Modifier.weight(1f))
            Text(meta, color = colors.faint, fontSize = 6.sp, fontFamily = FontFamily.Monospace)
        }
        ThinDivider()
        Spacer(Modifier.height(2.dp))
        content()
    }
}

@Composable
private fun FormDivider() {
    Box(Modifier.width(1.dp).fillMaxHeight().background(editorColors.lineSoft))
}

@Composable
private fun EmptyHint(text: String) {
    Text(text, color = editorColors.faint, fontSize = 7.sp, modifier = Modifier.padding(top = 4.dp))
}

// === parameters ===

@Composable
private fun ParameterField(
    state: EditorUiState,
    form: PrefabInsertForm,
    parameter: ScenePrefabParameter,
    enabled: Boolean,
) {
    val colors = editorColors
    val input = form.parameterInput(parameter.name)
    val tag = "prefab-param:${parameter.name}"
    val issue = state.prefabFormPlan.issue("param:${parameter.name}")
    Column(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                parameter.label.ifBlank { parameter.name },
                color = if (enabled) colors.ink else colors.muted,
                fontSize = 8.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                parameterHint(parameter),
                color = colors.faint,
                fontSize = 6.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(1.dp))
        when {
            parameter.type == SceneValueType.ASSET -> Text(
                "ASSET parameter — edit in the prefab file",
                color = colors.faint,
                fontSize = 6.5.sp,
            )

            parameter.type == SceneValueType.BOOL -> BooleanField(
                value = input.text == "true",
                enabled = enabled,
                tag = tag,
                onValueChange = { state.setPrefabParameterBoolean(parameter.name, it) },
            )

            parameter.enumValues.isNotEmpty() -> EnumField(
                value = input.text,
                options = parameter.enumValues,
                enabled = enabled,
                tag = tag,
                onSelect = { state.updatePrefabParameter(parameter.name, it) },
            )

            parameter.type == SceneValueType.VECTOR3 -> VectorField(
                value = input,
                enabled = enabled,
                tag = tag,
                onAxisChange = { axis, text ->
                    state.updatePrefabParameterAxis(parameter.name, axis, text)
                },
            )

            else -> FormTextField(
                value = input.text,
                enabled = enabled,
                tag = tag,
                description = "prefab parameter ${parameter.name}",
                onValueChange = { state.updatePrefabParameter(parameter.name, it) },
            )
        }
        IssueLine(issue, "prefab-error:param:${parameter.name}")
    }
}

private fun parameterHint(parameter: ScenePrefabParameter): String {
    val parts = mutableListOf(parameter.type.name.lowercase())
    if (parameter.enumValues.isNotEmpty()) {
        parts += "${parameter.enumValues.size} values"
    } else if (parameter.min != null || parameter.max != null) {
        val min = parameter.min?.let(PrefabInsertForm::formatNumber) ?: "−∞"
        val max = parameter.max?.let(PrefabInsertForm::formatNumber) ?: "+∞"
        parts += "$min..$max"
    }
    parameter.step?.let { parts += "step ${PrefabInsertForm.formatNumber(it)}" }
    return parts.joinToString(" · ")
}

// === root transform ===

@Composable
private fun TransformField(
    state: EditorUiState,
    form: PrefabInsertForm,
    channel: String,
    enabled: Boolean,
) {
    val colors = editorColors
    val input = form.transformInput(channel)
    val issue = state.prefabFormPlan.issue("transform:$channel")
    Column(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Text(channel.replaceFirstChar { it.uppercase() }, color = colors.muted, fontSize = 7.5.sp)
        Spacer(Modifier.height(1.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            listOf("x", "y", "z").forEach { axis ->
                Column(Modifier.weight(1f)) {
                    Text(axis.uppercase(), color = colors.faint, fontSize = 5.5.sp)
                    FormTextField(
                        value = input.axis(axis),
                        enabled = enabled,
                        tag = "prefab-transform:$channel.$axis",
                        description = "prefab transform $channel.$axis",
                        onValueChange = { state.updatePrefabTransform(channel, axis, it) },
                    )
                }
            }
        }
        IssueLine(issue, "prefab-error:transform:$channel")
    }
}

// === component overrides ===

@Composable
private fun OverrideField(
    state: EditorUiState,
    form: PrefabInsertForm,
    target: PrefabOverrideTarget,
    field: ScenePropertyDescriptor,
    enabled: Boolean,
) {
    val colors = editorColors
    val input = form.overrideInput(target)
    val tag = "prefab-override:${target.key}"
    val issue = state.prefabFormPlan.issue("override:${target.key}")
    Column(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(17.dp)
                .clickable(enabled = enabled) {
                    state.setPrefabOverrideEnabled(target, !input.enabled)
                }
                .testTag("$tag:enabled")
                .semantics { contentDescription = "override ${target.key}" },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Box(
                Modifier
                    .width(22.dp)
                    .height(13.dp)
                    .background(
                        if (input.enabled) colors.accentSoft.copy(alpha = 0.7f) else colors.panel3,
                    )
                    .border(
                        1.dp,
                        if (input.enabled) colors.accent.copy(alpha = 0.6f) else colors.lineSoft,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    if (input.enabled) "on" else "off",
                    color = if (input.enabled) colors.accent2 else colors.faint,
                    fontSize = 5.5.sp,
                    fontFamily = FontFamily.Monospace,
                )
            }
            Column(Modifier.weight(1f)) {
                Text(
                    "${target.componentId}.${target.propertyName}",
                    color = if (input.enabled) colors.ink else colors.muted,
                    fontSize = 7.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "${target.entityId} · ${target.componentId} · ${field.type.name.lowercase()}",
                    color = colors.faint,
                    fontSize = 5.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (input.enabled) {
            Spacer(Modifier.height(1.dp))
            when {
                field.type == SceneValueType.BOOL -> BooleanField(
                    value = input.value.text == "true",
                    enabled = enabled,
                    tag = tag,
                    onValueChange = { state.setPrefabOverrideBoolean(target, it) },
                )

                field.enumValues.isNotEmpty() -> EnumField(
                    value = input.value.text,
                    options = field.enumValues,
                    enabled = enabled,
                    tag = tag,
                    onSelect = { state.updatePrefabOverride(target, it) },
                )

                field.type == SceneValueType.VECTOR3 -> VectorField(
                    value = input.value,
                    enabled = enabled,
                    tag = tag,
                    onAxisChange = { axis, text -> state.updatePrefabOverrideAxis(target, axis, text) },
                )

                field.type == SceneValueType.ASSET -> Text(
                    "ASSET value — not editable here",
                    color = colors.faint,
                    fontSize = 6.5.sp,
                )

                else -> FormTextField(
                    value = input.value.text,
                    enabled = enabled,
                    tag = tag,
                    description = "override ${target.key}",
                    onValueChange = { state.updatePrefabOverride(target, it) },
                )
            }
        }
        IssueLine(issue, "prefab-error:override:${target.key}")
    }
}

// === field primitives ===

@Composable
private fun VectorField(
    value: org.oncraft.editor.prefab.PrefabValueInput,
    enabled: Boolean,
    tag: String,
    onAxisChange: (String, String) -> Unit,
) {
    val colors = editorColors
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        listOf("x", "y", "z").forEach { axis ->
            Column(Modifier.weight(1f)) {
                Text(axis.uppercase(), color = colors.faint, fontSize = 5.5.sp)
                FormTextField(
                    value = value.axis(axis),
                    enabled = enabled,
                    tag = "$tag.$axis",
                    description = "$tag.$axis",
                    onValueChange = { onAxisChange(axis, it) },
                )
            }
        }
    }
}

@Composable
private fun BooleanField(
    value: Boolean,
    enabled: Boolean,
    tag: String,
    onValueChange: (Boolean) -> Unit,
) {
    val colors = editorColors
    Box(
        Modifier
            .width(58.dp)
            .height(18.dp)
            .clickable(enabled = enabled) { onValueChange(!value) }
            .testTag(tag)
            .semantics { contentDescription = tag }
            .background(if (value) colors.accentSoft.copy(alpha = 0.45f) else colors.panel3)
            .border(1.dp, if (value) colors.accent.copy(alpha = 0.5f) else colors.lineSoft)
            .padding(horizontal = 5.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            if (value) "true" else "false",
            color = if (value) colors.accent2 else colors.muted,
            fontFamily = FontFamily.Monospace,
            fontSize = 7.5.sp,
        )
    }
}

@Composable
private fun EnumField(
    value: String,
    options: List<String>,
    enabled: Boolean,
    tag: String,
    onSelect: (String) -> Unit,
) {
    val colors = editorColors
    var open by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier
                .fillMaxWidth()
                .height(18.dp)
                .clickable(enabled = enabled && options.isNotEmpty()) { open = true }
                .testTag(tag)
                .semantics { contentDescription = tag }
                .background(colors.panel3)
                .border(1.dp, colors.lineSoft)
                .padding(horizontal = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                value.ifBlank { "—" },
                color = if (enabled) colors.ink else colors.muted,
                fontFamily = FontFamily.Monospace,
                fontSize = 7.5.sp,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            GlyphIcon(Glyph.CHEVRON_DOWN, colors.faint, size = 7.dp)
        }
        DropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
            modifier = Modifier.background(colors.panel),
        ) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(option, color = colors.ink, fontSize = 8.sp) },
                    onClick = {
                        open = false
                        onSelect(option)
                    },
                    modifier = Modifier.testTag("$tag:option:$option"),
                )
            }
        }
    }
}

@Composable
private fun FormTextField(
    value: String,
    enabled: Boolean,
    tag: String,
    description: String,
    onValueChange: (String) -> Unit,
) {
    val colors = editorColors
    BasicTextField(
        value = value,
        onValueChange = { if (enabled) onValueChange(it) },
        enabled = enabled,
        singleLine = true,
        textStyle = TextStyle(
            color = if (enabled) colors.ink else colors.muted,
            fontSize = 7.5.sp,
            fontFamily = FontFamily.Monospace,
        ),
        cursorBrush = SolidColor(colors.accent),
        modifier = Modifier
            .fillMaxWidth()
            .testTag(tag)
            .semantics { contentDescription = description },
        decorationBox = { inner ->
            Box(
                Modifier
                    .height(18.dp)
                    .background(colors.panel3)
                    .border(1.dp, colors.lineSoft)
                    .padding(horizontal = 4.dp, vertical = 2.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (value.isEmpty()) {
                    Text("—", color = colors.faint, fontSize = 7.5.sp)
                }
                inner()
            }
        },
    )
}

@Composable
private fun IssueLine(message: String?, tag: String) {
    if (message == null) return
    Text(
        message,
        color = editorColors.danger,
        fontSize = 6.sp,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.testTag(tag),
    )
}
