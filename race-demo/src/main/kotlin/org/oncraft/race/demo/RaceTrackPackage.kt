package org.oncraft.race.demo

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import kotlin.math.floor
import org.oncraft.physics.jolt.JoltShape
import org.oncraft.physics.jolt.PhysicsTransform3
import org.oncraft.physics.jolt.Quat
import org.oncraft.physics.jolt.RaceCheckpoint
import org.oncraft.physics.jolt.RaceCheckpointTrigger
import org.oncraft.physics.jolt.RaceObstacle
import org.oncraft.physics.jolt.RaceTrack
import org.oncraft.physics.jolt.Vec3

/** System properties recognized by `:race-demo` for the optional track package. */
object RaceTrackProperties {
    const val PATH: String = "oncraft.race.track"
}

/**
 * A loaded `oncraft.race-track` v1 package: the collision [track] (terrain height field,
 * start pose and ordered checkpoints) plus the optional sibling `world.glb` visual model
 * path resolved next to `track.json`.
 */
data class LoadedRaceTrack(
    val track: RaceTrack,
    val worldModelPath: String? = null,
    val sourcePath: String? = null,
    /**
     * Optional centre-line hint points in driving order (cyclic for loop tracks). AI drivers
     * follow them when present; checkpoints remain the authoritative progress triggers.
     */
    val waypoints: List<Vec3> = emptyList(),
)

/**
 * Reads and validates a local-only `oncraft.race-track` v1 package
 * (`track.json` + little-endian float32 heightmap + optional sibling `world.glb`).
 *
 * Schema:
 * - `format`: must be `"oncraft.race-track"`;
 * - `version`: must be `1`;
 * - `name`: non-blank track name;
 * - `start`: `{ "position": [x, y, z], "rotation": [x, y, z, w] }` (unit quaternion is
 *   normalised on read);
 * - `terrain`: `{ "heightmap": "<file>", "sampleCount": N, "triSize": metres,
 *   "offsetX": metres?, "offsetZ": metres? }` — the heightmap is resolved relative to
 *   `track.json` and must contain exactly `N * N` little-endian float32 samples in
 *   `[row * N + column]` order (row grows with `+Z`, column with `+X`);
 * - `checkpoints`: non-empty array of `{ "id", "position": [x, y, z], "radius": metres }`
 *   in driving order (`order` = array index);
 * - `waypoints` (optional): array of at least two `[x, y, z]` road centre-line points in
 *   driving order (cyclic for loops), used by AI drivers to follow narrow or banked roads
 *   between sparse checkpoints;
 * - `obstacles` (optional): array of `{ "center": [x, y, z], "halfExtents": [x, y, z],
 *   "friction": number? }`;
 * - `road` (optional): `{ "mesh": "<file>", "friction": number? }` — the referenced file is
 *   an `OCRM` v1 little-endian binary mesh (`"OCRM"`, u32 version `1`, u32 vertexCount,
 *   u32 triangleCount, vertexCount x 3 float32 xyz, triangleCount x 3 u32 indices) resolved
 *   relative to `track.json`. It adds a static triangle-mesh collider for elevated road
 *   sections; `friction` defaults to `0.9`.
 *
 * Unknown fields are ignored. Invalid JSON, missing/bad fields, unreadable files and
 * malformed heightmaps throw [RaceModelConfigException] so `:race-demo` exits with code 2.
 */
object RaceTrackPackageLoader {
    const val FORMAT: String = "oncraft.race-track"
    const val VERSION: Int = 1
    const val WORLD_MODEL_FILE: String = "world.glb"
    const val HEIGHTFIELD_BITS_PER_SAMPLE: Int = 16
    const val DEFAULT_ROAD_FRICTION: Float = 0.9f
    private const val MIN_SAMPLES: Int = 4
    private const val MAX_SAMPLES: Int = 4096
    private const val FLOAT_BYTES: Int = 4
    private const val ROAD_MAGIC: String = "OCRM"
    private const val ROAD_VERSION: Int = 1
    private const val ROAD_HEADER_BYTES: Int = 16
    private const val MAX_ROAD_VERTICES: Int = 4_000_000
    private const val MAX_ROAD_TRIANGLES: Int = 4_000_000

