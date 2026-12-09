package org.oncraft.animation

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AnimationPlayerTest {

    private val skeleton = Skeleton(listOf(Bone("root")))
    private val clip = AnimationClip(
        name = "slide",
        durationSeconds = 2f,
        channels = listOf(
            BoneChannel(
                boneIndex = 0,
                translation = listOf(
                    VectorKey(0f, Vec3.ZERO),
                    VectorKey(2f, Vec3(20f, 0f, 0f)),
                ),
            ),
        ),
    )

    @Test
    fun `advance seek reset and loop are deterministic`() {
        val player = AnimationPlayer(skeleton, clip)

        player.advance(0.5f)
        assertEquals(0.5f, player.timeSeconds)
        assertVecEquals(Vec3(5f, 0f, 0f), player.evaluate().localTransform(0).translation)

        player.advance(2f)
        assertEquals(0.5f, player.timeSeconds)
        assertVecEquals(Vec3(5f, 0f, 0f), player.evaluate().localTransform(0).translation)

        player.seek(1.5f)
        assertVecEquals(Vec3(15f, 0f, 0f), player.evaluate().localTransform(0).translation)

        player.seek(-0.5f)
        assertEquals(1.5f, player.timeSeconds)

        player.reset()
        assertEquals(0f, player.timeSeconds)
    }

    @Test
    fun `speed scales advancement`() {
        val player = AnimationPlayer(skeleton, clip, speed = 2f)
        player.advance(0.25f)
        assertEquals(0.5f, player.timeSeconds)
        player.speed = 0.5f
        player.advance(1f)
        assertEquals(1f, player.timeSeconds)
    }

    @Test
    fun `non-looping player clamps at the end`() {
        val player = AnimationPlayer(skeleton, clip, loop = false)

        player.seek(99f)
        assertEquals(2f, player.timeSeconds)
        assertTrue(player.isFinished)

        player.advance(1f)
        assertEquals(2f, player.timeSeconds)
        assertVecEquals(Vec3(20f, 0f, 0f), player.evaluate().localTransform(0).translation)

        player.reset()
        assertFalse(player.isFinished)
        assertEquals(0f, player.timeSeconds)
    }

    @Test
    fun `world pose is recomputed from local transforms each evaluation`() {
        val chain = Skeleton(
            listOf(
                Bone("root"),
                Bone("child", parentIndex = 0, bindPose = Transform(translation = Vec3(1f, 0f, 0f))),
            ),
        )
        val chainClip = AnimationClip(
            name = "chain",
            durationSeconds = 1f,
            channels = listOf(
                BoneChannel(
                    boneIndex = 0,
                    translation = listOf(VectorKey(0f, Vec3.ZERO), VectorKey(1f, Vec3(10f, 0f, 0f))),
                ),
            ),
        )
        val player = AnimationPlayer(chain, chainClip)

        player.seek(0.5f)
        val pose = player.evaluate()
        assertVecEquals(Vec3(5f, 0f, 0f), pose.worldTransform(0).translation)
        assertVecEquals(Vec3(6f, 0f, 0f), pose.worldTransform(1).translation)
        assertVecEquals(Vec3(1f, 0f, 0f), pose.localTransform(1).translation)
    }

    @Test
    fun `two identical players produce bit-identical state and poses`() {
        val first = AnimationPlayer(skeleton, clip, speed = 1.3f)
        val second = AnimationPlayer(skeleton, clip, speed = 1.3f)

        repeat(100) {
            first.advance(0.013f)
            second.advance(0.013f)
        }

        assertEquals(first.timeSeconds, second.timeSeconds)
        assertEquals(first.evaluate(), second.evaluate())
        assertEquals(first.evaluate(), first.evaluate())
    }
}
