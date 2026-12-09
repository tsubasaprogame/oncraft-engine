package org.oncraft.forza.telemetry

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Deterministic 324-byte packet with a distinct value at every documented boundary. */
object TestPackets {
    const val TIMESTAMP_MS: Long = 123_456L

    fun valid(): ByteArray {
        val buffer = ByteBuffer.allocate(324).order(ByteOrder.LITTLE_ENDIAN)
        buffer.putInt(1)
        buffer.putInt(TIMESTAMP_MS.toInt())
        buffer.putFloat(8_000f)
        buffer.putFloat(900f)
        buffer.putFloat(4_200f)

        buffer.putFloat(1f)
        buffer.putFloat(2f)
        buffer.putFloat(3f)
        buffer.putFloat(4f)
        buffer.putFloat(5f)
        buffer.putFloat(6f)
        buffer.putFloat(7f)
        buffer.putFloat(8f)
        buffer.putFloat(9f)
        buffer.putFloat(10f)
        buffer.putFloat(11f)
        buffer.putFloat(12f)

        buffer.putFloats(20f, 21f, 22f, 23f)
        buffer.putFloats(30f, 31f, 32f, 33f)
        buffer.putFloats(40f, 41f, 42f, 43f)
        buffer.putInts(50, 51, 52, 53)
        buffer.putFloats(60f, 61f, 62f, 63f)
        buffer.putFloats(70f, 71f, 72f, 73f)
        buffer.putFloats(80f, 81f, 82f, 83f)
        buffer.putFloats(90f, 91f, 92f, 93f)
        buffer.putFloats(100f, 101f, 102f, 103f)

        buffer.putInt(1_001)
        buffer.putInt(4)
        buffer.putInt(850)
        buffer.putInt(2)
        buffer.putInt(6)
        repeat(12) { buffer.put(it.toByte()) }

        buffer.putFloat(200f)
        buffer.putFloat(201f)
        buffer.putFloat(202f)
        buffer.putFloat(33.5f)
        buffer.putFloat(250_000f)
        buffer.putFloat(500f)
        buffer.putFloats(110f, 111f, 112f, 113f)
        buffer.putFloat(7.5f)
        buffer.putFloat(55f)
        buffer.putFloat(1_234f)
        buffer.putFloat(90.5f)
        buffer.putFloat(91.5f)
        buffer.putFloat(42.5f)
        buffer.putFloat(300f)

        buffer.putShort(3)
        buffer.put(2)
        buffer.put(200.toByte())
        buffer.put(0)
        buffer.put(0)
        buffer.put(0)
        buffer.put(4)
        buffer.put((-42).toByte())
        buffer.put(10)
        buffer.put((-5).toByte())
        buffer.put(0)

        check(buffer.position() == 324) { "packet builder wrote ${buffer.position()} bytes" }
        return buffer.array()
    }

    fun withFloat(offset: Int, value: Float): ByteArray {
        val bytes = valid()
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).putFloat(offset, value)
        return bytes
    }
}

private fun ByteBuffer.putFloats(vararg values: Float) {
    for (value in values) putFloat(value)
}

private fun ByteBuffer.putInts(vararg values: Int) {
    for (value in values) putInt(value)
}
