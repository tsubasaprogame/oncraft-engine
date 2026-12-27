package org.oncraft.scene.reflection

import org.oncraft.scene.model.ScenePropertyValue
import org.oncraft.scene.model.SceneValueType

/**
 * Built-in descriptors for the current engine scene components.
 *
 * Defaults and ranges mirror the Rust render/client settings
 * (`render-client-rs/crates/wgpu-renderer` and `client-core`) so the inspector
 * starts from the values the runtime actually uses. The editor demo scene is
 * separate sample data and is not the source of truth here.
 */
object BuiltInSceneDescriptors {

    const val TRANSFORM = "transform"
    const val TERRAIN = "terrain"
    const val WATER = "water"
    const val VEGETATION = "vegetation"
    const val LIGHTING = "lighting"
    const val SKY = "sky"
    const val PARTICLE_EMITTER = "particle_emitter"
    const val LIGHT = "light"
    const val CAMERA = "camera"
    const val COLLISION = "collision"

    val all: List<SceneComponentDescriptor> = listOf(
        transform(),
        terrain(),
        water(),
        vegetation(),
        lighting(),
        sky(),
        particleEmitter(),
        light(),
        camera(),
        collision(),
    )

    private fun transform() = SceneComponentDescriptor(
        id = TRANSFORM,
        displayName = "Transform",
        editorGroup = "Scene",
        description = "Local position, Euler rotation and scale of an entity.",
        properties = listOf(
            vector(
                "position", SceneVector3Defaults.ZERO, group = "Transform",
                description = "Local position in metres.",
            ),
            vector(
                "rotation", SceneVector3Defaults.ZERO, group = "Transform",
                description = "Euler rotation in degrees (XYZ order).",
            ),
            vector(
                "scale", SceneVector3Defaults.ONE, group = "Scale", min = 0.0,
                description = "Non-negative local scale.",
            ),
        ),
    )

    private fun terrain() = SceneComponentDescriptor(
        id = TERRAIN,
        displayName = "Terrain",
        editorGroup = "Environment",
        description = "Chunked heightfield terrain configuration.",
        properties = listOf(
            float("worldSizeMeters", 16_384.0, min = 100.0, max = 1_000_000.0, step = 1.0, unit = " m", group = "Terrain"),
            int("chunksX", 64, min = 1.0, max = 1024.0, group = "Terrain"),
            int("chunksZ", 64, min = 1.0, max = 1024.0, group = "Terrain"),
            int(
                "chunkCount", 4096, min = 1.0, max = 1_048_576.0, group = "Terrain",
                writable = false, label = "Chunk count (derived)",
                description = "chunksX * chunksZ; computed by the editor.",
            ),
            float("heightScaleMeters", 512.0, min = 0.001, max = 100_000.0, step = 0.5, unit = " m", group = "Terrain"),
            int("maxLodLevels", 4, min = 1.0, max = 8.0, group = "Heightfield"),
            int("baseSegments", 32, min = 1.0, max = 256.0, group = "Heightfield"),
            float("lodScreenErrorPixels", 16.0, min = 0.1, max = 256.0, step = 0.1, unit = " px", group = "LOD"),
            float("lodHysteresis", 0.1, min = 0.0, max = 1.0, step = 0.01, group = "LOD"),
            float("skirtDepthMeters", 64.0, min = 0.0, max = 10_000.0, step = 0.5, unit = " m", group = "Heightfield"),
        ),
    )

