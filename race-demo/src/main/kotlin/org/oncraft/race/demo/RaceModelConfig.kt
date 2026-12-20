package org.oncraft.race.demo

/** Native `--model <id>=<path>` ids understood by the race demo. */
object RaceModelIds {
    const val TRUCK_BODY: String = "truck_body"
    const val TRUCK_WHEEL: String = "truck_wheel"
    const val TRUCK_WHEEL_FRONT: String = "truck_wheel_front"
    const val TRUCK_WHEEL_REAR: String = "truck_wheel_rear"
    const val TRUCK_WHEEL_FRONT_RIGHT: String = "truck_wheel_front_right"
    const val TRUCK_WHEEL_REAR_RIGHT: String = "truck_wheel_rear_right"
    const val WORLD: String = "world"

    const val MAX_ID_BYTES: Int = 64

    val KNOWN_IDS: Set<String> = linkedSetOf(
        TRUCK_BODY,
        TRUCK_WHEEL,
        TRUCK_WHEEL_FRONT,
        TRUCK_WHEEL_REAR,
        TRUCK_WHEEL_FRONT_RIGHT,
        TRUCK_WHEEL_REAR_RIGHT,
        WORLD,
    )

    /** Mirrors native `NamedModelSpec::parse` id rules (portable ASCII, 1..64 bytes). */
    fun isValidId(id: String): Boolean {
        if (id.isEmpty() || id.length > MAX_ID_BYTES) {
            return false
        }
        return id.all { char ->
            char in 'A'..'Z' ||
                char in 'a'..'z' ||
                char in '0'..'9' ||
                char == '_' ||
                char == '-' ||
                char == '.' ||
                char == ':'
        }
    }
}

/** System properties recognized by `:race-demo` (also forwarded from Gradle properties). */
object RaceModelProperties {
    const val BODY: String = "oncraft.race.model.body"
    const val WHEEL: String = "oncraft.race.model.wheel"
    const val WHEEL_FRONT: String = "oncraft.race.model.wheelFront"
    const val WHEEL_REAR: String = "oncraft.race.model.wheelRear"
    const val WHEEL_FRONT_RIGHT: String = "oncraft.race.model.wheelFrontRight"
    const val WHEEL_REAR_RIGHT: String = "oncraft.race.model.wheelRearRight"
    const val MANIFEST: String = "oncraft.race.model.manifest"
    const val CAR: String = "oncraft.race.model.car"
    const val LIVERY: String = "oncraft.race.model.livery"
    const val HEALTH: String = "oncraft.race.model.health"
}

/** One model asset path bound to a native model id. */
data class RaceModelRegistration(
    val id: String,
    val path: String,
)

/**
 * Optional local model paths for the physics-driven player truck.
 *
 * Every path is optional and points at an asset accepted by the native client's
 * `--model` loader (raw `.glb`/`.gltf`, cooked JSON or OCPK). No path is
 * hardcoded. An empty config keeps the original placeholder-box snapshot
 * byte-compatible.
 *
 * [car] is an optional parsed `oncraft.race-car` v1 description (see
 * [RaceCarSpecLoader]). When present it fills any unset body/wheel/manifest slot
 * from the package directory, using [liveryId] (defaults to the spec's
 * `defaultLivery`) and [healthRatio] to select the clean or damaged body model.
 * Explicitly supplied body/wheel/manifest paths still override the spec.
 *
 * Wheel resolution without a manifest: [wheelFront] overrides [wheel] for front
 * physics wheels and [wheelRear] overrides [wheel] for rear physics wheels.
 * Physics wheels have no side, so the right-specific slots are only selected in
 * manifest mode.
 *
 * Wheel resolution with a manifest: each wheel references a `wheelModels[]`
 * entry whose `axle` + `side` selects the slot. Precedence is
 * - front+left: [wheelFront] -> [wheel] -> skip;
 * - front+right: [wheelFrontRight] -> [wheelFront] -> [wheel] -> skip;
 * - rear+left: [wheelRear] -> [wheel] -> skip;
 * - rear+right: [wheelRearRight] -> [wheelRear] -> [wheel] -> skip.
 * The same-axle/left slot fallback preserves the pre-side-specific manifest
 * behavior when only `wheelFront`/`wheelRear` are configured. Manifest wheels
 * without a `model` reference fall back to the steering flag:
 * `steered` selects [wheelFront] -> [wheel], otherwise [wheelRear] -> [wheel].
 * Partial configs are valid: a model instance is emitted only for the parts
 * that have a resolved path.
 *
 * [manifest] is an optional parsed local-only JSON file with the imported
 * model's own wheel placements and radii. It is read at startup by
 * [RaceModelConfigParser]; when present and at least one body/wheel model path
 * is configured, visible wheel instances follow the manifest placements instead
 * of the physics vehicle wheel layout. Supplying a manifest without any model
 * path is valid and emits no instances. When [manifest] is `null`, the original
 * physics-wheel rendering path is unchanged.
 */
