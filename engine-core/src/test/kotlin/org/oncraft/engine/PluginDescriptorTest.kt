package org.oncraft.engine

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class PluginDescriptorTest {

    private class LegacyPlugin(override val id: String) : EnginePlugin {
        var installed = false

        override fun install(context: EngineContext) {
            installed = true
        }
    }

    private class Service(val name: String)

    @Test
    fun `descriptor exposes optional metadata`() {
        val app = EngineApp.builder()
            .addPlugin(TestPlugin("base"))
            .addPlugin(
                TestPlugin(
                    id = "feature",
                    dependencies = setOf("base"),
                    version = "1.2.0",
                    description = "Adds a feature",
                    features = setOf("render", "ui"),
                ),
            )
            .build()

        val descriptor = app.installedPluginDescriptors.single { it.id == "feature" }

        assertEquals("1.2.0", descriptor.version)
        assertEquals("Adds a feature", descriptor.description)
        assertEquals(setOf("render", "ui"), descriptor.features)
        assertEquals(setOf("base"), descriptor.dependencies)
    }

    @Test
    fun `legacy plugin with only id and install keeps working`() {
        val legacy = LegacyPlugin("legacy")

        val app = EngineApp.builder().addPlugin(legacy).build()

        assertTrue(legacy.installed)
        val descriptor = app.installedPluginDescriptors.single()
        assertEquals("legacy", descriptor.id)
        assertEquals("", descriptor.version)
        assertEquals("", descriptor.description)
        assertTrue(descriptor.features.isEmpty())
        assertTrue(descriptor.dependencies.isEmpty())
    }

    @Test
    fun `blank feature tag is rejected`() {
        val error = assertFailsWith<EngineConfigurationException> {
            EngineApp.builder()
                .addPlugin(
                    TestPlugin("bad", features = setOf("ok", "   ")),
                )
                .build()
        }

        assertContains(error.message.orEmpty(), "blank feature")
        assertContains(error.message.orEmpty(), "bad")
    }

    @Test
    fun `installed descriptor order is deterministic with lexical tie break`() {
        val app = EngineApp.builder()
            .addPlugin(TestPlugin("beta"))
            .addPlugin(TestPlugin("alpha"))
            .addPlugin(TestPlugin("gamma", setOf("alpha", "beta")))
            .build()

        assertEquals(
            listOf("alpha", "beta", "gamma"),
            app.installedPluginDescriptors.map { it.id },
        )
    }

    @Test
    fun `diagnostics expose descriptors systems by phase and services`() {
        val app = EngineApp.builder()
            .addPlugin(
                TestPlugin(
                    id = "core",
                    version = "1.0",
                    features = setOf("core"),
                ) { context ->
                    context.provide(Service("svc"))
                    context.addSystem(Phase.Simulation, 5, "simulate") {}
                    context.addSuspendSystem(Phase.Command, 1, "commands") {}
                },
            )
            .build()

        val diagnostics = app.diagnostics()

        assertEquals(listOf("core"), diagnostics.plugins.map { it.id })
        assertEquals("1.0", diagnostics.plugins.single().version)
        assertEquals(
            listOf("commands"),
            diagnostics.systemsByPhase.getValue(Phase.Command).map { it.id },
        )
        assertTrue(diagnostics.systemsByPhase.getValue(Phase.Command).single().suspending)
        assertEquals(
            listOf("simulate"),
            diagnostics.systemsByPhase.getValue(Phase.Simulation).map { it.id },
        )
        assertTrue(diagnostics.systemsByPhase.getValue(Phase.Startup).isEmpty())
        assertEquals(
            listOf(ServiceKey.of<Service>().toString()),
            diagnostics.services,
        )

        val text = diagnostics.toText()
        assertContains(text, "core")
        assertContains(text, "simulate")
        assertContains(text, "commands")
        assertContains(text, "services: 1")
    }

    @Test
    fun `descriptor snapshots metadata sets`() {
        val features = linkedSetOf("a")
        val plugin = TestPlugin("mutable", features = features)

        val app = EngineApp.builder().addPlugin(plugin).build()
        features += "b"

        assertEquals(setOf("a"), app.installedPluginDescriptors.single().features)
    }
}
