package org.oncraft.forza.telemetry

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ForzaPacketTest {
    @Test
    fun `parses every field boundary of a 324 byte FH5 FH6 packet`() {
        val result = ForzaPacketParser.parse(TestPackets.valid())
        val packet = assertIs<ForzaPacketResult.Parsed>(result).packet

        assertEquals(ForzaPacketFormat.FH5_FH6_324, packet.format)
        assertEquals(1L, packet.isRaceOn)
        assertEquals(TestPackets.TIMESTAMP_MS, packet.timestampMs)
        assertEquals(8_000f, packet.engineMaxRpm)
        assertEquals(900f, packet.engineIdleRpm)
        assertEquals(4_200f, packet.currentEngineRpm)
        assertEquals(ForzaVector3(1f, 2f, 3f), packet.acceleration)
        assertEquals(ForzaVector3(4f, 5f, 6f), packet.velocity)
        assertEquals(ForzaVector3(7f, 8f, 9f), packet.angularVelocity)
        assertEquals(10f, packet.yaw)
        assertEquals(11f, packet.pitch)
        assertEquals(12f, packet.roll)

        assertEquals(listOf(20f, 21f, 22f, 23f), packet.normalizedSuspensionTravel)
        assertEquals(listOf(30f, 31f, 32f, 33f), packet.tireSlipRatio)
        assertEquals(listOf(40f, 41f, 42f, 43f), packet.wheelRotationSpeed)
        assertEquals(listOf(50, 51, 52, 53), packet.wheelOnRumbleStrip)
        assertEquals(listOf(60f, 61f, 62f, 63f), packet.wheelInPuddleDepth)
        assertEquals(listOf(70f, 71f, 72f, 73f), packet.surfaceRumble)
        assertEquals(listOf(80f, 81f, 82f, 83f), packet.tireSlipAngle)
        assertEquals(listOf(90f, 91f, 92f, 93f), packet.tireCombinedSlip)
        assertEquals(listOf(100f, 101f, 102f, 103f), packet.suspensionTravelMeters)

        assertEquals(1_001, packet.carOrdinal)
        assertEquals(4, packet.carClass)
        assertEquals(850, packet.carPerformanceIndex)
        assertEquals(2, packet.drivetrainType)
        assertEquals(6, packet.numCylinders)
        assertEquals((0..11).toList(), packet.horizonPlaceholder)

        assertEquals(ForzaVector3(200f, 201f, 202f), packet.position)
        assertEquals(33.5f, packet.speed)
        assertEquals(250_000f, packet.power)
        assertEquals(500f, packet.torque)
        assertEquals(listOf(110f, 111f, 112f, 113f), packet.tireTemp)
        assertEquals(7.5f, packet.boost)
        assertEquals(55f, packet.fuel)
        assertEquals(1_234f, packet.distanceTraveled)
        assertEquals(90.5f, packet.bestLap)
        assertEquals(91.5f, packet.lastLap)
        assertEquals(42.5f, packet.currentLap)
        assertEquals(300f, packet.currentRaceTime)

        assertEquals(3, packet.lapNumber)
        assertEquals(2, packet.racePosition)
        assertEquals(200, packet.accel)
        assertEquals(0, packet.brake)
        assertEquals(0, packet.clutch)
        assertEquals(0, packet.handBrake)
        assertEquals(4, packet.gear)
        assertEquals(-42, packet.steer)
        assertEquals(10, packet.normalizedDrivingLine)
        assertEquals(-5, packet.normalizedAIBrakeDifference)
    }

    @Test
    fun `rejects short long and legacy packet lengths`() {
        val sizes = listOf(0, 1, 231, 232, 311, 323, 325, 400)
        for (size in sizes) {
            val result = ForzaPacketParser.parse(ByteArray(size))
            val rejected = assertIs<ForzaPacketResult.Rejected>(result)
            assertEquals(size, rejected.byteSize)
            assertTrue(rejected.reason.isNotBlank(), "reason missing for $size bytes")
        }

        val fm7 = assertIs<ForzaPacketResult.Rejected>(ForzaPacketParser.parse(ByteArray(311)))
        assertTrue(fm7.reason.contains("FM7/FH3"), fm7.reason)
        val short = assertIs<ForzaPacketResult.Rejected>(ForzaPacketParser.parse(ByteArray(323)))
        assertTrue(short.reason.contains("short packet"), short.reason)
        val long = assertIs<ForzaPacketResult.Rejected>(ForzaPacketParser.parse(ByteArray(325)))
        assertTrue(long.reason.contains("long packet"), long.reason)
    }

    @Test
    fun `rejects a packet with any non finite float`() {
        val nanPacket = TestPackets.withFloat(16, Float.NaN)
        val rejected = assertIs<ForzaPacketResult.Rejected>(ForzaPacketParser.parse(nanPacket))
        assertTrue(rejected.reason.contains("CurrentEngineRpm"), rejected.reason)

        val infinity = TestPackets.withFloat(256, Float.POSITIVE_INFINITY)
        val rejectedSpeed = assertIs<ForzaPacketResult.Rejected>(ForzaPacketParser.parse(infinity))
        assertTrue(rejectedSpeed.reason.contains("Speed"), rejectedSpeed.reason)
    }

    @Test
    fun `detects the known packet layouts by length`() {
        assertEquals(ForzaPacketFormat.FM6_FH2_232, ForzaPacketFormat.detect(232))
        assertEquals(ForzaPacketFormat.FM7_FH3_311, ForzaPacketFormat.detect(311))
        assertEquals(ForzaPacketFormat.FH5_FH6_324, ForzaPacketFormat.detect(324))
        assertNull(ForzaPacketFormat.detect(320))
    }

    @Test
    fun `packet to coach frame line round trips`() {
        val packet = assertIs<ForzaPacketResult.Parsed>(
            ForzaPacketParser.parse(TestPackets.valid()),
        ).packet
        val frame = ForzaFrame.fromPacket(packet, game = "FH6")
        val line = ForzaCoachJson.encodeLine(frame)
        val parsed = ForzaCoachJson.parseLine(line)

        assertEquals("FH6", parsed.game)
        assertEquals(packet.timestampMs, parsed.timestampMs)
        assertEquals(packet.currentEngineRpm.toDouble(), parsed.rpm)
        assertEquals(packet.engineMaxRpm.toDouble(), parsed.rpmMax)
        assertEquals(packet.speed.toDouble(), parsed.speedMs)
        assertEquals(packet.gear, parsed.gear)
        assertEquals(200.0 / 255.0, parsed.throttle)
        assertEquals(0.0, parsed.brake)
        assertEquals(-42.0 / 127.0, parsed.steer)
        assertEquals(packet.power.toDouble(), parsed.powerW)
        assertEquals(packet.torque.toDouble(), parsed.torqueNm)
        assertEquals(packet.wheelRotationSpeed.map { it.toDouble() }, parsed.wheelSpeed)
        assertEquals(packet.position, parsed.position)
        assertEquals(packet.distanceTraveled.toDouble(), parsed.distance)
        assertEquals(packet.lapNumber, parsed.lap)
        assertEquals(packet.carClass, parsed.carClass)
        assertEquals(packet.carPerformanceIndex, parsed.performanceIndex)
        assertEquals(packet.drivetrainType, parsed.drivetrain)
        assertEquals(packet.carOrdinal, parsed.ordinal)
        assertEquals(packet.tireCombinedSlip.map { it.toDouble() }, parsed.slip)
        assertEquals(packet.tireTemp.map { it.toDouble() }, parsed.tireTemp)
        assertNotNull(parsed.timeSeconds)
        assertEquals(packet.timestampMs / 1_000.0, parsed.timeSeconds)
    }
}
