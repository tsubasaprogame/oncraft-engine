package org.oncraft.engine

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertSame

class ServiceRegistryTest {

    private class Greeting(val text: String)

    private interface NamedService {
        val name: String
    }

    private class NamedServiceImpl(override val name: String) : NamedService

    @Test
    fun `plugin can provide and require a typed service`() {
        val provided = Greeting("hello")
        var seen: Greeting? = null

        val app = EngineApp.builder()
            .addPlugin(TestPlugin("a-provider") { it.provide(provided) })
            .addPlugin(
                TestPlugin("b-consumer", setOf("a-provider")) {
                    seen = it.require<Greeting>()
                },
            )
            .build()

        assertSame(provided, seen)
        assertSame(provided, app.service<Greeting>())
    }

    @Test
    fun `service can be provided under an interface key`() {
        var seen: NamedService? = null

        val app = EngineApp.builder()
            .addPlugin(
                TestPlugin("a-provider") {
                    it.provide<NamedService>(NamedServiceImpl("impl"))
                },
            )
            .addPlugin(
                TestPlugin("b-consumer", setOf("a-provider")) {
                    seen = it.require<NamedService>()
                },
            )
            .build()

        assertEquals("impl", seen?.name)
        assertEquals("impl", app.service<NamedService>().name)
    }

    @Test
    fun `nullable lookup returns null for a missing service`() {
        val app = EngineApp.builder().addPlugin(TestPlugin("only")).build()

        assertNull(app.serviceOrNull<Greeting>())
        assertNull(app.services()[ServiceKey.of<Greeting>()])
    }

    @Test
    fun `missing requirement names the key and is rejected during install`() {
        val error = assertFailsWith<EngineConfigurationException> {
            EngineApp.builder()
                .addPlugin(TestPlugin("needs") { it.require<Greeting>() })
                .build()
        }

        assertContains(error.message.orEmpty(), "Greeting")
        assertContains(error.message.orEmpty(), "not registered")
    }

    @Test
    fun `missing service lookup on a built app is rejected`() {
        val app = EngineApp.builder().addPlugin(TestPlugin("only")).build()

        val error = assertFailsWith<EngineConfigurationException> {
            app.service<Greeting>()
        }

        assertContains(error.message.orEmpty(), "Greeting")
        assertContains(error.message.orEmpty(), "not registered")
    }

    @Test
    fun `duplicate provider is rejected`() {
        val service = Greeting("twice")

        val error = assertFailsWith<EngineConfigurationException> {
            EngineApp.builder()
                .addPlugin(
                    TestPlugin("provider") {
                        it.provide(service)
                        it.provide(service)
                    },
                )
                .build()
        }

        assertContains(error.message.orEmpty(), "Duplicate service")
        assertContains(error.message.orEmpty(), "Greeting")
    }

    @Test
    fun `duplicate provider across plugins is rejected`() {
        val error = assertFailsWith<EngineConfigurationException> {
            EngineApp.builder()
                .addPlugin(TestPlugin("a-provider") { it.provide(Greeting("a")) })
                .addPlugin(TestPlugin("b-provider") { it.provide(Greeting("b")) })
                .build()
        }

        assertContains(error.message.orEmpty(), "Duplicate service")
    }

    @Test
    fun `provider runtime type must match the key type`() {
        @Suppress("UNCHECKED_CAST")
        val key = ServiceKey.of<String>() as ServiceKey<Any>

        val error = assertFailsWith<EngineConfigurationException> {
            EngineApp.builder()
                .addPlugin(
                    TestPlugin("provider") {
                        it.provide(key, StringBuilder("wrong"))
                    },
                )
                .build()
        }

        assertContains(error.message.orEmpty(), "java.lang.String")
        assertContains(error.message.orEmpty(), "StringBuilder")
    }

    @Test
    fun `blank service key qualifier is rejected`() {
        val error = assertFailsWith<EngineConfigurationException> {
            ServiceKey.named<Greeting>("   ")
        }

        assertContains(error.message.orEmpty(), "must not be blank")
    }

    @Test
    fun `named keys separate services of the same erased type`() {
        val primary = ServiceKey.named<Greeting>("primary")
        val secondary = ServiceKey.named<Greeting>("secondary")

        val app = EngineApp.builder()
            .addPlugin(
                TestPlugin("provider") {
                    it.provide(primary, Greeting("one"))
                    it.provide(secondary, Greeting("two"))
                },
            )
            .build()

        assertEquals("one", app.service(primary).text)
        assertEquals("two", app.service(secondary).text)
    }

    @Test
    fun `services are readable after build and the map is immutable`() {
        val service = Greeting("hello")
        val app = EngineApp.builder()
            .addPlugin(TestPlugin("provider") { it.provide(service) })
            .build()

        assertEquals(1, app.services().size)
        assertSame(service, app.services()[ServiceKey.of<Greeting>()])

        @Suppress("UNCHECKED_CAST")
        val mutable = app.services() as MutableMap<ServiceKey<*>, Any>
        assertFailsWith<UnsupportedOperationException> { mutable.clear() }
    }

    @Test
    fun `closed install context cannot read or provide services`() {
        var saved: EngineContext? = null
        EngineApp.builder()
            .addPlugin(TestPlugin("keeper") { saved = it })
            .build()

        val context = saved!!
        assertFailsWith<EngineConfigurationException> { context.require<Greeting>() }
        assertFailsWith<EngineConfigurationException> { context.getOrNull<Greeting>() }
        assertFailsWith<EngineConfigurationException> { context.provide(Greeting("late")) }
    }
}
