package org.oncraft.physics

internal data class CcdStepResult(
    val active: Boolean,
    val solvedContacts: List<SolvedContact>,
    val handledPairs: List<String>,
    val remainingImpactCapacity: Int,
)

internal class ContinuousCollisionSolver(private val solver: ContactSolver) {

    fun advance(
        bodies: List<PhysicsBody>,
        starts: Map<String, Transform>,
        fixedDt: Float,
    ): CcdStepResult {
        val movingIds = sortedSetOf<String>()
        for (body in bodies) {
            val start = starts.getValue(body.entityId)
            val moved = start.x != body.x || start.y != body.y
            if (moved && (body.type == BodyType.KINEMATIC || body.motionMode == MotionMode.CONTINUOUS)) {
                movingIds += body.entityId
            }
        }
        if (movingIds.isEmpty()) return CcdStepResult(false, emptyList(), emptyList(), MAX_IMPACTS)

        val trajectories = bodies.map { body ->
            val start = starts.getValue(body.entityId)
            if (body.entityId in movingIds) {
                CcdTrajectory(body, start.x.toDouble(), start.y.toDouble(), body.x.toDouble(), body.y.toDouble())
            } else {
                CcdTrajectory(body, body.x.toDouble(), body.y.toDouble(), body.x.toDouble(), body.y.toDouble())
            }
        }
        val trajectoriesById = trajectories.associateByTo(sortedMapOf()) { it.body.entityId }
        val solvedContacts = mutableListOf<SolvedContact>()
        val handledPairs = mutableListOf<String>()
        var time = 0.0
        var iterations = 0
        var reachedTargets = false
        advanceTo(trajectories, movingIds, time)

        while (iterations < MAX_CCD_ITERATIONS && solvedContacts.size < MAX_IMPACTS) {
            iterations++
            val hits = earliestHits(trajectories, movingIds, time)
            if (hits.isEmpty()) {
                advanceToTargets(trajectories, movingIds)
                reachedTargets = true
                break
            }

            time = hits.minOf { it.time }.coerceAtLeast(time)
            advanceTo(trajectories, movingIds, time)
            handledPairs += hits.map { it.pairKey }
            val contacts = hits.sortedBy { it.pairKey }.map(::contactAt)
            val remainingCapacity = MAX_IMPACTS - solvedContacts.size
            val solved = solver.solveVelocity(contacts.take(remainingCapacity))
            if (solved.isEmpty()) break
            solvedContacts += solved

            if (time >= 1.0) {
                reachedTargets = true
                break
            }
            for (contact in contacts.take(remainingCapacity)) {
                updateDynamicTarget(contact.first, trajectoriesById, movingIds, fixedDt, time)
                updateDynamicTarget(contact.second, trajectoriesById, movingIds, fixedDt, time)
            }
        }

        if (!reachedTargets && iterations >= MAX_CCD_ITERATIONS) {
            advanceTo(trajectories, movingIds, time)
        }
        return CcdStepResult(
            true,
            solvedContacts,
            handledPairs,
            MAX_IMPACTS - solvedContacts.size,
        )
    }

    fun moveKinematic(
        body: PhysicsBody,
        otherBodies: List<PhysicsBody>,
        target: Transform,
        fixedDt: Float,
    ): Transform {
        val startX = body.x
        val startY = body.y
        val startAngle = body.angle
        body.setPose(startX, startY, target.angle)
        val moving = CcdTrajectory(
            body,
            startX.toDouble(),
            startY.toDouble(),
            target.x.toDouble(),
            target.y.toDouble(),
        )
        var earliest: ToiHit? = null
        for (other in otherBodies) {
            if (other === body || !body.filter.collidesWith(other.filter)) continue
            val fixed = CcdTrajectory(
                other,
                other.x.toDouble(),
                other.y.toDouble(),
                other.x.toDouble(),
                other.y.toDouble(),
            )
            val first: CcdTrajectory
            val second: CcdTrajectory
            if (body.entityId < other.entityId) {
                first = moving
                second = fixed
            } else {
                first = fixed
                second = moving
            }
            if (!SweptAabb.overlaps(first.sweptAabb(0.0), second.sweptAabb(0.0))) continue
            val hit = TimeOfImpact.between(first, second, 0.0) ?: continue
            if (earliest == null || hit.time < earliest.time - TOI_EQUALITY_TOLERANCE ||
                (hit.time <= earliest.time + TOI_EQUALITY_TOLERANCE && hit.pairKey < earliest.pairKey)
            ) {
                earliest = hit
            }
        }

        val actual = if (earliest == null) {
            target
        } else {
            val pose = moving.poseAt(earliest.time)
            Transform(pose.x.toFloat(), pose.y.toFloat(), target.angle)
        }
        body.setPose(actual.x, actual.y, actual.angle)
        val inverseDt = 1f / fixedDt
        body.setKinematicVelocity(
            Vec2((actual.x - startX) * inverseDt, (actual.y - startY) * inverseDt),
            (actual.angle - startAngle) * inverseDt,
        )
        return actual
    }