data class RaceModelConfig(
    val body: String? = null,
    val wheel: String? = null,
    val wheelFront: String? = null,
    val wheelRear: String? = null,
    val wheelFrontRight: String? = null,
    val wheelRearRight: String? = null,
    val manifest: RaceTruckManifest? = null,
    val car: RaceCarSpec? = null,
    val liveryId: String? = null,
    val healthRatio: Float = 1f,
    val world: RaceWorldConfig = RaceWorldConfig.EMPTY,
    /** Optional loaded `oncraft.race-track` v1 package (terrain, start pose, checkpoints). */
    val track: LoadedRaceTrack? = null,
) {
    init {
        require(liveryId == null || liveryId.isNotBlank()) { "Livery id must not be blank" }
        require(healthRatio.isFinite() && healthRatio in 0f..1f) { "Health ratio must be in 0..1" }
        require(body == null || body.isNotBlank()) { "Body model path must not be blank" }
        require(wheel == null || wheel.isNotBlank()) { "Wheel model path must not be blank" }
        require(wheelFront == null || wheelFront.isNotBlank()) { "Front wheel model path must not be blank" }
        require(wheelRear == null || wheelRear.isNotBlank()) { "Rear wheel model path must not be blank" }
        require(wheelFrontRight == null || wheelFrontRight.isNotBlank()) {
            "Front-right wheel model path must not be blank"
        }
        require(wheelRearRight == null || wheelRearRight.isNotBlank()) {
            "Rear-right wheel model path must not be blank"
        }
    }

    /** True when any body or wheel asset path is configured. */
    val hasModelPaths: Boolean
        get() = body != null ||
            wheel != null ||
            wheelFront != null ||
            wheelRear != null ||
            wheelFrontRight != null ||
            wheelRearRight != null

    val isEmpty: Boolean
        get() = !hasModelPaths && manifest == null && car == null && world.isEmpty && track == null

    /** Manifest path as supplied on the CLI/system property, when a manifest is loaded. */
    val manifestPath: String?
        get() = manifest?.sourcePath

    /** Registrations in stable native argument order (truck parts, then world). */
    fun registrations(): List<RaceModelRegistration> = buildList {
        body?.let { add(RaceModelRegistration(RaceModelIds.TRUCK_BODY, it)) }
        wheel?.let { add(RaceModelRegistration(RaceModelIds.TRUCK_WHEEL, it)) }
        wheelFront?.let { add(RaceModelRegistration(RaceModelIds.TRUCK_WHEEL_FRONT, it)) }
        wheelRear?.let { add(RaceModelRegistration(RaceModelIds.TRUCK_WHEEL_REAR, it)) }
        wheelFrontRight?.let { add(RaceModelRegistration(RaceModelIds.TRUCK_WHEEL_FRONT_RIGHT, it)) }
        wheelRearRight?.let { add(RaceModelRegistration(RaceModelIds.TRUCK_WHEEL_REAR_RIGHT, it)) }
        addAll(world.registrations())
    }

    /** Native model id for a physics wheel (no manifest side information). */
    fun wheelModelId(front: Boolean): String? = when {
        front && wheelFront != null -> RaceModelIds.TRUCK_WHEEL_FRONT
        !front && wheelRear != null -> RaceModelIds.TRUCK_WHEEL_REAR
        wheel != null -> RaceModelIds.TRUCK_WHEEL
        else -> null
    }

    /**
     * Native model id for a manifest wheel resolved through a `wheelModels[]` entry's
     * axle+side. Right-side slots fall back to the same-axle general slot first, then the
     * generic wheel slot, preserving the legacy manifest behavior when right slots are absent.
     */
    fun manifestWheelModelId(model: RaceManifestWheelModel): String? = when (model.axle) {
        RaceManifestAxle.FRONT -> when (model.side) {
            RaceManifestSide.LEFT -> when {
                wheelFront != null -> RaceModelIds.TRUCK_WHEEL_FRONT
                wheel != null -> RaceModelIds.TRUCK_WHEEL
                else -> null
            }
            RaceManifestSide.RIGHT -> when {
                wheelFrontRight != null -> RaceModelIds.TRUCK_WHEEL_FRONT_RIGHT
                wheelFront != null -> RaceModelIds.TRUCK_WHEEL_FRONT
                wheel != null -> RaceModelIds.TRUCK_WHEEL
                else -> null
            }
        }
        RaceManifestAxle.REAR -> when (model.side) {
            RaceManifestSide.LEFT -> when {
                wheelRear != null -> RaceModelIds.TRUCK_WHEEL_REAR
                wheel != null -> RaceModelIds.TRUCK_WHEEL
                else -> null
            }
            RaceManifestSide.RIGHT -> when {
                wheelRearRight != null -> RaceModelIds.TRUCK_WHEEL_REAR_RIGHT
                wheelRear != null -> RaceModelIds.TRUCK_WHEEL_REAR
                wheel != null -> RaceModelIds.TRUCK_WHEEL
                else -> null
            }
        }
    }

    /** Flat native CLI arguments: repeated `--model <id>=<path>` pairs. */
    fun nativeModelArguments(): List<String> = registrations().flatMap { registration ->
        listOf("--model", "${registration.id}=${registration.path}")
    }

    companion object {
        val EMPTY: RaceModelConfig = RaceModelConfig()
    }
}

