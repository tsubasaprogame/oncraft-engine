package org.oncraft.forza.telemetry

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import java.nio.file.Files
import java.nio.file.Path

/** Raised for malformed session files or unusable command-line input. */
class ForzaTelemetryException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

/**
 * One frame of the coach JSONL format used by the user's project.
 *
 * Keys that the estimator does not understand are ignored. Every numeric field is optional so a
 * partially populated recording can still be read; the estimator then documents and applies its
 * fallback for the missing signal.
 */
data class ForzaFrame(
    val timestampMs: Long? = null,
    val timeSeconds: Double? = null,
    val game: String? = null,
    val rpm: Double? = null,
    val rpmMax: Double? = null,
    val speedMs: Double? = null,
    val gear: Int? = null,
    val throttle: Double? = null,
    val brake: Double? = null,
    val steer: Double? = null,
    val powerW: Double? = null,
    val torqueNm: Double? = null,
    val wheelSpeed: List<Double>? = null,
    val position: ForzaVector3? = null,
    val distance: Double? = null,
    val lap: Int? = null,
    val carClass: Int? = null,
    val performanceIndex: Int? = null,
    val drivetrain: Int? = null,
    val ordinal: Int? = null,
    val slip: List<Double>? = null,
    val tireTemp: List<Double>? = null,
) {
    /** Timestamp in milliseconds, deriving it from `t` or a synthetic fixed-rate index. */
    fun effectiveTimeMs(fallbackIndex: Int): Double =
        timestampMs?.toDouble()
            ?: timeSeconds?.times(1_000.0)
            ?: (fallbackIndex * DEFAULT_FRAME_MS)

    companion object {
        /** Used only when a JSONL frame has neither `ts_ms` nor `t`. */
        const val DEFAULT_FRAME_MS: Double = 1_000.0 / 60.0

        /** Converts a decoded UDP packet into the frozen coach JSONL shape. */
        fun fromPacket(packet: ForzaPacket, game: String = "FH5"): ForzaFrame = ForzaFrame(
            timestampMs = packet.timestampMs,
            timeSeconds = packet.timestampMs / 1_000.0,
            game = game,
            rpm = packet.currentEngineRpm.toDouble(),
            rpmMax = packet.engineMaxRpm.toDouble(),
            speedMs = packet.speed.toDouble(),
            gear = packet.gear,
            throttle = packet.accel / 255.0,
            brake = packet.brake / 255.0,
            steer = (packet.steer / 127.0).coerceIn(-1.0, 1.0),
            powerW = packet.power.toDouble(),
            torqueNm = packet.torque.toDouble(),
            wheelSpeed = packet.wheelRotationSpeed.map { it.toDouble() },
            position = packet.position,
            distance = packet.distanceTraveled.toDouble(),
            lap = packet.lapNumber,
            carClass = packet.carClass,
            performanceIndex = packet.carPerformanceIndex,
            drivetrain = packet.drivetrainType,
            ordinal = packet.carOrdinal,
            slip = packet.tireCombinedSlip.map { it.toDouble() },
            tireTemp = packet.tireTemp.map { it.toDouble() },
        )
    }
}

/** Parses one coach JSONL line. Unknown keys are ignored by design. */
object ForzaFrameParser {
    private val mapper: ObjectMapper = ObjectMapper()

    fun parse(line: String): ForzaFrame {
        val node = try {
            mapper.readTree(line)
        } catch (error: Exception) {
            throw ForzaTelemetryException("invalid JSONL frame: ${error.message}", error)
        }
        if (node == null || !node.isObject) {
            throw ForzaTelemetryException("JSONL frame is not a JSON object")
        }
        return parseNode(node)
    }

    fun parseNode(node: JsonNode): ForzaFrame = ForzaFrame(
        timestampMs = node.longOrNull("ts_ms"),
        timeSeconds = node.doubleOrNull("t"),
        game = node.textOrNull("game"),
        rpm = node.doubleOrNull("rpm"),
        rpmMax = node.doubleOrNull("rpm_max"),
        speedMs = node.doubleOrNull("speed_ms"),
        gear = node.intOrNull("gear"),
        throttle = node.doubleOrNull("accel") ?: node.doubleOrNull("throttle"),
        brake = node.doubleOrNull("brake"),
        steer = node.doubleOrNull("steer"),
        powerW = node.doubleOrNull("power_w"),
        torqueNm = node.doubleOrNull("torque_nm"),
        wheelSpeed = node.doubleList("wheel_speed") ?: node.doubleList("wheel_omega"),
        position = node.vector("pos"),
        distance = node.doubleOrNull("dist"),
        lap = node.intOrNull("lap"),
        carClass = node.intOrNull("class"),
        performanceIndex = node.intOrNull("pi"),
        drivetrain = node.intOrNull("drivetrain"),
        ordinal = node.intOrNull("ordinal"),
        slip = node.doubleList("slip"),
        tireTemp = node.doubleList("tire_temp"),
    )
}

