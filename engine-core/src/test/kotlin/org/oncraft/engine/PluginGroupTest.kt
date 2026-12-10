package org.oncraft.engine

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class PluginGroupTest {

    @Test
    fun `group installs plugins as roots in dependency order`() {
        val installed = mutableListOf<String>()

        val app = EngineApp.builder()
            .addPlugins(
                PluginGroup.of(
                    TestPlugin("render", setOf("assets")) { installed += "render" },
                    TestPlugin("assets") { installed += "assets" },
                ),
            )
            .build()

        assertEquals(listOf("assets", "render"), installed)
        assertEquals(listOf("assets", "render"), app.installedPlugins.map { it.id })
    }

    @Test
    fun `group members can depend on loose roots`() {
        val app = EngineApp.builder()
            .addPlugin(TestPlugin("base"))
            .addPlugins(PluginGroup.of(TestPlugin("feature", setOf("base"))))
            .build()

        assertEquals(listOf("base", "feature"), app.installedPlugins.map { it.id })
    }

    @Test
    fun `duplicate ids inside a group are rejected`() {
        val error = assertFailsWith<EngineConfigurationException> {
            EngineApp.builder()
                .addPlugins(PluginGroup.of(TestPlugin("same"), TestPlugin("same")))
        }

        assertContains(error.message.orEmpty(), "same")
    }

    @Test
    fun `group duplicate against a loose root is rejected`() {
        val error = assertFailsWith<EngineConfigurationException> {
            EngineApp.builder()
                .addPlugin(TestPlugin("same"))
                .addPlugins(PluginGroup.of(TestPlugin("same")))
        }

        assertContains(error.message.orEmpty(), "same")
    }

    @Test
    fun `plugin can add a group during install with lexical tie break`() {
        val installed = mutableListOf<String>()
        val root = TestPlugin("root") {
            installed += "root"
            it.addPlugins(
                PluginGroup.of(
                    TestPlugin("z-last") { installed += "z-last" },
                    TestPlugin("a-first") { installed += "a-first" },
                ),
            )
        }

        EngineApp.builder().addPlugin(root).build()

        assertEquals(listOf("root", "a-first", "z-last"), installed)
    }

    @Test
    fun `nested addPlugin stays deterministic`() {
        val installed = mutableListOf<String>()
        val root = TestPlugin("root") {
            installed += "root"
            it.addPlugin(TestPlugin("z-child") { installed += "z-child" })
            it.addPlugin(TestPlugin("a-child") { installed += "a-child" })
        }

        val app = EngineApp.builder().addPlugin(root).build()

        assertEquals(listOf("root", "a-child", "z-child"), installed)
        assertEquals(
            listOf("root", "a-child", "z-child"),
            app.installedPlugins.map { it.id },
        )
    }

    @Test
    fun `nested plugin may depend on its parent`() {
        val app = EngineApp.builder()
            .addPlugin(
                TestPlugin("root") {
                    it.addPlugin(TestPlugin("child", setOf("root")))
                },
            )
            .build()

        assertEquals(listOf("root", "child"), app.installedPlugins.map { it.id })
    }
}