    private fun earliestHits(
        trajectories: List<CcdTrajectory>,
        movingIds: Set<String>,
        fromTime: Double,
    ): List<ToiHit> {
        var earliest = Double.POSITIVE_INFINITY
        val hits = mutableListOf<ToiHit>()
        for (firstIndex in trajectories.indices) {
            val first = trajectories[firstIndex]
            for (secondIndex in firstIndex + 1 until trajectories.size) {
                val second = trajectories[secondIndex]
                if (first.body.entityId !in movingIds && second.body.entityId !in movingIds) continue
                if (first.body.type != BodyType.DYNAMIC && second.body.type != BodyType.DYNAMIC) continue
                if (!first.body.filter.collidesWith(second.body.filter)) continue
                if (!SweptAabb.overlaps(first.sweptAabb(fromTime), second.sweptAabb(fromTime))) continue
                val hit = TimeOfImpact.between(first, second, fromTime) ?: continue
                if (hit.time < earliest - TOI_EQUALITY_TOLERANCE) {
                    earliest = hit.time
                    hits.clear()
                    hits += hit
                } else if (hit.time <= earliest + TOI_EQUALITY_TOLERANCE) {
                    earliest = minOf(earliest, hit.time)
                    hits += hit
                }
            }
        }
        return hits
    }

    private fun contactAt(hit: ToiHit): BodyContact {
        val first = hit.first.body
        val second = hit.second.body
        val manifold = ConvexNarrowphase.collide(first, second) ?: ContactManifold(
            first.entityId,
            second.entityId,
            Vec2(hit.witness.normal.x.toFloat(), hit.witness.normal.y.toFloat()),
            listOf(
                ContactPoint(
                    Vec2(hit.witness.position.x.toFloat(), hit.witness.position.y.toFloat()),
                    0f,
                ),
            ),
        )
        return BodyContact(first, second, manifold)
    }

    private fun updateDynamicTarget(
        body: PhysicsBody,
        trajectories: Map<String, CcdTrajectory>,
        movingIds: MutableSet<String>,
        fixedDt: Float,
        time: Double,
    ) {
        if (body.type != BodyType.DYNAMIC) return
        val trajectory = trajectories.getValue(body.entityId)
        trajectory.startX = body.x.toDouble()
        trajectory.startY = body.y.toDouble()
        trajectory.startTime = time
        val remainingDt = fixedDt.toDouble() * (1.0 - time)
        trajectory.targetX = trajectory.startX + body.linearVelocity.x.toDouble() * remainingDt
        trajectory.targetY = trajectory.startY + body.linearVelocity.y.toDouble() * remainingDt
        movingIds += body.entityId
    }

    private fun advanceTo(trajectories: List<CcdTrajectory>, movingIds: Set<String>, time: Double) {
        for (trajectory in trajectories) {
            if (trajectory.body.entityId !in movingIds) continue
            val pose = trajectory.poseAt(time)
            trajectory.body.setPosition(pose.x.toFloat(), pose.y.toFloat())
        }
    }

    private fun advanceToTargets(trajectories: List<CcdTrajectory>, movingIds: Set<String>) {
        for (trajectory in trajectories) {
            if (trajectory.body.entityId !in movingIds) continue
            trajectory.body.setPosition(trajectory.targetX.toFloat(), trajectory.targetY.toFloat())
        }
    }

    private companion object {
        const val MAX_CCD_ITERATIONS = 64
        const val MAX_IMPACTS = 32
        const val TOI_EQUALITY_TOLERANCE = 1.0e-7
    }
}
