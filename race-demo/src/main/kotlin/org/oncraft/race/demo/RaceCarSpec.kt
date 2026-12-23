package org.oncraft.race.demo

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import java.nio.file.Files
import java.nio.file.Path
import org.oncraft.physics.jolt.JoltDriveMode
import org.oncraft.physics.jolt.JoltVehicleChassis
import org.oncraft.physics.jolt.JoltVehicleConfig
import org.oncraft.physics.jolt.JoltWheelConfig
import org.oncraft.physics.jolt.Vec3

/** One selectable paint scheme with its clean and damaged body models. */
data class RaceCarLivery(
    val id: String,
    val name: String,
    val primaryColor: String,
    val secondaryColor: String,
    val bodyModel: String,
    val bodyModelDamaged: String,
)

/** One body node exposed by the car model, mapped to a logical car part. */
data class RaceCarPart(
    val id: String,
    val node: String,
    val massKg: Float,
    val kind: String,
    val detachable: Boolean,
)

/** One visual damage stage selected by the remaining health ratio. */
data class RaceCarDamageStage(
    val id: String,
    val healthRatioMin: Float,
    val modelField: String,
)

/** Damage thresholds and stages for the `oncraft.race-car` v1 description. */
data class RaceCarDamage(
    val stages: List<RaceCarDamageStage>,
    val defaultImpactThresholdJ: Float = 0f,
)

/** Vehicle physics description from `oncraft.race-car` v1. */
data class RaceCarPhysics(
    val massKg: Float,
    val chassisHalfExtents: List<Float>,
    val wheelbaseM: Float,
    val trackWidthM: Float,
    val wheelRadiusM: Float,
    val wheelWidthM: Float,
    val driveMode: JoltDriveMode,
    val engineMaxTorqueNm: Float,
    val engineMaxRpm: Float,
    val engineMinRpm: Float,
    val gearRatios: List<Float>,
    val differentialRatio: Float,
)

/**
 * Parsed `oncraft.race-car` v1 description: physics, visual model references, liveries,
 * body parts and damage stages. Relative asset paths are resolved against [baseDir], the
 * directory containing the spec file.
 */
