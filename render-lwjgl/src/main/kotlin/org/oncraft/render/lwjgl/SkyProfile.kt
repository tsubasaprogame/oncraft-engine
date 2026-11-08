package org.oncraft.render.lwjgl

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper

const val MAX_NEBULA_LAYERS = 4
const val MAX_STAR_LAYERS = 3

enum class SkyQuality { HIGH, LITE }

data class SkyPalette(
    val name: String = DEEP,
    val void: Int = 0x01040B,
    val shadow: Int = 0x06151D,
    val mid: Int = 0x14677A,
    val core: Int = 0x8FF8E8,
    val accent: Int = 0x743A86,
    val starWarm: Int = 0xFFD7A3,
    val starCool: Int = 0xB9D8FF,
) {
    companion object {
        const val DEEP = "DEEP"
        const val EMERALD = "EMERALD"
        const val EMBER = "EMBER"
        const val VIOLET = "VIOLET"
        const val ICE = "ICE"
    }
}

data class NebulaLayer(
    val enabled: Boolean = true,
    val depth: Float = 1f,
    val parallax: Float = 1f,
    val scale: Float = 2f,
    val density: Float = 1f,
    val opacity: Float = 1f,
    val warp: Float = 0.6f,
    val detail: Int = 4,
    val rotationDegreesPerSecond: Float = 0f,
    val driftPerSecond: List<Float> = listOf(0f, 0f, 0f),
    val evolutionSpeed: Float = 0f,
    val colorWeights: List<Float> = listOf(1f, 1f, 1f),
)

data class StarLayer(
    val enabled: Boolean = true,
    val density: Float = 1f,
    val size: Float = 1f,
    val brightness: Float = 1f,
    val depth: Float = 1f,
    val parallax: Float = 1f,
    val rotationDegreesPerSecond: Float = 0f,
    val driftPerSecond: List<Float> = listOf(0f, 0f, 0f),
    val seedOffset: Int = 0,
)

data class GalaxySettings(
    val enabled: Boolean = true,
    val center: List<Float> = listOf(0.62f, 0.22f, -0.75f),
    val depth: Float = 3f,
    val parallax: Float = 0.4f,
    val angularSizeDegrees: Float = 48f,
    val tiltDegrees: Float = 62f,
    val rollDegrees: Float = -24f,
    val arms: Int = 4,
    val twist: Float = 5.5f,
    val core: Float = 1.2f,
    val disk: Float = 0.7f,
    val dust: Float = 0.8f,
    val rotationDegreesPerSecond: Float = 0.001f,
    val driftPerSecond: List<Float> = listOf(0f, 0f, 0f),
    val seedOffset: Int = 0,
)

data class SkyProfile(
    val version: Int = 1,
    val quality: SkyQuality = SkyQuality.HIGH,
    val seed: Int = 1337,
    val nebulaIntensity: Float = 1f,
    val starIntensity: Float = 1f,
    val animationSpeed: Float = 1f,
    val parallaxStrength: Float = 1f,
    val palette: SkyPalette = SkyPalette(),
    val nebulaLayers: List<NebulaLayer> = emptyList(),
    val starLayers: List<StarLayer> = emptyList(),
    val galaxy: GalaxySettings = GalaxySettings(),
)

object SkyProfileLoader {
    private val mapper = jacksonObjectMapper()

    fun default(): SkyProfile = load(
        requireNotNull(SkyProfileLoader::class.java.getResourceAsStream("/render/sky-profile.json")) {
            "Missing built-in sky profile"
        }.use { it.readBytes() },
    )

    fun load(bytes: ByteArray): SkyProfile {
        val root = mapper.readTree(bytes)
        require(root.isObject) { "Sky profile must be a JSON object" }
        val version = root.path("version").asInt(-1)
        require(version == 1) { "Unsupported sky profile version: $version; expected 1" }
        val defaults = defaultLayers()
        val starDefaults = defaultStars()
        return SkyProfile(
            version = 1,
            quality = parseQuality(root.path("quality").asText("HIGH")),
            seed = root.int("seed", 1337, 0, Int.MAX_VALUE),
            nebulaIntensity = root.float("nebulaIntensity", 1f, 0f, 2f),
            starIntensity = root.float("starIntensity", 1f, 0f, 2f),
            animationSpeed = root.float("animationSpeed", 1f, 0f, 3f),
            parallaxStrength = root.float("parallaxStrength", 1f, 0f, 4f),
            palette = parsePalette(root.path("palette")),
            nebulaLayers = root.array("nebulaLayers")?.take(MAX_NEBULA_LAYERS)?.mapIndexed { index, node ->
                parseNebula(node, defaults.getOrElse(index) { NebulaLayer() })
            } ?: defaults,
            starLayers = root.array("starLayers")?.take(MAX_STAR_LAYERS)?.mapIndexed { index, node ->
                parseStar(node, starDefaults.getOrElse(index) { StarLayer() })
            } ?: starDefaults,
            galaxy = parseGalaxy(root.path("galaxy"), GalaxySettings()),
        )
    }

