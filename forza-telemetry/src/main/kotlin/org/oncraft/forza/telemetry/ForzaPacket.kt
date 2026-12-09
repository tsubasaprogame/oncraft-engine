package org.oncraft.forza.telemetry

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** A little-endian FH5/FH6 Data Out vector in the game's own coordinate frame. */
data class ForzaVector3(
    val x: Float,
    val y: Float,
    val z: Float,
)

/**
 * Known Forza Data Out packet layouts.
 *
 * The game does not put an explicit version number in the packet. Layout detection is therefore
 * length-based. FH5 and FH6 share the 324-byte layout; the shorter FM6/FH2 (232-byte) and
 * FM7/FH3 (311-byte) packets are recognised only so they can be rejected with a useful reason.
 */
enum class ForzaPacketFormat(val byteSize: Int, val label: String) {
    FM6_FH2_232(232, "FM6/FH2 232-byte layout"),
    FM7_FH3_311(311, "FM7/FH3 311-byte layout"),
    FH5_FH6_324(324, "FH5/FH6 324-byte Data Out layout"),
    ;

    companion object {
        fun detect(byteSize: Int): ForzaPacketFormat? = entries.firstOrNull { it.byteSize == byteSize }
    }
}

/**
 * A fully decoded 324-byte Forza Horizon 5/6 "Data Out" UDP packet.
 *
 * Every float is validated as finite by [ForzaPacketParser]. Fields keep the game's names and
 * units so the parser can be checked against the public layout table one-for-one.
 */
data class ForzaPacket(
    val format: ForzaPacketFormat,
    // Sled / engine
    val isRaceOn: Long,
    val timestampMs: Long,
    val engineMaxRpm: Float,
    val engineIdleRpm: Float,
    val currentEngineRpm: Float,
    // Motion
    val acceleration: ForzaVector3,
    val velocity: ForzaVector3,
    val angularVelocity: ForzaVector3,
    val yaw: Float,
    val pitch: Float,
    val roll: Float,
    // Wheels, order FL, FR, RL, RR
    val normalizedSuspensionTravel: List<Float>,
    val tireSlipRatio: List<Float>,
    val wheelRotationSpeed: List<Float>,
    val wheelOnRumbleStrip: List<Int>,
    val wheelInPuddleDepth: List<Float>,
    val surfaceRumble: List<Float>,
    val tireSlipAngle: List<Float>,
    val tireCombinedSlip: List<Float>,
    val suspensionTravelMeters: List<Float>,
    // Car identity
    val carOrdinal: Int,
    val carClass: Int,
    val carPerformanceIndex: Int,
    val drivetrainType: Int,
    val numCylinders: Int,
    val horizonPlaceholder: List<Int>,
    // Position / speed / engine output
    val position: ForzaVector3,
    val speed: Float,
    val power: Float,
    val torque: Float,
    val tireTemp: List<Float>,
    val boost: Float,
    val fuel: Float,
    val distanceTraveled: Float,
    val bestLap: Float,
    val lastLap: Float,
    val currentLap: Float,
    val currentRaceTime: Float,
    // Race state / controls
    val lapNumber: Int,
    val racePosition: Int,
    val accel: Int,
    val brake: Int,
    val clutch: Int,
    val handBrake: Int,
    val gear: Int,
    val steer: Int,
    val normalizedDrivingLine: Int,
    val normalizedAIBrakeDifference: Int,
)

sealed interface ForzaPacketResult {
    data class Parsed(val packet: ForzaPacket) : ForzaPacketResult
    data class Rejected(val reason: String, val byteSize: Int) : ForzaPacketResult
}

/**
 * Decodes the frozen 324-byte FH5/FH6 Data Out packet.
 *
 * Short, long and legacy packets are rejected with a reason instead of being partially decoded.
 * A single non-finite float rejects the whole packet so downstream estimators never see NaN.
 */
object ForzaPacketParser {
    const val PACKET_BYTES: Int = 324

    fun parse(bytes: ByteArray): ForzaPacketResult {
        val format = ForzaPacketFormat.detect(bytes.size)
        if (format != ForzaPacketFormat.FH5_FH6_324) {
            val reason = when {
                format != null -> "unsupported ${format.label}; expected 324-byte FH5/FH6"
                bytes.size < PACKET_BYTES -> "short packet: expected $PACKET_BYTES bytes, got ${bytes.size}"
                else -> "long packet: expected $PACKET_BYTES bytes, got ${bytes.size}"
            }
            return ForzaPacketResult.Rejected(reason, bytes.size)
        }

        return try {
            ForzaPacketResult.Parsed(read(bytes))
        } catch (rejection: PacketRejection) {
            ForzaPacketResult.Rejected(rejection.message ?: "malformed packet", bytes.size)
        }
    }

