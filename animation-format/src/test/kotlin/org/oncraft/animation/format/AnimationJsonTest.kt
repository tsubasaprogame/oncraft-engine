package org.oncraft.animation.format

import org.junit.jupiter.api.Test
import org.oncraft.animation.AnimationClip
import org.oncraft.animation.AnimationException
import org.oncraft.animation.Bone
import org.oncraft.animation.BoneChannel
import org.oncraft.animation.Quat
import org.oncraft.animation.QuatKey
import org.oncraft.animation.Skeleton
import org.oncraft.animation.Transform
import org.oncraft.animation.Vec3
import org.oncraft.animation.VectorKey
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AnimationJsonTest {

    private val unitsJson = """{"length":"metres","time":"seconds","angle":"radians"}"""

    @Test
    fun `skeleton round-trips with bone order and bind poses`() {
        val decoded = AnimationJson.readSkeleton(skeletonFixture())

        assertEquals(listOf("root", "hips", "chest"), decoded.bones.map { it.name })
        assertEquals(listOf(-1, 0, 1), decoded.bones.map { it.parentIndex })
        assertEquals(1f, decoded.bones[1].bindPose.translation.y)
        assertEquals(1.1f, decoded.bones[2].bindPose.scale.y)
        assertEquals(Quat(0f, 0.70710677f, 0f, 0.70710677f), decoded.bones[2].bindPose.rotation)
        assertFalse(decoded.allowMultipleRoots)
    }

    @Test
    fun `clip round-trips with channels sorted by bone index and keys in time order`() {
        val skeleton = AnimationJson.readSkeleton(skeletonFixture())
        val decoded = AnimationJson.readClip(clipFixture(), skeleton)

        assertEquals("wave", decoded.name)
        assertEquals(2f, decoded.durationSeconds)
        assertEquals(listOf(0, 1), decoded.channels.map { it.boneIndex })
        assertEquals(listOf(0f, 1f), decoded.channels[0].scale.map { it.timeSeconds })
        assertEquals(listOf(0f, 2f), decoded.channels[1].translation.map { it.timeSeconds })
        assertEquals(listOf(0f, 1f), decoded.channels[1].rotation.map { it.timeSeconds })
        assertEquals(Vec3(1.2f, 1.2f, 1.2f), decoded.channels[0].scale[1].value)
        assertEquals(Quat(0f, 0.38268343f, 0f, 0.9238795f), decoded.channels[1].rotation[1].value)
    }

    @Test
    fun `canonical skeleton fixture matches writer output`() {
        assertEquals(
            skeletonFixture().trim(),
            AnimationJson.writeSkeleton(sampleSkeleton(), id = "humanoid", name = "Humanoid"),
        )
    }

    @Test
    fun `canonical clip fixture matches writer output`() {
        assertEquals(
            clipFixture().trim(),
            AnimationJson.writeClip(sampleClip(), sampleSkeleton()),
        )
    }

    @Test
    fun `write read write is idempotent for canonical fixtures`() {
        val skeleton = AnimationJson.readSkeleton(skeletonFixture())
        val skeletonJson = AnimationJson.writeSkeleton(skeleton, id = "humanoid", name = "Humanoid")
        assertEquals(skeletonFixture().trim(), skeletonJson)
        assertEquals(
            skeletonJson,
            AnimationJson.writeSkeleton(
                AnimationJson.readSkeleton(skeletonJson),
                id = "humanoid",
                name = "Humanoid",
            ),
        )

        val clip = AnimationJson.readClip(clipFixture(), skeleton)
        val clipJson = AnimationJson.writeClip(clip, skeleton)
        assertEquals(clipFixture().trim(), clipJson)
        assertEquals(
            clipJson,
            AnimationJson.writeClip(AnimationJson.readClip(clipJson, skeleton), skeleton),
        )
    }

    @Test
    fun `canonical output has stable field and channel order`() {
        val skeletonJson = AnimationJson.writeSkeleton(sampleSkeleton(), id = "humanoid", name = "Humanoid")
        assertOrder(
            skeletonJson,
            "\"schemaVersion\"",
            "\"id\"",
            "\"name\"",
            "\"units\"",
            "\"allowMultipleRoots\"",
            "\"bones\"",
        )

        val clipJson = AnimationJson.writeClip(sampleClip(), sampleSkeleton())
        assertOrder(
            clipJson,
            "\"schemaVersion\"",
            "\"name\"",
            "\"durationSeconds\"",
            "\"units\"",
            "\"channels\"",
        )
        assertOrder(clipJson, "\"boneIndex\" : 0", "\"translation\"", "\"rotation\"", "\"scale\"")
        assertTrue(clipJson.indexOf("\"boneIndex\" : 0") < clipJson.indexOf("\"boneIndex\" : 1"))
        assertTrue(clipJson.indexOf("\"timeSeconds\" : 0.0") < clipJson.indexOf("\"timeSeconds\" : 1.0"))
        assertTrue(clipJson.indexOf("\"timeSeconds\" : 1.0") < clipJson.indexOf("\"timeSeconds\" : 2.0"))
    }

    @Test
    fun `unknown fields are ignored at document and nested levels`() {
        val json = skeletonFixture()
            .replace(
                "\"schemaVersion\" : 1,",
                "\"schemaVersion\" : 1,\n  \"futureTopLevel\" : {\"a\" : 1},",
            )
            .replaceFirst("\"bindPose\" : {", "\"bindPose\" : {\n      \"futureBind\" : 7,")

        val decoded = AnimationJson.readSkeleton(json)

        assertEquals(listOf("root", "hips", "chest"), decoded.bones.map { it.name })
    }

    @Test
    fun `unsupported future version is rejected before parsing the rest`() {
        val json = skeletonFixture().replace("\"schemaVersion\" : 1", "\"schemaVersion\" : 2")

        val error = assertFailsWith<AnimationFormatException> { AnimationJson.readSkeleton(json) }

        assertTrue(error.message!!.contains("Unsupported animation schema version 2"))

        val minimal = assertFailsWith<AnimationFormatException> {
            AnimationJson.readSkeleton("""{"schemaVersion":2}""")
        }
        assertTrue(minimal.message!!.contains("Unsupported animation schema version 2"))
    }

    @Test
    fun `unsupported units are rejected`() {
        val json = skeletonFixture().replace("\"length\" : \"metres\"", "\"length\" : \"feet\"")

        val error = assertFailsWith<AnimationFormatException> { AnimationJson.readSkeleton(json) }

        assertTrue(error.message!!.contains("unsupported units"))
    }

    @Test
    fun `missing required field is rejected`() {
        val json = skeletonFixture().replace("  \"name\" : \"Humanoid\",\n", "")

        val error = assertFailsWith<AnimationFormatException> { AnimationJson.readSkeleton(json) }

        assertTrue(error.message!!.contains("missing required field 'name'"))
    }

    @Test
    fun `malformed json is rejected`() {
        val error = assertFailsWith<AnimationFormatException> {
            AnimationJson.readSkeleton("{\"schemaVersion\": 1,")
        }

        assertTrue(error.message!!.contains("JSON is invalid"))
    }

    @Test
    fun `empty json is rejected`() {
        val error = assertFailsWith<AnimationFormatException> { AnimationJson.readSkeleton("   ") }

        assertTrue(error.message!!.contains("JSON is empty"))
    }

    @Test
    fun `non-finite numbers are rejected`() {
        val nanDuration = clipFixture()
            .replace("\"durationSeconds\" : 2.0", "\"durationSeconds\" : \"NaN\"")
        val nanError = assertFailsWith<AnimationFormatException> { AnimationJson.readClip(nanDuration) }
        assertTrue(nanError.message!!.contains("must be finite"))

        val infiniteVec = skeletonFixture().replaceFirst("\"y\" : 1.0", "\"y\" : \"Infinity\"")
        val infiniteError = assertFailsWith<AnimationFormatException> {
            AnimationJson.readSkeleton(infiniteVec)
        }
        assertTrue(infiniteError.message!!.contains("must be finite"))

        val overflowDuration = clipFixture()
            .replace("\"durationSeconds\" : 2.0", "\"durationSeconds\" : 1e400")
        val overflowError = assertFailsWith<AnimationFormatException> {
            AnimationJson.readClip(overflowDuration)
        }
        assertTrue(overflowError.message!!.contains("must be finite"))
    }

    @Test
    fun `unsorted key times are rejected by the core`() {
        val json = clipFixture().replace("\"timeSeconds\" : 2.0", "\"timeSeconds\" : 0.0")

        val error = assertFailsWith<AnimationException> { AnimationJson.readClip(json) }

        assertTrue(error.message!!.contains("strictly increasing"))
    }

    @Test
    fun `duplicate bone names are rejected by the core`() {
        val json = skeletonFixture().replace("\"name\" : \"hips\"", "\"name\" : \"root\"")

        val error = assertFailsWith<AnimationException> { AnimationJson.readSkeleton(json) }

        assertTrue(error.message!!.contains("Duplicate bone name"))
    }

    @Test
    fun `duplicate clip channels are rejected`() {
        val json = clipFixture().replaceFirst("\"boneIndex\" : 1", "\"boneIndex\" : 0")

        val error = assertFailsWith<AnimationFormatException> { AnimationJson.readClip(json) }

        assertTrue(error.message!!.contains("duplicate channels for bone 0"))
    }

    @Test
    fun `out of range bone index is rejected when a skeleton is supplied`() {
        val json = clipFixture().replaceFirst("\"boneIndex\" : 1", "\"boneIndex\" : 99")
        val skeleton = AnimationJson.readSkeleton(skeletonFixture())

        val error = assertFailsWith<AnimationException> { AnimationJson.readClip(json, skeleton) }

        assertTrue(error.message!!.contains("references bone index 99"))
    }

    @Test
    fun `empty skeleton is rejected by the core`() {
        val json = """
            {"schemaVersion":1,"id":"empty","name":"Empty","units":$unitsJson,
             "allowMultipleRoots":false,"bones":[]}
        """.trimIndent()

        val error = assertFailsWith<AnimationException> { AnimationJson.readSkeleton(json) }

        assertTrue(error.message!!.contains("at least one bone"))
    }

    @Test
    fun `empty clip is rejected`() {
        val json =
            """{"schemaVersion":1,"name":"empty","durationSeconds":1.0,"units":$unitsJson,"channels":[]}"""

        val error = assertFailsWith<AnimationFormatException> { AnimationJson.readClip(json) }

        assertTrue(error.message!!.contains("at least one bone channel"))
    }

    private fun fixture(name: String): String =
        checkNotNull(javaClass.getResourceAsStream("/fixtures/$name")) {
            "Missing test fixture $name"
        }.bufferedReader().use { it.readText() }.replace("\r\n", "\n")

    private fun skeletonFixture(): String = fixture("humanoid.skeleton.json")

    private fun clipFixture(): String = fixture("wave.clip.json")

    private fun sampleSkeleton(): Skeleton = Skeleton(
        listOf(
            Bone("root"),
            Bone(
                "hips",
                parentIndex = 0,
                bindPose = Transform(translation = Vec3(0f, 1f, 0f)),
            ),
            Bone(
                "chest",
                parentIndex = 1,
                bindPose = Transform(
                    translation = Vec3(0f, 1.5f, 0f),
                    rotation = Quat(0f, 0.70710677f, 0f, 0.70710677f),
                    scale = Vec3(1f, 1.1f, 1f),
                ),
            ),
        ),
    )

    private fun sampleClip(): AnimationClip = AnimationClip(
        "wave",
        2f,
        listOf(
            BoneChannel(
                boneIndex = 1,
                translation = listOf(
                    VectorKey(0f, Vec3(0f, 1f, 0f)),
                    VectorKey(2f, Vec3(0f, 1.5f, 0f)),
                ),
                rotation = listOf(
                    QuatKey(0f, Quat.IDENTITY),
                    QuatKey(1f, Quat(0f, 0.38268343f, 0f, 0.9238795f)),
                ),
            ),
            BoneChannel(
                boneIndex = 0,
                scale = listOf(
                    VectorKey(0f, Vec3.ONE),
                    VectorKey(1f, Vec3(1.2f, 1.2f, 1.2f)),
                ),
            ),
        ),
    )

    private fun assertOrder(text: String, vararg tokens: String) {
        var previous = -1
        for (token in tokens) {
            val index = text.indexOf(token)
            assertTrue(index > previous, "Expected '$token' after token at $previous in:\n$text")
            previous = index
        }
    }
}
