package org.oncraft.fps

import org.junit.jupiter.api.Assumptions
import org.junit.jupiter.api.Test
import org.oncraft.physics.jolt.JoltRuntime
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FpsWorldTest {
    private fun assumeJolt() {
        val availability = JoltRuntime.availability()
        Assumptions.assumeTrue(
            availability.available,
            "Jolt Physics is unavailable: ${availability.reason}",
        )
    }

    @Test
    fun `player settles on the floor`() {
        assumeJolt()

        FpsWorld().use { world ->
            repeat(120) { world.step() }
            val state = world.snapshot().player
            assertTrue(state.onGround, "player should be grounded")
            assertEquals(0.9f, state.position.y, 0.08f)
            assertEquals(FpsWorld.PLAYER_START_Z, state.position.z, 0.1f)
        }
    }

    @Test
    fun `forward input moves the player`() {
        assumeJolt()

        FpsWorld().use { world ->
            repeat(60) { world.step() }
            val start = world.snapshot().player.position
            repeat(60) {
                world.setInput(FpsInput(moveZ = 1f))
                world.step()
            }
            val end = world.snapshot().player.position
            assertTrue(end.z > start.z + 2f, "expected forward movement, got $end")
            assertTrue(abs(end.x - start.x) < 0.2f)
            assertTrue(end.y > 0.7f && end.y < 1.1f)
        }
    }

    @Test
    fun `mouse look changes yaw and clamps pitch`() {
        assumeJolt()

        FpsWorld().use { world ->
            world.setInput(FpsInput(lookYawDelta = 100f, lookPitchDelta = 10_000f))
            world.step()
            val state = world.snapshot()
            assertEquals(0.25f, state.player.yaw, 1e-4f)
            assertEquals(world.playerConfig.maxPitchRadians, state.player.pitch, 1e-4f)

            world.setInput(FpsInput(lookYawDelta = -400f))
            world.step()
            assertEquals(-0.75f, world.snapshot().player.yaw, 1e-4f)
        }
    }

    @Test
    fun `hitscan damages a target and consumes ammo`() {
        assumeJolt()

        FpsWorld().use { world ->
            repeat(30) { world.step() }
            world.setInput(FpsInput(fire = true))
            world.step()

            val snapshot = world.snapshot()
            val target = snapshot.targets.first { it.id == "target-1" }
            assertEquals(FpsWorld.TARGET_HEALTH - world.weaponConfig.damage, target.health)
            assertEquals(world.weaponConfig.magazineSize - 1, snapshot.weapon.ammo)
            assertEquals(1, snapshot.shots.size)
            assertEquals("target-1", snapshot.shots.first().hitTargetId)
            assertTrue(snapshot.shots.first().damage > 0)
        }
    }

    @Test
    fun `fire rate limits shots`() {
        assumeJolt()

        FpsWorld().use { world ->
            world.setInput(FpsInput(fire = true))
            repeat(10) {
                world.setInput(FpsInput(fire = true))
                world.step()
            }
            val snapshot = world.snapshot()
            assertEquals(2, snapshot.weapon.shotsFired)
            assertEquals(world.weaponConfig.magazineSize - 2, snapshot.weapon.ammo)
        }
    }

    @Test
    fun `empty magazine reloads`() {
        assumeJolt()

        FpsWorld(weaponConfig = FpsWeaponConfig(magazineSize = 2, fireIntervalTicks = 1, reloadTicks = 5))
            .use { world ->
                repeat(2) {
                    world.setInput(FpsInput(fire = true))
                    world.step()
                }
                assertEquals(0, world.snapshot().weapon.ammo)

                world.setInput(FpsInput(fire = true))
                world.step()
                assertTrue(world.snapshot().weapon.reloadTicksRemaining > 0)

                repeat(5) { world.step() }
                assertEquals(2, world.snapshot().weapon.ammo)
            }
    }

    @Test
    fun `reset restores player ammo and targets`() {
        assumeJolt()

        FpsWorld().use { world ->
            world.setInput(FpsInput(moveZ = 1f, fire = true))
            repeat(30) { world.step() }
            world.setInput(FpsInput(reset = true))
            world.step()

            val snapshot = world.snapshot()
            assertEquals(FpsWorld.PLAYER_START_Z, snapshot.player.position.z, 0.1f)
            assertEquals(world.weaponConfig.magazineSize, snapshot.weapon.ammo)
            assertTrue(snapshot.targets.all { it.health == it.maxHealth })
            assertTrue(snapshot.shots.isEmpty())
        }
    }

    @Test
    fun `simulation is deterministic`() {
        assumeJolt()

        fun run(): FpsSnapshot {
            FpsWorld().use { world ->
                repeat(20) { world.step() }
                repeat(120) {
                    world.setInput(
                        FpsInput(
                            moveZ = 0.6f,
                            moveX = 0.2f,
                            lookYawDelta = 3f,
                            fire = it % 3 == 0,
                        ),
                    )
                    world.step()
                }
                return world.snapshot()
            }
        }

        val first = run()
        val second = run()
        assertEquals(first.player.position, second.player.position)
        assertEquals(first.player.yaw, second.player.yaw)
        assertEquals(first.weapon.ammo, second.weapon.ammo)
        assertEquals(first.targets.map { it.health }, second.targets.map { it.health })
        assertEquals(first.shots.size, second.shots.size)
    }
}