data class RaceCarSpec(
    val id: String,
    val name: String,
    val carClass: String,
    val description: String,
    val physics: RaceCarPhysics,
    val manifest: String,
    val wheelModel: String,
    val defaultLivery: String,
    val liveries: List<RaceCarLivery>,
    val parts: List<RaceCarPart>,
    val damage: RaceCarDamage,
    /** Optional `oncraft.body-mounts` v1 table describing replaceable body-shell mounts. */
    val mounts: String? = null,
    val baseDir: Path? = null,
    val sourcePath: String? = null,
) {
    val damageStages: List<RaceCarDamageStage>
        get() = damage.stages

    /** Looks up [id], or [defaultLivery] when [id] is null. */
    fun livery(id: String? = null): RaceCarLivery {
        val wanted = id ?: defaultLivery
        return liveries.firstOrNull { it.id == wanted }
            ?: throw RaceModelConfigException(
                "unknown livery '$wanted' for race car '$this.id'; expected one of " +
                    liveries.joinToString(", ") { it.id },
            )
    }

    /** Damage stage matching [healthRatio] (clamped to `0..1`): the highest threshold reached. */
    fun damageStageFor(healthRatio: Float): RaceCarDamageStage {
        require(healthRatio.isFinite()) { "health ratio must be finite" }
        val clamped = healthRatio.coerceIn(0f, 1f)
        return damage.stages
            .filter { clamped >= it.healthRatioMin }
            .maxByOrNull { it.healthRatioMin }
            ?: damage.stages.minByOrNull { it.healthRatioMin }
            ?: error("race car '$id' has no damage stages")
    }

    /** Body model file for [livery] at [healthRatio] according to the damage stages. */
    fun bodyModelFor(livery: RaceCarLivery, healthRatio: Float): String =
        when (damageStageFor(healthRatio).modelField) {
            MODEL_FIELD_CLEAN -> livery.bodyModel
            MODEL_FIELD_DAMAGED -> livery.bodyModelDamaged
            else -> error("unsupported damage modelField '${damageStageFor(healthRatio).modelField}'")
        }

    /** Resolves a spec-relative asset path against the spec directory (absolute paths pass through). */
    fun resolvePath(file: String): String {
        val path = Path.of(file)
        if (path.isAbsolute || baseDir == null) {
            return path.normalize().toString()
        }
        return baseDir.resolve(path).normalize().toString()
    }

    /** Maps the declared physics onto the Jolt vehicle configuration used by the race demo. */
    fun toJoltVehicleConfig(): JoltVehicleConfig {
        val halfTrack = physics.trackWidthM / 2f
        val halfBase = physics.wheelbaseM / 2f
        fun wheel(x: Float, z: Float): JoltWheelConfig = JoltWheelConfig(
            position = Vec3(x, DEFAULT_WHEEL_ATTACH_Y, z),
            radius = physics.wheelRadiusM,
            width = physics.wheelWidthM,
        )
        return JoltVehicleConfig(
            chassis = JoltVehicleChassis.Box(
                Vec3(
                    physics.chassisHalfExtents[0],
                    physics.chassisHalfExtents[1],
                    physics.chassisHalfExtents[2],
                ),
            ),
            mass = physics.massKg,
            wheels = listOf(
                wheel(-halfTrack, halfBase),
                wheel(halfTrack, halfBase),
                wheel(-halfTrack, -halfBase),
                wheel(halfTrack, -halfBase),
            ),
            engineMaxTorque = physics.engineMaxTorqueNm,
            engineMaxRpm = physics.engineMaxRpm,
            engineMinRpm = physics.engineMinRpm,
            gearRatios = physics.gearRatios,
            differentialRatio = physics.differentialRatio,
            driveMode = physics.driveMode,
        )
    }

    companion object {
        const val MODEL_FIELD_CLEAN: String = "bodyModel"
        const val MODEL_FIELD_DAMAGED: String = "bodyModelDamaged"

        /**
         * Wheel attachment height relative to the chassis centre, matching
         * [JoltVehicleConfig.defaultWheels] so spec-driven physics retains the same
         * suspension geometry.
         */
        const val DEFAULT_WHEEL_ATTACH_Y: Float = -0.25f
    }
}

/**
 * Reads and validates `oncraft.race-car` v1 JSON files.
 *
 * Validation covers the schema name/version, positive finite physics values, non-empty
 * liveries with unique ids, the default livery reference, unique part ids and damage stages
 * referencing [RaceCarSpec.MODEL_FIELD_CLEAN]/[RaceCarSpec.MODEL_FIELD_DAMAGED]. [read] also
 * checks that the referenced manifest, wheel model and livery body files exist next to the
 * spec. Any violation throws [RaceModelConfigException] (exit code 2 in `:race-demo`).
 */
object RaceCarSpecLoader {
    const val SCHEMA: String = "oncraft.race-car"
    const val VERSION: Int = 1

