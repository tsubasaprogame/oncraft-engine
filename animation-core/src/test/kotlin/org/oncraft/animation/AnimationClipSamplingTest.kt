package org.oncraft.animation

import org.junit.jupiter.api.Test

class AnimationClipSamplingTest {

    private val skeleton = Skeleton(listOf(Bone("root")))

    @Test
    fun `samples before between and after keys with clamp`() {
        val clip = translationClip(
            duration = 2f,
            keys = listOf(
                VectorKey(0f, Vec3.ZERO),
                VectorKey(2f, Vec3(10f, 0f, 0f)),
            ),
        )

        assertVecEquals(Vec3.ZERO, clip.sampleLocal(skeleton, -1f, SamplingMode.CLAMP).single().translation)
        assertVecEquals(Vec3(2.5f, 0f, 0f), clip.sampleLocal(skeleton, 0.5f, SamplingMode.CLAMP).single().translation)
        assertVecEquals(Vec3(10f, 0f, 0f), clip.sampleLocal(skeleton, 3f, SamplingMode.CLAMP).single().translation)
    }

    @Test
    fun `sampling before first and after last key holds the edge key`() {
        val clip = translationClip(
            duration = 2f,
            keys = listOf(
                VectorKey(0.5f, Vec3(4f, 0f, 0f)),
                VectorKey(1.5f, Vec3(8f, 0f, 0f)),
            ),
        )

        assertVecEquals(Vec3(4f, 0f, 0f), clip.sampleLocal(skeleton, 0f, SamplingMode.CLAMP).single().translation)
        assertVecEquals(Vec3(6f, 0f, 0f), clip.sampleLocal(skeleton, 1f, SamplingMode.CLAMP).single().translation)
        assertVecEquals(Vec3(8f, 0f, 0f), clip.sampleLocal(skeleton, 3f, SamplingMode.CLAMP).single().translation)
    }

    @Test
    fun `loop mode wraps absolute time and interpolates across the seam`() {
        val clip = translationClip(
            duration = 2f,
            keys = listOf(
                VectorKey(0f, Vec3.ZERO),
                VectorKey(2f, Vec3(10f, 0f, 0f)),
            ),
        )

        assertVecEquals(Vec3(2.5f, 0f, 0f), clip.sampleLocal(skeleton, 2.5f, SamplingMode.LOOP).single().translation)
        assertVecEquals(Vec3(7.5f, 0f, 0f), clip.sampleLocal(skeleton, -0.5f, SamplingMode.LOOP).single().translation)
    }

    @Test
    fun `loop seam interpolates from last key back to first key`() {
        val clip = translationClip(
            duration = 2f,
            keys = listOf(
                VectorKey(0f, Vec3.ZERO),
                VectorKey(1f, Vec3(10f, 0f, 0f)),
            ),
        )

        assertVecEquals(Vec3.ZERO, clip.sampleLocal(skeleton, 0f, SamplingMode.LOOP).single().translation)
        assertVecEquals(Vec3(5f, 0f, 0f), clip.sampleLocal(skeleton, 1.5f, SamplingMode.LOOP).single().translation)
        assertVecEquals(Vec3(10f, 0f, 0f), clip.sampleLocal(skeleton, 1f, SamplingMode.LOOP).single().translation)
    }

    @Test
    fun `binary search handles multiple interior keys`() {
        val clip = translationClip(
            duration = 4f,
            keys = listOf(
                VectorKey(0f, Vec3.ZERO),
                VectorKey(1f, Vec3(10f, 0f, 0f)),
                VectorKey(2f, Vec3.ZERO),
                VectorKey(4f, Vec3(40f, 0f, 0f)),
            ),
        )

        assertVecEquals(Vec3(5f, 0f, 0f), clip.sampleLocal(skeleton, 1.5f, SamplingMode.CLAMP).single().translation)
        assertVecEquals(Vec3(20f, 0f, 0f), clip.sampleLocal(skeleton, 3f, SamplingMode.CLAMP).single().translation)
    }

    @Test
    fun `missing tracks fall back to bind pose while present tracks animate`() {
        val bindRotation = Quat.fromAxisAngle(Vec3.UNIT_Y, 1f)
        val boundSkeleton = Skeleton(
            listOf(
                Bone(
                    "root",
                    bindPose = Transform(
                        translation = Vec3(1f, 2f, 3f),
                        rotation = bindRotation,
                        scale = Vec3(2f, 2f, 2f),
                    ),
                ),
            ),
        )
        val clip = AnimationClip(
            name = "partial",
            durationSeconds = 1f,
            channels = listOf(
                BoneChannel(
                    boneIndex = 0,
                    translation = listOf(VectorKey(0f, Vec3.ZERO), VectorKey(1f, Vec3(10f, 0f, 0f))),
                    scale = listOf(VectorKey(0f, Vec3.ONE), VectorKey(1f, Vec3(4f, 4f, 4f))),
                ),
            ),
        )

        val sampled = clip.sampleLocal(boundSkeleton, 0.5f, SamplingMode.CLAMP).single()
        assertVecEquals(Vec3(5f, 0f, 0f), sampled.translation)
        assertVecEquals(Vec3(2.5f, 2.5f, 2.5f), sampled.scale)
        assertVecEquals(bindRotation.rotate(Vec3.UNIT_X), sampled.rotation.rotate(Vec3.UNIT_X))
    }

    private fun translationClip(duration: Float, keys: List<VectorKey>): AnimationClip = AnimationClip(
        name = "translation",
        durationSeconds = duration,
        channels = listOf(BoneChannel(boneIndex = 0, translation = keys)),
    )
}