    private fun read(bytes: ByteArray): ForzaPacket {
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val isRaceOn = buffer.u32()
        val timestampMs = buffer.u32()
        val engineMaxRpm = buffer.finiteFloat("EngineMaxRpm")
        val engineIdleRpm = buffer.finiteFloat("EngineIdleRpm")
        val currentEngineRpm = buffer.finiteFloat("CurrentEngineRpm")

        val acceleration = buffer.vector("Acceleration")
        val velocity = buffer.vector("Velocity")
        val angularVelocity = buffer.vector("AngularVelocity")
        val yaw = buffer.finiteFloat("Yaw")
        val pitch = buffer.finiteFloat("Pitch")
        val roll = buffer.finiteFloat("Roll")

        val normalizedSuspensionTravel = buffer.finiteFloats("NormalizedSuspensionTravel", 4)
        val tireSlipRatio = buffer.finiteFloats("TireSlipRatio", 4)
        val wheelRotationSpeed = buffer.finiteFloats("WheelRotationSpeed", 4)
        val wheelOnRumbleStrip = buffer.ints("WheelOnRumbleStrip", 4)
        val wheelInPuddleDepth = buffer.finiteFloats("WheelInPuddleDepth", 4)
        val surfaceRumble = buffer.finiteFloats("SurfaceRumble", 4)
        val tireSlipAngle = buffer.finiteFloats("TireSlipAngle", 4)
        val tireCombinedSlip = buffer.finiteFloats("TireCombinedSlip", 4)
        val suspensionTravelMeters = buffer.finiteFloats("SuspensionTravelMeters", 4)

        val carOrdinal = buffer.int
        val carClass = buffer.int
        val carPerformanceIndex = buffer.int
        val drivetrainType = buffer.int
        val numCylinders = buffer.int
        val horizonPlaceholder = buffer.unsignedBytes("HorizonPlaceholder", 12)

        val position = buffer.vector("Position")
        val speed = buffer.finiteFloat("Speed")
        val power = buffer.finiteFloat("Power")
        val torque = buffer.finiteFloat("Torque")
        val tireTemp = buffer.finiteFloats("TireTemp", 4)
        val boost = buffer.finiteFloat("Boost")
        val fuel = buffer.finiteFloat("Fuel")
        val distanceTraveled = buffer.finiteFloat("DistanceTraveled")
        val bestLap = buffer.finiteFloat("BestLap")
        val lastLap = buffer.finiteFloat("LastLap")
        val currentLap = buffer.finiteFloat("CurrentLap")
        val currentRaceTime = buffer.finiteFloat("CurrentRaceTime")

        val lapNumber = buffer.u16()
        val racePosition = buffer.u8()
        val accel = buffer.u8()
        val brake = buffer.u8()
        val clutch = buffer.u8()
        val handBrake = buffer.u8()
        val gear = buffer.u8()
        val steer = buffer.i8()
        val normalizedDrivingLine = buffer.i8()
        val normalizedAIBrakeDifference = buffer.i8()
        // The final byte is documented padding; read it to prove the cursor reached 324.
        buffer.u8()

        check(remaining(buffer) == 0) { "packet reader did not consume the full packet" }

        return ForzaPacket(
            format = ForzaPacketFormat.FH5_FH6_324,
            isRaceOn = isRaceOn,
            timestampMs = timestampMs,
            engineMaxRpm = engineMaxRpm,
            engineIdleRpm = engineIdleRpm,
            currentEngineRpm = currentEngineRpm,
            acceleration = acceleration,
            velocity = velocity,
            angularVelocity = angularVelocity,
            yaw = yaw,
            pitch = pitch,
            roll = roll,
            normalizedSuspensionTravel = normalizedSuspensionTravel,
            tireSlipRatio = tireSlipRatio,
            wheelRotationSpeed = wheelRotationSpeed,
            wheelOnRumbleStrip = wheelOnRumbleStrip,
            wheelInPuddleDepth = wheelInPuddleDepth,
            surfaceRumble = surfaceRumble,
            tireSlipAngle = tireSlipAngle,
            tireCombinedSlip = tireCombinedSlip,
            suspensionTravelMeters = suspensionTravelMeters,
            carOrdinal = carOrdinal,
            carClass = carClass,
            carPerformanceIndex = carPerformanceIndex,
            drivetrainType = drivetrainType,
            numCylinders = numCylinders,
            horizonPlaceholder = horizonPlaceholder,
            position = position,
            speed = speed,
            power = power,
            torque = torque,
            tireTemp = tireTemp,
            boost = boost,
            fuel = fuel,
            distanceTraveled = distanceTraveled,
            bestLap = bestLap,
            lastLap = lastLap,
            currentLap = currentLap,
            currentRaceTime = currentRaceTime,
            lapNumber = lapNumber,
            racePosition = racePosition,
            accel = accel,
            brake = brake,
            clutch = clutch,
            handBrake = handBrake,
            gear = gear,
            steer = steer,
            normalizedDrivingLine = normalizedDrivingLine,
            normalizedAIBrakeDifference = normalizedAIBrakeDifference,
        )
    }

    private fun remaining(buffer: ByteBuffer): Int = buffer.limit() - buffer.position()

    private fun ByteBuffer.vector(name: String): ForzaVector3 = ForzaVector3(
        finiteFloat("$name.X"),
        finiteFloat("$name.Y"),
        finiteFloat("$name.Z"),
    )

    private fun ByteBuffer.finiteFloat(name: String): Float {
        val value = float
        if (!value.isFinite()) {
            throw PacketRejection("$name is not finite")
        }
        return value
    }

    private fun ByteBuffer.finiteFloats(name: String, count: Int): List<Float> =
        List(count) { finiteFloat("$name[$it]") }

    private fun ByteBuffer.ints(name: String, count: Int): List<Int> =
        List(count) { int }

    private fun ByteBuffer.unsignedBytes(name: String, count: Int): List<Int> =
        List(count) { u8() }

    private fun ByteBuffer.u8(): Int = get().toInt() and 0xFF

    private fun ByteBuffer.i8(): Int = get().toInt()

    private fun ByteBuffer.u16(): Int = short.toInt() and 0xFFFF

    private fun ByteBuffer.u32(): Long = int.toLong() and 0xFFFFFFFFL

    private class PacketRejection(message: String) : RuntimeException(message)
}