/** Reads and writes the frozen coach JSONL line format. */
object ForzaCoachJson {
    private val mapper: ObjectMapper = ObjectMapper()

    fun parseLine(line: String): ForzaFrame = ForzaFrameParser.parse(line)

    fun encodeLine(frame: ForzaFrame): String {
        val map = linkedMapOf<String, Any>()
        frame.rpm?.let { map["rpm"] = it }
        frame.rpmMax?.let { map["rpm_max"] = it }
        frame.speedMs?.let { map["speed_ms"] = it }
        frame.gear?.let { map["gear"] = it }
        frame.throttle?.let { map["accel"] = it }
        frame.brake?.let { map["brake"] = it }
        frame.steer?.let { map["steer"] = it }
        frame.powerW?.let { map["power_w"] = it }
        frame.torqueNm?.let { map["torque_nm"] = it }
        frame.wheelSpeed?.let { map["wheel_speed"] = it }
        frame.position?.let { map["pos"] = listOf(it.x, it.y, it.z) }
        frame.distance?.let { map["dist"] = it }
        frame.timestampMs?.let { map["ts_ms"] = it }
        frame.lap?.let { map["lap"] = it }
        frame.carClass?.let { map["class"] = it }
        frame.performanceIndex?.let { map["pi"] = it }
        frame.drivetrain?.let { map["drivetrain"] = it }
        frame.ordinal?.let { map["ordinal"] = it }
        frame.slip?.let { map["slip"] = it }
        frame.tireTemp?.let { map["tire_temp"] = it }
        frame.timeSeconds?.let { map["t"] = it }
        frame.game?.let { map["game"] = it }
        return mapper.writeValueAsString(map)
    }

    fun write(lines: Iterable<ForzaFrame>, path: Path) {
        val parent = path.toAbsolutePath().parent
        if (parent != null) {
            Files.createDirectories(parent)
        }
        Files.newBufferedWriter(path).use { writer ->
            for (frame in lines) {
                writer.write(encodeLine(frame))
                writer.newLine()
            }
        }
    }
}

private fun JsonNode.doubleOrNull(name: String): Double? {
    val value = get(name) ?: return null
    if (value.isNull) return null
    val parsed = when {
        value.isNumber -> value.asDouble()
        value.isTextual -> value.asText().toDoubleOrNull()
        else -> null
    } ?: return null
    return parsed.takeIf { it.isFinite() }
}

private fun JsonNode.longOrNull(name: String): Long? {
    val value = get(name) ?: return null
    if (value.isNull) return null
    return when {
        value.isIntegralNumber -> value.asLong()
        value.isNumber -> value.asDouble().toLong()
        value.isTextual -> value.asText().toLongOrNull()
        else -> null
    }
}

private fun JsonNode.intOrNull(name: String): Int? {
    val value = get(name) ?: return null
    if (value.isNull) return null
    return when {
        value.isIntegralNumber -> value.asInt()
        value.isNumber -> value.asDouble().toInt()
        value.isTextual -> value.asText().toIntOrNull()
        else -> null
    }
}

private fun JsonNode.textOrNull(name: String): String? {
    val value = get(name) ?: return null
    return if (value.isTextual) value.asText() else null
}

private fun JsonNode.doubleList(name: String): List<Double>? {
    val value = get(name) ?: return null
    if (!value.isArray) return null
    return value.mapNotNull { element ->
        when {
            element.isNumber -> element.asDouble().takeIf { it.isFinite() }
            element.isTextual -> element.asText().toDoubleOrNull()?.takeIf { it.isFinite() }
            else -> null
        }
    }.takeIf { it.isNotEmpty() }
}

private fun JsonNode.vector(name: String): ForzaVector3? {
    val value = get(name) ?: return null
    if (!value.isArray || value.size() < 3) return null
    val x = value[0].asDoubleOrNull() ?: return null
    val y = value[1].asDoubleOrNull() ?: return null
    val z = value[2].asDoubleOrNull() ?: return null
    return ForzaVector3(x.toFloat(), y.toFloat(), z.toFloat())
}

private fun JsonNode.asDoubleOrNull(): Double? = when {
    isNumber -> asDouble().takeIf { it.isFinite() }
    isTextual -> asText().toDoubleOrNull()?.takeIf { it.isFinite() }
    else -> null
}
