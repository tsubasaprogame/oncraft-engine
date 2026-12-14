package org.oncraft.net.render

import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Paths
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NetRenderSoloSmokeTest {

    @Test
    fun `solo smoke is bounded and serves entities without a native window`() {
        val out = ByteArrayOutputStream()
        val err = ByteArrayOutputStream()
        val exit = PrintStream(out, true, Charsets.UTF_8).use { stdout ->
            PrintStream(err, true, Charsets.UTF_8).use { stderr ->
                NetRenderCli(out = stdout, err = stderr).run(
                    arrayOf(
                        "--solo",
                        "--smoke",
                        "--bots", "1",
                        "--ticks", "24",
                        "--render-port", "0",
                    ),
                )
            }
        }

        val text = out.toString(Charsets.UTF_8)
        assertEquals(0, exit, "stderr=${err.toString(Charsets.UTF_8)}\nstdout=$text")
        assertTrue(text.contains("mode=solo"), text)
        assertTrue(Regex("host=127\\.0\\.0\\.1:\\d+").containsMatchIn(text), text)
        assertTrue(Regex("render=127\\.0\\.0\\.1:\\d+").containsMatchIn(text), text)
        assertTrue(text.contains("net-render-demo: smoke ok"), text)
        assertTrue(Regex("entities=[1-9]\\d*").containsMatchIn(text), text)
        assertTrue(text.contains("camera=CHASE"), text)
    }

    @Test
    fun `solo net input mode stays bounded and still serves entities`() {
        val out = ByteArrayOutputStream()
        val err = ByteArrayOutputStream()
        val exit = PrintStream(out, true, Charsets.UTF_8).use { stdout ->
            PrintStream(err, true, Charsets.UTF_8).use { stderr ->
                NetRenderCli(out = stdout, err = stderr).run(
                    arrayOf(
                        "--solo",
                        "--smoke",
                        "--net-input",
                        "--bots", "1",
                        "--ticks", "24",
                        "--render-port", "0",
                    ),
                )
            }
        }

        val text = out.toString(Charsets.UTF_8)
        assertEquals(0, exit, "stderr=${err.toString(Charsets.UTF_8)}\nstdout=$text")
        assertTrue(text.contains("net-render-demo: smoke ok"), text)
        assertTrue(Regex("entities=[1-9]\\d*").containsMatchIn(text), text)
    }

    @Test
    fun `solo smoke with prediction is bounded and reports prediction stats`() {
        val out = ByteArrayOutputStream()
        val err = ByteArrayOutputStream()
        val exit = PrintStream(out, true, Charsets.UTF_8).use { stdout ->
            PrintStream(err, true, Charsets.UTF_8).use { stderr ->
                NetRenderCli(out = stdout, err = stderr).run(
                    arrayOf(
                        "--solo",
                        "--smoke",
                        "--prediction",
                        "--prediction-delay-ticks", "2",
                        "--bots", "1",
                        "--ticks", "30",
                        "--render-port", "0",
                    ),
                )
            }
        }

        val text = out.toString(Charsets.UTF_8)
        assertEquals(0, exit, "stderr=${err.toString(Charsets.UTF_8)}\nstdout=$text")
        assertTrue(text.contains("prediction=on delay=2"), text)
        assertTrue(text.contains("net-render-demo: prediction predictedTick="), text)
        assertTrue(text.contains("maxPositionError="), text)
        assertTrue(text.contains("finalPositionError="), text)
        assertTrue(text.contains("historySize="), text)
        assertTrue(text.contains("lastOutcome="), text)
        assertTrue(text.contains("net-render-demo: smoke ok"), text)
        assertTrue(Regex("entities=[1-9]\\d*").containsMatchIn(text), text)
        assertTrue(text.contains("camera=CHASE"), text)
        assertTrue(text.contains("prediction=on"), text)
    }

    @Test
    fun `solo smoke with remote interpolation is bounded and reports diagnostics`() {
        val out = ByteArrayOutputStream()
        val err = ByteArrayOutputStream()
        val exit = PrintStream(out, true, Charsets.UTF_8).use { stdout ->
            PrintStream(err, true, Charsets.UTF_8).use { stderr ->
                NetRenderCli(out = stdout, err = stderr).run(
                    arrayOf(
                        "--solo",
                        "--smoke",
                        "--interpolation-delay-ticks", "2",
                        "--bots", "1",
                        "--ticks", "30",
                        "--render-port", "0",
                    ),
                )
            }
        }

        val text = out.toString(Charsets.UTF_8)
        assertEquals(0, exit, "stderr=${err.toString(Charsets.UTF_8)}\nstdout=$text")
        assertTrue(text.contains("prediction=on"), text)
        assertTrue(text.contains("interpolation=on remoteDelay=2"), text)
        assertTrue(text.contains("interpolation=on"), text)
        assertTrue(text.contains("interpolationDelayTicks=2"), text)
        assertTrue(text.contains("bufferedSnapshots="), text)
        assertTrue(text.contains("sampledRemoteTick="), text)
        assertTrue(text.contains("remotePlayers="), text)
        assertTrue(text.contains("net-render-demo: smoke ok"), text)
        assertTrue(Regex("entities=[1-9]\\d*").containsMatchIn(text), text)
        assertTrue(text.contains("camera=CHASE"), text)
    }

    @Test
    fun `interpolation implies prediction and requires a local client`() {
        val out = ByteArrayOutputStream()
        val err = ByteArrayOutputStream()
        val exit = PrintStream(out, true, Charsets.UTF_8).use { stdout ->
            PrintStream(err, true, Charsets.UTF_8).use { stderr ->
                NetRenderCli(out = stdout, err = stderr).run(
                    arrayOf(
                        "--solo",
                        "--smoke",
                        "--interpolation-delay-ticks", "2",
                        "--bots", "1",
                        "--ticks", "24",
                        "--render-port", "0",
                    ),
                )
            }
        }
        val text = out.toString(Charsets.UTF_8)
        assertEquals(0, exit, "stderr=${err.toString(Charsets.UTF_8)}\nstdout=$text")
        assertTrue(text.contains("prediction=on"), text)

        val hostErr = ByteArrayOutputStream()
        val hostExit = PrintStream(ByteArrayOutputStream(), true, Charsets.UTF_8).use { stdout ->
            PrintStream(hostErr, true, Charsets.UTF_8).use { stderr ->
                NetRenderCli(out = stdout, err = stderr).run(
                    arrayOf("--host", "--interpolation-delay-ticks", "2"),
                )
            }
        }
        assertEquals(NetRenderCli.EXIT_USAGE, hostExit)
        assertTrue(
            hostErr.toString(Charsets.UTF_8)
                .contains("--interpolation-delay-ticks requires --solo or --client"),
            hostErr.toString(Charsets.UTF_8),
        )
    }

    @Test
    fun `prediction requires a local client mode`() {
        val err = ByteArrayOutputStream()
        val exit = PrintStream(ByteArrayOutputStream(), true, Charsets.UTF_8).use { stdout ->
            PrintStream(err, true, Charsets.UTF_8).use { stderr ->
                NetRenderCli(out = stdout, err = stderr).run(
                    arrayOf("--host", "--prediction"),
                )
            }
        }

        assertEquals(NetRenderCli.EXIT_USAGE, exit)
        val text = err.toString(Charsets.UTF_8)
        assertTrue(text.contains("--prediction requires --solo or --client"), text)
    }

    @Test
    fun `prediction delay requires prediction`() {
        val err = ByteArrayOutputStream()
        val exit = PrintStream(ByteArrayOutputStream(), true, Charsets.UTF_8).use { stdout ->
            PrintStream(err, true, Charsets.UTF_8).use { stderr ->
                NetRenderCli(out = stdout, err = stderr).run(
                    arrayOf("--solo", "--prediction-delay-ticks", "2"),
                )
            }
        }

        assertEquals(NetRenderCli.EXIT_USAGE, exit)
        val text = err.toString(Charsets.UTF_8)
        assertTrue(text.contains("--prediction-delay-ticks requires --prediction"), text)
    }

    @Test
    fun `solo spectator smoke observes the world without local input`() {
        val out = ByteArrayOutputStream()
        val err = ByteArrayOutputStream()
        val exit = PrintStream(out, true, Charsets.UTF_8).use { stdout ->
            PrintStream(err, true, Charsets.UTF_8).use { stderr ->
                NetRenderCli(out = stdout, err = stderr).run(
                    arrayOf(
                        "--solo",
                        "--spectator",
                        "--smoke",
                        "--bots", "1",
                        "--ticks", "24",
                        "--render-port", "0",
                    ),
                )
            }
        }

        val text = out.toString(Charsets.UTF_8)
        assertEquals(0, exit, "stderr=${err.toString(Charsets.UTF_8)}\nstdout=$text")
        assertTrue(text.contains("spectator=on"), text)
        assertTrue(text.contains("net-render-demo: spectator lag="), text)
        assertTrue(text.contains("refusals=0"), text)
        assertTrue(text.contains("camera=ORBIT"), text)
        assertTrue(Regex("entities=[1-9]\\d*").containsMatchIn(text), text)
        assertTrue(text.contains("net-render-demo: smoke ok"), text)
    }

    @Test
    fun `spectator requires a local client and refuses input modes`() {
        fun usageError(args: Array<String>): String {
            val err = ByteArrayOutputStream()
            val exit = PrintStream(ByteArrayOutputStream(), true, Charsets.UTF_8).use { stdout ->
                PrintStream(err, true, Charsets.UTF_8).use { stderr ->
                    NetRenderCli(out = stdout, err = stderr).run(args)
                }
            }
            assertEquals(NetRenderCli.EXIT_USAGE, exit, err.toString(Charsets.UTF_8))
            return err.toString(Charsets.UTF_8)
        }

        assertTrue(
            usageError(arrayOf("--host", "--spectator"))
                .contains("--spectator requires --solo or --client"),
        )
        assertTrue(
            usageError(arrayOf("--solo", "--spectator", "--net-input"))
                .contains("--spectator cannot be combined with --net-input"),
        )
        assertTrue(
            usageError(arrayOf("--solo", "--spectator", "--prediction"))
                .contains("--spectator cannot be combined with --prediction"),
        )
    }

    @Test
    fun `solo smoke runs with tls and a shared secret without echoing them`() {
        val keystore = Paths.get(
            requireNotNull(javaClass.getResource("/tls/test-keystore.p12")).toURI(),
        ).toString()
        val password = "changeit"
        val token = "cli-integration-secret"
        val out = ByteArrayOutputStream()
        val err = ByteArrayOutputStream()
        val exit = PrintStream(out, true, Charsets.UTF_8).use { stdout ->
            PrintStream(err, true, Charsets.UTF_8).use { stderr ->
                NetRenderCli(out = stdout, err = stderr).run(
                    arrayOf(
                        "--solo",
                        "--smoke",
                        "--bots", "1",
                        "--ticks", "24",
                        "--render-port", "0",
                        "--tls",
                        "--tls-keystore", keystore,
                        "--tls-password", password,
                        "--auth-token", token,
                    ),
                )
            }
        }

        val text = out.toString(Charsets.UTF_8)
        assertEquals(0, exit, "stderr=${err.toString(Charsets.UTF_8)}\nstdout=$text")
        assertTrue(text.contains("tls=on auth=on"), text)
        assertTrue(text.contains("net-render-demo: smoke ok"), text)
        assertFalse(text.contains(password), "keystore password leaked to stdout")
        assertFalse(text.contains(token), "auth token leaked to stdout")
        assertFalse(err.toString(Charsets.UTF_8).contains(password), "keystore password leaked to stderr")
    }

    @Test
    fun `tls options are rejected without tls and host tls requires a keystore`() {
        val err = ByteArrayOutputStream()
        val exit = PrintStream(ByteArrayOutputStream(), true, Charsets.UTF_8).use { stdout ->
            PrintStream(err, true, Charsets.UTF_8).use { stderr ->
                NetRenderCli(out = stdout, err = stderr).run(
                    arrayOf("--solo", "--tls-keystore", "missing.p12"),
                )
            }
        }
        assertEquals(NetRenderCli.EXIT_USAGE, exit)
        assertTrue(err.toString(Charsets.UTF_8).contains("require --tls"))

        val hostErr = ByteArrayOutputStream()
        val hostExit = PrintStream(ByteArrayOutputStream(), true, Charsets.UTF_8).use { stdout ->
            PrintStream(hostErr, true, Charsets.UTF_8).use { stderr ->
                NetRenderCli(out = stdout, err = stderr).run(arrayOf("--host", "--tls"))
            }
        }
        assertEquals(NetRenderCli.EXIT_USAGE, hostExit)
        assertTrue(hostErr.toString(Charsets.UTF_8).contains("--tls-keystore"))
    }

    @Test
    fun `lan options are validated and documented`() {
        fun runWith(vararg args: String): Pair<Int, String> {
            val err = ByteArrayOutputStream()
            val exit = PrintStream(ByteArrayOutputStream(), true, Charsets.UTF_8).use { stdout ->
                PrintStream(err, true, Charsets.UTF_8).use { stderr ->
                    NetRenderCli(out = stdout, err = stderr).run(arrayOf(*args))
                }
            }
            return exit to err.toString(Charsets.UTF_8)
        }

        runWith("--client", "--host-port", "4747", "--bind", "0.0.0.0").let { (exit, err) ->
            assertEquals(NetRenderCli.EXIT_USAGE, exit)
            assertTrue(err.contains("--bind is a host/solo option"), err)
        }
        runWith("--host", "--connect", "192.168.1.20").let { (exit, err) ->
            assertEquals(NetRenderCli.EXIT_USAGE, exit)
            assertTrue(err.contains("--connect is a client option"), err)
        }
        runWith("--client", "--host-port", "4747", "--announce").let { (exit, err) ->
            assertEquals(NetRenderCli.EXIT_USAGE, exit)
            assertTrue(err.contains("--announce is a host/solo option"), err)
        }
        runWith("--host", "--room-name", "Lab").let { (exit, err) ->
            assertEquals(NetRenderCli.EXIT_USAGE, exit)
            assertTrue(err.contains("--room-name requires --announce"), err)
        }
        runWith("--host", "--announce", "--room-name", "x".repeat(65)).let { (exit, err) ->
            assertEquals(NetRenderCli.EXIT_USAGE, exit)
            assertTrue(err.contains("--room-name"), err)
        }

        val out = ByteArrayOutputStream()
        val exit = PrintStream(out, true, Charsets.UTF_8).use { stdout ->
            PrintStream(ByteArrayOutputStream(), true, Charsets.UTF_8).use { stderr ->
                NetRenderCli(out = stdout, err = stderr).run(arrayOf("--help"))
            }
        }
        val text = out.toString(Charsets.UTF_8)
        assertEquals(0, exit)
        listOf(
            "--bind",
            "--connect",
            "--announce",
            "--room-name",
            "--grace-ticks",
            "--rate-limit",
            "--no-reconnect",
            "--no-heartbeat",
            "--reconnect-initial-delay-ms",
            "--reconnect-max-delay-ms",
            "--reconnect-attempts",
            "--heartbeat-interval-ms",
            "--heartbeat-timeout-ms",
            "--heartbeat-ticks",
        ).forEach { assertTrue(text.contains(it), "help must document $it: $text") }
    }

    @Test
    fun `reconnect and heartbeat options are validated`() {
        fun runWith(vararg args: String): Pair<Int, String> {
            val err = ByteArrayOutputStream()
            val exit = PrintStream(ByteArrayOutputStream(), true, Charsets.UTF_8).use { stdout ->
                PrintStream(err, true, Charsets.UTF_8).use { stderr ->
                    NetRenderCli(out = stdout, err = stderr).run(arrayOf(*args))
                }
            }
            return exit to err.toString(Charsets.UTF_8)
        }

        runWith("--host", "--no-reconnect").let { (exit, err) ->
            assertEquals(NetRenderCli.EXIT_USAGE, exit)
            assertTrue(
                err.contains("--no-reconnect and --reconnect-* are client/solo options"),
                err,
            )
        }
        runWith("--solo", "--no-reconnect", "--reconnect-attempts", "2").let { (exit, err) ->
            assertEquals(NetRenderCli.EXIT_USAGE, exit)
            assertTrue(err.contains("cannot be combined"), err)
        }
        runWith("--host", "--no-heartbeat").let { (exit, err) ->
            assertEquals(NetRenderCli.EXIT_USAGE, exit)
            assertTrue(
                err.contains("--no-heartbeat and --heartbeat-*-ms are client/solo options"),
                err,
            )
        }
        runWith("--solo", "--no-heartbeat", "--heartbeat-interval-ms", "10").let { (exit, err) ->
            assertEquals(NetRenderCli.EXIT_USAGE, exit)
            assertTrue(err.contains("cannot be combined"), err)
        }
        runWith("--client", "--host-port", "4747", "--heartbeat-ticks", "10").let { (exit, err) ->
            assertEquals(NetRenderCli.EXIT_USAGE, exit)
            assertTrue(err.contains("--heartbeat-ticks is a host/solo option"), err)
        }
        runWith("--solo", "--no-heartbeat", "--heartbeat-ticks", "10").let { (exit, err) ->
            assertEquals(NetRenderCli.EXIT_USAGE, exit)
            assertTrue(err.contains("--heartbeat-ticks requires client heartbeats"), err)
        }
        runWith(
            "--solo",
            "--heartbeat-interval-ms",
            "500",
            "--heartbeat-timeout-ms",
            "100",
        ).let { (exit, err) ->
            assertEquals(NetRenderCli.EXIT_USAGE, exit)
            assertTrue(err.contains("heartbeat timeoutMillis"), err)
        }
    }

    @Test
    fun `solo smoke with explicit reconnect and heartbeat settings stays bounded`() {
        val out = ByteArrayOutputStream()
        val err = ByteArrayOutputStream()
        val exit = PrintStream(out, true, Charsets.UTF_8).use { stdout ->
            PrintStream(err, true, Charsets.UTF_8).use { stderr ->
                NetRenderCli(out = stdout, err = stderr).run(
                    arrayOf(
                        "--solo",
                        "--smoke",
                        "--bots", "1",
                        "--ticks", "30",
                        "--render-port", "0",
                        "--reconnect-initial-delay-ms", "10",
                        "--reconnect-max-delay-ms", "20",
                        "--reconnect-attempts", "5",
                        "--heartbeat-interval-ms", "20",
                        "--heartbeat-timeout-ms", "200",
                        "--heartbeat-ticks", "30",
                    ),
                )
            }
        }

        val text = out.toString(Charsets.UTF_8)
        assertEquals(0, exit, "stderr=${err.toString(Charsets.UTF_8)}\nstdout=$text")
        assertTrue(text.contains("reconnect=on heartbeat=on host-heartbeat-ticks=30"), text)
        assertTrue(text.contains("net-render-demo: smoke ok"), text)
        assertTrue(Regex("entities=[1-9]\\d*").containsMatchIn(text), text)
    }

    @Test
    fun `help exits successfully and documents prediction`() {
        val out = ByteArrayOutputStream()
        val exit = NetRenderCli(
            out = PrintStream(out, true, Charsets.UTF_8),
            err = PrintStream(ByteArrayOutputStream(), true, Charsets.UTF_8),
        ).run(arrayOf("--help"))

        val text = out.toString(Charsets.UTF_8)
        assertEquals(0, exit)
        assertTrue(text.contains("oncraft-net-render-demo"))
        assertTrue(text.contains("--prediction"))
        assertTrue(text.contains("--prediction-delay-ticks"))
        assertTrue(text.contains("--interpolation-delay-ticks"))
        assertTrue(text.contains("--tls"))
        assertTrue(text.contains("--auth-token"))
    }
}