/** Invalid model path/CLI configuration; reported by `main` as exit code 2. */
class RaceModelConfigException(message: String) : IllegalArgumentException(message)

/**
 * Parses optional truck model paths from `:race-demo` CLI arguments and system
 * properties.
 *
 * Accepted CLI forms (repeatable):
 * - `--model <id>=<path>` or `--model=<id>=<path>` where `id` is one of
 *   [RaceModelIds.KNOWN_IDS]; duplicate CLI ids are rejected, mirroring the
 *   native loader;
 * - `--truck-body <path>`, `--truck-wheel <path>`,
 *   `--truck-wheel-front <path>`, `--truck-wheel-rear <path>`,
 *   `--truck-wheel-front-right <path>`, `--truck-wheel-rear-right <path>`
 *   (also with `=`);
 * - `--truck-manifest <path>` or `--truck-manifest=<path>`: local-only JSON
 *   manifest with model-frame wheel placements and radii;
 * - `--truck-car <path>` or `--truck-car=<path>`: `oncraft.race-car` v1 spec;
 *   it fills unset body/wheel/manifest slots from its package directory;
 * - `--truck-livery <id>` or `--truck-livery=<id>`: livery id from the car
 *   spec (defaults to `visual.defaultLivery`);
 * - `--truck-health <0..1>` or `--truck-health=<0..1>`: remaining car health
 *   ratio selecting the clean/damaged body stage (defaults to `1.0`);
 * - `--world-model <path>` or `--world-model=<path>`: local world environment
 *   asset registered as the native `world` model (also `--model world=<path>`);
 * - `--world-manifest <path>` or `--world-manifest=<path>`: local-only world
 *   manifest; when no world model path is supplied, the cooked sibling
 *   `<file-stem>.ocpk` (or the manifest `file`) next to it is used;
 * - `--world-position x,y,z`, `--world-yaw <degrees>`, `--world-scale <factor>`:
 *   race-world placement of the baked world model origin (defaults `0,0,0`,
 *   `0`, `1`); they require a world model/manifest.
 * - `--track <path>` or `--track=<path>`: local-only `oncraft.race-track` v1
 *   package (`track.json` + heightmap, see [RaceTrackPackageLoader]). A sibling
 *   `world.glb` is used as the native `world` model when no explicit world
 *   model or manifest is supplied.
 *
 * System properties [RaceModelProperties] and [RaceWorldProperties] fill
 * unspecified slots. A CLI option overrides the corresponding property. Model
 * asset path existence is validated by the native loader; the manifest paths
 * are read and validated here so an unreadable/invalid manifest fails startup
 * with [RaceModelConfigException] (exit code 2 in `main`).
 */