    private fun water() = SceneComponentDescriptor(
        id = WATER,
        displayName = "Water",
        editorGroup = "Environment",
        description = "Deterministic water plane, waves, foam and reflections.",
        properties = listOf(
            bool("enabled", false, group = "Water", description = "Water pass is disabled by default."),
            float("waterLevel", 0.0, min = -1_000_000.0, max = 1_000_000.0, step = 0.5, unit = " m", group = "Water"),
            float("radius", 2_048.0, min = 0.0, max = 65_536.0, step = 1.0, unit = " m", group = "Mesh"),
            float("outerRadius", 16_384.0, min = 0.0, max = 65_536.0, step = 1.0, unit = " m", group = "Mesh"),
            int("lodRings", 4, min = 0.0, max = 8.0, group = "Mesh"),
            int("gridQuads", 128, min = 1.0, max = 256.0, group = "Mesh"),
            vector("deepColor", vector(0.012, 0.055, 0.095), group = "Colour"),
            vector("shallowColor", vector(0.055, 0.24, 0.28), group = "Colour"),
            vector("foamColor", vector(0.78, 0.86, 0.90), group = "Colour"),
            float("refractionDepth", 8.0, min = 0.0, max = 4_096.0, unit = " m", group = "Refraction"),
            float("refractionStrength", 0.75, min = 0.0, max = 1.0, step = 0.01, group = "Refraction"),
            float("foamThickness", 2.5, min = 0.0, max = 4_096.0, step = 0.1, unit = " m", group = "Foam"),
            float("foamStrength", 0.55, min = 0.0, max = 1.0, step = 0.01, group = "Foam"),
            float("opacity", 0.85, min = 0.0, max = 1.0, step = 0.01, group = "Surface"),
            float("waveAmplitude", 0.6, min = 0.0, max = 64.0, step = 0.05, unit = " m", group = "Waves"),
            float("waveFrequency", 0.08, min = 0.0, max = 8.0, step = 0.01, group = "Waves"),
            float("waveSpeed", 1.2, min = 0.0, max = 64.0, step = 0.05, group = "Waves"),
            float("fresnelStrength", 1.0, min = 0.0, max = 8.0, step = 0.01, group = "Reflections"),
            float("fresnelBase", 0.02, min = 0.0, max = 1.0, step = 0.001, group = "Reflections"),
            float("fresnelPower", 5.0, min = 0.0, max = 16.0, step = 0.1, group = "Reflections"),
            float("reflectionStrength", 1.15, min = 0.0, max = 8.0, step = 0.01, group = "Reflections"),
            float("sunSpecular", 1.5, min = 0.0, max = 64.0, step = 0.05, group = "Reflections"),
            float("sceneReflectionStrength", 0.85, min = 0.0, max = 1.0, step = 0.01, group = "Reflections"),
            float("sceneRefractionStrength", 0.6, min = 0.0, max = 1.0, step = 0.01, group = "Refraction"),
            float("fogDensity", 0.00035, min = 0.0, max = 1.0, step = 0.0001, group = "Fog"),
            float("fogHeightFalloff", 0.0009, min = 0.0, max = 1.0, step = 0.0001, group = "Fog"),
        ),
    )

    private fun vegetation() = SceneComponentDescriptor(
        id = VEGETATION,
        displayName = "Vegetation",
        editorGroup = "Environment",
        description = "Camera-centred grass/foliage instancing.",
        properties = listOf(
            bool("enabled", false, group = "Vegetation"),
            int("tuftsPerChunk", 64, min = 0.0, max = 4_096.0, group = "Placement"),
            int("maxInstances", 32_768, min = 0.0, max = 1_000_000.0, group = "Placement"),
            float("minHeight", 0.8, min = 0.0, max = 32.0, step = 0.01, unit = " m", group = "Size"),
            float("maxHeight", 1.4, min = 0.0, max = 32.0, step = 0.01, unit = " m", group = "Size"),
            float("minWidth", 0.75, min = 0.0, max = 32.0, step = 0.01, unit = " m", group = "Size"),
            float("maxWidth", 1.3, min = 0.0, max = 32.0, step = 0.01, unit = " m", group = "Size"),
            float("minDistance", 0.0, min = 0.0, max = 1_000_000.0, step = 1.0, unit = " m", group = "Placement"),
            float("maxDistance", 1_200.0, min = 0.0, max = 1_000_000.0, step = 1.0, unit = " m", group = "Placement"),
            float("nearRadius", 96.0, min = 0.0, max = 4_096.0, step = 1.0, unit = " m", group = "Density"),
            float("nearDensity", 0.75, min = 0.0, max = 8.0, step = 0.01, group = "Density"),
            float("farDensity", 0.0004, min = 0.0, max = 8.0, step = 0.0001, group = "Density"),
            float("densityFalloff", 48.0, min = 0.0, max = 4_096.0, step = 1.0, group = "Density"),
            float("midDistance", 48.0, min = 0.0, max = 1_000_000.0, step = 1.0, unit = " m", group = "Density"),
            float("midDensityScale", 0.6, min = 0.0, max = 1.0, step = 0.01, group = "Density"),
            float("farScale", 0.55, min = 0.0, max = 32.0, step = 0.01, group = "LOD"),
            float("shadowCasterDistance", 96.0, min = 0.0, max = 1_000_000.0, step = 1.0, unit = " m", group = "Shadows"),
            float("alphaCutoff", 0.35, min = 0.0, max = 1.0, step = 0.01, group = "Surface"),
            float("windStrength", 0.35, min = 0.0, max = 16.0, step = 0.01, group = "Animation"),
            float("colorVariation", 0.25, min = 0.0, max = 1.0, step = 0.01, group = "Colour"),
            float("leafDetail", 0.55, min = 0.0, max = 1.0, step = 0.01, group = "Surface"),
            float("fogDensity", 0.00035, min = 0.0, max = 1.0, step = 0.0001, group = "Fog"),
            float("fogHeightFalloff", 0.0009, min = 0.0, max = 1.0, step = 0.0001, group = "Fog"),
            vector("baseColor", vector(0.035, 0.11, 0.025), group = "Colour"),
            vector("tipColor", vector(0.20, 0.38, 0.09), group = "Colour"),
        ),
    )

