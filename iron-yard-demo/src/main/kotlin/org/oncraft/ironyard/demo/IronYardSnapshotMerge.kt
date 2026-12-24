package org.oncraft.ironyard.demo

import org.oncraft.render.api.RenderIronYardMesh
import org.oncraft.render.api.RenderSnapshot

private const val MAX_MERGED_SOUNDS = 32

/**
 * Merge two IRON YARD snapshots collapsed by the TCP writer before either reached
 * the socket (`pending` older, `next` newer).
 *
 * `buildMeshes` consumes `changed` flags when building a snapshot, so plain
 * last-wins coalescing would drop unsent vertex updates and sound events until the
 * next periodic refresh (or forever for geometry). Here the newest transforms,
 * HUD fields and objects win, while geometry, full marks and sound events queued
 * in `pending` and not superseded by `next` are carried forward.
 *
 * Pure and deterministic: no clocks, no RNG, stable list iteration order.
 */
internal fun mergeIronYardSnapshots(pending: RenderSnapshot, next: RenderSnapshot): RenderSnapshot {
    val mergedHud = run {
        val pHud = pending.ironYardHud ?: return@run next.ironYardHud
        val nHud = next.ironYardHud ?: return@run next.ironYardHud
        if (pHud.sound.isEmpty()) {
            nHud
        } else {
            val combined = pHud.sound + nHud.sound
            val sound = if (combined.size > MAX_MERGED_SOUNDS) combined.takeLast(MAX_MERGED_SOUNDS) else combined
            nHud.copy(sound = sound)
        }
    }

    val mergedScene = run {
        val pScene = pending.ironYardScene ?: return@run next.ironYardScene
        val nScene = next.ironYardScene ?: return@run next.ironYardScene

        val pendingGeo = HashMap<Int, RenderIronYardMesh>()
        for (m in pScene.meshes) {
            if (m.positions.isNotEmpty()) pendingGeo[m.id] = m
        }
        var meshesChanged = false
        val meshes = if (pendingGeo.isEmpty()) {
            nScene.meshes
        } else {
            nScene.meshes.map { m ->
                if (m.positions.isNotEmpty()) {
                    m
                } else {
                    val p = pendingGeo[m.id]
                    if (p != null) {
                        meshesChanged = true
                        m.copy(positions = p.positions, normals = p.normals, indices = p.indices)
                    } else {
                        m
                    }
                }
            }
        }

        // `marks` is always a full 240-slot buffer whenever `marksChanged` is true.
        val carryMarks = !nScene.marksChanged && pScene.marksChanged && pScene.marks.isNotEmpty()
        val marks = if (carryMarks) pScene.marks else nScene.marks
        val marksChanged = nScene.marksChanged || carryMarks

        if (!meshesChanged && marksChanged == nScene.marksChanged && marks === nScene.marks) {
            nScene
        } else {
            nScene.copy(meshes = if (meshesChanged) meshes else nScene.meshes, marks = marks, marksChanged = marksChanged)
        }
    }

    if (mergedHud === next.ironYardHud && mergedScene === next.ironYardScene) return next
    return next.copy(ironYardHud = mergedHud, ironYardScene = mergedScene)
}
