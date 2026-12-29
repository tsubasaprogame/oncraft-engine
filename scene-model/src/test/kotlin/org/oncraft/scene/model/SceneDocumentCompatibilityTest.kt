package org.oncraft.scene.model

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.oncraft.core.asset.AssetRef
import org.oncraft.core.errors.Result
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SceneDocumentCompatibilityTest {

    private val service = SceneDocumentService()

    private fun readResource(name: String): String =
        requireNotNull(javaClass.getResourceAsStream("/compat/scene/$name")) {
            "Missing test resource /compat/scene/$name"
        }.use { it.readBytes().toString(StandardCharsets.UTF_8) }

    @Test
    fun `scene v1 fixture loads with meaningful data and stable canonical reencode`() {
        val json = readResource("fixture_scene_v1_canonical.json")
        val decoded = (service.decode(json) as Result.Success).value

        assertEquals(SceneFormat.CURRENT_VERSION, decoded.version)
        assertEquals("compat-scene-v1", decoded.id)
        assertEquals("Compat Scene V1", decoded.name)
        assertEquals("Fixture scene for loader compatibility.", decoded.metadata.description)
        assertEquals("oncraft-compat", decoded.metadata.author)
        assertEquals(listOf("compat", "fixture"), decoded.metadata.tags)
        assertEquals(mapOf("a" to "1", "b" to "2"), decoded.metadata.custom)
        assertEquals("entities/player-start", decoded.metadata.playerStartEntityId)

        val root = decoded.entity("world")!!
        assertEquals(null, root.parentId)
        assertEquals(0, root.order)

        val child = decoded.entity("entities")!!
        assertEquals("world", child.parentId)
        assertEquals("gameplay", child.layer)

        val start = decoded.entity("entities/player-start")!!
        assertEquals("entities", start.parentId)
        assertEquals(listOf("spawn"), start.tags)
        assertEquals(SceneVector3(1.5, 2.0, -3.25), start.transform.position)
        assertEquals(SceneVector3(0.0, 90.0, 0.0), start.transform.rotation)
        assertEquals(AssetRef(custom = "terrain/grass.png", standard = "default_grass"), start.assets["albedo"])
        assertEquals(true, start.property("spawn", "enabled")?.boolean)
        assertEquals("start", start.property("spawn", "label")?.text)
        assertEquals(1, start.property("spawn", "team")?.integer)
        assertEquals(90.0, start.property("spawn", "yawDegrees")?.number)
        assertEquals("test", start.metadata["editor"])

        val encoded = service.encode(decoded)
        val decoded2 = (service.decode(encoded) as Result.Success).value
        assertEquals(decoded, decoded2)
        assertEquals(encoded, service.encode(decoded2)) // stable second encoding
    }

    @Test
    fun `scene unknown fields are tolerated and canonical meaningful data preserved`(@TempDir dir: Path) {
        val json = readResource("fixture_scene_v1_unknown_fields.json")
        val decoded = (service.decode(json) as Result.Success).value

        assertEquals("compat-scene-unknown", decoded.id)
        assertEquals("kept", decoded.metadata.description)
        val terrain = decoded.entity("terrain")!!
        assertEquals(SceneVector3(1.0, 2.0, 3.0), terrain.transform.position)
        assertEquals(SceneVector3.ONE, terrain.transform.scale)
        assertEquals(16384.0, terrain.property("terrain", "worldSizeMeters")?.number)

        // Actual file load/save uses real API; unknown fields are not preserved by model, but meaning is.
        val path = dir.resolve("unknown.scene.json")
        Files.writeString(path, json, StandardCharsets.UTF_8)
        val loaded = (service.load(path) as Result.Success).value
        assertEquals(decoded.canonical(), loaded.canonical())
        val saved = (service.save(dir.resolve("saved.scene.json"), loaded) as Result.Success).value
        val savedText = Files.readString(saved, StandardCharsets.UTF_8)
        val reloaded = (service.load(saved) as Result.Success).value
        assertEquals(loaded.canonical(), reloaded.canonical())
        assertEquals(savedText, service.encode(reloaded))
    }

    @Test
    fun `bad scene fixture fails and original bytes remain unchanged`(@TempDir dir: Path) {
        val bad = readResource("fixture_scene_bad_future_version.json")
        val path = dir.resolve("future.scene.json")
        Files.writeString(path, bad, StandardCharsets.UTF_8)
        val before = Files.readAllBytes(path)

        val load = service.load(path)
        assertTrue(load is Result.Failure)
        assertTrue((load as Result.Failure).error.message!!.contains("future version"))

        val save = service.save(dir.resolve("out.scene.json"), SceneDocument(id = "x", version = 99))
        assertTrue(save is Result.Failure)
        assertFalse(Files.exists(dir.resolve("out.scene.json")))
        assertTrue(before.contentEquals(Files.readAllBytes(path)))

        val malformedPath = dir.resolve("malformed.scene.json")
        Files.writeString(malformedPath, "{not json", StandardCharsets.UTF_8)
        val malformedBefore = Files.readAllBytes(malformedPath)
        assertTrue(service.load(malformedPath) is Result.Failure)
        assertTrue(malformedBefore.contentEquals(Files.readAllBytes(malformedPath)))
    }

    @Test
    fun `immutable compatibility fixtures match pinned SHA256`() {
        val pinned = mapOf(
            "fixture_scene_bad_future_version.json" to "4560f88cead3fdb6289bdb9be04e9a0fb0d12fbcf0704ebd2cf72ce674ebb847",
            "fixture_scene_v1_canonical.json" to "911f6e6698570ea371f1df03015c45d7ef386f21eac938a35712c4c193d95669",
            "fixture_scene_v1_unknown_fields.json" to "47a9b42b48637e9c5e9b7a87425cb783e6f6972f648ede637a1eb102fb41ced3",
        )
        for ((name, hash) in pinned) {
            val bytes = requireNotNull(javaClass.getResourceAsStream("/compat/scene/$name")).use { it.readBytes() }
            val digest = java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 0xff) }
            assertEquals(hash, digest, name)
        }
    }
}
