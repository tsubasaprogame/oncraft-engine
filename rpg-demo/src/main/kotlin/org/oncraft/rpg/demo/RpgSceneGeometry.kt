package org.oncraft.rpg.demo

import org.oncraft.physics.jolt.JoltBodyDef
import org.oncraft.physics.jolt.JoltBodyType
import org.oncraft.physics.jolt.JoltPhysicsWorld
import org.oncraft.physics.jolt.JoltShape
import org.oncraft.physics.jolt.PhysicsTransform3
import org.oncraft.physics.jolt.Vec3
import org.oncraft.render.api.RenderColor
import org.oncraft.render.api.RenderEntity
import org.oncraft.render.api.RenderMeshKind
import org.oncraft.render.api.RenderVector3
import kotlin.math.abs
import kotlin.math.sin

/** Shared, deterministic layout constants for the Cinderwatch -> Alderwatch slice. */
object RpgLayout {
    const val PLAYER_START_X: Float = 0f
    const val PLAYER_START_Z: Float = -7f
    const val POSTERN_Z: Float = 24f
    const val POSTERN_INTERACT_Z: Float = 23.2f
    const val AMBUSH_TRIGGER_Z: Float = 48f
    const val GATE_Z: Float = 250f
    const val GATE_INTERACT_Z: Float = 247.5f
    const val CITY_CENTER_Z: Float = 268f
    const val QUEST_STEP_COUNT: Int = 5

    private val KEY_Z = floatArrayOf(24f, 30f, 60f, 90f, 128f, 168f, 205f, 232f, 250f)
    private val KEY_X = floatArrayOf(0f, 0f, 3f, 5f, 3f, 0f, -2.5f, -1f, 0f)

    /** Smooth road centreline in X for a given world Z. */
    fun roadCenterX(z: Float): Float {
        if (z <= KEY_Z.first()) return KEY_X.first()
        if (z >= KEY_Z.last()) return KEY_X.last()
        var index = 0
        while (index < KEY_Z.size - 2 && z > KEY_Z[index + 1]) index++
        val span = KEY_Z[index + 1] - KEY_Z[index]
        val t = ((z - KEY_Z[index]) / span).coerceIn(0f, 1f)
        val smooth = t * t * (3f - 2f * t)
        return KEY_X[index] + (KEY_X[index + 1] - KEY_X[index]) * smooth
    }
}

/**
 * Original procedural world geometry for the RPG slice: a keep corridor, a
 * rolling valley road and the walled city of Alderwatch. Every shape is a
 * primitive in the existing schema-v1 entity channel; collisions are static
 * Jolt boxes created alongside the visible blocks.
 */
