package org.oncraft.animation

import org.junit.jupiter.api.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class AnimationValidationTest {

    @Test
    fun `empty skeleton is rejected`() {
        assertContains(
            assertFailsWith<AnimationException> { Skeleton(emptyList()) }.message.orEmpty(),
            "at least one bone",
        )
    }

    @Test
    fun `blank bone name is rejected`() {
        assertContains(
            assertFailsWith<AnimationException> { Bone(" ") }.message.orEmpty(),
            "must not be blank",
        )
    }

    @Test
    fun `duplicate bone names are rejected`() {
        val error = assertFailsWith<AnimationException> {
            Skeleton(listOf(Bone("root"), Bone("root")))
        }
        assertContains(error.message.orEmpty(), "Duplicate bone name")
    }

    @Test
    fun `invalid parent indices are rejected`() {
        assertContains(
            assertFailsWith<AnimationException> {
                Skeleton(listOf(Bone("root"), Bone("child", parentIndex = 5)))
            }.message.orEmpty(),
            "outside",
        )
        assertContains(
            assertFailsWith<AnimationException> {
                Skeleton(listOf(Bone("root"), Bone("child", parentIndex = 1)))
            }.message.orEmpty(),
            "own parent",
        )
        assertContains(
            assertFailsWith<AnimationException> { Bone("child", parentIndex = -2) }.message.orEmpty(),
            "invalid parent index",
        )
    }

    @Test
    fun `multiple roots are rejected unless explicitly allowed`() {
        assertContains(
            assertFailsWith<AnimationException> {
                Skeleton(listOf(Bone("a"), Bone("b")))
            }.message.orEmpty(),
            "exactly one root",
        )

        val skeleton = Skeleton(listOf(Bone("a"), Bone("b")), allowMultipleRoots = true)
        assertEquals(listOf(0, 1), skeleton.rootIndices)
        assertEquals(listOf(0, 1), skeleton.topologicalOrder)
    }

    @Test
    fun `parent cycles are rejected`() {
        val error = assertFailsWith<AnimationException> {
            Skeleton(
                listOf(
                    Bone("a", parentIndex = 1),
                    Bone("b", parentIndex = 0),
                ),
            )
        }
        assertContains(error.message.orEmpty(), "cycle")
    }

    @Test
    fun `empty and zero duration clips are rejected`() {
        assertContains(
            assertFailsWith<AnimationException> {
                AnimationClip("empty", 1f, emptyList())
            }.message.orEmpty(),
            "at least one bone channel",
        )
        assertContains(
            assertFailsWith<AnimationException> {
                AnimationClip("zero", 0f, listOf(BoneChannel(0, translation = listOf(VectorKey(0f, Vec3.ZERO)))))
            }.message.orEmpty(),
            "zero-duration loops",
        )
    }

    @Test
    fun `unsorted duplicate and out of range keys are rejected`() {
        assertContains(
            assertFailsWith<AnimationException> {
                BoneChannel(
                    boneIndex = 0,
                    translation = listOf(VectorKey(1f, Vec3.ZERO), VectorKey(0.5f, Vec3.ONE)),
                )
            }.message.orEmpty(),
            "strictly increasing",
        )
        assertContains(
            assertFailsWith<AnimationException> {
                BoneChannel(
                    boneIndex = 0,
                    translation = listOf(VectorKey(1f, Vec3.ZERO), VectorKey(1f, Vec3.ONE)),
                )
            }.message.orEmpty(),
            "strictly increasing",
        )
        assertContains(
            assertFailsWith<AnimationException> {
                AnimationClip(
                    "too-long",
                    1f,
                    listOf(BoneChannel(0, translation = listOf(VectorKey(2f, Vec3.ZERO)))),
                )
            }.message.orEmpty(),
            "outside duration",
        )
    }

    @Test
    fun `empty and duplicate bone channels are rejected`() {
        assertContains(
            assertFailsWith<AnimationException> { BoneChannel(boneIndex = 0) }.message.orEmpty(),
            "at least one key",
        )
        assertContains(
            assertFailsWith<AnimationException> {
                AnimationClip(
                    "duplicate",
                    1f,
                    listOf(
                        BoneChannel(0, translation = listOf(VectorKey(0f, Vec3.ZERO))),
                        BoneChannel(0, scale = listOf(VectorKey(0f, Vec3.ONE))),
                    ),
                )
            }.message.orEmpty(),
            "duplicate channels",
        )
        assertContains(
            assertFailsWith<AnimationException> { BoneChannel(-1) }.message.orEmpty(),
            ">= 0",
        )
    }

    @Test
    fun `clip bone indices are validated against the skeleton`() {
        val skeleton = Skeleton(listOf(Bone("root")))
        val clip = AnimationClip(
            name = "bad-index",
            durationSeconds = 1f,
            channels = listOf(
                BoneChannel(4, translation = listOf(VectorKey(0f, Vec3.ZERO))),
            ),
        )

        assertContains(
            assertFailsWith<AnimationException> { AnimationPlayer(skeleton, clip) }.message.orEmpty(),
            "references bone index 4",
        )
    }

    @Test
    fun `invalid player and sample values are rejected`() {
        val skeleton = Skeleton(listOf(Bone("root")))
        val clip = AnimationClip(
            "clip",
            1f,
            listOf(BoneChannel(0, translation = listOf(VectorKey(0f, Vec3.ZERO)))),
        )

        assertFailsWith<AnimationException> { AnimationPlayer(skeleton, clip, speed = -1f) }
        assertFailsWith<AnimationException> {
            AnimationPlayer(skeleton, clip).speed = -1f
        }
        assertFailsWith<AnimationException> { AnimationPlayer(skeleton, clip).advance(-0.1f) }
        assertFailsWith<AnimationException> { AnimationPlayer(skeleton, clip).advance(Float.NaN) }
        assertFailsWith<AnimationException> {
            clip.sampleLocal(skeleton, Float.NaN, SamplingMode.LOOP)
        }
        assertFailsWith<AnimationException> { AnimationPlayer(skeleton, clip).seek(Float.POSITIVE_INFINITY) }
    }
}