    private fun parseQuality(raw: String): SkyQuality = runCatching { SkyQuality.valueOf(raw.uppercase()) }
        .getOrElse {
            System.err.println("Unknown sky quality '$raw', using HIGH")
            SkyQuality.HIGH
        }

    private fun parsePalette(node: JsonNode): SkyPalette {
        val name = node.path("name").asText(SkyPalette.DEEP).uppercase()
        val base = builtInPalette(name)
        val colors = node.path("colors")
        return base.copy(
            name = if (base.name == name) name else SkyPalette.DEEP,
            void = colors.color("void", base.void),
            shadow = colors.color("shadow", base.shadow),
            mid = colors.color("mid", base.mid),
            core = colors.color("core", base.core),
            accent = colors.color("accent", base.accent),
            starWarm = colors.color("starWarm", base.starWarm),
            starCool = colors.color("starCool", base.starCool),
        )
    }

    private fun builtInPalette(name: String): SkyPalette = when (name) {
        SkyPalette.DEEP -> SkyPalette()
        SkyPalette.EMERALD -> SkyPalette(name, 0x010806, 0x071A12, 0x14705A, 0x9AF5C8, 0x708B32, 0xFFE0A3, 0xC4FFE8)
        SkyPalette.EMBER -> SkyPalette(name, 0x090302, 0x1D0805, 0x8E2C13, 0xFFD08A, 0x6E1E38, 0xFFE1B0, 0xC5D8FF)
        SkyPalette.VIOLET -> SkyPalette(name, 0x06020C, 0x170823, 0x71348E, 0xF2B4FF, 0x246B9A, 0xFFD0E2, 0xC0D4FF)
        SkyPalette.ICE -> SkyPalette(name, 0x01050A, 0x081522, 0x3B7195, 0xE4FAFF, 0x536BA8, 0xFFF0D4, 0xC7E9FF)
        else -> {
            System.err.println("Unknown sky palette '$name', using DEEP")
            SkyPalette()
        }
    }

    private fun parseNebula(node: JsonNode, base: NebulaLayer) = NebulaLayer(
        enabled = node.boolean("enabled", base.enabled),
        depth = node.float("depth", base.depth, 0.25f, 8f),
        parallax = node.float("parallax", base.parallax, 0f, 4f),
        scale = node.float("scale", base.scale, 0.1f, 12f),
        density = node.float("density", base.density, 0f, 2f),
        opacity = node.float("opacity", base.opacity, 0f, 2f),
        warp = node.float("warp", base.warp, 0f, 3f),
        detail = node.int("detail", base.detail, 1, 6),
        rotationDegreesPerSecond = node.float("rotationDegreesPerSecond", base.rotationDegreesPerSecond, -30f, 30f),
        driftPerSecond = node.vector("driftPerSecond", base.driftPerSecond, -1f, 1f),
        evolutionSpeed = node.float("evolutionSpeed", base.evolutionSpeed, -2f, 2f),
        colorWeights = node.vector("colorWeights", base.colorWeights, 0f, 4f),
    )

    private fun parseStar(node: JsonNode, base: StarLayer) = StarLayer(
        enabled = node.boolean("enabled", base.enabled),
        density = node.float("density", base.density, 0f, 2f),
        size = node.float("size", base.size, 0.1f, 8f),
        brightness = node.float("brightness", base.brightness, 0f, 4f),
        depth = node.float("depth", base.depth, 0.25f, 8f),
        parallax = node.float("parallax", base.parallax, 0f, 4f),
        rotationDegreesPerSecond = node.float("rotationDegreesPerSecond", base.rotationDegreesPerSecond, -30f, 30f),
        driftPerSecond = node.vector("driftPerSecond", base.driftPerSecond, -1f, 1f),
        seedOffset = node.int("seedOffset", base.seedOffset, Int.MIN_VALUE, Int.MAX_VALUE),
    )

