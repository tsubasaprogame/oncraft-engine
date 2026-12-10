package org.oncraft.net.render

import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import kotlin.test.assertEquals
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
    fun `help exits successfully`() {
        val out = ByteArrayOutputStream()
        val exit = NetRenderCli(
            out = PrintStream(out, true, Charsets.UTF_8),
            err = PrintStream(ByteArrayOutputStream(), true, Charsets.UTF_8),
        ).run(arrayOf("--help"))

        assertEquals(0, exit)
        assertTrue(out.toString(Charsets.UTF_8).contains("oncraft-net-render-demo"))
    }
}