    private val mapper: ObjectMapper = ObjectMapper()
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)

    fun read(path: String): LoadedRaceTrack {
        val trimmed = path.trim()
        if (trimmed.isEmpty()) {
            throw RaceModelConfigException("track package path is empty")
        }
        val source = Path.of(trimmed)
        val content = try {
            Files.readString(source)
        } catch (error: Exception) {
            throw RaceModelConfigException(
                "cannot read track package '$trimmed': ${error.message ?: error.javaClass.simpleName}",
            )
        }
        return parse(content, source)
    }

    fun parse(content: String, sourcePath: Path? = null): LoadedRaceTrack {
        val where = sourcePath?.let { " '$it'" } ?: ""
        val root = try {
            mapper.readTree(content)
        } catch (error: Exception) {
            invalid(where, error.message ?: error.javaClass.simpleName)
        }
        if (root == null || root.isMissingNode || !root.isObject) {
            invalid(where, "root must be a JSON object")
        }

        val format = requiredString(root.get("format"), "format", where)
        if (format != FORMAT) {
            invalid(where, "unsupported format '$format'; expected '$FORMAT'")
        }
        val versionNode = root.get("version")
        if (versionNode == null || versionNode.isNull ||
            !versionNode.isIntegralNumber || !versionNode.canConvertToInt()
        ) {
            invalid(where, "`version` must be an integer")
        }
        val version = versionNode.intValue()
        if (version != VERSION) {
            invalid(where, "unsupported version $version; expected $VERSION")
        }
        val name = requiredString(root.get("name"), "name", where)

        val startNode = root.get("start")
        if (startNode == null || startNode.isNull || !startNode.isObject) {
            invalid(where, "`start` must be an object")
        }
        val startPosition = parseVec3(startNode.get("position"), "start.position", where)
        val rotationNode = startNode.get("rotation")
        if (rotationNode == null || rotationNode.isNull ||
            !rotationNode.isArray || rotationNode.size() != 4
        ) {
            invalid(where, "start.rotation must be an array of 4 numbers")
        }
        val rotation = try {
            Quat(
                finiteFloat(rotationNode.get(0), "start.rotation[0]", where),
                finiteFloat(rotationNode.get(1), "start.rotation[1]", where),
                finiteFloat(rotationNode.get(2), "start.rotation[2]", where),
                finiteFloat(rotationNode.get(3), "start.rotation[3]", where),
            ).normalized()
        } catch (error: IllegalArgumentException) {
            invalid(where, "start.rotation must be a non-zero quaternion")
        }

        val terrainNode = root.get("terrain")
        if (terrainNode == null || terrainNode.isNull || !terrainNode.isObject) {
            invalid(where, "`terrain` must be an object")
        }
        val heightmapName = requiredString(terrainNode.get("heightmap"), "terrain.heightmap", where)
        val sampleCountNode = terrainNode.get("sampleCount")
        if (sampleCountNode == null || sampleCountNode.isNull ||
            !sampleCountNode.isIntegralNumber || !sampleCountNode.canConvertToInt()
        ) {
            invalid(where, "terrain.sampleCount must be an integer")
        }
        val sampleCount = sampleCountNode.intValue()
        if (sampleCount !in MIN_SAMPLES..MAX_SAMPLES) {
            invalid(
                where,
                "terrain.sampleCount must be in $MIN_SAMPLES..$MAX_SAMPLES, got $sampleCount",
            )
        }
        val triSize = finiteFloat(terrainNode.get("triSize"), "terrain.triSize", where)
        if (triSize <= 0f) {
            invalid(where, "terrain.triSize must be positive")
        }
        val offsetX = optionalFiniteFloat(terrainNode.get("offsetX"), "terrain.offsetX", where) ?: 0f
        val offsetZ = optionalFiniteFloat(terrainNode.get("offsetZ"), "terrain.offsetZ", where) ?: 0f

        val baseDir = sourcePath?.toAbsolutePath()?.normalize()?.parent
            ?: Path.of(".").toAbsolutePath()
        val heightmapPath = baseDir.resolve(heightmapName).normalize()
        val heightBytes = try {
            Files.readAllBytes(heightmapPath)
        } catch (error: Exception) {
            throw RaceModelConfigException(
                "cannot read track heightmap '$heightmapPath': " +
                    (error.message ?: error.javaClass.simpleName),
            )
        }
        val expectedBytes = sampleCount * sampleCount * FLOAT_BYTES
        if (heightBytes.size != expectedBytes) {
            invalid(
                where,
                "terrain heightmap '${heightmapName}' has ${heightBytes.size} bytes; " +
                    "expected $expectedBytes",
            )
        }
        val heights = FloatArray(sampleCount * sampleCount)
        ByteBuffer.wrap(heightBytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(heights)
        if (heights.any { !it.isFinite() }) {
            invalid(where, "terrain heightmap '${heightmapName}' contains non-finite samples")
        }
        val worldSize = sampleCount * triSize
        val terrain = JoltShape.HeightField(
            sampleCount = sampleCount,
            heights = heights,
            scale = Vec3(triSize, 1f, triSize),
            offset = Vec3(-worldSize / 2f + offsetX, 0f, -worldSize / 2f + offsetZ),
            bitsPerSample = HEIGHTFIELD_BITS_PER_SAMPLE,
        )

        val checkpointsNode = root.get("checkpoints")
        if (checkpointsNode == null || checkpointsNode.isNull || !checkpointsNode.isArray) {
            invalid(where, "`checkpoints` must be an array")
        }
        if (checkpointsNode.isEmpty) {
            invalid(where, "`checkpoints` must not be empty")
        }
        val checkpointIds = HashSet<String>()
        val checkpoints = ArrayList<RaceCheckpoint>(checkpointsNode.size())
        checkpointsNode.forEachIndexed { index, node ->
            if (node == null || !node.isObject) {
                invalid(where, "checkpoints[$index] must be an object")
            }
            val id = requiredString(node.get("id"), "checkpoints[$index].id", where)
            if (!checkpointIds.add(id)) {
                invalid(where, "duplicate checkpoint id '$id'")
            }
            val position = parseVec3(node.get("position"), "checkpoints[$index].position", where)
            val radius = finiteFloat(node.get("radius"), "checkpoints[$index].radius", where)
            if (radius <= 0f) {
                invalid(where, "checkpoints[$index].radius must be positive")
            }
            checkpoints += RaceCheckpoint(
                id = id,
                position = position,
                order = index,
                trigger = RaceCheckpointTrigger.Sphere(radius),
            )
        }

        val waypointsNode = root.get("waypoints")
        val waypoints = if (waypointsNode == null || waypointsNode.isNull) {
            emptyList()
        } else {
            if (!waypointsNode.isArray) {
                invalid(where, "`waypoints` must be an array")
            }
            if (waypointsNode.size() < 2) {
                invalid(where, "`waypoints` must contain at least 2 points")
            }
            waypointsNode.mapIndexed { index, node ->
                parseVec3(node, "waypoints[$index]", where)
            }
        }

        val obstaclesNode = root.get("obstacles")
        val obstacles = if (obstaclesNode == null || obstaclesNode.isNull) {
            emptyList()
        } else {
            if (!obstaclesNode.isArray) {
                invalid(where, "`obstacles` must be an array")
            }
            obstaclesNode.mapIndexed { index, node ->
                if (node == null || !node.isObject) {
                    invalid(where, "obstacles[$index] must be an object")
                }
                val center = parseVec3(node.get("center"), "obstacles[$index].center", where)
                val halfExtents =
                    parseVec3(node.get("halfExtents"), "obstacles[$index].halfExtents", where)
                if (halfExtents.x <= 0f || halfExtents.y <= 0f || halfExtents.z <= 0f) {
                    invalid(where, "obstacles[$index].halfExtents must be positive")
                }
                val friction = optionalFiniteFloat(
                    node.get("friction"),
                    "obstacles[$index].friction",
                    where,
                ) ?: 0.5f
                if (friction < 0f) {
                    invalid(where, "obstacles[$index].friction must be non-negative")
                }
                RaceObstacle(center = center, halfExtents = halfExtents, friction = friction)
            }
        }

        val roadNode = root.get("road")
        val roadMesh: JoltShape.TriangleMesh?
        val roadFriction: Float
        if (roadNode == null || roadNode.isNull) {
            roadMesh = null
            roadFriction = DEFAULT_ROAD_FRICTION
        } else {
            if (!roadNode.isObject) {
                invalid(where, "`road` must be an object")
            }
            val meshName = requiredString(roadNode.get("mesh"), "road.mesh", where)
            val friction = optionalFiniteFloat(roadNode.get("friction"), "road.friction", where)
                ?: DEFAULT_ROAD_FRICTION
            if (friction < 0f) {
                invalid(where, "road.friction must be non-negative")
            }
            val meshPath = baseDir.resolve(meshName).normalize()
            val meshBytes = try {
                Files.readAllBytes(meshPath)
            } catch (error: Exception) {
                throw RaceModelConfigException(
                    "cannot read road mesh '$meshPath': " +
                        (error.message ?: error.javaClass.simpleName),
                )
            }
            roadMesh = parseRoadMesh(meshBytes, meshName, where)
            roadFriction = friction
        }

        val worldModelPath = sourcePath?.let { source ->
            val dir = source.toAbsolutePath().normalize().parent ?: return@let null
            val candidate = dir.resolve(WORLD_MODEL_FILE).normalize()
            if (Files.isRegularFile(candidate)) candidate.toString() else null
        }
        return LoadedRaceTrack(
            track = RaceTrack(
                name = name,
                startPose = PhysicsTransform3(position = startPosition, rotation = rotation),
                terrain = terrain,
                roadMesh = roadMesh,
                roadFriction = roadFriction,
                obstacles = obstacles,
                checkpoints = checkpoints,
            ),
            worldModelPath = worldModelPath,
            sourcePath = sourcePath?.toString(),
            waypoints = waypoints,
        )
    }

    private fun parseRoadMesh(
        bytes: ByteArray,
        meshName: String,
        where: String,
    ): JoltShape.TriangleMesh {
        if (bytes.size < ROAD_HEADER_BYTES) {
            invalid(where, "road mesh '$meshName' is too small (${bytes.size} bytes)")
        }
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val magicBytes = ByteArray(4)
        buffer.get(magicBytes)
        if (String(magicBytes, Charsets.US_ASCII) != ROAD_MAGIC) {
            invalid(where, "road mesh '$meshName' has an unsupported signature")
        }
        val version = buffer.int
        if (version != ROAD_VERSION) {
            invalid(where, "road mesh '$meshName' has version $version; expected $ROAD_VERSION")
        }
        val vertexCount = buffer.int
        if (vertexCount !in 3..MAX_ROAD_VERTICES) {
            invalid(where, "road mesh '$meshName' vertexCount $vertexCount is out of range")
        }
        val triangleCount = buffer.int
        if (triangleCount !in 1..MAX_ROAD_TRIANGLES) {
            invalid(where, "road mesh '$meshName' triangleCount $triangleCount is out of range")
        }
        val expectedBytes = ROAD_HEADER_BYTES.toLong() +
            vertexCount.toLong() * 3L * FLOAT_BYTES +
            triangleCount.toLong() * 3L * FLOAT_BYTES
        if (bytes.size.toLong() != expectedBytes) {
            invalid(
                where,
                "road mesh '$meshName' has ${bytes.size} bytes; expected $expectedBytes",
            )
        }
        val vertices = FloatArray(vertexCount * 3)
        buffer.asFloatBuffer().get(vertices)
        val indices = IntArray(triangleCount * 3)
        buffer.position(ROAD_HEADER_BYTES + vertexCount * 3 * FLOAT_BYTES)
        buffer.asIntBuffer().get(indices)
        return try {
            JoltShape.TriangleMesh(vertices = vertices, indices = indices)
        } catch (error: IllegalArgumentException) {
            invalid(where, "road mesh '$meshName': ${error.message}")
        }
    }

    private fun parseVec3(node: JsonNode?, context: String, where: String): Vec3 {
        if (node == null || node.isNull || !node.isArray || node.size() != 3) {
            invalid(where, "$context must be an array of 3 numbers")
        }
        return Vec3(
            finiteFloat(node.get(0), "$context[0]", where),
            finiteFloat(node.get(1), "$context[1]", where),
            finiteFloat(node.get(2), "$context[2]", where),
        )
    }

    private fun finiteFloat(node: JsonNode?, context: String, where: String): Float {
        if (node == null || node.isNull || !node.isNumber) {
            invalid(where, "$context must be a number")
        }
        val value = node.asDouble()
        if (!value.isFinite()) {
            invalid(where, "$context must be finite")
        }
        val asFloat = value.toFloat()
        if (!asFloat.isFinite()) {
            invalid(where, "$context is out of float range")
        }
        return asFloat
    }

    private fun optionalFiniteFloat(node: JsonNode?, context: String, where: String): Float? {
        if (node == null || node.isNull) {
            return null
        }
        return finiteFloat(node, context, where)
    }

    private fun requiredString(node: JsonNode?, context: String, where: String): String {
        if (node == null || node.isNull) {
            invalid(where, "`$context` is required")
        }
        if (!node.isTextual) {
            invalid(where, "$context must be a string")
        }
        val value = node.asText().trim()
        if (value.isEmpty()) {
            invalid(where, "$context must not be blank")
        }
        return value
    }

    private fun invalid(where: String, detail: String): Nothing =
        throw RaceModelConfigException("invalid track package$where: $detail")
}

