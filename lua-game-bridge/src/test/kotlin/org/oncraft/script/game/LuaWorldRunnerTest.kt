package org.oncraft.script.game

import org.junit.jupiter.api.Test
import org.oncraft.core.errors.Result
import org.oncraft.net.NetCommand
import org.oncraft.script.lua.LuaScriptConfig
import org.oncraft.script.lua.LuaScriptErrorCode
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class LuaWorldRunnerTest {

    private val thrustScript = """
        function think(self)
            host.submit("thrust", { amount = "1" })
        end
    """.trimIndent()

    private val idleScript = """
        function think(self)
            return self
        end
    """.trimIndent()

    @Test
    fun `one successful call is applied exactly once at the next step`() {
        val world = worldOf("player-1")
        val runner = runnerOf(world, thrustScript)

        val call = runner.call("player-1").getOrThrow()
        assertEquals(1, call.commands.size)
        assertEquals(NetCommand("thrust", mapOf("amount" to "1.0")), call.commands.single())
        assertEquals(0L, world.tick)

        val first = runner.step().getOrThrow()
        assertEquals(1L, first.tick)
        assertEquals(listOf("player-1"), first.applied.map { applied -> applied.playerId })
        assertEquals(1, first.applied.single().commands.size)
        assertEquals(1, runner.commands.size)
        val afterOne = world.snapshot()

        val second = runner.step().getOrThrow()
        assertEquals(2L, second.tick)
        assertTrue(second.applied.isEmpty())
        assertEquals(1, runner.commands.size, "no command may be replayed")
        assertTrue(
            world.snapshot().players.single().vx < afterOne.players.single().vx,
            "the second step must only apply drag",
        )
    }

    @Test
    fun `call alone never mutates the world`() {
        val world = worldOf("player-1")
        val runner = runnerOf(world, thrustScript)
        val before = world.snapshot()

        val call = runner.call("player-1").getOrThrow()

        assertEquals(before, world.snapshot())
        assertEquals(0L, call.tick)
        assertEquals(0L, world.tick)
    }

    @Test
    fun `a second call before the step is rejected as pending`() {
        val world = worldOf("player-1")
        val runner = runnerOf(world, thrustScript)

        runner.call("player-1").getOrThrow()

        assertEquals(LuaWorldErrorCode.PENDING_CALL, failureCode(runner.call("player-1")))
        assertEquals(0L, world.tick)
    }

    @Test
    fun `wrong and unknown players are rejected`() {
        val world = worldOf("player-1", "player-2")
        val runner = runnerOf(world, idleScript, playerId = "player-1")

        assertEquals(LuaWorldErrorCode.WRONG_PLAYER, failureCode(runner.call("player-2")))
        assertEquals(LuaWorldErrorCode.UNKNOWN_PLAYER, failureCode(runner.call("ghost")))
    }

    @Test
    fun `create rejects a spec for a player the world does not contain`() {
        val world = worldOf("player-2")
        val result = LuaWorldRunner.create(
            world,
            listOf(
                LuaWorldPlayer(
                    playerId = "player-1",
                    scriptName = "missing.lua",
                    scriptSource = idleScript,
                ),
            ),
        )

        assertEquals(LuaWorldErrorCode.UNKNOWN_PLAYER, failureCode(result))
    }

    @Test
    fun `cadence controls how often the script runs`() {
        val world = worldOf("player-1")
        val runner = runnerOf(world, thrustScript, cadenceTicks = 3)

        repeat(7) { runner.tick().getOrThrow() }

        assertEquals(7L, world.tick)
        assertEquals(3, runner.callCount, "calls happen at ticks 0, 3 and 6")
    }

    @Test
    fun `invalid payload is a stable failure and is never applied`() {
        val invalidCommands = listOf(
            """host.submit("thrust", { amount = "fast" })""",
            """host.submit("thrust", { amount = "1", extra = "x" })""",
            """host.submit("thrust", {})""",
        )
        invalidCommands.forEach { body ->
            val world = worldOf("player-1")
            val runner = runnerOf(
                world,
                "function think(self)\n$body\nend",
            )

            assertEquals(
                LuaWorldErrorCode.INVALID_COMMAND_PAYLOAD,
                failureCode(runner.call("player-1")),
                "body should be rejected: $body",
            )
            assertEquals(0L, world.tick)
            assertTrue(runner.commands.isEmpty())

            val step = runner.step().getOrThrow()
            assertEquals(1L, step.tick)
            assertTrue(step.applied.isEmpty())
        }
    }

    @Test
    fun `commands outside the allowlist are rejected even with a permissive caller config`() {
        val world = worldOf("player-1")
        val runner = runnerOf(
            world,
            """
            function think(self)
                host.submit("teleport", { amount = "1" })
            end
            """.trimIndent(),
            config = LuaScriptConfig(allowCommands = setOf("thrust", "teleport")),
        )

        assertEquals(LuaWorldErrorCode.COMMAND_REJECTED, failureCode(runner.call("player-1")))
        assertEquals(LuaScriptErrorCode.COMMAND_NOT_ALLOWED, luaCodeOf(runner.call("player-1")))
        assertTrue(runner.commands.isEmpty())
    }

    @Test
    fun `budget and forbidden globals surface as stable failures`() {
        val budgetWorld = worldOf("player-1")
        val budgetRunner = runnerOf(
            budgetWorld,
            """
            function think(self)
                while true do end
            end
            """.trimIndent(),
            config = LuaScriptConfig(maxInstructions = 2_000),
        )
        assertEquals(LuaWorldErrorCode.SCRIPT_BUDGET, failureCode(budgetRunner.call("player-1")))
        assertEquals(LuaScriptErrorCode.BUDGET, luaCodeOf(budgetRunner.call("player-1")))

        val forbiddenWorld = worldOf("player-1")
        val forbiddenRunner = runnerOf(
            forbiddenWorld,
            """
            function think(self)
                return os.time()
            end
            """.trimIndent(),
        )
        assertEquals(
            LuaWorldErrorCode.SCRIPT_FORBIDDEN,
            failureCode(forbiddenRunner.call("player-1")),
        )
        assertEquals(
            LuaScriptErrorCode.FORBIDDEN_GLOBAL,
            luaCodeOf(forbiddenRunner.call("player-1")),
        )

        val ioRunner = runnerOf(
            worldOf("player-1"),
            """
            function think(self)
                return io.open("escape.txt")
            end
            """.trimIndent(),
        )
        assertEquals(LuaWorldErrorCode.SCRIPT_FORBIDDEN, failureCode(ioRunner.call("player-1")))
        assertEquals(LuaScriptErrorCode.FORBIDDEN_GLOBAL, luaCodeOf(ioRunner.call("player-1")))
    }

    @Test
    fun `runtime errors surface as stable script failures`() {
        val world = worldOf("player-1")
        val runner = runnerOf(
            world,
            """
            function think(self)
                error("boom")
            end
            """.trimIndent(),
        )

        assertEquals(LuaWorldErrorCode.SCRIPT_FAILED, failureCode(runner.call("player-1")))
        assertEquals(LuaScriptErrorCode.RUNTIME, luaCodeOf(runner.call("player-1")))
    }

    @Test
    fun `syntax errors fail at create time`() {
        val world = worldOf("player-1")
        val result = LuaWorldRunner.create(
            world,
            listOf(
                LuaWorldPlayer(
                    playerId = "player-1",
                    scriptName = "broken.lua",
                    scriptSource = "function think(",
                ),
            ),
        )

        assertEquals(LuaWorldErrorCode.COMPILE_FAILED, failureCode(result))
        assertEquals(LuaScriptErrorCode.SYNTAX, luaCodeOf(result))
    }

    @Test
    fun `amounts are clamped by NetworkWorld during application`() {
        val aggressiveWorld = worldOf("player-1")
        val aggressive = runnerOf(
            aggressiveWorld,
            """function think(self) host.submit("thrust", { amount = "5" }) end""",
        )
        val normalWorld = worldOf("player-1")
        val normal = runnerOf(
            normalWorld,
            """function think(self) host.submit("thrust", { amount = "1" }) end""",
        )

        aggressive.call("player-1").getOrThrow()
        normal.call("player-1").getOrThrow()
        val aggressiveStep = aggressive.step().getOrThrow()
        val normalStep = normal.step().getOrThrow()

        assertEquals(normalStep.state, aggressiveStep.state)
        assertEquals(1.0, aggressive.commands.single().effectiveAmount)
    }

    @Test
    fun `command log records replay metadata`() {
        val world = worldOf("player-1")
        val runner = runnerOf(world, thrustScript, seed = 9L)
        runner.call("player-1").getOrThrow()
        runner.step().getOrThrow()

        val record = runner.commands.single()
        assertEquals(0L, record.producedTick)
        assertEquals(0L, record.appliedTick)
        assertEquals("player-1", record.playerId)
        assertEquals(NetCommand("thrust", mapOf("amount" to "1.0")), record.command)
        assertEquals(1.0, record.effectiveAmount)
        assertEquals(runner.versions.scriptVersions.getValue("player-1"), record.scriptVersion)
        assertEquals(runner.versions.configVersion, record.configVersion)
        assertTrue(record.scriptVersion.matches(Regex("sha256:[0-9a-f]{64}")))
        assertTrue(record.configVersion.matches(Regex("sha256:[0-9a-f]{64}")))
        assertEquals(LuaWorldBridgeVersion.BRIDGE, runner.versions.bridgeVersion)
        assertEquals(LuaWorldBridgeVersion.SNAPSHOT_SCHEMA, runner.versions.snapshotSchemaVersion)
        assertEquals(LuaWorldBridgeVersion.COMMAND_SCHEMA, runner.versions.commandSchemaVersion)
    }

    @Test
    fun `versions are stable for identical content and change with content seed or arguments`() {
        val base = runnerOf(worldOf("player-1"), thrustScript, seed = 1L)
        val same = runnerOf(worldOf("player-1"), thrustScript, seed = 1L)
        val otherSeed = runnerOf(worldOf("player-1"), thrustScript, seed = 2L)
        val otherScript = runnerOf(
            worldOf("player-1"),
            thrustScript + "\n-- changed",
            seed = 1L,
        )
        val otherArguments = runnerOf(
            worldOf("player-1"),
            thrustScript,
            seed = 1L,
            arguments = listOf(org.oncraft.script.lua.ScriptValue.Text("extra")),
        )

        assertEquals(base.versions, same.versions)
        assertEquals(base.versions.scriptVersion, otherSeed.versions.scriptVersion)
        assertNotEquals(base.versions.configVersion, otherSeed.versions.configVersion)
        assertNotEquals(base.versions.scriptVersion, otherScript.versions.scriptVersion)
        assertNotEquals(base.versions.configVersion, otherArguments.versions.configVersion)
    }

    @Test
    fun `multi-player runner applies commands in sorted player order`() {
        val world = worldOf("player-2", "player-1")
        val runner = LuaWorldRunner.create(
            world,
            listOf(
                LuaWorldPlayer("player-2", "p2.lua", thrustScript),
                LuaWorldPlayer("player-1", "p1.lua", thrustScript),
            ),
        ).getOrThrow()

        assertEquals(listOf("player-1", "player-2"), runner.playerIds)
        runner.call("player-2").getOrThrow()
        runner.call("player-1").getOrThrow()
        val step = runner.step().getOrThrow()

        assertEquals(listOf("player-1", "player-2"), step.applied.map { it.playerId })
        assertEquals(listOf("player-1", "player-2"), runner.commands.map { it.playerId })
    }
}
