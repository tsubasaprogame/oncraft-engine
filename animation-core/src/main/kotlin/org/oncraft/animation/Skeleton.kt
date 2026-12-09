package org.oncraft.animation

import java.util.PriorityQueue

/**
 * A validated skeleton. Bones keep their input order and indices; [topologicalOrder] lists those
 * indices parent-first with a deterministic, smallest-index-first tie break.
 *
 * By default exactly one root bone is required. Set [allowMultipleRoots] for skeletons made of
 * several independent chains.
 */
class Skeleton(
    bones: List<Bone>,
    val allowMultipleRoots: Boolean = false,
) {
    val bones: List<Bone> = bones.toList()
    val topologicalOrder: List<Int>
    val rootIndices: List<Int>
    val bindWorldPoses: List<Transform>

    private val indicesByName: Map<String, Int>

    init {
        if (this.bones.isEmpty()) {
            throw AnimationException("Skeleton must contain at least one bone")
        }

        val size = this.bones.size
        val byName = LinkedHashMap<String, Int>(size)
        val children = Array(size) { mutableListOf<Int>() }
        val indegree = IntArray(size)
        val roots = ArrayList<Int>()

        for ((index, bone) in this.bones.withIndex()) {
            if (byName.put(bone.name, index) != null) {
                throw AnimationException("Duplicate bone name '${bone.name}' at index $index")
            }
            val parentIndex = bone.parentIndex
            if (parentIndex >= size) {
                throw AnimationException(
                    "Bone '${bone.name}' parent index $parentIndex is outside 0..${size - 1}",
                )
            }
            if (parentIndex == index) {
                throw AnimationException("Bone '${bone.name}' cannot be its own parent")
            }
            if (parentIndex == -1) {
                roots.add(index)
            } else {
                children[parentIndex].add(index)
                indegree[index]++
            }
        }

        val ready = PriorityQueue<Int>()
        for (index in 0 until size) {
            if (indegree[index] == 0) {
                ready.add(index)
            }
        }

        val order = ArrayList<Int>(size)
        while (ready.isNotEmpty()) {
            val index = ready.poll()
            order.add(index)
            for (child in children[index]) {
                indegree[child]--
                if (indegree[child] == 0) {
                    ready.add(child)
                }
            }
        }

        if (order.size != size) {
            val cyclic = (0 until size).filter { indegree[it] > 0 }
            throw AnimationException(
                "Skeleton contains a parent cycle involving bones: " +
                    cyclic.joinToString { this.bones[it].name },
            )
        }

        if (!allowMultipleRoots && roots.size != 1) {
            throw AnimationException(
                "Skeleton must have exactly one root bone, found ${roots.size}: " +
                    roots.joinToString { this.bones[it].name },
            )
        }

        indicesByName = byName
        topologicalOrder = order.toList()
        rootIndices = roots.toList()

        val world = arrayOfNulls<Transform>(size)
        for (index in topologicalOrder) {
            val bone = this.bones[index]
            world[index] = if (bone.parentIndex == -1) {
                bone.bindPose
            } else {
                checkNotNull(world[bone.parentIndex]).compose(bone.bindPose)
            }
        }
        bindWorldPoses = world.map { checkNotNull(it) }
    }

    fun indexOf(name: String): Int? = indicesByName[name]

    fun bone(name: String): Bone {
        val index = indicesByName[name]
            ?: throw AnimationException("Skeleton has no bone named '$name'")
        return bones[index]
    }

    /** Returns the bone's bind pose in skeleton space. */
    fun bindWorldPose(index: Int): Transform {
        if (index !in bones.indices) {
            throw AnimationException("Bone index $index is outside 0..${bones.size - 1}")
        }
        return bindWorldPoses[index]
    }

    fun localBindPose(): List<Transform> = bones.map { it.bindPose }

    fun bindPose(): Pose = composePose(localBindPose())

    /**
     * Builds a world pose by composing [localTransforms] in [topologicalOrder]. The input list is
     * indexed exactly like [bones].
     */
    fun composePose(localTransforms: List<Transform>): Pose {
        if (localTransforms.size != bones.size) {
            throw AnimationException(
                "Local transform count ${localTransforms.size} does not match " +
                    "skeleton bone count ${bones.size}",
            )
        }
        val world = arrayOfNulls<Transform>(bones.size)
        for (index in topologicalOrder) {
            val local = localTransforms[index]
            world[index] = if (bones[index].parentIndex == -1) {
                local
            } else {
                checkNotNull(world[bones[index].parentIndex]).compose(local)
            }
        }
        return Pose(
            local = localTransforms.toList(),
            world = world.map { checkNotNull(it) },
        )
    }
}