object RaceModelConfigParser {
    fun parse(
        args: List<String>,
        property: (String) -> String? = { System.getProperty(it) },
    ): RaceModelConfig {
        val slots = LinkedHashMap<String, String>()
        putProperty(slots, RaceModelIds.TRUCK_BODY, property(RaceModelProperties.BODY))
        putProperty(slots, RaceModelIds.TRUCK_WHEEL, property(RaceModelProperties.WHEEL))
        putProperty(slots, RaceModelIds.TRUCK_WHEEL_FRONT, property(RaceModelProperties.WHEEL_FRONT))
        putProperty(slots, RaceModelIds.TRUCK_WHEEL_REAR, property(RaceModelProperties.WHEEL_REAR))
        putProperty(
            slots,
            RaceModelIds.TRUCK_WHEEL_FRONT_RIGHT,
            property(RaceModelProperties.WHEEL_FRONT_RIGHT),
        )
        putProperty(
            slots,
            RaceModelIds.TRUCK_WHEEL_REAR_RIGHT,
            property(RaceModelProperties.WHEEL_REAR_RIGHT),
        )
        putProperty(slots, RaceModelIds.WORLD, property(RaceWorldProperties.MODEL))
        val propertyManifestPath = property(RaceModelProperties.MANIFEST)?.trim()?.takeIf { it.isNotEmpty() }
        val propertyCarPath = property(RaceModelProperties.CAR)?.trim()?.takeIf { it.isNotEmpty() }
        val propertyLivery = property(RaceModelProperties.LIVERY)?.trim()?.takeIf { it.isNotEmpty() }
        val propertyHealth = property(RaceModelProperties.HEALTH)?.trim()?.takeIf { it.isNotEmpty() }
        val propertyWorldManifestPath =
            property(RaceWorldProperties.MANIFEST)?.trim()?.takeIf { it.isNotEmpty() }
        val propertyWorldPosition =
            property(RaceWorldProperties.POSITION)?.trim()?.takeIf { it.isNotEmpty() }
        val propertyWorldYaw = property(RaceWorldProperties.YAW)?.trim()?.takeIf { it.isNotEmpty() }
        val propertyWorldScale =
            property(RaceWorldProperties.SCALE)?.trim()?.takeIf { it.isNotEmpty() }
        val propertyTrackPath =
            property(RaceTrackProperties.PATH)?.trim()?.takeIf { it.isNotEmpty() }

        val cliSlots = LinkedHashMap<String, String>()
        var cliManifestPath: String? = null
        var cliCarPath: String? = null
        var cliLivery: String? = null
        var cliHealth: String? = null
        var cliWorldManifestPath: String? = null
        var cliWorldPosition: String? = null
        var cliWorldYaw: String? = null
        var cliWorldScale: String? = null
        var cliTrackPath: String? = null

        fun putCli(id: String, path: String) {
            if (cliSlots.containsKey(id)) {
                throw RaceModelConfigException("duplicate model id '$id' on the command line")
            }
            cliSlots[id] = path
        }

        var index = 0
        while (index < args.size) {
            val argument = args[index]
            if (!argument.startsWith("--")) {
                throw RaceModelConfigException("unknown argument '$argument'")
            }
            val equals = argument.indexOf('=')
            val option = if (equals >= 0) argument.substring(0, equals) else argument
            val inlineValue = if (equals >= 0) argument.substring(equals + 1) else null

            fun requireValue(): String {
                if (inlineValue != null) {
                    return inlineValue
                }
                if (index + 1 >= args.size) {
                    throw RaceModelConfigException("$option expects a value")
                }
                index += 1
                return args[index]
            }

            fun requireCliPath(id: String): String {
                val path = requireValue().trim()
                if (path.isEmpty()) {
                    throw RaceModelConfigException("model '$id' has an empty path")
                }
                return path
            }

            when (option) {
                "--model" -> {
                    val spec = parseModelSpec(requireValue())
                    if (spec.id !in RaceModelIds.KNOWN_IDS) {
                        throw RaceModelConfigException(
                            "unknown model id '${spec.id}'; expected one of " +
                                RaceModelIds.KNOWN_IDS.joinToString(", "),
                        )
                    }
                    putCli(spec.id, spec.path)
                }
                "--truck-body" -> putCli(RaceModelIds.TRUCK_BODY, requireCliPath(RaceModelIds.TRUCK_BODY))
                "--truck-wheel" -> putCli(RaceModelIds.TRUCK_WHEEL, requireCliPath(RaceModelIds.TRUCK_WHEEL))
                "--truck-wheel-front" ->
                    putCli(RaceModelIds.TRUCK_WHEEL_FRONT, requireCliPath(RaceModelIds.TRUCK_WHEEL_FRONT))
                "--truck-wheel-rear" ->
                    putCli(RaceModelIds.TRUCK_WHEEL_REAR, requireCliPath(RaceModelIds.TRUCK_WHEEL_REAR))
                "--truck-wheel-front-right" ->
                    putCli(
                        RaceModelIds.TRUCK_WHEEL_FRONT_RIGHT,
                        requireCliPath(RaceModelIds.TRUCK_WHEEL_FRONT_RIGHT),
                    )
                "--truck-wheel-rear-right" ->
                    putCli(
                        RaceModelIds.TRUCK_WHEEL_REAR_RIGHT,
                        requireCliPath(RaceModelIds.TRUCK_WHEEL_REAR_RIGHT),
                    )
                "--truck-manifest" -> {
                    if (cliManifestPath != null) {
                        throw RaceModelConfigException("duplicate --truck-manifest on the command line")
                    }
                    val path = requireValue().trim()
                    if (path.isEmpty()) {
                        throw RaceModelConfigException("truck manifest has an empty path")
                    }
                    cliManifestPath = path
                }
                "--truck-car" -> {
                    if (cliCarPath != null) {
                        throw RaceModelConfigException("duplicate --truck-car on the command line")
                    }
                    val path = requireValue().trim()
                    if (path.isEmpty()) {
                        throw RaceModelConfigException("truck car spec has an empty path")
                    }
                    cliCarPath = path
                }
                "--truck-livery" -> {
                    if (cliLivery != null) {
                        throw RaceModelConfigException("duplicate --truck-livery on the command line")
                    }
                    val livery = requireValue().trim()
                    if (livery.isEmpty()) {
                        throw RaceModelConfigException("truck livery id is empty")
                    }
                    cliLivery = livery
                }
                "--truck-health" -> {
                    if (cliHealth != null) {
                        throw RaceModelConfigException("duplicate --truck-health on the command line")
                    }
                    val health = requireValue().trim()
                    if (health.isEmpty()) {
                        throw RaceModelConfigException("truck health value is empty")
                    }
                    cliHealth = health
                }
                "--world-model" ->
                    putCli(RaceModelIds.WORLD, requireCliPath(RaceModelIds.WORLD))
                "--world-manifest" -> {
                    if (cliWorldManifestPath != null) {
                        throw RaceModelConfigException("duplicate --world-manifest on the command line")
                    }
                    val path = requireValue().trim()
                    if (path.isEmpty()) {
                        throw RaceModelConfigException("world manifest has an empty path")
                    }
                    cliWorldManifestPath = path
                }
                "--world-position" -> {
                    if (cliWorldPosition != null) {
                        throw RaceModelConfigException("duplicate --world-position on the command line")
                    }
                    val position = requireValue().trim()
                    if (position.isEmpty()) {
                        throw RaceModelConfigException("world position value is empty")
                    }
                    cliWorldPosition = position
                }
                "--world-yaw" -> {
                    if (cliWorldYaw != null) {
                        throw RaceModelConfigException("duplicate --world-yaw on the command line")
                    }
                    val yaw = requireValue().trim()
                    if (yaw.isEmpty()) {
                        throw RaceModelConfigException("world yaw value is empty")
                    }
                    cliWorldYaw = yaw
                }
                "--world-scale" -> {
                    if (cliWorldScale != null) {
                        throw RaceModelConfigException("duplicate --world-scale on the command line")
                    }
                    val scale = requireValue().trim()
                    if (scale.isEmpty()) {
                        throw RaceModelConfigException("world scale value is empty")
                    }
                    cliWorldScale = scale
                }
                "--track" -> {
                    if (cliTrackPath != null) {
                        throw RaceModelConfigException("duplicate --track on the command line")
                    }
                    val trackPath = requireValue().trim()
                    if (trackPath.isEmpty()) {
                        throw RaceModelConfigException("track package has an empty path")
                    }
                    cliTrackPath = trackPath
                }
                else -> throw RaceModelConfigException("unknown argument '$argument'")
            }
            index += 1
        }

        slots.putAll(cliSlots)
        val carPath = cliCarPath ?: propertyCarPath
        val car = carPath?.let { RaceCarSpecLoader.read(it) }
        val requestedLivery = cliLivery ?: propertyLivery
        val healthRaw = cliHealth ?: propertyHealth
        if (car == null) {
            if (requestedLivery != null) {
                throw RaceModelConfigException("--truck-livery requires --truck-car")
            }
            if (healthRaw != null) {
                throw RaceModelConfigException("--truck-health requires --truck-car")
            }
        }
        val healthRatio = healthRaw?.let { parseHealthRatio(it) } ?: 1f
        val selectedLivery = car?.livery(requestedLivery)
        val body = slots[RaceModelIds.TRUCK_BODY]
            ?: if (car != null && selectedLivery != null) {
                car.resolvePath(car.bodyModelFor(selectedLivery, healthRatio))
            } else {
                null
            }
        val wheel = slots[RaceModelIds.TRUCK_WHEEL] ?: car?.resolvePath(car.wheelModel)
        val manifestPath = cliManifestPath
            ?: propertyManifestPath
            ?: car?.resolvePath(car.manifest)
        val manifest = manifestPath?.let { RaceTruckManifestLoader.read(it) }

        val trackPath = cliTrackPath ?: propertyTrackPath
        val trackPackage = trackPath?.let { RaceTrackPackageLoader.read(it) }

        val worldModelSlot = slots[RaceModelIds.WORLD]
        val worldManifestPath = cliWorldManifestPath ?: propertyWorldManifestPath
        val worldManifest = worldManifestPath?.let { RaceWorldManifestLoader.read(it) }
        val worldModel = worldModelSlot
            ?: worldManifest?.let { RaceWorldManifestLoader.resolveModelPath(it) }
            ?: trackPackage?.worldModelPath
        val rawWorldPosition = cliWorldPosition ?: propertyWorldPosition
        val rawWorldYaw = cliWorldYaw ?: propertyWorldYaw
        val rawWorldScale = cliWorldScale ?: propertyWorldScale
        val hasWorldPlacement =
            rawWorldPosition != null || rawWorldYaw != null || rawWorldScale != null
        if (worldModel == null && hasWorldPlacement) {
            throw RaceModelConfigException(
                "--world-position/--world-yaw/--world-scale require --world-model or --world-manifest",
            )
        }
        val worldConfig = if (worldModel == null && worldManifest == null) {
            RaceWorldConfig.EMPTY
        } else {
            RaceWorldConfig(
                model = worldModel,
                manifest = worldManifest,
                position = rawWorldPosition?.let { parseWorldPosition(it) } ?: RaceWorldVector3(),
                yawDegrees = rawWorldYaw?.let { parseWorldNumber(it, "--world-yaw") } ?: 0.0,
                scale = rawWorldScale?.let { parseWorldScale(it) } ?: 1.0,
            )
        }

        return RaceModelConfig(
            body = body,
            wheel = wheel,
            wheelFront = slots[RaceModelIds.TRUCK_WHEEL_FRONT],
            wheelRear = slots[RaceModelIds.TRUCK_WHEEL_REAR],
            wheelFrontRight = slots[RaceModelIds.TRUCK_WHEEL_FRONT_RIGHT],
            wheelRearRight = slots[RaceModelIds.TRUCK_WHEEL_REAR_RIGHT],
            manifest = manifest,
            car = car,
            liveryId = selectedLivery?.id,
            healthRatio = healthRatio,
            world = worldConfig,
            track = trackPackage,
        )
    }

