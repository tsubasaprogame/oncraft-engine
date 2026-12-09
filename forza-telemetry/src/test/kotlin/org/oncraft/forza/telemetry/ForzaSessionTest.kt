package org.oncraft.forza.telemetry

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ForzaSessionTest {
    @TempDir
    lateinit var tempDir: Path

    @Test
    fun `sorts out of order frames and splits laps`() {
        val lines = listOf(
            """{"ts_ms":300,"speed_ms":20,"lap":2,"unknown":{"nested":true}}""",
            """{"ts_ms":100,"speed_ms":10,"lap":1}""",
            """{"ts_ms":200,"speed_ms":15,"lap":1,"extra_key":"ignored"}""",
        )
        val session = ForzaSessionReader.readLines(lines, warmupMillis = 0L)

        assertEquals(listOf(10.0, 15.0, 20.0), session.frames.map { it.speedMs })
        assertTrue(session.outOfOrderFrames > 0)
        assertEquals(2, session.laps.size)
        assertEquals(listOf(1, 2), session.laps.map { it.number })
        assertEquals(listOf(2, 1), session.laps.map { it.timedFrames.size })
        assertEquals(0, session.droppedWarmupFrames)
        assertEquals(0.2, session.durationSeconds, 1e-9)
    }

    @Test
    fun `warmup filtering removes frames before the cutoff`() {
        val session = ForzaSessionReader.readLines(
            lines = listOf(
                """{"ts_ms":100,"speed_ms":10}""",
                """{"ts_ms":200,"speed_ms":15}""",
                """{"ts_ms":300,"speed_ms":20}""",
            ),
            warmupMillis = 150L,
        )
        assertEquals(3, session.frames.size)
        assertEquals(1, session.analysableTimedFrames.size)
        assertEquals(2, session.droppedWarmupFrames)
    }

    @Test
    fun `reads a JSONL file and ignores unknown keys`() {
        val path = tempDir.resolve("session.jsonl")
        Files.writeString(
            path,
            """
            {"ts_ms":100,"speed_ms":10,"lap":1,"accel":0.5,"mystery":42}
            {"ts_ms":200,"speed_ms":15,"lap":1,"throttle":0.6}
            """.trimIndent() + "\n",
        )
        val session = ForzaSessionReader.read(path, warmupMillis = 0L)

        assertEquals("session.jsonl", session.sourceName)
        assertEquals(2, session.frames.size)
        assertEquals(0.5, session.frames[0].throttle)
        assertEquals(0.6, session.frames[1].throttle)
        assertEquals(1, session.laps.size)
    }

    @Test
    fun `derives time from t and from a synthetic index`() {
        val withSeconds = ForzaFrame(timeSeconds = 1.5)
        assertEquals(1_500.0, withSeconds.effectiveTimeMs(0), 1e-9)

        val withoutTime = ForzaFrame(speedMs = 10.0)
        assertEquals(ForzaFrame.DEFAULT_FRAME_MS * 7, withoutTime.effectiveTimeMs(7), 1e-9)
    }

    @Test
    fun `throws a line numbered error for malformed jsonl`() {
        val error = kotlin.runCatching {
            ForzaSessionReader.readLines(listOf("""{"ts_ms":1}""", "not-json"), warmupMillis = 0L)
        }.exceptionOrNull()
        assertTrue(error is ForzaTelemetryException)
        assertTrue(error.message!!.contains("line 2"), error.message)
    }
}