    private fun lighting() = SceneComponentDescriptor(
        id = LIGHTING,
        displayName = "Lighting",
        editorGroup = "Environment",
        description = "Sun, cascaded shadows and exposure.",
        properties = listOf(
            vector("sunDirection", vector(0.45, 1.0, 0.3), group = "Sun"),
            vector("sunColor", vector(1.0, 0.96, 0.9), group = "Sun"),
            float("sunIntensity", 3.0, min = 0.0, max = 64.0, step = 0.05, group = "Sun"),
            float("sunDiskSize", 1.1, min = 0.05, max = 20.0, step = 0.05, unit = "°", group = "Sun"),
            int("cascadeCount", 4, min = 1.0, max = 4.0, group = "Shadows"),
            int(
                "shadowResolution", 2048, min = 16.0, max = 8192.0, group = "Shadows",
                enumValues = listOf("512", "1024", "2048", "4096", "8192"),
            ),
            float("shadowSplitLambda", 0.6, min = 0.0, max = 1.0, step = 0.01, group = "Shadows"),
            float("shadowDepthBias", 0.0015, min = 0.0, max = 1.0, step = 0.0001, group = "Shadows"),
            float("shadowStrength", 1.0, min = 0.0, max = 1.0, step = 0.01, group = "Shadows"),
            float("exposure", 1.0, min = 0.0, max = 64.0, step = 0.05, group = "Post"),
        ),
    )

    private fun sky() = SceneComponentDescriptor(
        id = SKY,
        displayName = "Sky",
        editorGroup = "Environment",
        description = "Atmosphere gradient, sun disk, distance fog and star profile.",
        properties = listOf(
            float("skyIntensity", 1.0, min = 0.0, max = 16.0, step = 0.01, group = "Atmosphere"),
            vector("zenithColor", vector(0.10, 0.26, 0.62), group = "Atmosphere"),
            vector("horizonColor", vector(0.62, 0.76, 0.92), group = "Atmosphere"),
            vector("groundColor", vector(0.13, 0.14, 0.12), group = "Atmosphere"),
            vector("fogColor", vector(0.62, 0.72, 0.82), group = "Fog"),
            float("fogDensity", 0.00035, min = 0.0, max = 1.0, step = 0.0001, group = "Fog"),
            float("fogHeightFalloff", 0.0009, min = 0.0, max = 1.0, step = 0.0001, group = "Fog"),
            float("sunDiskSize", 1.1, min = 0.05, max = 20.0, step = 0.05, unit = "°", group = "Sun"),
            int("seed", 1337, min = 0.0, max = 2_147_483_647.0, group = "Stars"),
            float("starIntensity", 1.6, min = 0.0, max = 16.0, step = 0.01, group = "Stars"),
        ),
    )

    private fun particleEmitter() = SceneComponentDescriptor(
        id = PARTICLE_EMITTER,
        displayName = "Particle Emitter",
        editorGroup = "Environment",
        description = "Deterministic particle emitter driven by an oncraft.particle-preset document.",
        properties = listOf(
            string("presetId", "", group = "Emitter", description = "Particle preset id loaded by the client."),
            int("seed", 0, min = 0.0, max = 2_147_483_647.0, group = "Emitter"),
            float("ageSeconds", 0.0, min = 0.0, max = 1_000_000.0, step = 0.01, unit = " s", group = "Emitter"),
            vector("position", SceneVector3Defaults.ZERO, group = "Transform", description = "World emitter position in metres."),
            vector("rotation", SceneVector3Defaults.ZERO, group = "Transform", description = "Euler YXZ rotation in radians."),
            string("attachId", "", group = "Transform", description = "Optional scene node or entity to attach to."),
            string("attachBone", "", group = "Transform", description = "Optional bone on the attachment target."),
            float("scale", 1.0, min = 0.0, max = 1_000.0, step = 0.01, group = "Transform"),
            vector(
                "tint", vector(1.0, 1.0, 1.0), min = 0.0, group = "Appearance",
                description = "sRGB colour multiplier (alpha defaults to opaque).",
            ),
        ),
    )