    /** Parses `--world-position`, requiring three finite comma-separated numbers. */
    fun parseWorldPosition(raw: String): RaceWorldVector3 {
        val parts = raw.split(',').map { it.trim() }
        if (parts.size != 3) {
            throw RaceModelConfigException("--world-position expects x,y,z, got '$raw'")
        }
        val values = parts.map { parseWorldNumber(it, "--world-position") }
        return RaceWorldVector3(values[0], values[1], values[2])
    }

    /** Parses `--world-scale`, requiring a finite positive factor. */
    fun parseWorldScale(raw: String): Double {
        val value = parseWorldNumber(raw, "--world-scale")
        if (value <= 0.0) {
            throw RaceModelConfigException("--world-scale must be positive, got '$raw'")
        }
        return value
    }

    private fun parseWorldNumber(raw: String, option: String): Double {
        val value = raw.trim().toDoubleOrNull()
        if (value == null || !value.isFinite()) {
            throw RaceModelConfigException("$option must be a finite number, got '$raw'")
        }
        return value
    }

    /** Parses `--truck-health`, requiring a finite value in `0..1`. */
    fun parseHealthRatio(raw: String): Float {
        val value = raw.trim().toFloatOrNull()
        if (value == null || !value.isFinite() || value !in 0f..1f) {
            throw RaceModelConfigException(
                "--truck-health must be a finite number in 0..1, got '$raw'",
            )
        }
        return value
    }

