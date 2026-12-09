package org.oncraft.animation

import org.junit.jupiter.api.Test
import kotlin.math.PI
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class AnimationBlenderTest {

    private val skeleton = Skeleton(listOf(Bone("root")))

    @Test
    fun `weights zero half and one blend translation exactly`() {
        val first = translationClip("first", Vec3.ZERO)
        val second = translationClip("second", Vec3(10f, 0f, 0f))

        assertVecEquals(
            Vec3.ZERO,
            blend(first, second, 1f, 0f).localTransform(0).translation,
            label = "weight 1/0",
        )
        assertVecEquals(
            Vec3(5f, 0f, 0f),
            blend(first, second, 0.5f, 0.5f).localTransform(0).translation,
            label = "weight 0.5/0.5",
        )
        assertVecEquals(
            Vec3(10f, 0f, 0f),
            blend(first, second, 0f, 1f).localTransform(0).translation,
            label = "weight 0/1",
        )
    }

    @Test
    fun `weights are clamped to zero one and normalised`() {
        val first = translationClip("first", Vec3.ZERO)
        val second = translationClip("second", Vec3(10f, 0f, 0f))

        assertVecEquals(
            Vec3(7.5f, 0f, 0f),
            blend(first, second, 0.2f, 0.6f).localTransform(0).translation,
            label = "0.2/0.6 normalised",
        )
        assertVecEquals(
            Vec3(10f, 0f, 0f),
            blend(first, second, 0f, 5f).localTransform(0).translation,
            label = "second weight clamped",
        )
        assertVecEquals(
            Vec3(10f, 0f, 0f),
            blend(first, second, -1f, 2f).localTransform(0).translation,
            label = "negative weight clamped",
        )
        assertVecEquals(
            Vec3(5f, 0f, 0f),
            blend(first, second, 2f, 2f).localTransform(0).translation,
            label = "both weights clamped then normalised",
        )
    }

    @Test
    fun `zero total weight returns the bind pose`() {
        val boundSkeleton = Skeleton(
            listOf(Bone("root", bindPose = Transform(translation = Vec3(3f, 4f, 5f)))),
        )
        val first = translationClip("first", Vec3.ZERO)
        val second = translationClip("second", Vec3(10f, 0f, 0f))

        val pose = AnimationBlender.blend(
            skeleton = boundSkeleton,
            first = first,
            firstTimeSeconds = 0f,
            second = second,
            secondTimeSeconds = 0f,
            firstWeight = 0f,
            secondWeight = 0f,
        )
        assertVecEquals(Vec3(3f, 4f, 5f), pose.localTransform(0).translation)
    }

    @Test
    fun `rotation blending uses shortest path slerp`() {
        val quarterTurn = Quat.fromAxisAngle(Vec3.UNIT_Y, (PI / 2.0).toFloat())
        val first = rotationClip("identity", Quat.IDENTITY)
        val second = rotationClip("negative-quarter", -quarterTurn)

        val rotation = blend(first, second, 0.5f, 0.5f).localTransform(0).rotation
        val expected = Quat.fromAxisAngle(Vec3.UNIT_Y, (PI / 4.0).toFloat())
        assertVecEquals(expected.rotate(Vec3.UNIT_X), rotation.rotate(Vec3.UNIT_X))
    }

    @Test
    fun `missing bone channels fall back to bind pose`() {
        val chain = Skeleton(
            listOf(
                Bone("root"),
                Bone("child", parentIndex = 0, bindPose = Transform(translation = Vec3(1f, 0f, 0f))),
            ),
        )
        val first = AnimationClip(
            name = "first",
            durationSeconds = 1f,
            channels = listOf(
                BoneChannel(
                    boneIndex = 0,
                    translation = listOf(VectorKey(0f, Vec3.ZERO)),
                ),
            ),
        )
        val second = AnimationClip(
            name = "second",
            durationSeconds = 1f,
            channels = listOf(
                BoneChannel(
                    boneIndex = 0,
                    translation = listOf(VectorKey(0f, Vec3(10f, 0f, 0f))),
                ),
            ),
        )

        val pose = AnimationBlender.blend(chain, first, 0f, second, 0f, 0.5f, 0.5f)
        assertVecEquals(Vec3(1f, 0f, 0f), pose.localTransform(1).translation)
        assertVecEquals(Vec3(6f, 0f, 0f), pose.worldTransform(1).translation)
    }

    @Test
    fun `NaN weight is rejected`() {
        val first = translationClip("first", Vec3.ZERO)
        val second = translationClip("second", Vec3(10f, 0f, 0f))

        val error = assertFailsWith<AnimationException> {
            blend(first, second, Float.NaN, 0.5f)
        }
        assertTrue(error.message.orEmpty().contains("NaN"), "message should mention NaN")
    }

    @Test
    fun `blend is bit-identical when repeated`() {
        val first = translationClip("first", Vec3.ZERO)
        val second = translationClip("second", Vec3(10f, 0f, 0f))

        val a = blend(first, second, 0.37f, 0.81f)
        val b = blend(first, second, 0.37f, 0.81f)
        assertEquals(a, b)
    }

    private fun blend(
        first: AnimationClip,
        second: AnimationClip,
        firstWeight: Float,
        secondWeight: Float,
    ): Pose = AnimationBlender.blend(
        skeleton = skeleton,
        first = first,
        firstTimeSeconds = 0f,
        second = second,
        secondTimeSeconds = 0f,
        firstWeight = firstWeight,
        secondWeight = secondWeight,
    )

    private fun translationClip(name: String, value: Vec3): AnimationClip = AnimationClip(
        name = name,
        durationSeconds = 1f,
        channels = listOf(
            BoneChannel(
                boneIndex = 0,
                translation = listOf(VectorKey(0f, value)),
            ),
        ),
    )

    private fun rotationClip(name: String, value: Quat): AnimationClip = AnimationClip(
        name = name,
        durationSeconds = 1f,
        channels = listOf(
            BoneChannel(
                boneIndex = 0,
                rotation = listOf(QuatKey(0f, value)),
            ),
        ),
    )
}