/**
 * Triangle-interpolated height of this terrain at world (x, z) in metres, or null outside the
 * sampled grid. Uses the same diagonal split as the track converter so gameplay placement
 * matches the collision surface.
 */
fun JoltShape.HeightField.worldHeightAt(x: Float, z: Float): Float? {
    if (!x.isFinite() || !z.isFinite()) {
        return null
    }
    val n = sampleCount
    val col = ((x - offset.x) / scale.x).toDouble()
    val row = ((z - offset.z) / scale.z).toDouble()
    if (col < 0.0 || row < 0.0 || col >= n - 1 || row >= n - 1) {
        return null
    }
    val x0 = floor(col).toInt()
    val z0 = floor(row).toInt()
    if (x0 !in 0 until n - 1 || z0 !in 0 until n - 1) {
        return null
    }
    val dx = col - x0
    val dz = row - z0
    val h00 = heights[z0 * n + x0].toDouble()
    val h11 = heights[(z0 + 1) * n + (x0 + 1)].toDouble()
    val h = if (dx < dz) {
        val h01 = heights[(z0 + 1) * n + x0].toDouble()
        val b = h01 - h00
        val a = h11 - b - h00
        a * dx + b * dz + h00
    } else {
        val h10 = heights[z0 * n + (x0 + 1)].toDouble()
        val a = h10 - h00
        val b = h11 - a - h00
        a * dx + b * dz + h00
    }
    return (offset.y + scale.y * h).toFloat()
}