class RpgSceneGeometry(
    private val physics: JoltPhysicsWorld,
) {
    val entities: MutableList<RenderEntity> = ArrayList()

    fun build() {
        buildGroundAndSkyline()
        buildCinderwatch()
        buildThornvale()
        buildAlderwatch()
    }

    private fun buildGroundAndSkyline() {
        box(
            "valley-ground",
            Vec3(0f, -0.6f, 140f),
            Vec3(260f, 1.2f, 380f),
            GRASS,
            roughness = 1f,
            collide = true,
            layer = "ground",
        )
        // Distant ridge silhouettes behind Alderwatch and on both valley flanks.
        val ridgeColors = listOf(MOUNTAIN_NEAR, MOUNTAIN_FAR, HILL_DARK, MOUNTAIN_FAR)
        val ridges = listOf(
            Triple(-95f, 390f, 1.15f), Triple(100f, 400f, 1.25f),
            Triple(-28f, 420f, 1.05f), Triple(38f, 430f, 1.1f),
            Triple(-160f, 250f, 0.95f), Triple(165f, 280f, 1.0f),
            Triple(-140f, 110f, 0.8f), Triple(145f, 90f, 0.85f),
        )
        ridges.forEachIndexed { index, (x, z, scale) ->
            sphere(
                "ridge-$index",
                Vec3(x, -4f, z),
                Vec3(125f * scale, 52f * scale, 88f * scale),
                ridgeColors[index % ridgeColors.size],
                roughness = 1f,
                layer = "skyline",
            )
        }
    }

    private fun buildCinderwatch() {
        // Courtyard flagstones and a faded crimson runner guiding toward the postern.
        box(
            "keep-floor",
            Vec3(0f, 0.01f, 6f),
            Vec3(18.8f, 0.08f, 36.8f),
            KEEP_FLOOR,
            roughness = 0.95f,
            layer = "floor",
        )
        box(
            "keep-runner",
            Vec3(0f, 0.065f, 1.5f),
            Vec3(2.1f, 0.035f, 22f),
            RUNNER_RED,
            roughness = 0.95f,
            layer = "floor",
        )

        // Outer keep walls (colliders + visible blocks).
        box(
            "keep-wall-west",
            Vec3(-9.4f, 3.5f, 6f),
            Vec3(0.8f, 7f, 36.8f),
            KEEP_STONE,
            collide = true,
            layer = "keep-wall",
        )
        box(
            "keep-wall-east",
            Vec3(9.4f, 3.5f, 6f),
            Vec3(0.8f, 7f, 36.8f),
            KEEP_STONE,
            collide = true,
            layer = "keep-wall",
        )
        box(
            "keep-wall-south",
            Vec3(0f, 3.5f, -12.4f),
            Vec3(19.6f, 7f, 0.8f),
            KEEP_STONE,
            collide = true,
            layer = "keep-wall",
        )
        // North wall with a central postern opening x = -1.8..1.8, y = 0..3.8.
        box(
            "keep-wall-north-left",
            Vec3(-5.6f, 3.5f, RpgLayout.POSTERN_Z),
            Vec3(7.6f, 7f, 0.8f),
            KEEP_STONE,
            collide = true,
            layer = "keep-wall",
        )
        box(
            "keep-wall-north-right",
            Vec3(5.6f, 3.5f, RpgLayout.POSTERN_Z),
            Vec3(7.6f, 7f, 0.8f),
            KEEP_STONE,
            collide = true,
            layer = "keep-wall",
        )
        box(
            "keep-postern-lintel",
            Vec3(0f, 5.4f, RpgLayout.POSTERN_Z),
            Vec3(3.6f, 3.2f, 0.8f),
            KEEP_STONE_DARK,
            collide = true,
            layer = "keep-wall",
        )
        // Crenellations above the postern.
        for (i in 0..5) {
            val x = -8f + i * 3.2f
            if (abs(x) < 2.2f) continue
            box(
                "keep-merlon-$i",
                Vec3(x, 7.45f, RpgLayout.POSTERN_Z),
                Vec3(1.5f, 0.9f, 0.8f),
                KEEP_STONE,
                layer = "keep-wall",
            )
        }
        box(
            "keep-postern-keystone",
            Vec3(0f, 3.85f, RpgLayout.POSTERN_Z - 0.46f),
            Vec3(0.8f, 0.55f, 0.18f),
            KEEP_STONE_LIGHT,
            layer = "keep-wall",
        )

        // Overhead beams and torches make the cell corridor feel enclosed.
        for (i in 0..5) {
            val z = -10f + i * 6.4f
            box(
                "keep-beam-$i",
                Vec3(0f, 6.55f, z),
                Vec3(18.8f, 0.34f, 0.55f),
                WOOD_DARK,
                layer = "keep-beam",
            )
        }
        var torchIndex = 0
        for (z in floatArrayOf(-7f, 1f, 9f, 17f)) {
            for (side in intArrayOf(-1, 1)) {
                addTorch(
                    "keep-torch-${torchIndex++}",
                    Vec3(side * 8.85f, 3.35f, z),
                    facingX = -side.toFloat(),
                )
            }
        }

        // Cell partitions and iron bars along both sides of the corridor.
        val partitionZ = floatArrayOf(-8.6f, -2.4f, 3.8f, 10f, 16.2f)
        for (side in intArrayOf(-1, 1)) {
            val label = if (side < 0) "w" else "e"
            partitionZ.forEachIndexed { index, z ->
                box(
                    "keep-cell-$label-$index",
                    Vec3(side * 7.85f, 1.5f, z),
                    Vec3(2.7f, 3.0f, 0.32f),
                    KEEP_STONE_DARK,
                    collide = true,
                    layer = "keep-wall",
                )
            }
            for (cell in 0..3) {
                val z0 = partitionZ[cell]
                val z1 = partitionZ[cell + 1]
                val middle = (z0 + z1) * 0.5f
                val barX = side * 6.55f
                for (bar in -2..2) {
                    box(
                        "keep-bars-$label-$cell-$bar",
                        Vec3(barX, 1.45f, middle + bar * 0.42f),
                        Vec3(0.09f, 2.7f, 0.09f),
                        IRON_DARK,
                        metallic = 0.6f,
                        roughness = 0.5f,
                        layer = "keep-bars",
                    )
                }
                // A straw pallet at the back of every second cell.
                if (cell % 2 == 0) {
                    box(
                        "keep-pallet-$label-$cell",
                        Vec3(side * 8.05f, 0.28f, middle),
                        Vec3(1.2f, 0.3f, 2.4f),
                        STRAW,
                        roughness = 1f,
                        layer = "prop",
                    )
                }
            }
        }

        // Crates and barrels kept out of the central path.
        box("keep-crate-a", Vec3(-5.7f, 0.65f, -10.6f), Vec3(1.3f, 1.3f, 1.3f), WOOD, collide = true, layer = "prop")
        box("keep-crate-b", Vec3(-4.2f, 0.5f, -10.8f), Vec3(1.0f, 1.0f, 1.0f), WOOD_LIGHT, collide = true, layer = "prop")
        box("keep-crate-c", Vec3(5.9f, 0.75f, 19.2f), Vec3(1.5f, 1.5f, 1.5f), WOOD, collide = true, layer = "prop")
        box("keep-crate-d", Vec3(4.3f, 0.55f, 19.6f), Vec3(1.1f, 1.1f, 1.1f), WOOD_LIGHT, collide = true, layer = "prop")
        capsule("keep-barrel-a", Vec3(-6.0f, 0.65f, 20.6f), 0.9f, 1.3f, 0.9f, WOOD_DARK, layer = "prop")
        capsule("keep-barrel-b", Vec3(6.0f, 0.65f, -5.4f), 0.9f, 1.3f, 0.9f, WOOD_DARK, layer = "prop")

        // Braziers flanking the inside and outside of the postern.
        addBrazier("keep-brazier-in-w", Vec3(-4.7f, 0f, 20.8f), scale = 0.9f)
        addBrazier("keep-brazier-in-e", Vec3(4.7f, 0f, 20.8f), scale = 0.9f)
        addBrazier("keep-brazier-out-w", Vec3(-3.6f, 0f, 26.8f), scale = 1f)
        addBrazier("keep-brazier-out-e", Vec3(3.6f, 0f, 26.8f), scale = 1f)

        // Tattered Cinderwatch banners high on the corridor walls.
        for (side in intArrayOf(-1, 1)) {
            val label = if (side < 0) "w" else "e"
            box(
                "keep-banner-$label",
                Vec3(side * 8.93f, 4.7f, 13f),
                Vec3(0.1f, 2.8f, 1.6f),
                CINDER_BANNER,
                layer = "banner",
            )
            box(
                "keep-banner-stripe-$label",
                Vec3(side * 8.87f, 4.3f, 13f),
                Vec3(0.06f, 0.28f, 1.62f),
                CINDER_GOLD,
                layer = "banner",
            )
        }
    }

    private fun buildThornvale() {
        // Road slabs follow the smooth centreline from the postern to the gate.
        var z = 26f
        var index = 0
        while (z <= 248f) {
            val x = RpgLayout.roadCenterX(z)
            val color = if (index % 2 == 0) ROAD_A else ROAD_B
            box(
                "road-slab-$index",
                Vec3(x, 0.025f, z),
                Vec3(7.2f, 0.09f, 5.35f),
                color,
                roughness = 0.95f,
                layer = "road",
            )
            if (index % 4 == 2) {
                val side = if (index % 8 == 2) -1 else 1
                box(
                    "road-edge-$index",
                    Vec3(x + side * 3.85f, 0.16f, z),
                    Vec3(0.55f, 0.32f, 0.85f),
                    ROAD_STONE,
                    roughness = 0.9f,
                    layer = "road-edge",
                )
            }
            z += 5f
            index++
        }
        // Worn apron outside the postern.
        box(
            "postern-apron",
            Vec3(0f, 0.03f, 25f),
            Vec3(6.6f, 0.09f, 3.6f),
            ROAD_B,
            roughness = 0.95f,
            layer = "road",
        )

        // Rolling hills flanking the valley floor.
        val hillColors = listOf(HILL_GREEN, HILL_DARK, HILL_LIGHT)
        for (side in intArrayOf(-1, 1)) {
            for (i in 0..8) {
                val z = 18f + i * 29f + if (side < 0) 4f else 0f
                val x = side * (35f + ((i * 9 + 3) % 14))
                val sx = 36f + ((i * 7 + 2) % 15)
                val sy = 8f + ((i * 5 + 1) % 7)
                val sz = 40f + ((i * 11) % 17)
                sphere(
                    "hill-${if (side < 0) "w" else "e"}-$i",
                    Vec3(x, -1.8f, z),
                    Vec3(sx, sy, sz),
                    hillColors[(i + (if (side < 0) 0 else 1)) % hillColors.size],
                    roughness = 1f,
                    layer = "hill",
                )
            }
        }

        // Pine trees scattered along the roadside; trunks have static colliders.
        for (i in 0..31) {
            val z = 36f + i * 6.4f
            val side = if (i % 2 == 0) -1 else 1
            var x = side * (11.5f + ((i * 7 + 5) % 15))
            if (abs(x - RpgLayout.roadCenterX(z)) < 10f) {
                x += side * 6f
            }
            val scale = 0.85f + ((i * 5) % 5) * 0.08f
            addTree("tree-$i", Vec3(x, 0f, z), scale, collide = true)
        }
        // Low bushes soften the road shoulders.
        for (i in 0..21) {
            val z = 31f + i * 9.7f
            val side = if (i % 2 == 0) 1 else -1
            val x = RpgLayout.roadCenterX(z) + side * (6.1f + ((i * 3) % 4) * 0.8f)
            val size = 1.5f + ((i * 7) % 5) * 0.22f
            sphere(
                "bush-$i",
                Vec3(x, 0.55f, z),
                Vec3(size, 1.1f + (i % 3) * 0.15f, size),
                if (i % 3 == 0) BUSH_LIGHT else BUSH_DARK,
                roughness = 1f,
                layer = "bush",
            )
        }

        // Boulders near the valley walls (some collidable).
        val rockZ = floatArrayOf(41f, 58f, 69f, 104f, 119f, 136f, 161f, 177f, 193f, 213f, 228f, 239f)
        rockZ.forEachIndexed { i, rz ->
            val side = if (i % 2 == 0) -1 else 1
            val rx = RpgLayout.roadCenterX(rz) + side * (9.5f + ((i * 5) % 6))
            val size = 1.8f + ((i * 7) % 6) * 0.35f
            box(
                "rock-$i",
                Vec3(rx, size * 0.38f, rz),
                Vec3(size * 1.5f, size * 0.85f, size * 1.15f),
                ROCK,
                rotationY = (i * 0.7f) % 1.2f,
                roughness = 0.95f,
                layer = "rock",
            )
            sphere(
                "rock-cap-$i",
                Vec3(rx + size * 0.25f, size * 0.8f, rz - size * 0.15f),
                Vec3(size, size * 0.8f, size * 0.9f),
                ROCK_LIGHT,
                roughness = 1f,
                layer = "rock",
            )
            if (i % 2 == 1) {
                physics.createBody(
                    JoltBodyDef(
                        shape = JoltShape.Box(Vec3(size * 0.65f, size * 0.42f, size * 0.5f)),
                        type = JoltBodyType.STATIC,
                        transform = PhysicsTransform3(Vec3(rx, size * 0.38f, rz)),
                    ),
                )
            }
        }

        // Wayside lantern posts mark the miles to Alderwatch.
        val markerZ = floatArrayOf(66f, 142f, 220f)
        markerZ.forEachIndexed { i, mz ->
            val side = if (i % 2 == 0) 1 else -1
            addWaysideLantern("marker-$i", Vec3(RpgLayout.roadCenterX(mz) + side * 5.1f, 0f, mz))
        }
        // Ruined watch arch on the western bank.
        val ruinX = RpgLayout.roadCenterX(152f) - 11.5f
        box("ruin-pillar-a", Vec3(ruinX, 2.4f, 152f), Vec3(1.6f, 4.8f, 1.6f), RUIN_STONE, collide = true, layer = "ruin")
        box("ruin-pillar-b", Vec3(ruinX, 1.4f, 156.5f), Vec3(1.5f, 2.8f, 1.5f), RUIN_STONE, collide = true, layer = "ruin")
        box("ruin-lintel", Vec3(ruinX, 4.6f, 154.25f), Vec3(1.5f, 0.7f, 5.6f), RUIN_STONE, rotationX = 0.12f, layer = "ruin")
        box("ruin-rubble", Vec3(ruinX - 1.6f, 0.45f, 158f), Vec3(2.2f, 0.9f, 1.8f), RUIN_STONE, rotationY = 0.4f, layer = "ruin")

        // A weathered roadside fence on the eastern verge.
        val fenceX = RpgLayout.roadCenterX(114f) + 5.6f
        for (i in 0..3) {
            val fz = 107f + i * 4.6f
            box("fence-post-$i", Vec3(fenceX, 0.75f, fz), Vec3(0.22f, 1.5f, 0.22f), WOOD_DARK, layer = "fence")
            if (i < 3) {
                box("fence-rail-$i", Vec3(fenceX, 0.9f, fz + 2.3f), Vec3(0.14f, 0.16f, 4.6f), WOOD, layer = "fence")
            }
        }

        // Alderwatch heraldic waypost before the gate.
        val signX = RpgLayout.roadCenterX(231f) + 4.9f
        box("waypost-pole", Vec3(signX, 1.9f, 231f), Vec3(0.2f, 3.8f, 0.2f), WOOD_DARK, layer = "banner")
        box("waypost-banner", Vec3(signX, 3.0f, 231.08f), Vec3(1.4f, 1.8f, 0.08f), CITY_CRIMSON, layer = "banner")
        box("waypost-emblem", Vec3(signX, 3.05f, 231f), Vec3(0.55f, 0.55f, 0.12f), CITY_GOLD, rotationZ = 0.785f, layer = "banner")
    }

    private fun buildAlderwatch() {
        // Outer curtain wall left/right of the gate opening (x = -3..3).
        box(
            "city-wall-left",
            Vec3(-19.5f, 5.5f, RpgLayout.GATE_Z),
            Vec3(33f, 11f, 2.2f),
            CITY_STONE,
            collide = true,
            layer = "city-wall",
        )
        box(
            "city-wall-right",
            Vec3(19.5f, 5.5f, RpgLayout.GATE_Z),
            Vec3(33f, 11f, 2.2f),
            CITY_STONE,
            collide = true,
            layer = "city-wall",
        )
        box("city-wall-plinth-left", Vec3(-19.5f, 0.85f, RpgLayout.GATE_Z - 1.15f), Vec3(33f, 1.7f, 0.25f), CITY_STONE_DARK, layer = "city-wall")
        box("city-wall-plinth-right", Vec3(19.5f, 0.85f, RpgLayout.GATE_Z - 1.15f), Vec3(33f, 1.7f, 0.25f), CITY_STONE_DARK, layer = "city-wall")
        box("city-wall-band-left", Vec3(-19.5f, 8.2f, RpgLayout.GATE_Z - 1.12f), Vec3(33f, 0.35f, 0.2f), CITY_STONE_LIGHT, layer = "city-wall")
        box("city-wall-band-right", Vec3(19.5f, 8.2f, RpgLayout.GATE_Z - 1.12f), Vec3(33f, 0.35f, 0.2f), CITY_STONE_LIGHT, layer = "city-wall")
        for (i in 0..12) {
            val offset = 4.1f + i * 2.45f
            for (side in intArrayOf(-1, 1)) {
                box(
                    "city-merlon-${if (side < 0) "l" else "r"}-$i",
                    Vec3(side * offset, 11.55f, RpgLayout.GATE_Z),
                    Vec3(1.3f, 1.15f, 2.2f),
                    CITY_STONE,
                    layer = "city-wall",
                )
            }
        }

        // Twin gate towers with slate spires, gold finials and crimson banners.
        for (side in intArrayOf(-1, 1)) {
            val label = if (side < 0) "l" else "r"
            val tx = side * 7.1f
            box(
                "gate-tower-$label",
                Vec3(tx, 8f, RpgLayout.GATE_Z),
                Vec3(6.6f, 16f, 6.6f),
                CITY_STONE,
                collide = true,
                layer = "city-wall",
            )
            box("gate-tower-plinth-$label", Vec3(tx, 1.3f, RpgLayout.GATE_Z), Vec3(7.4f, 2.6f, 7.4f), CITY_STONE_DARK, layer = "city-wall")
            box("gate-tower-band-$label", Vec3(tx, 15.7f, RpgLayout.GATE_Z), Vec3(7.1f, 0.65f, 7.1f), CITY_STONE_LIGHT, layer = "city-wall")
            for (dx in intArrayOf(-1, 1)) {
                for (dz in intArrayOf(-1, 1)) {
                    box(
                        "gate-tower-merlon-$label-$dx-$dz",
                        Vec3(tx + dx * 2.45f, 16.6f, RpgLayout.GATE_Z + dz * 2.45f),
                        Vec3(1.3f, 1.25f, 1.3f),
                        CITY_STONE,
                        layer = "city-wall",
                    )
                }
            }
            box("gate-tower-roof-$label", Vec3(tx, 17.1f, RpgLayout.GATE_Z), Vec3(4.6f, 0.8f, 4.6f), SLATE, layer = "roof")
            box("gate-tower-roof-mid-$label", Vec3(tx, 18.0f, RpgLayout.GATE_Z), Vec3(3.0f, 1.0f, 3.0f), SLATE_LIGHT, layer = "roof")
            box("gate-tower-roof-cap-$label", Vec3(tx, 19.0f, RpgLayout.GATE_Z), Vec3(1.5f, 1.5f, 1.5f), SLATE, layer = "roof")
            sphere("gate-tower-finial-$label", Vec3(tx, 20.05f, RpgLayout.GATE_Z), Vec3(0.55f, 0.55f, 0.55f), CITY_GOLD, metallic = 0.8f, roughness = 0.3f, emissive = null, layer = "banner")
            box(
                "tower-banner-$label",
                Vec3(tx, 11.6f, RpgLayout.GATE_Z - 3.36f),
                Vec3(1.85f, 4.4f, 0.1f),
                CITY_CRIMSON,
                layer = "banner",
            )
            box(
                "tower-banner-top-$label",
                Vec3(tx, 13.65f, RpgLayout.GATE_Z - 3.43f),
                Vec3(2.05f, 0.28f, 0.08f),
                CITY_GOLD,
                layer = "banner",
            )
            box(
                "tower-banner-bottom-$label",
                Vec3(tx, 9.55f, RpgLayout.GATE_Z - 3.43f),
                Vec3(2.05f, 0.24f, 0.08f),
                CITY_GOLD,
                layer = "banner",
            )
            box(
                "tower-banner-emblem-$label",
                Vec3(tx, 11.6f, RpgLayout.GATE_Z - 3.44f),
                Vec3(0.72f, 0.72f, 0.09f),
                CITY_GOLD,
                rotationZ = 0.785f,
                layer = "banner",
            )
        }

        // Gatehouse lintel above the opening (door collider is managed by RpgWorld).
        box(
            "gate-lintel",
            Vec3(0f, 9.15f, RpgLayout.GATE_Z),
            Vec3(6.6f, 3.5f, 2.4f),
            CITY_STONE,
            collide = true,
            layer = "city-wall",
        )
        box("gate-lintel-band", Vec3(0f, 7.55f, RpgLayout.GATE_Z - 1.28f), Vec3(6.8f, 0.45f, 0.3f), CITY_STONE_LIGHT, layer = "city-wall")
        for (i in -1..1) {
            if (i == 0) continue
            box("gate-merlon-$i", Vec3(i * 2.4f, 11.55f, RpgLayout.GATE_Z), Vec3(1.3f, 1.15f, 2.2f), CITY_STONE, layer = "city-wall")
        }
        box("gatehouse-banner", Vec3(0f, 9.85f, RpgLayout.GATE_Z - 1.36f), Vec3(2.5f, 2.3f, 0.1f), CITY_CRIMSON, layer = "banner")
        box("gatehouse-banner-top", Vec3(0f, 10.85f, RpgLayout.GATE_Z - 1.43f), Vec3(2.72f, 0.24f, 0.08f), CITY_GOLD, layer = "banner")
        box("gatehouse-banner-emblem", Vec3(0f, 9.85f, RpgLayout.GATE_Z - 1.44f), Vec3(0.9f, 0.9f, 0.1f), CITY_GOLD, rotationZ = 0.785f, layer = "banner")
        box("gatehouse-banner-tail", Vec3(0f, 8.68f, RpgLayout.GATE_Z - 1.4f), Vec3(0.7f, 0.55f, 0.08f), CITY_GOLD, layer = "banner")

        addBrazier("gate-brazier-l", Vec3(-4.8f, 0f, 244.8f), scale = 1.1f)
        addBrazier("gate-brazier-r", Vec3(4.8f, 0f, 244.8f), scale = 1.1f)
        addTorch("gate-torch-l", Vec3(-12.4f, 4.4f, RpgLayout.GATE_Z - 1.22f), facingX = 0f)
        addTorch("gate-torch-r", Vec3(12.4f, 4.4f, RpgLayout.GATE_Z - 1.22f), facingX = 0f)
        addTorch("gate-torch-l2", Vec3(-26.5f, 4.4f, RpgLayout.GATE_Z - 1.22f), facingX = 0f)
        addTorch("gate-torch-r2", Vec3(26.5f, 4.4f, RpgLayout.GATE_Z - 1.22f), facingX = 0f)

        // City ground, central street and enclosing walls.
        box("city-ground", Vec3(0f, 0.02f, 281f), Vec3(61f, 0.08f, 62f), COBBLE, roughness = 0.95f, layer = "floor")
        box("city-street", Vec3(0f, 0.06f, 280f), Vec3(9f, 0.05f, 59f), COBBLE_LIGHT, roughness = 0.95f, layer = "floor")
        box(
            "city-wall-west",
            Vec3(-30.4f, 4.5f, 281f),
            Vec3(0.8f, 9f, 62f),
            CITY_STONE_DARK,
            collide = true,
            layer = "city-wall",
        )
        box(
            "city-wall-east",
            Vec3(30.4f, 4.5f, 281f),
            Vec3(0.8f, 9f, 62f),
            CITY_STONE_DARK,
            collide = true,
            layer = "city-wall",
        )
        box(
            "city-wall-back",
            Vec3(0f, 4.5f, 312.4f),
            Vec3(61.6f, 9f, 0.8f),
            CITY_STONE_DARK,
            collide = true,
            layer = "city-wall",
        )
        for (i in 0..7) {
            val mz = 255f + i * 7.2f
            for (side in intArrayOf(-1, 1)) {
                box(
                    "city-side-merlon-${if (side < 0) "w" else "e"}-$i",
                    Vec3(side * 30.4f, 9.55f, mz),
                    Vec3(0.8f, 1.1f, 1.6f),
                    CITY_STONE_DARK,
                    layer = "city-wall",
                )
            }
        }
        for (i in 0..7) {
            box(
                "city-back-merlon-$i",
                Vec3(-26f + i * 7.4f, 9.55f, 312.4f),
                Vec3(1.6f, 1.1f, 0.8f),
                CITY_STONE_DARK,
                layer = "city-wall",
            )
        }
        box("city-corner-tower-w", Vec3(-29.5f, 7f, 312f), Vec3(5.2f, 14f, 5.2f), CITY_STONE, collide = true, layer = "city-wall")
        box("city-corner-tower-e", Vec3(29.5f, 7f, 312f), Vec3(5.2f, 14f, 5.2f), CITY_STONE, collide = true, layer = "city-wall")
        box("city-corner-roof-w", Vec3(-29.5f, 14.6f, 312f), Vec3(5.8f, 1.2f, 5.8f), SLATE, layer = "roof")
        box("city-corner-roof-e", Vec3(29.5f, 14.6f, 312f), Vec3(5.8f, 1.2f, 5.8f), SLATE, layer = "roof")

        // Houses and shops along the main street.
        addHouse("house-a-left", -17f, 267f, 11f, 11f, 6.5f, SLATE, WALL_CREAM)
        addHouse("house-a-right", 17f, 267f, 11f, 11f, 6.5f, SLATE_LIGHT, WALL_STONE)
        addHouse("house-b-left", -18f, 284f, 12f, 13f, 8.5f, SLATE, WALL_TAN)
        addHouse("house-b-right", 18f, 284f, 12f, 13f, 8.5f, SLATE_LIGHT, WALL_CREAM)
        addHouse("house-c-left", -16.5f, 301f, 10f, 10f, 6.5f, SLATE, WALL_STONE)
        addHouse("house-c-right", 16.5f, 301f, 10f, 10f, 6.5f, SLATE_LIGHT, WALL_TAN)

        // Alderwatch Keep at the head of the street.
        box("keep-hall", Vec3(0f, 6.5f, 307f), Vec3(16f, 13f, 11f), CITY_STONE, collide = true, layer = "city-wall")
        box("keep-hall-plinth", Vec3(0f, 1.2f, 307f), Vec3(16.8f, 2.4f, 11.8f), CITY_STONE_DARK, layer = "city-wall")
        box("keep-hall-roof", Vec3(0f, 13.6f, 307f), Vec3(17f, 1.2f, 12f), SLATE, layer = "roof")
        box("keep-hall-roof-mid", Vec3(0f, 14.6f, 307f), Vec3(13f, 1.0f, 9f), SLATE_LIGHT, layer = "roof")
        box("keep-spire-base", Vec3(0f, 15.5f, 308f), Vec3(7f, 6f, 7f), CITY_STONE, layer = "city-wall")
        box("keep-spire-roof", Vec3(0f, 19.2f, 308f), Vec3(8f, 1.4f, 8f), SLATE, layer = "roof")
        box("keep-spire-mid", Vec3(0f, 20.8f, 308f), Vec3(5f, 1.8f, 5f), SLATE_LIGHT, layer = "roof")
        box("keep-spire-cap", Vec3(0f, 22.3f, 308f), Vec3(2.2f, 1.6f, 2.2f), SLATE, layer = "roof")
        sphere("keep-finial", Vec3(0f, 23.6f, 308f), Vec3(0.7f, 0.7f, 0.7f), CITY_GOLD, metallic = 0.8f, roughness = 0.3f, layer = "banner")
        box("keep-door", Vec3(0f, 1.7f, 301.45f), Vec3(2.4f, 3.4f, 0.25f), WOOD_DARK, layer = "prop")
        box("keep-door-arch", Vec3(0f, 3.55f, 301.42f), Vec3(3.2f, 0.35f, 0.3f), CITY_STONE_LIGHT, layer = "city-wall")
        box("keep-banner", Vec3(0f, 11.2f, 301.42f), Vec3(2.2f, 3.8f, 0.1f), CITY_CRIMSON, layer = "banner")
        box("keep-banner-emblem", Vec3(0f, 11.3f, 301.34f), Vec3(0.9f, 0.9f, 0.1f), CITY_GOLD, rotationZ = 0.785f, layer = "banner")
        box("keep-window-a", Vec3(-4.2f, 8.2f, 301.43f), Vec3(0.9f, 1.8f, 0.1f), WINDOW_GLOW, emissive = WINDOW_GLOW, layer = "window")
        box("keep-window-b", Vec3(4.2f, 8.2f, 301.43f), Vec3(0.9f, 1.8f, 0.1f), WINDOW_GLOW, emissive = WINDOW_GLOW, layer = "window")

        addWell(Vec3(0f, 0f, 274f))
        addStall("stall-left", Vec3(-8.6f, 0f, 259.5f), CITY_CRIMSON)
        addStall("stall-right", Vec3(8.6f, 0f, 259.5f), CITY_GOLD_DARK)
        addStall("stall-square-l", Vec3(-8.4f, 0f, 280f), CITY_GOLD_DARK)
        addStall("stall-square-r", Vec3(8.4f, 0f, 280f), CITY_CRIMSON)

        // Street banners on poles.
        val polePositions = listOf(
            Triple(-5.6f, 263f, 1), Triple(5.6f, 263f, -1),
            Triple(-5.6f, 292f, 1), Triple(5.6f, 292f, -1),
        )
        polePositions.forEachIndexed { index, (px, pz, _) ->
            box("city-pole-$index", Vec3(px, 3.2f, pz), Vec3(0.18f, 6.4f, 0.18f), WOOD_DARK, layer = "banner")
            box("city-pole-banner-$index", Vec3(px, 4.8f, pz + 0.12f), Vec3(1.25f, 2.8f, 0.08f), CITY_CRIMSON, layer = "banner")
            box("city-pole-emblem-$index", Vec3(px, 4.9f, pz + 0.17f), Vec3(0.5f, 0.5f, 0.08f), CITY_GOLD, rotationZ = 0.785f, layer = "banner")
        }

        // Two gate guards in Alderwatch blue and gold.
        addGuard("guard-left", Vec3(-4.6f, 0f, 254.8f), -1)
        addGuard("guard-right", Vec3(4.6f, 0f, 254.8f), 1)
        // Ornamental trees near the keep.
        addTree("city-tree-left", Vec3(-10.8f, 0f, 295f), 0.72f, collide = false)
        addTree("city-tree-right", Vec3(10.8f, 0f, 295f), 0.72f, collide = false)
    }

    private fun addHouse(
        name: String,
        x: Float,
        z: Float,
        width: Float,
        depth: Float,
        height: Float,
        roof: RenderColor,
        wall: RenderColor,
    ) {
        box("$name-walls", Vec3(x, height / 2f, z), Vec3(width, height, depth), wall, collide = true, layer = "house")
        box("$name-plinth", Vec3(x, 0.7f, z), Vec3(width + 0.35f, 1.4f, depth + 0.35f), CITY_STONE_DARK, layer = "house")
        box("$name-roof-low", Vec3(x, height + 0.42f, z), Vec3(width + 1.25f, 0.55f, depth + 1.25f), roof, layer = "roof")
        box("$name-roof-mid", Vec3(x, height + 1.15f, z), Vec3(width * 0.72f, 0.55f, depth + 1.4f), SLATE_LIGHT, layer = "roof")
        box("$name-roof-ridge", Vec3(x, height + 1.75f, z), Vec3(width * 0.25f, 0.45f, depth + 1.55f), roof, layer = "roof")
        val front = z - depth / 2f - 0.08f
        box("$name-door", Vec3(x, 1.45f, front), Vec3(1.5f, 2.9f, 0.18f), WOOD_DARK, layer = "prop")
        box("$name-door-lintel", Vec3(x, 3.02f, front), Vec3(2.0f, 0.25f, 0.24f), WOOD, layer = "prop")
        val windowOffsets = if (width >= 10f) floatArrayOf(-width * 0.3f, width * 0.3f) else floatArrayOf(-width * 0.28f, width * 0.28f)
        windowOffsets.forEachIndexed { index, dx ->
            if (dx < 0f) {
                box("$name-window-$index", Vec3(x + dx, 3.9f, front), Vec3(1.0f, 1.35f, 0.12f), WINDOW_GLOW, emissive = WINDOW_GLOW, layer = "window")
            } else {
                box("$name-window-$index", Vec3(x + dx, 3.9f, front), Vec3(1.0f, 1.35f, 0.12f), WINDOW_GLOW, emissive = WINDOW_GLOW, layer = "window")
            }
        }
        box("$name-door-step", Vec3(x, 0.16f, front - 0.35f), Vec3(2.2f, 0.32f, 0.8f), CITY_STONE_LIGHT, layer = "house")
        box("$name-chimney", Vec3(x + width * 0.28f, height + 2.05f, z + depth * 0.16f), Vec3(1.1f, 2.1f, 1.1f), CITY_STONE_DARK, layer = "house")
        box("$name-chimney-cap", Vec3(x + width * 0.28f, height + 3.15f, z + depth * 0.16f), Vec3(1.35f, 0.25f, 1.35f), CITY_STONE, layer = "house")
    }

    private fun addWell(center: Vec3) {
        // Octagonal stone rim built from eight blocks.
        for (i in 0..7) {
            val angle = i * (Math.PI / 4.0)
            val bx = center.x + sin(angle).toFloat() * 1.55f
            val bz = center.z + kotlin.math.cos(angle).toFloat() * 1.55f
            box(
                "well-rim-$i",
                Vec3(bx, 0.45f, bz),
                Vec3(1.15f, 0.9f, 0.62f),
                CITY_STONE_DARK,
                rotationY = angle.toFloat(),
                roughness = 0.9f,
                layer = "prop",
            )
        }
        box("well-water", Vec3(center.x, 0.62f, center.z), Vec3(2.5f, 0.1f, 2.5f), WELL_WATER, roughness = 0.25f, layer = "prop")
        physics.createBody(
            JoltBodyDef(
                shape = JoltShape.Box(Vec3(1.6f, 0.5f, 1.6f)),
                type = JoltBodyType.STATIC,
                transform = PhysicsTransform3(Vec3(center.x, 0.5f, center.z)),
            ),
        )
        for (side in intArrayOf(-1, 1)) {
            box(
                "well-post-${if (side < 0) "l" else "r"}",
                Vec3(center.x + side * 1.4f, 1.65f, center.z),
                Vec3(0.22f, 3.1f, 0.22f),
                WOOD_DARK,
                layer = "prop",
            )
        }
        box("well-beam", Vec3(center.x, 2.95f, center.z), Vec3(3.3f, 0.22f, 0.22f), WOOD_DARK, layer = "prop")
        box("well-roof", Vec3(center.x, 3.35f, center.z), Vec3(3.8f, 0.28f, 2.5f), SLATE, layer = "roof")
        box("well-roof-mid", Vec3(center.x, 3.62f, center.z), Vec3(2.6f, 0.28f, 1.7f), SLATE_LIGHT, layer = "roof")
        box("well-bucket-rope", Vec3(center.x, 2.2f, center.z), Vec3(0.08f, 1.5f, 0.08f), ROPE, layer = "prop")
        box("well-bucket", Vec3(center.x, 1.35f, center.z), Vec3(0.55f, 0.5f, 0.55f), WOOD, layer = "prop")
    }

    private fun addStall(name: String, center: Vec3, awning: RenderColor) {
        val x = center.x
        val z = center.z
        for (sx in intArrayOf(-1, 1)) {
            for (sz in intArrayOf(-1, 1)) {
                box(
                    "$name-post-$sx-$sz",
                    Vec3(x + sx * 1.7f, 1.25f, z + sz * 1.1f),
                    Vec3(0.16f, 2.5f, 0.16f),
                    WOOD_DARK,
                    layer = "prop",
                )
            }
        }
        box("$name-counter", Vec3(x, 0.82f, z), Vec3(3.7f, 0.75f, 1.25f), WOOD, layer = "prop")
        box("$name-counter-top", Vec3(x, 1.25f, z), Vec3(3.9f, 0.14f, 1.42f), WOOD_LIGHT, layer = "prop")
        box("$name-awning", Vec3(x, 2.62f, z), Vec3(4.2f, 0.22f, 3.0f), awning, rotationZ = 0.08f, layer = "prop")
        box("$name-awning-stripe", Vec3(x, 2.65f, z - 1.1f), Vec3(4.22f, 0.12f, 0.55f), WALL_CREAM, rotationZ = 0.08f, layer = "prop")
        box("$name-crate-a", Vec3(x - 1.35f, 1.65f, z), Vec3(0.65f, 0.6f, 0.65f), WOOD_LIGHT, layer = "prop")
        capsule("$name-produce-a", Vec3(x - 0.85f, 1.48f, z), 0.42f, 0.32f, 0.42f, PRODUCE, layer = "prop")
        box("$name-crate-b", Vec3(x + 1.25f, 1.62f, z), Vec3(0.75f, 0.55f, 0.65f), WOOD, layer = "prop")
    }

    private fun addGuard(name: String, feet: Vec3, side: Int) {
        val x = feet.x
        val z = feet.z
        capsule("$name-legs", Vec3(x, 0.65f, z), 0.58f, 1.5f, 0.58f, CITY_STONE_DARK, layer = "npc")
        box("$name-cloak", Vec3(x, 1.35f, z + 0.12f), Vec3(0.82f, 1.35f, 0.26f), CITY_BLUE, layer = "npc")
        box("$name-cuirass", Vec3(x, 1.45f, z), Vec3(0.64f, 0.95f, 0.46f), GUARD_STEEL, metallic = 0.45f, roughness = 0.45f, layer = "npc")
        sphere("$name-head", Vec3(x, 2.22f, z), Vec3(0.44f, 0.46f, 0.44f), GUARD_SKIN, layer = "npc")
        box("$name-helm", Vec3(x, 2.42f, z), Vec3(0.54f, 0.26f, 0.56f), GUARD_STEEL, metallic = 0.45f, roughness = 0.45f, layer = "npc")
        box("$name-spear", Vec3(x + side * 0.55f, 1.6f, z - 0.05f), Vec3(0.09f, 3.2f, 0.09f), WOOD_DARK, layer = "npc")
        box("$name-spearhead", Vec3(x + side * 0.55f, 3.3f, z - 0.05f), Vec3(0.16f, 0.45f, 0.1f), GUARD_STEEL, metallic = 0.5f, layer = "npc")
        box("$name-shield", Vec3(x - side * 0.42f, 1.35f, z - 0.16f), Vec3(0.18f, 0.95f, 0.72f), CITY_BLUE, layer = "npc")
        box("$name-shield-emblem", Vec3(x - side * 0.42f, 1.38f, z - 0.26f), Vec3(0.2f, 0.36f, 0.22f), CITY_GOLD, rotationX = 0.785f, layer = "npc")
    }

    private fun addTree(id: String, feet: Vec3, scale: Float, collide: Boolean) {
        val trunkHeight = 3.0f * scale
        box(
            "$id-trunk",
            Vec3(feet.x, feet.y + trunkHeight * 0.5f, feet.z),
            Vec3(0.55f * scale, trunkHeight, 0.55f * scale),
            WOOD_DARK,
            collide = collide,
            layer = "tree",
        )
        sphere(
            "$id-foliage-low",
            Vec3(feet.x, feet.y + 4.0f * scale, feet.z),
            Vec3(3.1f * scale, 2.7f * scale, 3.1f * scale),
            PINE_DARK,
            roughness = 1f,
            layer = "tree",
        )
        sphere(
            "$id-foliage-mid",
            Vec3(feet.x, feet.y + 5.7f * scale, feet.z),
            Vec3(2.4f * scale, 2.5f * scale, 2.4f * scale),
            PINE_MID,
            roughness = 1f,
            layer = "tree",
        )
        sphere(
            "$id-foliage-top",
            Vec3(feet.x, feet.y + 7.1f * scale, feet.z),
            Vec3(1.45f * scale, 2.0f * scale, 1.45f * scale),
            PINE_LIGHT,
            roughness = 1f,
            layer = "tree",
        )
    }

    private fun addTorch(id: String, pos: Vec3, facingX: Float) {
        val dx = when {
            facingX > 0f -> 0.22f
            facingX < 0f -> -0.22f
            else -> 0f
        }
        box(
            "$id-bracket",
            Vec3(pos.x + dx, pos.y, pos.z),
            Vec3(0.18f, 0.8f, 0.24f),
            IRON_DARK,
            metallic = 0.5f,
            layer = "torch",
        )
        box(
            "$id-cup",
            Vec3(pos.x + dx * 2.2f, pos.y + 0.25f, pos.z),
            Vec3(0.32f, 0.22f, 0.32f),
            IRON_DARK,
            metallic = 0.5f,
            layer = "torch",
        )
        sphere(
            "$id-flame",
            Vec3(pos.x + dx * 2.6f, pos.y + 0.58f, pos.z),
            Vec3(0.34f, 0.55f, 0.34f),
            FIRE_ORANGE,
            emissive = FIRE_ORANGE,
            roughness = 0.4f,
            layer = "torch",
        )
        sphere(
            "$id-core",
            Vec3(pos.x + dx * 2.6f, pos.y + 0.48f, pos.z),
            Vec3(0.18f, 0.3f, 0.18f),
            FIRE_YELLOW,
            emissive = FIRE_YELLOW,
            roughness = 0.3f,
            layer = "torch",
        )
    }

    private fun addBrazier(id: String, feet: Vec3, scale: Float) {
        box(
            "$id-base",
            Vec3(feet.x, feet.y + 0.55f * scale, feet.z),
            Vec3(0.95f * scale, 1.1f * scale, 0.95f * scale),
            KEEP_STONE_DARK,
            collide = false,
            layer = "brazier",
        )
        box(
            "$id-bowl",
            Vec3(feet.x, feet.y + 1.22f * scale, feet.z),
            Vec3(1.3f * scale, 0.28f * scale, 1.3f * scale),
            IRON_DARK,
            metallic = 0.5f,
            roughness = 0.55f,
            layer = "brazier",
        )
        sphere(
            "$id-flame",
            Vec3(feet.x, feet.y + 1.72f * scale, feet.z),
            Vec3(0.75f * scale, 1.1f * scale, 0.75f * scale),
            FIRE_ORANGE,
            emissive = FIRE_ORANGE,
            roughness = 0.4f,
            layer = "brazier",
        )
        sphere(
            "$id-core",
            Vec3(feet.x, feet.y + 1.55f * scale, feet.z),
            Vec3(0.38f * scale, 0.55f * scale, 0.38f * scale),
            FIRE_YELLOW,
            emissive = FIRE_YELLOW,
            roughness = 0.3f,
            layer = "brazier",
        )
    }

    private fun addWaysideLantern(id: String, feet: Vec3) {
        box(
            "$id-pillar",
            Vec3(feet.x, 1.1f, feet.z),
            Vec3(0.55f, 2.2f, 0.55f),
            CARVED_STONE,
            collide = true,
            layer = "lantern",
        )
        box(
            "$id-cap",
            Vec3(feet.x, 2.28f, feet.z),
            Vec3(0.78f, 0.2f, 0.78f),
            CARVED_STONE,
            layer = "lantern",
        )
        box(
            "$id-cage",
            Vec3(feet.x, 2.62f, feet.z),
            Vec3(0.42f, 0.56f, 0.42f),
            IRON_DARK,
            metallic = 0.4f,
            layer = "lantern",
        )
        sphere(
            "$id-light",
            Vec3(feet.x, 2.62f, feet.z),
            Vec3(0.34f, 0.4f, 0.34f),
            LANTERN_GLOW,
            emissive = LANTERN_GLOW,
            roughness = 0.3f,
            layer = "lantern",
        )
        box(
            "$id-roof",
            Vec3(feet.x, 2.96f, feet.z),
            Vec3(0.66f, 0.14f, 0.66f),
            SLATE,
            layer = "lantern",
        )
    }

    private fun box(
        id: String,
        center: Vec3,
        size: Vec3,
        color: RenderColor,
        rotationX: Float = 0f,
        rotationY: Float = 0f,
        rotationZ: Float = 0f,
        metallic: Float = 0f,
        roughness: Float = 0.85f,
        emissive: RenderColor? = null,
        collide: Boolean = false,
        layer: String? = null,
    ) {
        entities += RenderEntity(
            id = id,
            mesh = RenderMeshKind.BOX,
            position = center.toRender(),
            rotation = RenderVector3(rotationX.toDouble(), rotationY.toDouble(), rotationZ.toDouble()),
            scale = size.toRender(),
            baseColor = color,
            metallic = metallic,
            roughness = roughness,
            emissive = emissive,
            layer = layer,
        )
        if (collide) {
            physics.createBody(
                JoltBodyDef(
                    shape = JoltShape.Box(Vec3(size.x * 0.5f, size.y * 0.5f, size.z * 0.5f)),
                    type = JoltBodyType.STATIC,
                    transform = PhysicsTransform3(center),
                ),
            )
        }
    }

    private fun sphere(
        id: String,
        center: Vec3,
        diameter: Vec3,
        color: RenderColor,
        metallic: Float = 0f,
        roughness: Float = 0.75f,
        emissive: RenderColor? = null,
        layer: String? = null,
    ) {
        entities += RenderEntity(
            id = id,
            mesh = RenderMeshKind.SPHERE,
            position = center.toRender(),
            scale = diameter.toRender(),
            baseColor = color,
            metallic = metallic,
            roughness = roughness,
            emissive = emissive,
            layer = layer,
        )
    }

    private fun capsule(
        id: String,
        center: Vec3,
        diameterX: Float,
        height: Float,
        diameterZ: Float,
        color: RenderColor,
        metallic: Float = 0f,
        roughness: Float = 0.85f,
        layer: String? = null,
    ) {
        entities += RenderEntity(
            id = id,
            mesh = RenderMeshKind.CAPSULE,
            position = center.toRender(),
            scale = Vec3(diameterX, height, diameterZ).toRender(),
            baseColor = color,
            metallic = metallic,
            roughness = roughness,
            layer = layer,
        )
    }

    private fun Vec3.toRender(): RenderVector3 = RenderVector3(x.toDouble(), y.toDouble(), z.toDouble())

    companion object {
        private fun rgb(hex: Int): RenderColor = RenderColor(
            r = ((hex shr 16) and 0xFF) / 255f,
            g = ((hex shr 8) and 0xFF) / 255f,
            b = (hex and 0xFF) / 255f,
        )

        val GRASS = rgb(0x506E42)
        val GRASS_DARK = rgb(0x3D5937)
        val HILL_GREEN = rgb(0x56774A)
        val HILL_DARK = rgb(0x486840)
        val HILL_LIGHT = rgb(0x638452)
        val MOUNTAIN_NEAR = rgb(0x5B6C70)
        val MOUNTAIN_FAR = rgb(0x6F808C)
        val ROAD_A = rgb(0x9C8765)
        val ROAD_B = rgb(0x917C5B)
        val ROAD_STONE = rgb(0x81725E)
        val KEEP_FLOOR = rgb(0x56534F)
        val KEEP_STONE = rgb(0x77716A)
        val KEEP_STONE_DARK = rgb(0x5F5A55)
        val KEEP_STONE_LIGHT = rgb(0x8E877D)
        val RUNNER_RED = rgb(0x74352E)
        val CINDER_BANNER = rgb(0x3B3335)
        val CINDER_GOLD = rgb(0xB78A3C)
        val WOOD = rgb(0x7A5636)
        val WOOD_LIGHT = rgb(0x987148)
        val WOOD_DARK = rgb(0x4E3522)
        val IRON_DARK = rgb(0x33363A)
        val STRAW = rgb(0xB39B62)
        val FIRE_ORANGE = rgb(0xFF7A2A)
        val FIRE_YELLOW = rgb(0xFFD36B)
        val LANTERN_GLOW = rgb(0xFFC96B)
        val PINE_DARK = rgb(0x2F513A)
        val PINE_MID = rgb(0x3A6042)
        val PINE_LIGHT = rgb(0x47704B)
        val BUSH_DARK = rgb(0x3F5F3C)
        val BUSH_LIGHT = rgb(0x59794A)
        val ROCK = rgb(0x777A78)
        val ROCK_LIGHT = rgb(0x8B8E88)
        val RUIN_STONE = rgb(0x7D7D6F)
        val CARVED_STONE = rgb(0x8C887C)

        val CITY_STONE = rgb(0xB6AD98)
        val CITY_STONE_DARK = rgb(0x898173)
        val CITY_STONE_LIGHT = rgb(0xCFC6B0)
        val WALL_CREAM = rgb(0xC6B99D)
        val WALL_STONE = rgb(0xA9A08E)
        val WALL_TAN = rgb(0xB8A281)
        val SLATE = rgb(0x3D5263)
        val SLATE_LIGHT = rgb(0x4C667A)
        val CITY_CRIMSON = rgb(0x8F2E2B)
        val CITY_GOLD = rgb(0xD4AE55)
        val CITY_GOLD_DARK = rgb(0xB68C3B)
        val CITY_BLUE = rgb(0x2E4E70)
        val GUARD_STEEL = rgb(0x8C98A3)
        val GUARD_SKIN = rgb(0xC9A58A)
        val COBBLE = rgb(0x8B887F)
        val COBBLE_LIGHT = rgb(0x9F9A8D)
        val WINDOW_GLOW = rgb(0xE8B96B)
        val WELL_WATER = rgb(0x3B6B7C)
        val ROPE = rgb(0xA28A5C)
        val PRODUCE = rgb(0x9E5638)
    }
}
