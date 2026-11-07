package org.oncraft.physics

import org.junit.jupiter.api.Test
import java.nio.file.Paths
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

class CrossMachineDeterminismTest {

    @Test
    fun `100k ordered state and event hashes match shuffled inputs and two fresh JVMs`() {
        val first = runFreshJvm()
        val second = runFreshJvm()

        assertEquals("100000", first.getValue("steps"))
        assertTrue(first.getValue("impactCount").toLong() > 0L)
        assertTrue(first.getValue("destroyedCount").toLong() > 0L)
        assertTrue(first.getValue("fragmentCount").toLong() > 0L)
        assertEquals(first.getValue("canonicalStateHash"), first.getValue("shuffledStateHash"))
        assertEquals(first.getValue("canonicalEventsHash"), first.getValue("shuffledEventsHash"))
        assertEquals(second.getValue("canonicalStateHash"), second.getValue("shuffledStateHash"))
        assertEquals(second.getValue("canonicalEventsHash"), second.getValue("shuffledEventsHash"))
        assertEquals(first, second, "Fresh JVM determinism results differ")
        println(
            "CrossMachineDeterminism 100000 steps x 2 insertion orders x 2 fresh JVMs: " +
                "state=${first.getValue("canonicalStateHash")}, " +
                "events=${first.getValue("canonicalEventsHash")}, " +
                "impacts=${first.getValue("impactCount")}, " +
                "destroyed=${first.getValue("destroyedCount")}, " +
                "fragments=${first.getValue("fragmentCount")}",
        )
    }

    private fun runFreshJvm(): Map<String, String> {
        val executable = Paths.get(
            System.getProperty("java.home"),
            "bin",
            if (System.getProperty("os.name").startsWith("Windows")) "java.exe" else "java",
        ).toString()
        val classpath = listOf(
            codeSourceOf<PhysicsWorld>(),
            codeSourceOf<Unit>(),
            Paths.get(DeterminismProbeClass::class.java.protectionDomain.codeSource.location.toURI()).toString(),
        ).distinct().joinToString(System.getProperty("path.separator"))
        val process = ProcessBuilder(
            executable,
            "-cp",
            classpath,
            "org.oncraft.physics.DeterminismProbeKt",
            "100000",
        ).redirectErrorStream(true).start()
        if (!process.waitFor(PROCESS_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            fail("Fresh JVM determinism probe timed out")
        }
        val output = process.inputStream.bufferedReader().use { it.readText() }
        assertEquals(0, process.exitValue(), "Fresh JVM determinism probe failed:\n$output")
        return output.lineSequence()
            .filter { it.contains('=') }
            .associate { line ->
                val separator = line.indexOf('=')
                line.substring(0, separator) to line.substring(separator + 1)
            }
    }

    private inline fun <reified T> codeSourceOf(): String =
        Paths.get(T::class.java.protectionDomain.codeSource.location.toURI()).toString()

    private object DeterminismProbeClass

    private companion object {
        const val PROCESS_TIMEOUT_SECONDS = 180L
    }
}
