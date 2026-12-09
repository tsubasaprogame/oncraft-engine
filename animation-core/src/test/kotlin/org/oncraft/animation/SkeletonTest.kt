package org.oncraft.animation

import org.junit.jupiter.api.Test
import kotlin.math.PI
import kotlin.test.assertEquals

class SkeletonTest {

    @Test
    fun `three bone chain composes local transforms into world space`() {
        val skeleton = Skeleton(
            listOf(
                Bone("root"),
                Bone("child", parentIndex = 0, bindPose = Transform(translation = Vec3(1f, 0f, 0f))),
                Bone("tip", parentIndex = 1, bindPose = Transform(translation = Vec3(0f, 2f, 0f))),
            ),
        )

        val quarterTurn = Quat.fromAxisAngle(Vec3.UNIT_Y, (PI / 2.0).toFloat())
        val pose = skeleton.composePose(
            listOf(
                Transform(translation = Vec3(10f, 0f, 0f), rotation = quarterTurn),
                Transform(translation = Vec3(1f, 0f, 0f)),
                Transform(translation = Vec3(0f, 2f, 0f)),
            ),
        )

        assertVecEquals(Vec3(10f, 0f, -1f), pose.worldTransform(1).translation, label = "child world")
        assertVecEquals(Vec3(10f, 2f, -1f), pose.worldTransform(2).translation, label = "tip world")
    }

    @Test
    fun `topological order is deterministic for shuffled input`() {
        val skeleton = Skeleton(
            listOf(
                Bone("tip", parentIndex = 1, bindPose = Transform(translation = Vec3(0f, 2f, 0f))),
                Bone("child", parentIndex = 2, bindPose = Transform(translation = Vec3(1f, 0f, 0f))),
                Bone("root"),
            ),
        )

        assertEquals(listOf(2, 1, 0), skeleton.topologicalOrder)
        assertEquals(listOf(2), skeleton.rootIndices)
        assertVecEquals(Vec3(1f, 2f, 0f), skeleton.bindWorldPose(0).translation, label = "tip bind")
    }

    @Test
    fun `bind pose is available as local and world transforms`() {
        val skeleton = Skeleton(
            listOf(
                Bone("root", bindPose = Transform(translation = Vec3(2f, 0f, 0f))),
                Bone("child", parentIndex = 0, bindPose = Transform(translation = Vec3(0f, 3f, 0f))),
            ),
        )

        val pose = skeleton.bindPose()
        assertVecEquals(Vec3(2f, 0f, 0f), pose.localTransform(0).translation)
        assertVecEquals(Vec3(2f, 3f, 0f), pose.worldTransform(1).translation)
        assertEquals(listOf(0), skeleton.topologicalOrder.take(1))
    }
}
