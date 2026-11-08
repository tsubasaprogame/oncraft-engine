package org.oncraft.render.lwjgl

import org.joml.Matrix3f
import org.joml.Matrix4f
import org.joml.Vector3f
import org.oncraft.render.api.RenderPoint
import org.oncraft.render.api.RenderShip
import kotlin.test.Test
import kotlin.test.assertEquals

class ShipInstanceBatchTest {
    @Test
    fun `packs model normal and color with stable ship ordering`() {
        val player = ship("player", player = true, x = 100f, y = 200f)
        val npc = ship("npc", player = false, x = 300f, y = 400f)
        val instances = ShipInstanceBatch.build(listOf(player, npc))
        val packed = InstancePacker.pack(instances)

        assertEquals(2, instances.size)
        assertEquals(56, packed.size)
        assertEquals(100f / SceneGeometry.WORLD_SCALE, packed[12], 0.0001f)
        assertEquals(-200f / SceneGeometry.WORLD_SCALE, packed[14], 0.0001f)
        assertEquals(0.15f, packed[25], 0.0001f)
        assertEquals(1.0f, packed[53], 0.0001f)
    }

    @Test
    fun `packs color at the end of the twenty eight float stride`() {
        val instance = MeshInstance(Matrix4f(), Matrix3f(), Vector3f(0.2f, 0.4f, 0.6f))

        val packed = InstancePacker.pack(listOf(instance))

        assertEquals(28, packed.size)
        assertEquals(0.2f, packed[25], 0.0001f)
        assertEquals(0.4f, packed[26], 0.0001f)
        assertEquals(0.6f, packed[27], 0.0001f)
    }

    @Test
    fun `packs into reusable storage without changing the layout`() {
        val instance = MeshInstance(Matrix4f(), Matrix3f(), Vector3f(0.2f, 0.4f, 0.6f))
        val storage = FloatArray(56)

        val packed = InstancePacker.packInto(listOf(instance), storage)

        assertEquals(56, packed.size)
        assertEquals(0.2f, packed[25], 0.0001f)
        assertEquals(0.4f, packed[26], 0.0001f)
        assertEquals(0.6f, packed[27], 0.0001f)
        assertEquals(56, storage.size)
    }

    private fun ship(id: String, player: Boolean, x: Float, y: Float) = RenderShip(
        id = id,
        player = player,
        position = RenderPoint(x, y),
        heading = 0.0,
        speed = 0.0,
        hullHp = 100,
        maxHullHp = 100,
        shieldHp = 0,
        maxShieldHp = 0,
        modelId = "cube",
    )
}
