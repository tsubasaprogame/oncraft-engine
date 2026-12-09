package org.oncraft.forza.telemetry

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ForzaUdpRecorderTest {
    @TempDir
    lateinit var tempDir: Path

    @Test
    fun `records valid datagrams and counts rejected lengths`() {
        val port = DatagramSocket(0).use { it.localPort }
        val out = tempDir.resolve("recorded.jsonl")
        val ready = CountDownLatch(1)
        val stop = AtomicBoolean(false)
        var result: ForzaRecordingResult? = null

        val thread = Thread {
            ForzaUdpRecorder(port, game = "FH6").use { recorder ->
                result = recorder.record(
                    out = out,
                    durationMillis = 5_000L,
                    shouldStop = { stop.get() },
                    onReady = { ready.countDown() },
                )
            }
        }
        thread.start()
        assertTrue(ready.await(3, TimeUnit.SECONDS), "recorder did not bind port $port")

        val packet = TestPackets.valid()
        DatagramSocket().use { sender ->
            val destination = InetSocketAddress(InetAddress.getLoopbackAddress(), port)
            sender.send(DatagramPacket(packet, packet.size, destination))
            sender.send(DatagramPacket(ByteArray(10), 10, destination))
            sender.send(DatagramPacket(packet, packet.size, destination))
        }
        // Let the blocking receive loop drain the datagrams queued before the stop flag.
        Thread.sleep(300L)
        stop.set(true)
        thread.join(5_000L)
        assertFalse(thread.isAlive, "recorder thread did not stop")

        val recording = result
        assertTrue(recording != null)
        assertEquals(2, recording.frames)
        assertEquals(1, recording.rejectedPackets)

        val lines = Files.readAllLines(out)
        assertEquals(2, lines.size)
        val frames = lines.map { ForzaCoachJson.parseLine(it) }
        assertTrue(frames.all { it.game == "FH6" })
        assertTrue(frames.all { it.speedMs == 33.5 })
        assertTrue(frames.all { it.wheelSpeed?.size == 4 })
    }
}
