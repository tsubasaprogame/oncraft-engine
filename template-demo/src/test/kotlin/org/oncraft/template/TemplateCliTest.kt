package org.oncraft.template

import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TemplateCliTest {

    @Test
    fun `smoke is bounded and reports a deterministic save-load run`() {
        val dbPath = TestDirs.database("cli-smoke")
        TestDirs.deleteDatabase(dbPath)
        try {
            val out = ByteArrayOutputStream()
            val err = ByteArrayOutputStream()
            val exit = PrintStream(out, true, Charsets.UTF_8).use { stdout ->
                PrintStream(err, true, Charsets.UTF_8).use { stderr ->
                    TemplateCli(out = stdout, err = stderr).run(
                        arrayOf(
                            "--smoke",
                            "--ticks", "240",
                            "--save-every", "60",
                            "--db", dbPath.toString(),
                        ),
                    )
                }
            }

            val text = out.toString(Charsets.UTF_8)
            assertEquals(0, exit, "stderr=${err.toString(Charsets.UTF_8)}\nstdout=$text")
            assertTrue(text.contains("template-demo: smoke ok"), text)
            assertTrue(text.contains("system=template-demo"), text)
            assertTrue(Regex("entities=([1-9]\\d*)").containsMatchIn(text), text)
            assertTrue(Regex("score=([1-9]\\d*)").containsMatchIn(text), text)
            assertTrue(text.contains("loadedTick=120"), text)
            assertTrue(Regex("checksum=0x[0-9a-f]+").containsMatchIn(text), text)
        } finally {
            TestDirs.deleteDatabase(dbPath)
        }
    }

    @Test
    fun `help exits successfully`() {
        val out = ByteArrayOutputStream()
        val exit = PrintStream(out, true, Charsets.UTF_8).use { stdout ->
            PrintStream(ByteArrayOutputStream(), true, Charsets.UTF_8).use { stderr ->
                TemplateCli(out = stdout, err = stderr).run(arrayOf("--help"))
            }
        }

        val text = out.toString(Charsets.UTF_8)
        assertEquals(0, exit)
        assertTrue(text.contains("oncraft-template-demo"), text)
        assertTrue(text.contains("--save-every"), text)
        assertTrue(text.contains("--load"), text)
    }

    @Test
    fun `smoke rejects a save interval it cannot exercise`() {
        val err = ByteArrayOutputStream()
        val exit = PrintStream(ByteArrayOutputStream(), true, Charsets.UTF_8).use { stdout ->
            PrintStream(err, true, Charsets.UTF_8).use { stderr ->
                TemplateCli(out = stdout, err = stderr).run(
                    arrayOf("--smoke", "--ticks", "60", "--save-every", "60"),
                )
            }
        }

        assertEquals(TemplateCli.EXIT_USAGE, exit)
        assertTrue(
            err.toString(Charsets.UTF_8).contains("--ticks >= 2 * --save-every"),
            err.toString(Charsets.UTF_8),
        )
    }
}
