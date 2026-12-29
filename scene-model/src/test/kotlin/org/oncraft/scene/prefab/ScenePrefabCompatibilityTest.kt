package org.oncraft.scene.prefab

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.oncraft.core.asset.AssetRef
import org.oncraft.core.errors.Result
import org.oncraft.scene.model.SceneVector3
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ScenePrefabCompatibilityTest {

    private val service = ScenePrefabService()

    private fun readResource(name: String): String =
        requireNotNull(javaClass.getResourceAsStream("/compat/scene/$name")) {
            "Missing test resource /compat/scene/$name"
        }.use { it.readBytes().toString(StandardCharsets.UTF_8) }

    @Test
    fun `prefab v1 fixture loads params bindings parent transform assets and stable reencode`() {
        val json = readResource("fixture_prefab_v1_canonical.json")
        val result = service.decode(json)
        assertTrue(result is Result.Success, "Expected valid prefab: $result")
        val decoded = result.value

        assertEquals(ScenePrefabFormat.CURRENT_VERSION, decoded.version)
        assertEquals("compat-beacon", decoded.id)
        assertEquals("Compat Beacon", decoded.name)
        assertEquals("Prefab fixture with params and bindings.", decoded.description)
        assertEquals(mapOf("a" to "1", "b" to "2"), decoded.metadata)
        assertEquals(listOf("fixture", "prop"), decoded.tags)
        assertEquals(listOf("default", "gameplay"), decoded.layers)
        assertEquals("root", decoded.rootEntityId)

        val intensity = decoded.parameter("intensity")!!
        assertEquals("Intensity", intensity.label)
        assertEquals(2.0, intensity.defaultValue.number)
        assertEquals(0.0, intensity.min)
        assertEquals(10.0, intensity.max)
        val enabled = decoded.parameter("enabled")!!
        assertEquals(true, enabled.defaultValue.boolean)

        assertEquals(2, decoded.bindings.size)
        val enabledBinding = decoded.bindings.first { it.parameter == "enabled" }
        assertEquals("compat.marker", enabledBinding.componentId)
        assertEquals("enabled", enabledBinding.propertyName)
        val intensityBinding = decoded.bindings.first { it.parameter == "intensity" }
        assertEquals("root/light", intensityBinding.entityId)
        assertEquals("lighting", intensityBinding.componentId)
        assertEquals("sunIntensity", intensityBinding.propertyName)

        val root = decoded.entity("root")!!
        assertEquals(null, root.parentId)
        val light = decoded.entity("root/light")!!
        assertEquals("root", light.parentId)
        assertEquals(SceneVector3(0.0, 1.0, 0.0), light.transform.position)
        assertEquals(AssetRef(custom = "props/beacon.png"), light.assets["albedo"])
        assertEquals(true, light.property("compat.marker", "enabled")?.boolean)
        assertEquals(2.0, light.property("lighting", "sunIntensity")?.number)
        assertEquals("marker", light.metadata["role"])

        val encoded = service.encode(decoded)
        val decoded2 = (service.decode(encoded) as Result.Success).value
        assertEquals(decoded, decoded2)
        assertEquals(encoded, service.encode(decoded2))
    }

    @Test
    fun `prefab unknown fields tolerated and actual file load save stable`(@TempDir dir: Path) {
        val json = readResource("fixture_prefab_v1_unknown_fields.json")
        val path = dir.resolve("unknown.prefab.json")
        Files.writeString(path, json, StandardCharsets.UTF_8)

        val loaded = (service.load(path) as Result.Success).value
        assertEquals("compat-prefab-unknown", loaded.id)
        assertEquals("root", loaded.rootEntityId)
        assertEquals("Root", loaded.entity("root")?.name)

        val saved = (service.save(dir.resolve("saved.prefab.json"), loaded) as Result.Success).value
        val savedText = Files.readString(saved, StandardCharsets.UTF_8)
        val reloaded = (service.load(saved) as Result.Success).value
        assertEquals(loaded.canonical(), reloaded.canonical())
        assertEquals(savedText, service.encode(reloaded))
    }

    @Test
    fun `bad prefab fixture fails and original bytes remain unchanged`(@TempDir dir: Path) {
        val bad = readResource("fixture_prefab_bad_future_version.json")
        val path = dir.resolve("future.prefab.json")
        Files.writeString(path, bad, StandardCharsets.UTF_8)
        val before = Files.readAllBytes(path)

        val load = service.load(path)
        assertTrue(load is Result.Failure)
        assertTrue((load as Result.Failure).error.message!!.contains("future version"))

        val save = service.save(dir.resolve("out.prefab.json"), ScenePrefab(id = "x", version = 99))
        assertTrue(save is Result.Failure)
        assertFalse(Files.exists(dir.resolve("out.prefab.json")))
        assertTrue(before.contentEquals(Files.readAllBytes(path)))

        val malformedPath = dir.resolve("malformed.prefab.json")
        Files.writeString(malformedPath, "{not json", StandardCharsets.UTF_8)
        val malformedBefore = Files.readAllBytes(malformedPath)
        assertTrue(service.load(malformedPath) is Result.Failure)
        assertTrue(malformedBefore.contentEquals(Files.readAllBytes(malformedPath)))
    }

    @Test
    fun `immutable compatibility fixtures match pinned SHA256`() {
        val pinned = mapOf(
            "fixture_prefab_bad_future_version.json" to "24b79329e02ddb1d6c41d36a996f3ae1a0c52ba7d0527a8064679e68ea514c30",
            "fixture_prefab_v1_canonical.json" to "b7891e1db1a231d99104aa1d7443674535bbac8d4be96397386097f5d7e809d3",
            "fixture_prefab_v1_unknown_fields.json" to "2bcba3a0b357848108a98ad6aea7a09de1ead08494338cb2d1a5b8e84aec4e5f",
        )
        for ((name, hash) in pinned) {
            val bytes = requireNotNull(javaClass.getResourceAsStream("/compat/scene/$name")).use { it.readBytes() }
            val digest = java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 0xff) }
            assertEquals(hash, digest, name)
        }
    }
}
