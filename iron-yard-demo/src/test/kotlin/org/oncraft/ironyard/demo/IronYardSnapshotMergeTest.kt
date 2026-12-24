package org.oncraft.ironyard.demo

import java.nio.charset.StandardCharsets
import org.junit.jupiter.api.Test
import org.oncraft.render.api.RenderIronYardHud
import org.oncraft.render.api.RenderIronYardMesh
import org.oncraft.render.api.RenderIronYardScene
import org.oncraft.render.api.RenderIronYardSound
import org.oncraft.render.api.RenderJson
import org.oncraft.render.api.RenderSnapshot
import org.oncraft.render.api.RenderVector3
import org.oncraft.render.api.RenderWorldPhase
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class IronYardSnapshotMergeTest {
    private fun mesh(id: Int, positions: List<Double>, posX: Double = 0.0) = RenderIronYardMesh(
        id = id,
        objectIndex = -1,
        positions = positions,
        indices = listOf(0, 1, 2),
        color = "#c43421",
        position = RenderVector3(posX, 0.0, 0.0),
    )

    private fun snap(
        tick: Long,
        meshes: List<RenderIronYardMesh> = emptyList(),
        marks: List<Double> = emptyList(),
        marksChanged: Boolean = false,
        sounds: List<RenderIronYardSound> = emptyList(),
        seq: Long = tick,
    ) = RenderSnapshot(
        sequence = seq,
        tick = tick,
        systemId = "iron-yard",
        worldPhase = RenderWorldPhase.RESOLVING,
        ships = emptyList(),
        bodies = emptyList(),
        ironYardHud = RenderIronYardHud(sound = sounds),
        ironYardScene = RenderIronYardScene(
            objects = emptyList(),
            meshes = meshes,
            marks = marks,
            marksChanged = marksChanged,
        ),
    )

    @Test
    fun `merge carries unsent positions into newer snapshot without clobbering newer fields`() {
        val p = snap(
            tick = 10,
            meshes = listOf(mesh(1001, listOf(1.0, 2.0, 3.0)), mesh(1002, listOf(4.0, 5.0, 6.0))),
        )
        val n = snap(
            tick = 11,
            meshes = listOf(
                mesh(1001, emptyList(), posX = 55.0),
                mesh(1002, listOf(7.0, 8.0, 9.0), posX = 66.0),
                mesh(1003, emptyList(), posX = 77.0),
            ),
        )
        val merged = mergeIronYardSnapshots(p, n)
        assertEquals(11, merged.tick)
        val m1 = merged.ironYardScene!!.meshes.first { it.id == 1001 }
        assertEquals(listOf(1.0, 2.0, 3.0), m1.positions)
        assertEquals(55.0, m1.position.x, "newer transform wins over older geometry")
        val m2 = merged.ironYardScene!!.meshes.first { it.id == 1002 }
        assertEquals(listOf(7.0, 8.0, 9.0), m2.positions, "newer geometry supersedes pending")
        val m3 = merged.ironYardScene!!.meshes.first { it.id == 1003 }
        assertTrue(m3.positions.isEmpty(), "ids absent from pending stay cache-only")
    }

    @Test
    fun `merge never resurrects meshes dropped by next and handles null scenes`() {
        val p = snap(tick = 1, meshes = listOf(mesh(2001, listOf(1.0, 2.0, 3.0))))
        val n = snap(tick = 2, meshes = emptyList())
        val merged = mergeIronYardSnapshots(p, n)
        assertTrue(merged.ironYardScene!!.meshes.none { it.id == 2001 }, "dropped mesh stays dropped")
        assertSame(n.ironYardScene, merged.ironYardScene, "nothing merged reuses next scene instance")

        val nullNext = n.copy(ironYardScene = null)
        val mergedNull = mergeIronYardSnapshots(p, nullNext)
        assertSame(nullNext, mergedNull)
    }

    @Test
    fun `merge carries pending marks when next does not resend and concatenates sounds chronologically`() {
        val pMarks = listOf(1.0, 2.0, 3.0)
        val pSounds = (0 until 30).map { RenderIronYardSound(kind = "hit", strength = it.toDouble()) }
        val nSounds = (30 until 35).map { RenderIronYardSound(kind = "boom", strength = it.toDouble()) }
        val p = snap(tick = 5, marks = pMarks, marksChanged = true, sounds = pSounds)
        val n = snap(tick = 6, sounds = nSounds)
        val merged = mergeIronYardSnapshots(p, n)
        val scene = assertNotNull(merged.ironYardScene)
        assertTrue(scene.marksChanged)
        assertEquals(pMarks, scene.marks)
        val sounds = merged.ironYardHud!!.sound
        assertEquals(32, sounds.size)
        assertEquals(nSounds.last().strength, sounds.last().strength)
        assertEquals(pSounds[3].strength, sounds.first().strength, "oldest overflow dropped, chronological order kept")

        // Next full marks overwrite always win over older pending marks.
        val nMarks = listOf(9.0, 9.0)
        val nFull = snap(tick = 7, marks = nMarks, marksChanged = true)
        val mergedFull = mergeIronYardSnapshots(p, nFull)
        assertEquals(nMarks, mergedFull.ironYardScene!!.marks)
        assertTrue(mergedFull.ironYardScene!!.marksChanged)
    }

    @Test
    fun `merge returns next untouched when there is nothing extra to carry`() {
        val p = snap(tick = 1)
        val n = snap(tick = 2)
        assertSame(n, mergeIronYardSnapshots(p, n))
    }

    @Test
    fun `heavy battle incremental and forced full sync snapshots stay far below 8 MiB client cap`() {
        val host = IronYardDemoSimulation()
        try {
            host.simulation.handleAction("tune:1:4")
            host.simulation.handleAction("go", null)
            val clientCapBytes = 8 * 1024 * 1024
            var maxIncremental = 0L
            for (tick in 1..600) {
                if (tick == 1) host.simulation.keyDown("KeyW", false)
                if (tick % 90 == 0) host.simulation.keyDown("KeyD", false)
                if (tick % 90 == 30) {
                    host.simulation.keyUp("KeyD")
                    host.simulation.keyDown("KeyA", false)
                }
                if (tick % 90 == 60) host.simulation.keyUp("KeyA")
                if (tick % 200 == 0) host.simulation.keyDown("ShiftLeft", false)
                if (tick % 200 == 80) host.simulation.keyUp("ShiftLeft")
                val s = host.stepTick() ?: continue
                val bytes = RenderJson.encode(s).toByteArray(StandardCharsets.UTF_8).size.toLong()
                maxIncremental = maxOf(maxIncremental, bytes)
            }
            assertTrue(maxIncremental < 2_000_000, "max incremental snapshot $maxIncremental bytes must stay under 2 MB")

            host.requestFullGeometrySync()
            val full = assertNotNull(host.stepTick())
            val fullBytes = RenderJson.encode(full).toByteArray(StandardCharsets.UTF_8).size
            assertTrue(fullBytes < clientCapBytes / 2, "full sync $fullBytes must stay under half the 8 MiB cap")

            val meshes = full.ironYardScene!!.meshes
            val geoMeshes = meshes.filter { it.positions.isNotEmpty() }
            assertTrue(geoMeshes.isNotEmpty(), "forced full sync carries geometry")
            for (m in geoMeshes) {
                assertTrue(m.normals.isEmpty(), "normals are computed on client, never sent: id=${m.id}")
                if (m.id in 1_000_000 until 3_000_000) {
                    assertTrue(m.indices.isEmpty(), "stock/fam reuse base IYS1 indices on client: id=${m.id}")
                }
            }
            // Procedural `built` contract verified on a clean tuned car (bumper on the wrecked
            // car above may legitimately be torn off / inactive after 10s of crashes).
            val cleanSim = IronYardSimulation()
            cleanSim.handleAction("tune:1:4")
            val cleanSnap = IronYardPresentation().snapshot(cleanSim, 0.0, 1L, 1L)
            val builtGeo = cleanSnap.ironYardScene!!.meshes.filter { it.id in 1000..999_999 }
            assertTrue(builtGeo.isNotEmpty(), "tuned bumper has procedural built meshes")
            assertTrue(builtGeo.all { it.indices.isNotEmpty() && it.positions.isNotEmpty() })
            assertTrue(builtGeo.all { it.normals.isEmpty() })

            // Periodic tick % 120 no longer forces full mesh resend without geometry changes.
            val tracker = IronYardMeshTracker()
            IronYardVisuals.buildMeshes(host.simulation, tracker, tick = 120L, sequence = 120L, forceFullGeometry = false)
            val at240 = IronYardVisuals.buildMeshes(host.simulation, tracker, tick = 240L, sequence = 240L, forceFullGeometry = false)
            val stockAt240 = at240.filter { it.id in 1_000_000 until 2_000_000 }
            assertTrue(stockAt240.isNotEmpty())
            assertTrue(
                stockAt240.count { it.positions.isNotEmpty() } < stockAt240.size / 4,
                "tick 240 (multiple of 120) no longer forces full stock geometry refresh (${stockAt240.count { it.positions.isNotEmpty() }}/${stockAt240.size} have positions)",
            )
        } finally {
            host.close()
        }
    }
}
