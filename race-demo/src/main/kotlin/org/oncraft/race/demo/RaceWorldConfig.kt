package org.oncraft.race.demo

import kotlin.math.PI
import org.oncraft.render.api.RenderModelInstance
import org.oncraft.render.api.RenderVector3

/** System properties recognized by `:race-demo` for the optional world environment. */
object RaceWorldProperties {
    const val MODEL: String = "oncraft.race.world.model"
    const val MANIFEST: String = "oncraft.race.world.manifest"
    const val POSITION: String = "oncraft.race.world.position"
    const val YAW: String = "oncraft.race.world.yaw"
    const val SCALE: String = "oncraft.race.world.scale"
}

/** Placement vector in race-world metres (`+X` right, `+Y` up, `+Z` forward). */
data class RaceWorldVector3(
    val x: Double = 0.0,
    val y: Double = 0.0,
    val z: Double = 0.0,
)

/**
 * Optional local world environment model for the race scene.
 *
 * [model] is a native `--model world=<path>` asset (raw `.glb`/`.gltf`, cooked
 * JSON or OCPK). [manifest] is the optional local-only world manifest emitted
 * next to the exported GLB; when [model] is omitted the parser resolves the
 * cooked sibling `<file-stem>.ocpk` (or the manifest `file`) next to the
 * manifest.
 *
 * The exported geometry is baked relative to the manifest `origin`, so
 * [position] is the race-world location of that local model origin (default
 * race-world origin). [yawDegrees] rotates the model around `+Y` and [scale]
 * scales it uniformly. With no world configured the scene keeps the placeholder
 * arena byte-compatible.
 */
data class RaceWorldConfig(
    val model: String? = null,
    val manifest: RaceWorldManifest? = null,
    val position: RaceWorldVector3 = RaceWorldVector3(),
    val yawDegrees: Double = 0.0,
    val scale: Double = 1.0,
) {
    init {
        require(model == null || model.isNotBlank()) { "World model path must not be blank" }
        require(
            position.x.isFinite() && position.y.isFinite() && position.z.isFinite(),
        ) { "World position must be finite" }
        require(yawDegrees.isFinite()) { "World yaw must be finite" }
        require(scale.isFinite() && scale > 0.0) { "World scale must be finite and positive" }
    }

    /** True when a world model is registered for rendering. */
    val isConfigured: Boolean
        get() = model != null

    val isEmpty: Boolean
        get() = model == null && manifest == null

    /** Manifest path as supplied on the CLI/system property, when a manifest is loaded. */
    val manifestPath: String?
        get() = manifest?.sourcePath

    /** Registrations in stable native argument order. */
    fun registrations(): List<RaceModelRegistration> =
        model?.let { listOf(RaceModelRegistration(RaceModelIds.WORLD, it)) } ?: emptyList()

    /** Flat native CLI arguments: `--model world=<path>` when configured. */
    fun nativeModelArguments(): List<String> = registrations().flatMap { registration ->
        listOf("--model", "${registration.id}=${registration.path}")
    }

    /** Static world model instance placed in race-world coordinates, or `null` when unset. */
    fun toModelInstance(): RenderModelInstance? = model?.let {
        RenderModelInstance(
            id = WORLD_INSTANCE_ID,
            modelId = RaceModelIds.WORLD,
            position = RenderVector3(
                x = position.x,
                y = position.y,
                z = position.z,
            ),
            rotation = RenderVector3(
                x = 0.0,
                y = yawDegrees * PI / 180.0,
                z = 0.0,
            ),
            scale = RenderVector3(x = scale, y = scale, z = scale),
            layer = LAYER,
        )
    }

    companion object {
        const val WORLD_INSTANCE_ID: String = "world"
        const val LAYER: String = "world"

        val EMPTY: RaceWorldConfig = RaceWorldConfig()
    }
}
