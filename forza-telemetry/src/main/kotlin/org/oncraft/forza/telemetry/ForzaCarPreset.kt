package org.oncraft.forza.telemetry

import com.fasterxml.jackson.annotation.JsonPropertyOrder
import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.SerializationFeature
import com.fasterxml.jackson.module.kotlin.registerKotlinModule
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/** One estimated scalar with its unit, sample count, confidence and method. */
@JsonPropertyOrder("value", "unit", "samples", "confidence", "method")
data class ForzaEstimate(
    val value: Double,
    val unit: String,
    val samples: Int,
    /** 0..1; low values mean a fallback or a weak fit. */
    val confidence: Double,
    val method: String,
)

@JsonPropertyOrder("game", "frames", "analysedFrames", "laps", "durationSeconds", "carOrdinal", "carClass", "performanceIndex", "drivetrainType")
data class ForzaPresetSource(
    val game: String?,
    val frames: Int,
    val analysedFrames: Int,
    val laps: Int,
    val durationSeconds: Double,
    val carOrdinal: Int?,
    val carClass: Int?,
    val performanceIndex: Int?,
    val drivetrainType: Int?,
)

@JsonPropertyOrder("maxPower", "maxTorque", "maxRpm", "idleRpm")
data class ForzaEngineEstimate(
    val maxPower: ForzaEstimate,
    val maxTorque: ForzaEstimate,
    val maxRpm: ForzaEstimate,
    val idleRpm: ForzaEstimate,
)

@JsonPropertyOrder("gear", "ratio", "relativeRatio", "samples", "confidence")
data class ForzaGearRatio(
    /** Absolute engine rad/s divided by wheel rad/s. */
    val gear: Int,
    val ratio: Double,
    /** Same ratio divided by the top-gear ratio; top gear is 1.0. */
    val relativeRatio: Double,
    val samples: Int,
    val confidence: Double,
)

@JsonPropertyOrder("wheelRadius", "gearRatios", "gearRatiosNote")
data class ForzaDrivetrainEstimate(
    val wheelRadius: ForzaEstimate,
    val gearRatios: List<ForzaGearRatio>,
    val gearRatiosNote: String,
)

@JsonPropertyOrder("mass", "dragArea", "rollingResistance", "fitSamples", "fitR2")
data class ForzaMassEstimate(
    val mass: ForzaEstimate,
    val dragArea: ForzaEstimate,
    val rollingResistance: ForzaEstimate,
    val fitSamples: Int,
    val fitR2: Double,
)

@JsonPropertyOrder("brakeTorque", "maxDecelG")
data class ForzaBrakeEstimate(
    /** Estimated braking torque per wheel, matching `JoltVehicleConfig.brakeTorque`. */
    val brakeTorque: ForzaEstimate,
    val maxDecelG: ForzaEstimate,
)

@JsonPropertyOrder("gripCoefficient", "downforceTrend", "maxSteerAngle")
data class ForzaTireEstimate(
    val gripCoefficient: ForzaEstimate,
    /** Slope of lateral acceleration (m/s^2) against v^2; unit 1/m. */
    val downforceTrend: ForzaEstimate,
    /** Degrees at full steering input. */
    val maxSteerAngle: ForzaEstimate,
)

@JsonPropertyOrder("lengthM", "widthM", "heightM", "wheelbaseM", "approximate", "method")
data class ForzaChassisEstimate(
    val lengthM: Double,
    val widthM: Double,
    val heightM: Double,
    val wheelbaseM: Double,
    val approximate: Boolean,
    val method: String,
)

/**
 * Schema v1 vehicle preset.
 *
 * Camel-case, deterministic and intentionally free of wall-clock values, absolute file paths and
 * random data. The same session always serialises to the same text.
 */
@JsonPropertyOrder("schemaVersion", "generator", "source", "engine", "drivetrain", "massAndDrag", "brakes", "tires", "chassis", "warnings")
data class ForzaCarPreset(
    val schemaVersion: Int,
    val generator: String,
    val source: ForzaPresetSource,
    val engine: ForzaEngineEstimate,
    val drivetrain: ForzaDrivetrainEstimate,
    val massAndDrag: ForzaMassEstimate,
    val brakes: ForzaBrakeEstimate,
    val tires: ForzaTireEstimate,
    val chassis: ForzaChassisEstimate,
    val warnings: List<String>,
) {
    init {
        require(schemaVersion == SCHEMA_VERSION) {
            "Unsupported preset schema $schemaVersion; expected $SCHEMA_VERSION"
        }
    }

    companion object {
        const val SCHEMA_VERSION: Int = 1
        const val GENERATOR: String = "oncraft-forza-telemetry/1"
    }
}

/** Deterministic JSON reader/writer for [ForzaCarPreset]. */
object ForzaPresetJson {
    val mapper: ObjectMapper = ObjectMapper()
        .registerKotlinModule()
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
        .enable(SerializationFeature.INDENT_OUTPUT)

    fun toJson(preset: ForzaCarPreset): String =
        mapper.writerWithDefaultPrettyPrinter().writeValueAsString(preset) + "\n"

    fun fromJson(text: String): ForzaCarPreset = mapper.readValue(text, ForzaCarPreset::class.java)

    fun read(path: Path): ForzaCarPreset = fromJson(Files.readString(path))

    fun write(preset: ForzaCarPreset, path: Path) {
        val absolute = path.toAbsolutePath()
        val parent = absolute.parent
        if (parent != null) {
            Files.createDirectories(parent)
        }
        val text = toJson(preset)
        val temporary = absolute.resolveSibling("${absolute.fileName}.tmp")
        Files.writeString(temporary, text)
        try {
            Files.move(temporary, absolute, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: Exception) {
            Files.move(temporary, absolute, StandardCopyOption.REPLACE_EXISTING)
        }
    }
}
