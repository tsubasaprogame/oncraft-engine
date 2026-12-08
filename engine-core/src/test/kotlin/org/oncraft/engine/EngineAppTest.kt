package org.oncraft.engine

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class EngineAppTest {

    @Test
    fun `installs plugins in dependency order`() {
        val installed = mutableListOf<String>()

        val app = EngineApp.builder()
            .addPlugin(TestPlugin("render", setOf("assets", "world")) { installed += "render" })
            .addPlugin(TestPlugin("world") { installed += "world" })
            .addPlugin(TestPlugin("assets") { installed += "assets" })
            .build()

        assertEquals(listOf("assets", "world", "render"), installed)
        assertEquals(
            listOf("assets", "world", "render"),
            app.installedPlugins.map { it.id },
        )
    }

    @Test
    fun `missing dependency fails before install`() {
        var installed = false
        val plugin = TestPlugin("broken", setOf("missing")) { installed = true }

        val error = assertFailsWith<EngineConfigurationException> {
            EngineApp.builder().addPlugin(plugin).build()
        }

        assertContains(error.message.orEmpty(), "broken")
        assertContains(error.message.orEmpty(), "missing")
        assertEquals(false, installed)
    }

    @Test
    fun `dependency cycle is rejected`() {
        val error = assertFailsWith<EngineConfigurationException> {
            EngineApp.builder()
                .addPlugin(TestPlugin("a", setOf("b")))
                .addPlugin(TestPlugin("b", setOf("c")))
                .addPlugin(TestPlugin("c", setOf("a")))
                .build()
        }

        assertContains(error.message.orEmpty(), "cycle")
    }

    @Test
    fun `duplicate root plugin is rejected`() {
        val error = assertFailsWith<EngineConfigurationException> {
            EngineApp.builder()
                .addPlugin(TestPlugin("same"))
                .addPlugin(TestPlugin("same"))
        }

        assertContains(error.message.orEmpty(), "same")
    }

    @Test
    fun `plugin added during install cannot duplicate an id`() {
        val root = TestPlugin("root") {
            it.addPlugin(TestPlugin("child"))
        }

        val error = assertFailsWith<EngineConfigurationException> {
            EngineApp.builder()
                .addPlugin(root)
                .addPlugin(TestPlugin("child"))
                .build()
        }

        assertContains(error.message.orEmpty(), "child")
    }

    @Test
    fun `plugin can register another plugin during install`() {
        val installed = mutableListOf<String>()
        val child = TestPlugin("child") { installed += "child" }
        val root = TestPlugin("root") {
            installed += "root"
            it.addPlugin(child)
        }

        EngineApp.builder().addPlugin(root).build()

        assertEquals(listOf("root", "child"), installed)
    }

    @Test
    fun `duplicate system id is rejected across plugins`() {
        val first = TestPlugin("first") { context ->
            context.addSystem(Phase.Simulation, 0, "physics") {}
        }
        val second = TestPlugin("second") { context ->
            context.addSystem(Phase.Simulation, 0, "physics") {}
        }

        val error = assertFailsWith<EngineConfigurationException> {
            EngineApp.builder()
                .addPlugin(first)
                .addPlugin(second)
                .build()
        }

        assertContains(error.message.orEmpty(), "physics")
    }

    @Test
    fun `context is closed after install`() {
        var saved: EngineContext? = null
        val plugin = TestPlugin("keeper") { saved = it }

        EngineApp.builder().addPlugin(plugin).build()

        assertFailsWith<EngineConfigurationException> {
            saved!!.addSystem(Phase.Simulation, 0, "late") {}
        }
    }
}