    private fun parseGalaxy(node: JsonNode, base: GalaxySettings) = GalaxySettings(
        enabled = node.boolean("enabled", base.enabled),
        center = node.vector("center", base.center, -1f, 1f),
        depth = node.float("depth", base.depth, 0.25f, 8f),
        parallax = node.float("parallax", base.parallax, 0f, 4f),
        angularSizeDegrees = node.float("angularSizeDegrees", base.angularSizeDegrees, 1f, 120f),
        tiltDegrees = node.float("tiltDegrees", base.tiltDegrees, -85f, 85f),
        rollDegrees = node.float("rollDegrees", base.rollDegrees, -180f, 180f),
        arms = node.int("arms", base.arms, 2, 6),
        twist = node.float("twist", base.twist, 0f, 12f),
        core = node.float("core", base.core, 0f, 3f),
        disk = node.float("disk", base.disk, 0f, 3f),
        dust = node.float("dust", base.dust, 0f, 2f),
        rotationDegreesPerSecond = node.float("rotationDegreesPerSecond", base.rotationDegreesPerSecond, -30f, 30f),
        driftPerSecond = node.vector("driftPerSecond", base.driftPerSecond, -1f, 1f),
        seedOffset = node.int("seedOffset", base.seedOffset, Int.MIN_VALUE, Int.MAX_VALUE),
    )

    private fun defaultLayers() = listOf(
        NebulaLayer(depth = 5f, parallax = 0.2f, scale = 1f, density = 0.7f, opacity = 0.32f, warp = 1.2f, detail = 4, rotationDegreesPerSecond = 0.001f, driftPerSecond = listOf(0.0005f, 0f, 0.0002f), evolutionSpeed = 0.002f, colorWeights = listOf(0.4f, 0.25f, 0.7f)),
        NebulaLayer(depth = 1.8f, parallax = 0.7f, scale = 2.2f, density = 1.1f, opacity = 0.75f, warp = 1.8f, detail = 5, rotationDegreesPerSecond = -0.002f, driftPerSecond = listOf(-0.001f, 0.0003f, 0f), evolutionSpeed = 0.004f, colorWeights = listOf(1f, 1f, 0.6f)),
        NebulaLayer(depth = 0.7f, parallax = 1.4f, scale = 4.2f, density = 0.8f, opacity = 0.32f, warp = 2.4f, detail = 4, rotationDegreesPerSecond = 0.004f, driftPerSecond = listOf(0.002f, -0.0005f, 0.001f), evolutionSpeed = -0.003f, colorWeights = listOf(0.6f, 1.2f, 1f)),
    )

    private fun defaultStars() = listOf(
        StarLayer(density = 0.8f, size = 1f, brightness = 0.8f, depth = 5f, parallax = 0.2f, rotationDegreesPerSecond = 0.0005f, seedOffset = 11),
        StarLayer(density = 0.35f, size = 1.8f, brightness = 1.2f, depth = 2f, parallax = 0.65f, rotationDegreesPerSecond = -0.001f, seedOffset = 29),
        StarLayer(density = 0.08f, size = 3f, brightness = 2f, depth = 0.8f, parallax = 1.2f, rotationDegreesPerSecond = 0.002f, seedOffset = 47),
    )

    private fun JsonNode.array(name: String): List<JsonNode>? = get(name)?.takeIf { it.isArray }?.toList()
    private fun JsonNode.boolean(name: String, default: Boolean) = get(name)?.takeIf { it.isBoolean }?.asBoolean() ?: default
    private fun JsonNode.int(name: String, default: Int, min: Int, max: Int): Int {
        val node = get(name) ?: return default
        return node.asLong(default.toLong()).coerceIn(min.toLong(), max.toLong()).toInt()
    }
    private fun JsonNode.float(name: String, default: Float, min: Float, max: Float): Float {
        val node = get(name) ?: return default
        val value = node.asDouble(default.toDouble()).toFloat()
        return if (value.isFinite()) value.coerceIn(min, max) else default
    }
    private fun JsonNode.vector(name: String, default: List<Float>, min: Float, max: Float): List<Float> {
        val array = array(name) ?: return default
        if (array.size != 3) return default
        return array.map { value ->
            val number = value.asDouble(default[0].toDouble()).toFloat()
            if (number.isFinite()) number.coerceIn(min, max) else default[0]
        }
    }
    private fun JsonNode.color(name: String, default: Int): Int {
        val raw = get(name)?.asText() ?: return default
        require(raw.matches(Regex("#[0-9a-fA-F]{6}"))) { "Sky color '$name' must use #RRGGBB" }
        return raw.substring(1).toInt(16)
    }
}