    /** Validates one native-style `<id>=<path>` spec. */
    fun parseModelSpec(value: String): RaceModelRegistration {
        val equals = value.indexOf('=')
        if (equals < 0) {
            throw RaceModelConfigException("--model expects <id>=<path>, got '$value'")
        }
        val id = value.substring(0, equals).trim()
        val path = value.substring(equals + 1).trim()
        if (id.isEmpty()) {
            throw RaceModelConfigException("model id is empty")
        }
        if (id.toByteArray(Charsets.UTF_8).size > RaceModelIds.MAX_ID_BYTES) {
            throw RaceModelConfigException(
                "model id is longer than ${RaceModelIds.MAX_ID_BYTES} bytes",
            )
        }
        if (!RaceModelIds.isValidId(id)) {
            throw RaceModelConfigException(
                "model id '$id' may only contain ASCII letters, digits, '_', '-', '.' and ':'",
            )
        }
        if (path.isEmpty()) {
            throw RaceModelConfigException("model '$id' has an empty path")
        }
        return RaceModelRegistration(id = id, path = path)
    }

    private fun putProperty(slots: MutableMap<String, String>, id: String, raw: String?) {
        val value = raw?.trim()
        if (!value.isNullOrEmpty()) {
            slots[id] = value
        }
    }
}