    private fun light() = SceneComponentDescriptor(
        id = LIGHT,
        displayName = "Light",
        editorGroup = "Lighting",
        description = "Imported punctual or directional light metadata (Godot/glTF).",
        properties = listOf(
            string("type", "DirectionalLight3D", group = "Light", description = "Source light node type."),
            vector("color", vector(1.0, 1.0, 1.0), min = 0.0, group = "Light"),
            float("energy", 1.0, min = 0.0, max = 1_000_000.0, step = 0.01, group = "Light"),
            float("range", 5.0, min = 0.0, max = 1_000_000.0, step = 0.1, unit = " m", group = "Light"),
            bool("shadow", false, group = "Shadows"),
            float("attenuation", 1.0, min = 0.0, max = 1_000_000.0, step = 0.01, group = "Light"),
            float("angle", 45.0, min = 0.0, max = 180.0, step = 0.1, group = "Spot"),
            float("angleAttenuation", 1.0, min = 0.0, max = 1_000_000.0, step = 0.01, group = "Spot"),
            int("skyMode", 0, min = 0.0, max = 2.0, group = "Light"),
        ),
    )

    private fun camera() = SceneComponentDescriptor(
        id = CAMERA,
        displayName = "Camera",
        editorGroup = "Scene",
        description = "Imported camera metadata (Godot/glTF).",
        properties = listOf(
            string("projection", "perspective", group = "Camera", description = "perspective or orthogonal."),
            float("fov", 75.0, min = 0.0, max = 179.0, step = 0.1, group = "Lens", description = "Vertical field of view."),
            float("near", 0.05, min = 0.0, max = 1_000_000.0, step = 0.01, unit = " m", group = "Lens"),
            float("far", 4000.0, min = 0.0, max = 1_000_000_000.0, step = 1.0, unit = " m", group = "Lens"),
            bool("current", false, group = "Camera", description = "Marks the scene's active camera."),
            float("size", 1.0, min = 0.0, max = 1_000_000.0, step = 0.01, unit = " m", group = "Lens", description = "Orthographic view height."),
        ),
    )

    private fun collision() = SceneComponentDescriptor(
        id = COLLISION,
        displayName = "Collision",
        editorGroup = "Physics",
        description = "Imported collision hint metadata; runtime colliders require Jolt recreation.",
        properties = listOf(
            string("shape", "box", group = "Collision"),
            bool("supported", false, group = "Collision", description = "Whether the engine has a matching runtime collider shape."),
            string("body", "", group = "Body", description = "Source body node path."),
            string("bodyType", "", group = "Body", description = "Source body node type."),
            bool("disabled", false, group = "Collision"),
        ),
    )

    // === helpers ===

    private fun string(
        name: String,
        default: String,
        group: String = "General",
        description: String = "",
    ) = ScenePropertyDescriptor(
        name = name,
        type = SceneValueType.STRING,
        defaultValue = ScenePropertyValue.string(default),
        group = group,
        description = description,
    )

    private fun float(
        name: String,
        default: Double,
        min: Double? = null,
        max: Double? = null,
        step: Double? = null,
        unit: String = "",
        group: String = "General",
        writable: Boolean = true,
        label: String = name,
        description: String = "",
    ) = ScenePropertyDescriptor(
        name = name,
        type = SceneValueType.FLOAT,
        defaultValue = ScenePropertyValue.float(default),
        min = min,
        max = max,
        step = step,
        writable = writable,
        group = group,
        label = label,
        unit = unit,
        description = description,
    )

    private fun int(
        name: String,
        default: Int,
        min: Double? = null,
        max: Double? = null,
        group: String = "General",
        writable: Boolean = true,
        label: String = name,
        enumValues: List<String> = emptyList(),
        description: String = "",
    ) = ScenePropertyDescriptor(
        name = name,
        type = SceneValueType.INT,
        defaultValue = ScenePropertyValue.integer(default),
        min = min,
        max = max,
        enumValues = enumValues,
        writable = writable,
        group = group,
        label = label,
        description = description,
    )

    private fun bool(
        name: String,
        default: Boolean,
        group: String = "General",
        description: String = "",
    ) = ScenePropertyDescriptor(
        name = name,
        type = SceneValueType.BOOL,
        defaultValue = ScenePropertyValue.boolean(default),
        group = group,
        description = description,
    )

    private fun vector(
        name: String,
        default: SceneVector,
        min: Double? = null,
        group: String = "General",
        description: String = "",
    ) = ScenePropertyDescriptor(
        name = name,
        type = SceneValueType.VECTOR3,
        defaultValue = ScenePropertyValue.vector(default.x, default.y, default.z),
        min = min,
        group = group,
        description = description,
    )

    private fun vector(x: Double, y: Double, z: Double) = SceneVector(x, y, z)

    private data class SceneVector(val x: Double, val y: Double, val z: Double)

    private object SceneVector3Defaults {
        val ZERO = SceneVector(0.0, 0.0, 0.0)
        val ONE = SceneVector(1.0, 1.0, 1.0)
    }
}
