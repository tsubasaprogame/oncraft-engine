package org.oncraft.animation

import org.junit.jupiter.api.Test
import kotlin.math.PI
import kotlin.test.assertTrue

class QuatTest {

    @Test
    fun `slerp follows the short arc for q and minus q`() {
        val quarterTurn = Quat.fromAxisAngle(Vec3.UNIT_Y, (PI / 2.0).toFloat())
        val halfway = Quat.IDENTITY.slerp(-quarterTurn, 0.5f)
        val expected = Quat.fromAxisAngle(Vec3.UNIT_Y, (PI / 4.0).toFloat())

        assertVecEquals(expected.rotate(Vec3.UNIT_X), halfway.rotate(Vec3.UNIT_X))
        assertTrue(halfway.dot(quarterTurn) > 0f, "slerp should not take the long arc")
    }

    @Test
    fun `clip rotation sampling also uses shortest path slerp`() {
        val skeleton = Skeleton(listOf(Bone("root")))
        val quarterTurn = Quat.fromAxisAngle(Vec3.UNIT_Y, (PI / 2.0).toFloat())
        val clip = AnimationClip(
            name = "turn",
            durationSeconds = 2f,
            channels = listOf(
                BoneChannel(
                    boneIndex = 0,
                    rotation = listOf(
                        QuatKey(0f, Quat.IDENTITY),
                        QuatKey(2f, -quarterTurn),
                    ),
                ),
            ),
        )

        val sampled = clip.sampleLocal(skeleton, 1f, SamplingMode.CLAMP).single().rotation
        val expected = Quat.fromAxisAngle(Vec3.UNIT_Y, (PI / 4.0).toFloat())
        assertVecEquals(expected.rotate(Vec3.UNIT_X), sampled.rotate(Vec3.UNIT_X))
    }
}