    private val mapper: ObjectMapper = ObjectMapper()
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)

    fun read(path: String): RaceCarSpec {
        val trimmedPath = path.trim()
        if (trimmedPath.isEmpty()) {
            throw RaceModelConfigException("race car spec path is empty")
        }
        val file = Path.of(trimmedPath)
        val content = try {
            Files.readString(file)
        } catch (error: Exception) {
            throw RaceModelConfigException(
                "cannot read race car spec '$trimmedPath': ${error.message ?: error.javaClass.simpleName}",
            )
        }
        val baseDir = file.toAbsolutePath().parent
        val spec = parse(content, baseDir = baseDir, sourcePath = trimmedPath)
        validateReferencedFiles(spec, baseDir)
        return spec
    }

    fun parse(json: String, baseDir: Path? = null, sourcePath: String? = null): RaceCarSpec {
        val where = sourcePath?.let { " '$it'" } ?: ""
        val root = try {
            mapper.readTree(json)
        } catch (error: Exception) {
            invalid(where, error.message ?: error.javaClass.simpleName)
        }
        if (root == null || root.isMissingNode || !root.isObject) {
            invalid(where, "root must be a JSON object")
        }

        val schema = requiredString(root.get("schema"), "schema", where)
        if (schema != SCHEMA) {
            invalid(where, "schema must be '$SCHEMA', got '$schema'")
        }
        val version = requiredInt(root.get("version"), "version", where)
        if (version != VERSION) {
            invalid(where, "unsupported version $version; only version $VERSION is supported")
        }
        val id = requiredString(root.get("id"), "id", where)
        val name = requiredString(root.get("name"), "name", where)
        val carClass = optionalString(root.get("class"), "class", where).orEmpty()
        val description = optionalString(root.get("description"), "description", where).orEmpty()

        val physicsNode = root.get("physics")
        if (physicsNode == null || physicsNode.isNull || !physicsNode.isObject) {
            invalid(where, "`physics` must be an object")
        }
        val physics = parsePhysics(physicsNode, where)

        val visualNode = root.get("visual")
        if (visualNode == null || visualNode.isNull || !visualNode.isObject) {
            invalid(where, "`visual` must be an object")
        }
        val manifest = requiredString(visualNode.get("manifest"), "visual.manifest", where)
        val wheelModel = requiredString(visualNode.get("wheelModel"), "visual.wheelModel", where)
        val mounts = optionalString(visualNode.get("mounts"), "visual.mounts", where)?.takeIf { it.isNotEmpty() }
        val defaultLiveryNode = requiredString(visualNode.get("defaultLivery"), "visual.defaultLivery", where)

        val liveriesNode = visualNode.get("liveries")
        if (liveriesNode == null || liveriesNode.isNull || !liveriesNode.isArray || liveriesNode.isEmpty) {
            invalid(where, "`visual.liveries` must be a non-empty array")
        }
        val liveryIds = LinkedHashSet<String>()
        val liveries = ArrayList<RaceCarLivery>(liveriesNode.size())
        liveriesNode.forEachIndexed { index, node ->
            val context = "visual.liveries[$index]"
            if (node == null || !node.isObject) {
                invalid(where, "$context must be an object")
            }
            val livery = RaceCarLivery(
                id = requiredString(node.get("id"), "$context.id", where),
                name = requiredString(node.get("name"), "$context.name", where),
                primaryColor = requiredString(node.get("primaryColor"), "$context.primaryColor", where),
                secondaryColor = requiredString(node.get("secondaryColor"), "$context.secondaryColor", where),
                bodyModel = requiredString(node.get("bodyModel"), "$context.bodyModel", where),
                bodyModelDamaged = requiredString(
                    node.get("bodyModelDamaged"),
                    "$context.bodyModelDamaged",
                    where,
                ),
            )
            if (!liveryIds.add(livery.id)) {
                invalid(where, "duplicate livery id '${livery.id}'")
            }
            liveries += livery
        }
        if (defaultLiveryNode !in liveryIds) {
            invalid(where, "visual.defaultLivery '$defaultLiveryNode' does not match any livery id")
        }

        val parts = ArrayList<RaceCarPart>()
        val partsNode = visualNode.get("parts")
        if (partsNode != null && !partsNode.isNull) {
            if (!partsNode.isArray) {
                invalid(where, "`visual.parts` must be an array")
            }
            val partIds = HashSet<String>()
            partsNode.forEachIndexed { index, node ->
                val context = "visual.parts[$index]"
                if (node == null || !node.isObject) {
                    invalid(where, "$context must be an object")
                }
                val part = RaceCarPart(
                    id = requiredString(node.get("id"), "$context.id", where),
                    node = requiredString(node.get("node"), "$context.node", where),
                    massKg = nonNegativeFloat(node.get("massKg"), "$context.massKg", where),
                    kind = requiredString(node.get("kind"), "$context.kind", where),
                    detachable = requiredBoolean(node.get("detachable"), "$context.detachable", where),
                )
                if (!partIds.add(part.id)) {
                    invalid(where, "duplicate part id '${part.id}'")
                }
                parts += part
            }
        }

        val damageNode = root.get("damage")
        if (damageNode == null || damageNode.isNull || !damageNode.isObject) {
            invalid(where, "`damage` must be an object")
        }
        val damage = parseDamage(damageNode, where)

        return RaceCarSpec(
            id = id,
            name = name,
            carClass = carClass,
            description = description,
            physics = physics,
            manifest = manifest,
            wheelModel = wheelModel,
            defaultLivery = defaultLiveryNode,
            liveries = liveries,
            parts = parts,
            damage = damage,
            mounts = mounts,
            baseDir = baseDir,
            sourcePath = sourcePath,
        )
    }

    private fun parsePhysics(node: JsonNode, where: String): RaceCarPhysics {
        val extentsNode = node.get("chassisHalfExtents")
        if (extentsNode == null || extentsNode.isNull || !extentsNode.isArray || extentsNode.size() != 3) {
            invalid(where, "physics.chassisHalfExtents must be an array of 3 numbers")
        }
        val extents = List(3) { index ->
            positiveFloat(extentsNode.get(index), "physics.chassisHalfExtents[$index]", where)
        }
        val gearRatiosNode = node.get("gearRatios")
        if (gearRatiosNode == null || gearRatiosNode.isNull || !gearRatiosNode.isArray || gearRatiosNode.isEmpty) {
            invalid(where, "physics.gearRatios must be a non-empty array")
        }
        val gearRatios = ArrayList<Float>(gearRatiosNode.size())
        gearRatiosNode.forEachIndexed { index, ratio ->
            gearRatios += positiveFloat(ratio, "physics.gearRatios[$index]", where)
        }
        val driveModeRaw = requiredString(node.get("driveMode"), "physics.driveMode", where)
        val driveMode = JoltDriveMode.entries.firstOrNull { it.name == driveModeRaw }
            ?: invalid(
                where,
                "physics.driveMode '$driveModeRaw' must be one of " +
                    JoltDriveMode.entries.joinToString(", ") { it.name },
            )
        val engineMinRpm = nonNegativeFloat(node.get("engineMinRpm"), "physics.engineMinRpm", where)
        val engineMaxRpm = positiveFloat(node.get("engineMaxRpm"), "physics.engineMaxRpm", where)
        if (engineMaxRpm <= engineMinRpm) {
            invalid(where, "physics.engineMaxRpm must be greater than engineMinRpm")
        }
        return RaceCarPhysics(
            massKg = positiveFloat(node.get("massKg"), "physics.massKg", where),
            chassisHalfExtents = extents,
            wheelbaseM = positiveFloat(node.get("wheelbaseM"), "physics.wheelbaseM", where),
            trackWidthM = positiveFloat(node.get("trackWidthM"), "physics.trackWidthM", where),
            wheelRadiusM = positiveFloat(node.get("wheelRadiusM"), "physics.wheelRadiusM", where),
            wheelWidthM = positiveFloat(node.get("wheelWidthM"), "physics.wheelWidthM", where),
            driveMode = driveMode,
            engineMaxTorqueNm = positiveFloat(node.get("engineMaxTorqueNm"), "physics.engineMaxTorqueNm", where),
            engineMaxRpm = engineMaxRpm,
            engineMinRpm = engineMinRpm,
            gearRatios = gearRatios,
            differentialRatio = positiveFloat(node.get("differentialRatio"), "physics.differentialRatio", where),
        )
    }

    private fun parseDamage(node: JsonNode, where: String): RaceCarDamage {
        val stagesNode = node.get("stages")
        if (stagesNode == null || stagesNode.isNull || !stagesNode.isArray || stagesNode.isEmpty) {
            invalid(where, "damage.stages must be a non-empty array")
        }
        val stageIds = HashSet<String>()
        val stages = ArrayList<RaceCarDamageStage>(stagesNode.size())
        stagesNode.forEachIndexed { index, stageNode ->
            val context = "damage.stages[$index]"
            if (stageNode == null || !stageNode.isObject) {
                invalid(where, "$context must be an object")
            }
            val stage = RaceCarDamageStage(
                id = requiredString(stageNode.get("id"), "$context.id", where),
                healthRatioMin = ratioFloat(stageNode.get("healthRatioMin"), "$context.healthRatioMin", where),
                modelField = requiredString(stageNode.get("modelField"), "$context.modelField", where),
            )
            if (stage.modelField != RaceCarSpec.MODEL_FIELD_CLEAN &&
                stage.modelField != RaceCarSpec.MODEL_FIELD_DAMAGED
            ) {
                invalid(
                    where,
                    "$context.modelField '${stage.modelField}' must be " +
                        "'${RaceCarSpec.MODEL_FIELD_CLEAN}' or '${RaceCarSpec.MODEL_FIELD_DAMAGED}'",
                )
            }
            if (!stageIds.add(stage.id)) {
                invalid(where, "duplicate damage stage id '${stage.id}'")
            }
            stages += stage
        }
        val thresholdNode = node.get("defaultImpactThresholdJ")
        val threshold = if (thresholdNode == null || thresholdNode.isNull) {
            0f
        } else {
            nonNegativeFloat(thresholdNode, "damage.defaultImpactThresholdJ", where)
        }
        return RaceCarDamage(stages = stages, defaultImpactThresholdJ = threshold)
    }

    private fun validateReferencedFiles(spec: RaceCarSpec, baseDir: Path) {
        val files = LinkedHashSet<String>()
        files += spec.manifest
        files += spec.wheelModel
        spec.mounts?.let { files += it }
        for (livery in spec.liveries) {
            files += livery.bodyModel
            files += livery.bodyModelDamaged
        }
        for (file in files) {
            val resolved = baseDir.resolve(file).normalize()
            if (!Files.isRegularFile(resolved)) {
                invalid(
                    spec.sourcePath?.let { " '$it'" } ?: "",
                    "referenced asset '$file' not found next to the race car spec",
                )
            }
        }
    }

    private fun requiredString(node: JsonNode?, context: String, where: String): String {
        if (node == null || node.isNull) {
            invalid(where, "$context is required")
        }
        if (!node.isTextual) {
            invalid(where, "$context must be a string")
        }
        val value = node.textValue().trim()
        if (value.isEmpty()) {
            invalid(where, "$context must not be blank")
        }
        return value
    }

    private fun optionalString(node: JsonNode?, context: String, where: String): String? {
        if (node == null || node.isNull) {
            return null
        }
        if (!node.isTextual) {
            invalid(where, "$context must be a string")
        }
        return node.textValue().trim()
    }

    private fun requiredInt(node: JsonNode?, context: String, where: String): Int {
        if (node == null || node.isNull) {
            invalid(where, "$context is required")
        }
        if (!node.isIntegralNumber || !node.canConvertToInt()) {
            invalid(where, "$context must be an integer")
        }
        return node.intValue()
    }

    private fun requiredBoolean(node: JsonNode?, context: String, where: String): Boolean {
        if (node == null || node.isNull) {
            invalid(where, "$context is required")
        }
        if (!node.isBoolean) {
            invalid(where, "$context must be a boolean")
        }
        return node.booleanValue()
    }

    private fun positiveFloat(node: JsonNode?, context: String, where: String): Float {
        val value = numberFloat(node, context, where)
        if (value <= 0f) {
            invalid(where, "$context must be positive")
        }
        return value
    }

    private fun nonNegativeFloat(node: JsonNode?, context: String, where: String): Float {
        val value = numberFloat(node, context, where)
        if (value < 0f) {
            invalid(where, "$context must be non-negative")
        }
        return value
    }

    private fun ratioFloat(node: JsonNode?, context: String, where: String): Float {
        val value = numberFloat(node, context, where)
        if (value < 0f || value > 1f) {
            invalid(where, "$context must be in 0..1")
        }
        return value
    }

    private fun numberFloat(node: JsonNode?, context: String, where: String): Float {
        if (node == null || node.isNull) {
            invalid(where, "$context is required")
        }
        if (!node.isNumber) {
            invalid(where, "$context must be a number")
        }
        val doubleValue = node.doubleValue()
        val value = doubleValue.toFloat()
        if (!doubleValue.isFinite() || !value.isFinite()) {
            invalid(where, "$context must be finite")
        }
        return value
    }

    private fun invalid(where: String, message: String): Nothing {
        throw RaceModelConfigException("invalid race car spec$where: $message")
    }
}
