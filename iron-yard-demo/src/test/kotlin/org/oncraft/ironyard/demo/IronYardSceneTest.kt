package org.oncraft.ironyard.demo

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class IronYardSceneTest {
    @Test
    fun `scene pack contains the converted spline scene`() {
        val scene = IronYardScene.shared
        assertEquals(1470, scene.objects.size)
        assertEquals(322, scene.geometries.size)
        assertEquals(304673, scene.geometries.sumOf { it.vertexCount })
        assertEquals(267711, scene.geometries.sumOf { it.triangleCount })
        assertEquals(9, scene.cars.size)
        for (i in 0 until 9) {
            val car = scene.cars[i]
            assertEquals(IronYardData.names[i], car.name)
            assertTrue(car.parts.containsKey("hood"), "car $i hood")
            assertTrue(car.parts.containsKey("wheelFL"), "car $i wheelFL")
            assertTrue(car.parts.containsKey("doorL"), "car $i doorL")
            assertFalse(IronYardScene.shared.geometryFor(scene.objects[car.parts.getValue("hood").objectIndex]) == null)
        }
    }

    @Test
    fun `scene contains props trash and fx pools`() {
        val scene = IronYardScene.shared
        assertEquals(46, scene.props.size)
        assertEquals(12, scene.props.map { it.type }.toSet().size)
        val drum = scene.props.first { it.code == "01" }
        assertEquals("DRUMX", drum.type)
        assertTrue(drum.pieces.isNotEmpty())
        assertTrue(drum.pieces.all { it.geometryBounds[3] >= it.geometryBounds[0] })
        assertEquals(8, scene.trashObjects.size)
        assertEquals(setOf("Fire", "Smoke", "Scorch", "Oil"), scene.fxPools.keys)
        assertEquals(3, scene.fxPools.getValue("Fire").size)
        assertEquals(6, scene.fxPools.getValue("Oil").size)
        assertNotNull(scene.objectsByName["DerbyCam"])
        assertNotNull(scene.objectsByName["BrakeTrails"])
    }

    @Test
    fun `spec matches the original script for stock and presets`() {
        val scene = IronYardScene.shared
        val expectedStock = listOf(
            Triple(1.150000, 810.816000, 1.0),
            Triple(0.940000, 884.976000, 1.0),
            Triple(1.440000, 710.000000, 1.0),
            Triple(1.320000, 735.000000, 1.0),
            Triple(0.810000, 914.640000, 1.0),
            Triple(1.220000, 790.000000, 1.0),
            Triple(1.530000, 750.000000, 1.0),
            Triple(1.180000, 875.088000, 1.0),
            Triple(0.890000, 939.360000, 1.0),
        )
        for (i in 0 until 9) {
            val car = IronYardCar(i, scene.cars[i])
            assertEquals(expectedStock[i].first, car.m, 1e-9, "mass $i")
            assertEquals(expectedStock[i].second, car.power, 1e-6, "power $i")
            assertEquals(expectedStock[i].third, car.setup.thrust, 1e-9, "thrust $i")
            assertEquals(32.0, car.setup.drain, 1e-9)
            assertEquals(1.64, car.setup.boost, 1e-9)
        }
        val expectedPresets = listOf(
            doubleArrayOf(1.307387, 868.873333, 1.023503, 1.122222, 28.667, 1.5700),
            doubleArrayOf(1.166387, 1006.146667, 0.894657, 1.073333, 39.778, 1.8033),
            doubleArrayOf(1.181942, 848.420000, 1.206553, 0.828889, 33.111, 1.6633),
        )
        for ((pi, preset) in IronYardData.presets.withIndex()) {
            val car = IronYardCar(7, scene.cars[7])
            preset.copyInto(car.cfg)
            car.spec()
            val exp = expectedPresets[pi]
            assertEquals(exp[0], car.m, 1e-5, "preset $pi mass")
            assertEquals(exp[1], car.power, 1e-4, "preset $pi power")
            assertEquals(exp[2], car.setup.thrust, 1e-5, "preset $pi thrust")
            assertEquals(exp[3], car.setup.grip, 1e-5, "preset $pi grip")
            assertEquals(exp[4], car.setup.drain, 1e-2, "preset $pi drain")
            assertEquals(exp[5], car.setup.boost, 1e-4, "preset $pi boost")
        }
    }

    @Test
    fun `paint resolves body glass and roof colors`() {
        val scene = IronYardScene.shared
        val car = IronYardCar(0, scene.cars[0])
        assertEquals(IronYardData.native[0], car.paintColor("hood"))
        assertEquals(100, car.paintAlpha("hood"))
        car.cfg[0] = 4
        assertEquals("#2779dc", car.paintColor("doorL"))
        assertEquals(83, car.paintAlpha("doorL"))
        car.cfg[13] = 7
        assertEquals("#a552cb", car.paintColor("roof"))
        car.cfg[12] = 3
        assertEquals("#101318", car.paintColor("wind"))
        assertEquals(78, car.paintAlpha("wind"))
        car.cfg[0] = 10
        car.custom[0] = "#123456"
        assertEquals("#123456", car.paintColor("hood"))
        val baja = IronYardCar(6, scene.cars[6])
        assertEquals("#f4efe2", baja.paintColor("roof"))
    }

    @Test
    fun `procedural tuning builds finite meshes for every car kind and level`() {
        val scene = IronYardScene.shared
        var parts = 0
        for (car in 0 until 9) {
            val sceneCar = scene.cars[car]
            val w = IronYardData.params[car][0]
            val l = IronYardData.params[car][1]
            val r = IronYardData.params[car][2]
            val dims = IronYardData.dims[car]
            for (kind in 1..11) {
                for (level in 0..9) {
                    val built = IronYardBuild.build(car, w, l, r, dims, kind, level)
                    assertTrue(built.isNotEmpty(), "car $car kind $kind level $level")
                    for (part in built) {
                        assertTrue(part.meshes.isNotEmpty(), "meshes ${part.key}")
                        for ((mat, mesh) in part.meshes) {
                            assertTrue(mesh.vertices.isNotEmpty(), "car $car kind $kind level $level $mat")
                            assertTrue(mesh.vertices.all { it.isFinite() }, "finite car $car kind $kind level $level $mat")
                            assertTrue(mesh.indices.size % 3 == 0)
                            assertTrue(mesh.indices.all { it in 0 until mesh.vertices.size / 3 })
                            parts++
                        }
                    }
                }
            }
        }
        assertTrue(parts > 1000)
    }
}
