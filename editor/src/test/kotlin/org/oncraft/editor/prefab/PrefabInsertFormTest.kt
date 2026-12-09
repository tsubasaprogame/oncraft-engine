package org.oncraft.editor.prefab

import org.junit.jupiter.api.Test
import org.oncraft.scene.model.SceneComponent
import org.oncraft.scene.model.SceneDocument
import org.oncraft.scene.model.SceneEntity
import org.oncraft.scene.model.ScenePropertyValue
import org.oncraft.scene.model.SceneVector3
import org.oncraft.scene.model.SceneValueType
import org.oncraft.scene.model.SceneValueType.BOOL
import org.oncraft.scene.model.SceneValueType.ENUM
import org.oncraft.scene.model.SceneValueType.FLOAT
import org.oncraft.scene.model.SceneValueType.INT
import org.oncraft.scene.model.SceneValueType.STRING
import org.oncraft.scene.model.SceneValueType.VECTOR3
import org.oncraft.scene.prefab.PrefabOverride
import org.oncraft.scene.prefab.ScenePrefab
import org.oncraft.scene.prefab.ScenePrefabBinding
import org.oncraft.scene.prefab.ScenePrefabEntity
import org.oncraft.scene.prefab.ScenePrefabParameter
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PrefabInsertFormTest {

    private fun prefab(): ScenePrefab = ScenePrefab(
        id = "typed",
        name = "Typed Prefab",
        rootEntityId = "root",
        parameters = listOf(
            ScenePrefabParameter(
                name = "speed",
                label = "Speed",
                type = FLOAT,
                defaultValue = ScenePropertyValue.float(2.0),
                min = 0.0,
                max = 10.0,
                step = 0.5,
            ),
            ScenePrefabParameter(
                name = "count",
                label = "Count",
                type = INT,
                defaultValue = ScenePropertyValue.integer(4),
                min = 1.0,
                max = 8.0,
            ),
            ScenePrefabParameter(
                name = "enabled",
                label = "Enabled",
                type = BOOL,
                defaultValue = ScenePropertyValue.boolean(true),
            ),
            ScenePrefabParameter(
                name = "label",
                label = "Label",
                type = STRING,
                defaultValue = ScenePropertyValue.string("hello"),
            ),
            ScenePrefabParameter(
                name = "mode",
                label = "Mode",
                type = ENUM,
                defaultValue = ScenePropertyValue.enumValue("fast"),
                enumValues = listOf("fast", "slow"),
            ),
            ScenePrefabParameter(
                name = "offset",
                label = "Offset",
                type = VECTOR3,
                defaultValue = ScenePropertyValue.vector(1.0, 2.0, 3.0),
            ),
        ),
        bindings = listOf(
            ScenePrefabBinding("speed", "root/light", "lighting", "sunIntensity"),
        ),
        entities = listOf(
            ScenePrefabEntity(id = "root", name = "Root"),
            ScenePrefabEntity(
                id = "root/light",
                name = "Light",
                parentId = "root",
                components = mapOf(
                    "lighting" to SceneComponent(
                        properties = mapOf(
                            "sunIntensity" to ScenePropertyValue.float(2.0),
                            "shadowResolution" to ScenePropertyValue.integer(2048),
                        ),
                    ),
                ),
            ),
        ),
    )

    private fun form(instanceId: String = "camp"): PrefabInsertForm =
        PrefabInsertForm.defaults(prefab(), instanceId)

    private fun target(property: String): PrefabOverrideTarget =
        PrefabInsertForm.exposedOverrideTargets(prefab())
            .single { it.propertyName == property }

    @Test
    fun `defaults follow typed parameters transform and override state`() {
        val form = form()

        assertEquals("camp", form.instanceId)
        assertEquals("2", form.parameterInput("speed").text)
        assertEquals("4", form.parameterInput("count").text)
        assertEquals("true", form.parameterInput("enabled").text)
        assertEquals("hello", form.parameterInput("label").text)
        assertEquals("fast", form.parameterInput("mode").text)
        assertEquals("1", form.parameterInput("offset").x)
        assertEquals("2", form.parameterInput("offset").y)
        assertEquals("3", form.parameterInput("offset").z)

        assertEquals("0", form.position.x)
        assertEquals("0", form.rotation.y)
        assertEquals("1", form.scale.z)
        assertTrue(form.overrides.isNotEmpty())
        assertTrue(form.overrides.values.none { it.enabled })
        assertEquals(
            setOf("sunIntensity", "shadowResolution"),
            PrefabInsertForm.exposedOverrideTargets(prefab()).map { it.propertyName }.toSet(),
        )
    }

    @Test
    fun `edited form maps parameters transform and component overrides into one spec`() {
        val form = form("camp-a")
            .withParameterText("speed", "7.5")
            .withParameterText("count", "6")
            .withParameterBoolean("enabled", false)
            .withParameterText("label", "north")
            .withParameterText("mode", "slow")
            .withParameterAxis("offset", "x", "1.5")
            .withParameterAxis("offset", "y", "-2")
            .withParameterAxis("offset", "z", "3")
            .withTransformAxis("position", "x", "10")
            .withTransformAxis("position", "y", "0")
            .withTransformAxis("position", "z", "-4")
            .withTransformAxis("rotation", "y", "90")
            .withTransformAxis("scale", "x", "2")
            .withTransformAxis("scale", "y", "2")
            .withTransformAxis("scale", "z", "2")
            .withOverrideEnabled(target("sunIntensity"), true)
            .withOverrideText(target("sunIntensity"), "5.5")
            .withOverrideEnabled(target("shadowResolution"), true)
            .withOverrideText(target("shadowResolution"), "4096")

        val plan = form.plan()
        assertTrue(plan.valid, plan.issues.joinToString { "${it.key}: ${it.message}" })
        val spec = plan.spec ?: error("expected a spec")

        assertEquals("camp-a", spec.instanceId)
        assertEquals(ScenePropertyValue.float(7.5), spec.parameterValues["speed"])
        assertEquals(ScenePropertyValue.integer(6), spec.parameterValues["count"])
        assertEquals(ScenePropertyValue.boolean(false), spec.parameterValues["enabled"])
        assertEquals(ScenePropertyValue.string("north"), spec.parameterValues["label"])
        assertEquals(ScenePropertyValue.enumValue("slow"), spec.parameterValues["mode"])
        assertEquals(ScenePropertyValue.vector(1.5, -2.0, 3.0), spec.parameterValues["offset"])

        assertEquals(SceneVector3(10.0, 0.0, -4.0), spec.transform.position)
        assertEquals(SceneVector3(0.0, 90.0, 0.0), spec.transform.rotation)
        assertEquals(SceneVector3(2.0, 2.0, 2.0), spec.transform.scale)

        assertEquals(2, spec.overrides.size)
        assertOverride(spec.overrides, "root/light", "lighting", "sunIntensity", ScenePropertyValue.float(5.5))
        assertOverride(
            spec.overrides,
            "root/light",
            "lighting",
            "shadowResolution",
            ScenePropertyValue.integer(4096),
        )
        assertEquals(ENUM, spec.parameterValues.getValue("mode").type)
    }

    @Test
    fun `defaults are omitted from the spec so prefab defaults still win`() {
        val plan = form().plan()

        assertTrue(plan.valid)
        assertEquals(emptyMap(), plan.spec?.parameterValues)
        assertEquals(emptyList(), plan.spec?.overrides)
    }

    @Test
    fun `validation reports blank duplicate range enum type and non finite input`() {
        assertEquals(
            "prefab instance id must not be blank",
            form("   ").plan().issue("instance"),
        )

        val document = SceneDocument(
            id = "scene",
            entities = listOf(SceneEntity(id = "camp/root")),
        )
        assertEquals(
            "instance id 'camp' would create existing 'camp/root'",
            form("camp").plan(document).issue("instance"),
        )

        assertEquals(
            "Speed must be <= 10",
            form().withParameterText("speed", "20").plan().issue("param:speed"),
        )
        assertEquals(
            "Count must be an integer",
            form().withParameterText("count", "4.5").plan().issue("param:count"),
        )
        assertEquals(
            "Mode must be one of fast, slow",
            form().withParameterText("mode", "warp").plan().issue("param:mode"),
        )
        assertEquals(
            "Offset.y must be a finite number",
            form().withParameterAxis("offset", "y", "NaN").plan().issue("param:offset"),
        )
        assertEquals(
            "position.z must be a finite number",
            form().withTransformAxis("position", "z", "Infinity").plan().issue("transform:position"),
        )

        val invalidOverride = form()
            .withOverrideEnabled(target("shadowResolution"), true)
            .withOverrideText(target("shadowResolution"), "999")
        assertEquals(
            "lighting.shadowResolution must be one of 512, 1024, 2048, 4096, 8192",
            invalidOverride.plan().issue("override:${target("shadowResolution").key}"),
        )
        assertNull(invalidOverride.plan().spec)
    }

    @Test
    fun `boolean enum and integer enum values are typed correctly`() {
        val plan = form()
            .withParameterBoolean("enabled", false)
            .withParameterText("mode", "slow")
            .plan()

        assertTrue(plan.valid, plan.issues.joinToString { "${it.key}: ${it.message}" })
        assertEquals(ScenePropertyValue.boolean(false), plan.spec?.parameterValues?.get("enabled"))
        assertEquals(ScenePropertyValue.enumValue("slow"), plan.spec?.parameterValues?.get("mode"))
        assertEquals(BOOL, plan.spec?.parameterValues?.get("enabled")?.type)
        assertEquals(INT, ScenePropertyValue.integer(1).type)
    }

    @Test
    fun `reset restores defaults and a new deterministic instance id`() {
        val form = form("camp-a")
            .withInstanceId("my-camp")
            .withParameterText("speed", "9.5")
            .withParameterText("mode", "slow")
            .withTransformAxis("position", "x", "42")
            .withOverrideEnabled(target("sunIntensity"), true)
            .withOverrideText(target("sunIntensity"), "8")
            .reset("camp-b")

        assertEquals("camp-b", form.instanceId)
        assertEquals("2", form.parameterInput("speed").text)
        assertEquals("fast", form.parameterInput("mode").text)
        assertEquals("0", form.position.x)
        assertTrue(form.overrides.values.none { it.enabled })
        assertTrue(form.plan().valid)
    }

    @Test
    fun `float formatting is stable and avoids exponent notation`() {
        assertEquals("26", PrefabInsertForm.formatNumber(26.0))
        assertEquals("0", PrefabInsertForm.formatNumber(0.0))
        assertEquals("0.1", PrefabInsertForm.formatNumber(0.1))
        assertEquals("3.2", PrefabInsertForm.formatNumber(3.2))
        assertEquals("0.00035", PrefabInsertForm.formatNumber(0.00035))
        assertEquals("-20", PrefabInsertForm.formatNumber(-20.0))
        assertEquals("0.0000001", PrefabInsertForm.formatNumber(1e-7))
    }

    private fun assertOverride(
        overrides: List<PrefabOverride>,
        entityId: String,
        componentId: String,
        property: String,
        value: ScenePropertyValue,
    ) {
        val override = overrides.single {
            it.entityId == entityId && it.componentId == componentId && it.propertyName == property
        }
        assertEquals(value, override.value)
    }
}
