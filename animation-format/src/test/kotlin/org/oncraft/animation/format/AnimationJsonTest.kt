package org.oncraft.animation.format

import org.junit.jupiter.api.Test
import org.oncraft.animation.AnimationClip
import org.oncraft.animation.AnimationCondition
import org.oncraft.animation.AnimationException
import org.oncraft.animation.AnimationParameter
import org.oncraft.animation.AnimationParameterSet
import org.oncraft.animation.AnimationState
import org.oncraft.animation.AnimationStateMachine
import org.oncraft.animation.AnimationTransition
import org.oncraft.animation.Bone
import org.oncraft.animation.BoneChannel
import org.oncraft.animation.NumericComparison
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

    @Test
    fun `state machine round-trips with parameters states transitions and canonical field order`() {
        val skeleton = sampleSkeleton()
        val clips = sampleClips().associateBy { it.name }
        val json = AnimationJson.writeStateMachine(sampleStateMachine(), name = "locomotion")
        assertOrder(
            json,
            "\"schemaVersion\"",
            "\"name\"",
            "\"units\"",
            "\"initialState\"",
            "\"parameters\"",
            "\"states\"",
            "\"transitions\"",
        )
        assertOrder(
            json,
            "\"initialState\" : \"idle\"",
            "\"states\"",
            "\"transitions\"",
            "\"from\" : \"idle\"",
        )
        assertTrue(json.indexOf("\"name\" : \"speed\"") < json.indexOf("\"name\" : \"grounded\""))
        assertTrue(json.indexOf("\"name\" : \"grounded\"") < json.indexOf("\"name\" : \"mode\""))
        assertTrue(json.indexOf("\"name\" : \"idle\"") < json.indexOf("\"name\" : \"wave\""))
        assertTrue(
            json.indexOf("\"from\" : \"idle\"") < json.indexOf("\"from\" : \"wave\""),
            "transition order must be preserved",
        )
        assertTrue(json.contains("\"type\" : \"NUMERIC\""))
        assertTrue(json.contains("\"comparison\" : \"GREATER\""))
        assertTrue(json.contains("\"type\" : \"BOOL\""))
        assertTrue(json.contains("\"type\" : \"STRING\""))
        assertEquals(2, Regex("\"comparison\"").findAll(json).count())

        val machine = AnimationJson.readStateMachine(json, skeleton, clips)
        assertEquals("idle", machine.initialState)
        assertEquals(listOf("idle", "wave"), machine.states.map { it.name })
        assertEquals(listOf("idle", "wave"), machine.states.map { it.clip.name })
        assertEquals(listOf(1.5f, 0.5f), machine.states.map { it.speed })
        assertEquals(listOf(0.25f, 0f), machine.states.map { it.startTimeSeconds })
        assertEquals(listOf(true, false), machine.states.map { it.loop })
        assertEquals(listOf("speed", "grounded", "mode"), machine.parameters.names)
        assertEquals(0f, machine.parameters.getFloat("speed"))
        assertEquals(true, machine.parameters.getBool("grounded"))
        assertEquals("idle", machine.parameters.getString("mode"))
        assertEquals(listOf("idle", "wave"), machine.transitions.map { it.from })
        assertEquals(listOf("wave", "idle"), machine.transitions.map { it.to })
        assertEquals(listOf(0.25f, 0f), machine.transitions.map { it.durationSeconds })
        assertEquals(listOf(2, 0), machine.transitions.map { it.priority })
        assertEquals(
            listOf(
                AnimationCondition.Numeric("speed", NumericComparison.GREATER, 0.5f),
                AnimationCondition.BoolEquals("grounded", true),
            ),
            machine.transitions[0].conditions,
        )
        assertEquals(
            listOf(
                AnimationCondition.StringEquals("mode", "idle"),
                AnimationCondition.Numeric("speed", NumericComparison.LESS_OR_EQUAL, 0.1f),
            ),
            machine.transitions[1].conditions,
        )

        machine.update(0f)
        assertEquals("idle", machine.currentState.name)
        machine.setParameter("speed", 1f)
        machine.update(0.1f)
        assertEquals("idle", machine.currentState.name)
        assertEquals("wave", machine.nextState?.name)
        assertTrue(machine.isTransitioning)
        assertEquals("wave", machine.nextState?.clip?.name)
    }

    @Test
    fun `canonical state machine fixture matches writer output`() {
        assertEquals(
            stateMachineFixture().trim(),
            AnimationJson.writeStateMachine(sampleStateMachine(), name = "locomotion"),
        )
    }

    @Test
    fun `state machine write read write is idempotent`() {
        val skeleton = sampleSkeleton()
        val clips = sampleClips().associateBy { it.name }

        val json = AnimationJson.writeStateMachine(sampleStateMachine(), name = "locomotion")

        assertEquals(
            json,
            AnimationJson.writeStateMachine(
                AnimationJson.readStateMachine(json, skeleton, clips),
                name = "locomotion",
            ),
        )
    }

    @Test
    fun `state machine unknown fields are ignored at document and nested levels`() {
        val skeleton = sampleSkeleton()
        val clips = sampleClips().associateBy { it.name }
        val json = stateMachineFixture()
            .replace(
                "\"schemaVersion\" : 1,",
                "\"schemaVersion\" : 1,\n  \"futureTopLevel\" : {\"a\" : 1},",
            )
            .replaceFirst("\"initialState\" : \"idle\",", "\"initialState\" : \"idle\",\n  \"futureGraph\" : [1, 2],")
            .replaceFirst("\"clip\" : \"idle\",", "\"clip\" : \"idle\",\n      \"futureState\" : true,")
            .replaceFirst("\"priority\" : 2,", "\"priority\" : 2,\n      \"futureTransition\" : \"x\",")

        val machine = AnimationJson.readStateMachine(json, skeleton, clips)

        assertEquals("idle", machine.initialState)
        assertEquals(2, machine.transitions.size)
    }

    @Test
    fun `state machine rejects unsupported version and units`() {
        val skeleton = sampleSkeleton()
        val clips = sampleClips().associateBy { it.name }
        val future = stateMachineFixture().replaceFirst("\"schemaVersion\" : 1", "\"schemaVersion\" : 2")
        val versionError = assertFailsWith<AnimationFormatException> {
            AnimationJson.readStateMachine(future, skeleton, clips)
        }
        assertTrue(versionError.message!!.contains("Unsupported animation schema version 2"))

        val wrongUnits = stateMachineFixture().replace("\"length\" : \"metres\"", "\"length\" : \"feet\"")
        val unitsError = assertFailsWith<AnimationFormatException> {
            AnimationJson.readStateMachine(wrongUnits, skeleton, clips)
        }
        assertTrue(unitsError.message!!.contains("unsupported units"))
    }

    @Test
    fun `state machine missing required fields are rejected`() {
        val skeleton = sampleSkeleton()
        val clips = sampleClips().associateBy { it.name }
        val noClip = stateMachineFixture().replaceFirst("\"clip\" : \"idle\",\n", "")
        val clipError = assertFailsWith<AnimationFormatException> {
            AnimationJson.readStateMachine(noClip, skeleton, clips)
        }
        assertTrue(clipError.message!!.contains("missing required field 'clip'"))

        val noTransitions = stateMachineFixture().replace("\"transitions\" : [", "\"futureTransitions\" : [")
        val transitionsError = assertFailsWith<AnimationFormatException> {
            AnimationJson.readStateMachine(noTransitions, skeleton, clips)
        }
        assertTrue(transitionsError.message!!.contains("missing required field 'transitions'"))
    }

    @Test
    fun `state machine non-finite numbers are rejected`() {
        val skeleton = sampleSkeleton()
        val clips = sampleClips().associateBy { it.name }
        val nanSpeed = stateMachineFixture().replaceFirst("\"speed\" : 1.5", "\"speed\" : \"NaN\"")
        val speedError = assertFailsWith<AnimationFormatException> {
            AnimationJson.readStateMachine(nanSpeed, skeleton, clips)
        }
        assertTrue(speedError.message!!.contains("must be finite"))

        val overflowDuration = stateMachineFixture()
            .replaceFirst("\"durationSeconds\" : 0.25", "\"durationSeconds\" : 1e400")
        val durationError = assertFailsWith<AnimationFormatException> {
            AnimationJson.readStateMachine(overflowDuration, skeleton, clips)
        }
        assertTrue(durationError.message!!.contains("must be finite"))

        val nanCondition = stateMachineFixture().replace("\"value\" : 0.5", "\"value\" : \"Infinity\"")
        val conditionError = assertFailsWith<AnimationFormatException> {
            AnimationJson.readStateMachine(nanCondition, skeleton, clips)
        }
        assertTrue(conditionError.message!!.contains("must be finite"))
    }

    @Test
    fun `state machine rejects malformed parameter and condition documents`() {
        val skeleton = sampleSkeleton()
        val clips = sampleClips().associateBy { it.name }

        val badType = stateMachineFixture().replaceFirst("\"type\" : \"FLOAT\"", "\"type\" : \"VECTOR\"")
        val typeError = assertFailsWith<AnimationFormatException> {
            AnimationJson.readStateMachine(badType, skeleton, clips)
        }
        assertTrue(typeError.message!!.contains("unsupported parameter type 'VECTOR'"))

        val badDefault = stateMachineFixture()
            .replaceFirst("\"defaultValue\" : 0.0", "\"defaultValue\" : true")
        val defaultError = assertFailsWith<AnimationFormatException> {
            AnimationJson.readStateMachine(badDefault, skeleton, clips)
        }
        assertTrue(defaultError.message!!.contains("must be a number"))

        val badComparison = stateMachineFixture().replaceFirst("\"comparison\" : \"GREATER\"", "\"comparison\" : \"NEAR\"")
        val comparisonError = assertFailsWith<AnimationFormatException> {
            AnimationJson.readStateMachine(badComparison, skeleton, clips)
        }
        assertTrue(comparisonError.message!!.contains("unsupported numeric comparison 'NEAR'"))

        val boolWithComparison = stateMachineFixture()
            .replaceFirst("\"parameter\" : \"grounded\",", "\"parameter\" : \"grounded\",\n        \"comparison\" : \"EQUALS\",")
        val comparisonFieldError = assertFailsWith<AnimationFormatException> {
            AnimationJson.readStateMachine(boolWithComparison, skeleton, clips)
        }
        assertTrue(comparisonFieldError.message!!.contains("must not declare field 'comparison'"))
    }

    @Test
    fun `state machine rejects unknown clip and core validation failures`() {
        val skeleton = sampleSkeleton()
        val clips = sampleClips().associateBy { it.name }

        val unknownClip = stateMachineFixture().replaceFirst("\"clip\" : \"idle\"", "\"clip\" : \"missing\"")
        val clipError = assertFailsWith<AnimationFormatException> {
            AnimationJson.readStateMachine(unknownClip, skeleton, clips)
        }
        assertTrue(clipError.message!!.contains("references unknown clip 'missing'"))

        val duplicateState = stateMachineFixture().replaceFirst("\"name\" : \"wave\"", "\"name\" : \"idle\"")
        val stateError = assertFailsWith<AnimationException> {
            AnimationJson.readStateMachine(duplicateState, skeleton, clips)
        }
        assertTrue(stateError.message!!.contains("Duplicate animation state name 'idle'"))

        val missingTarget = stateMachineFixture().replaceFirst("\"to\" : \"wave\"", "\"to\" : \"missing\"")
        val transitionError = assertFailsWith<AnimationException> {
            AnimationJson.readStateMachine(missingTarget, skeleton, clips)
        }
        assertTrue(transitionError.message!!.contains("target state 'missing' does not exist"))
    }

    private fun fixture(name: String): String =
        checkNotNull(javaClass.getResourceAsStream("/fixtures/$name")) {
            "Missing test fixture $name"
        }.bufferedReader().use { it.readText() }.replace("\r\n", "\n")

    private fun skeletonFixture(): String = fixture("humanoid.skeleton.json")

    private fun clipFixture(): String = fixture("wave.clip.json")

    private fun stateMachineFixture(): String = fixture("locomotion.state-machine.json")

    private fun sampleClips(): List<AnimationClip> = listOf(
        sampleClip(),
        AnimationClip(
            "idle",
            1.5f,
            listOf(
                BoneChannel(
                    boneIndex = 0,
                    translation = listOf(
                        VectorKey(0f, Vec3.ZERO),
                        VectorKey(1.5f, Vec3(0f, 0.1f, 0f)),
                    ),
                ),
            ),
        ),
    )

    private fun sampleStateMachine(): AnimationStateMachine = AnimationStateMachine(
        skeleton = sampleSkeleton(),
        states = listOf(
            AnimationState(
                name = "idle",
                clip = sampleClips()[1],
                loop = true,
                speed = 1.5f,
                startTimeSeconds = 0.25f,
            ),
            AnimationState(
                name = "wave",
                clip = sampleClips()[0],
                loop = false,
                speed = 0.5f,
                startTimeSeconds = 0f,
            ),
        ),
        initialState = "idle",
        transitions = listOf(
            AnimationTransition(
                from = "idle",
                to = "wave",
                conditions = listOf(
                    AnimationCondition.Numeric("speed", NumericComparison.GREATER, 0.5f),
                    AnimationCondition.BoolEquals("grounded", true),
                ),
                durationSeconds = 0.25f,
                priority = 2,
            ),
            AnimationTransition(
                from = "wave",
                to = "idle",
                conditions = listOf(
                    AnimationCondition.StringEquals("mode", "idle"),
                    AnimationCondition.Numeric("speed", NumericComparison.LESS_OR_EQUAL, 0.1f),
                ),
                durationSeconds = 0f,
                priority = 0,
            ),
        ),
        parameters = AnimationParameterSet(
            listOf(
                AnimationParameter.float("speed", 0f),
                AnimationParameter.bool("grounded", true),
                AnimationParameter.string("mode", "idle"),
            ),
        ),
    )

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
