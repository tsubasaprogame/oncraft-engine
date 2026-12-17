package org.oncraft.render.schema.v2

import com.google.protobuf.util.JsonFormat
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Parses the real v1 snapshot fixture through the generated v2 Kotlin/Java
 * protobuf types, then re-parses the emitted proto JSON.
 *
 * This module is standalone: it is not part of settings.gradle.kts and is not
 * wired into :render-api or :render-bridge.
 */
class SnapshotV1RoundTripTest {

    private fun fixture(name: String = "snapshot-v1.json"): String {
        var dir: Path? = Path.of("").toAbsolutePath()
        while (dir != null) {
            val candidate = dir.resolve("render-client-rs/fixtures/$name")
            if (Files.exists(candidate)) return Files.readString(candidate)
            dir = dir.parent
        }
        error("$name not found; run from the repository")
    }

    @Test
    fun `v1 snapshot parses with generated types`() {
        val builder = RenderSnapshot.newBuilder()
        JsonFormat.parser().ignoringUnknownFields().merge(fixture(), builder)
        val snapshot = builder.build()

        assertEquals(1, snapshot.schemaVersion)
        assertEquals(1, schemaVersionOrDefault(snapshot.schemaVersion))
        assertEquals(2, schemaVersionOrDefault(0))
        assertEquals(1L, snapshot.sequence)
        assertEquals(0L, snapshot.tick)
        assertEquals("sol", snapshot.systemId)
        assertEquals(RenderWorldPhase.PLANNING, snapshot.worldPhase)
        assertTrue(snapshot.hasType())
        assertEquals(RenderMessageType.SNAPSHOT, snapshot.messageType())

        assertEquals(1, snapshot.shipsCount)
        val ship = snapshot.getShips(0)
        assertEquals("219bcf81-0113-4b73-9ffd-52d1bf36eecc", ship.id)
        assertTrue(ship.player)
        assertEquals(0.0f, ship.position.x)
        assertEquals(0.0f, ship.position.y)
        assertEquals(0.0, ship.heading)
        assertEquals(0.0, ship.speed)
        assertEquals(200, ship.hullHp)
        assertEquals(200, ship.maxHullHp)
        assertEquals(100, ship.shieldHp)
        assertEquals(100, ship.maxShieldHp)
        assertEquals("starter_ship", ship.modelId)
        assertEquals(11, ship.modulesCount)
        assertEquals("laser_mk1", ship.getModules(0).moduleId)
        assertEquals(100, ship.getModules(0).energyAllocation)
        assertEquals(4, ship.weaponsCount)
        assertEquals("EXPLOSIVE", ship.getWeapons(2).damageType)
        assertEquals(10, ship.shieldReductionPercent)
        assertFalse(ship.hasAutopilotTarget())

        assertEquals(11, snapshot.bodiesCount)
        assertEquals("earth", snapshot.getBodies(0).id)
        assertEquals(RenderBody.Kind.PLANET, snapshot.getBodies(0).kind)
        assertEquals(RenderBody.Kind.MOON, snapshot.getBodies(1).kind)
        assertFalse(snapshot.getBodies(0).hasOrbitRadius())

        assertFalse(snapshot.hasCombat())
        assertFalse(snapshot.hasStar())
        assertEquals(3, snapshot.jumpPointsCount)
        assertEquals("alpha_centauri", snapshot.getJumpPoints(0).targetSystemId)

        assertEquals(RenderLocation.Kind.SPACE, snapshot.location.kind)
        assertEquals("sol", snapshot.location.systemId)
        assertFalse(snapshot.location.hasPlanetId())
        assertEquals(0, snapshot.location.facilitiesCount)
        assertFalse(snapshot.location.hasPendingLanding())

        val interaction = snapshot.interaction
        assertEquals(1000L, interaction.credits)
        assertTrue(interaction.hasPlayer())
        assertEquals("local_player", interaction.player.playerId)
        assertEquals("Ranger", interaction.player.name)
        assertEquals(-1, interaction.player.reputationMap["traders"])
        assertEquals(1, interaction.activitiesCount)
        val activity = interaction.getActivities(0)
        assertEquals("mechanics_showcase", activity.activityId)
        assertEquals(RenderActivityStatus.ACTIVE, activity.status)
        assertEquals("patrol_sync", activity.currentStepId)
        assertEquals(300L, activity.reward.credits)
        assertFalse(interaction.hasMarket())
        assertFalse(interaction.hasFuel())
        assertFalse(interaction.hasCargo())
    }

    @Test
    fun `v1 snapshot round-trips through proto JSON`() {
        val builder = RenderSnapshot.newBuilder()
        JsonFormat.parser().ignoringUnknownFields().merge(fixture(), builder)
        val snapshot = builder.build()

        val printed = JsonFormat.printer().print(snapshot)
        val reparsed = RenderSnapshot.newBuilder()
            .also { JsonFormat.parser().ignoringUnknownFields().merge(printed, it) }
            .build()

        assertEquals(snapshot.schemaVersion, reparsed.schemaVersion)
        assertEquals(snapshot.sequence, reparsed.sequence)
        assertEquals(snapshot.tick, reparsed.tick)
        assertEquals(snapshot.shipsCount, reparsed.shipsCount)
        assertEquals(snapshot.bodiesCount, reparsed.bodiesCount)
        assertEquals(snapshot.jumpPointsCount, reparsed.jumpPointsCount)
        assertEquals(
            snapshot.interaction.player.reputationMap,
            reparsed.interaction.player.reputationMap,
        )
        assertEquals(RenderMessageType.SNAPSHOT, reparsed.type)
    }

    @Test
    fun `skinned bar and capsule parse with generated types`() {
        val snapshot = RenderSnapshot.newBuilder()
            .also { JsonFormat.parser().ignoringUnknownFields().merge(fixture("skinned-snapshot-v1.json"), it) }
            .build()

        assertEquals(2, snapshot.skinnedEntitiesCount)
        val bar = snapshot.getSkinnedEntities(0)
        assertEquals("skinned-bar", bar.id)
        assertEquals(RenderSkinnedMeshKind.BAR, bar.mesh)
        assertEquals(32, bar.paletteCount)
        assertEquals(0.25, bar.rotation.y)
        assertEquals(0.15f, bar.metallic)

        val capsule = snapshot.getSkinnedEntities(1)
        assertEquals("skinned-capsule", capsule.id)
        assertEquals(RenderSkinnedMeshKind.CAPSULE, capsule.mesh)
        assertEquals(32, capsule.paletteCount)
        assertEquals(0.5, capsule.paletteList[29])
        assertEquals(0.35f, capsule.metallic)
        assertEquals(0.25f, capsule.roughness)
        assertEquals(0.15f, capsule.baseColor.r)
        assertEquals(1.0f, capsule.baseColor.a)

        val printed = JsonFormat.printer().print(snapshot)
        val reparsed = RenderSnapshot.newBuilder()
            .also { JsonFormat.parser().ignoringUnknownFields().merge(printed, it) }
            .build()
        assertEquals(snapshot.skinnedEntitiesList, reparsed.skinnedEntitiesList)
    }

    @Test
    fun `model instances parse and round trip with generated types`() {
        val snapshot = RenderSnapshot.newBuilder()
            .also { JsonFormat.parser().ignoringUnknownFields().merge(fixture("model-instances-snapshot-v1.json"), it) }
            .build()

        assertEquals(3, snapshot.modelInstancesCount)
        val first = snapshot.getModelInstances(0)
        assertEquals("ship-a", first.id)
        assertEquals("ship", first.modelId)
        assertEquals(-3.0, first.position.x)
        assertEquals(0.35, first.rotation.y)
        assertEquals(1.0, first.scale.x)
        assertEquals(0.8f, first.tint.r)
        assertEquals("ships", first.layer)
        assertFalse(first.hasEmissive())

        val second = snapshot.getModelInstances(1)
        assertFalse(second.hasTint())
        assertEquals(0.2f, second.emissive.g)

        val station = snapshot.getModelInstances(2)
        assertEquals("station", station.modelId)
        assertEquals(2.0, station.scale.x)
        assertEquals("stations", station.layer)

        val printed = JsonFormat.printer().print(snapshot)
        val reparsed = RenderSnapshot.newBuilder()
            .also { JsonFormat.parser().ignoringUnknownFields().merge(printed, it) }
            .build()
        assertEquals(snapshot.modelInstancesList, reparsed.modelInstancesList)
    }

    @Test
    fun `model instance animation and attachments parse with generated types`() {
        val snapshot = RenderSnapshot.newBuilder()
            .also { JsonFormat.parser().ignoringUnknownFields().merge(fixture("model-animation-snapshot-v1.json"), it) }
            .build()

        assertEquals(3, snapshot.modelInstancesCount)
        val animated = snapshot.getModelInstances(0)
        assertEquals("idle", animated.clip)
        assertEquals(0.25, animated.clipTime)
        assertEquals("wave", animated.nextClip)
        assertEquals(0.1, animated.nextClipTime)
        assertEquals(0.4, animated.blendWeight)
        assertEquals(1, animated.attachmentsCount)
        val torch = animated.getAttachments(0)
        assertEquals("hand_r", torch.bone)
        assertEquals("torch", torch.modelId)
        assertEquals(0.1, torch.position.x)
        assertEquals(0.5, torch.rotation.y)
        assertEquals(1.0, torch.scale.x)
        assertEquals("glow", torch.clip)
        assertEquals(0.5, torch.clipTime)
        assertEquals("flare", torch.nextClip)
        assertEquals(0.05, torch.nextClipTime)
        assertEquals(0.25, torch.blendWeight)

        val shield = snapshot.getModelInstances(1).getAttachments(0)
        assertEquals("hand_l", shield.bone)
        assertFalse(shield.hasClip())
        assertFalse(shield.hasClipTime())
        assertFalse(snapshot.getModelInstances(2).hasClip())
        assertEquals(0, snapshot.getModelInstances(2).attachmentsCount)

        val printed = JsonFormat.printer().print(snapshot)
        val reparsed = RenderSnapshot.newBuilder()
            .also { JsonFormat.parser().ignoringUnknownFields().merge(printed, it) }
            .build()
        assertEquals(snapshot.modelInstancesList, reparsed.modelInstancesList)
    }

    @Test
    fun `unknown json fields are ignored like v1`() {
        val withFutureField = fixture().replaceFirst("{", """{"futureField":123,""")
        val snapshot = RenderSnapshot.newBuilder()
            .also { JsonFormat.parser().ignoringUnknownFields().merge(withFutureField, it) }
            .build()
        assertEquals(1, snapshot.schemaVersion)
        assertEquals(1, snapshot.shipsCount)
    }

    @Test
    fun `delta command ack and error shapes match v1`() {
        val delta = RenderSnapshotDelta.newBuilder()
            .also {
                JsonFormat.parser().ignoringUnknownFields().merge(
                    """
                    {
                      "schemaVersion": 2,
                      "sequence": 5,
                      "baseSequence": 4,
                      "tick": 10,
                      "ships": [{"id": "s1", "hullHp": 50, "clearsAutopilot": true}],
                      "removedShipIds": ["gone"],
                      "clearsCombat": true,
                      "type": "SNAPSHOT_DELTA"
                    }
                    """.trimIndent(),
                    it,
                )
            }
            .build()
        assertEquals(4L, delta.baseSequence)
        assertEquals(1, delta.shipsCount)
        assertEquals(50, delta.getShips(0).hullHp)
        assertTrue(delta.getShips(0).hasHullHp())
        assertFalse(delta.getShips(0).hasPosition())
        assertTrue(delta.getShips(0).clearsAutopilot)
        assertEquals(listOf("gone"), delta.removedShipIdsList)
        assertTrue(delta.clearsCombat)
        assertEquals(RenderMessageType.SNAPSHOT_DELTA, delta.messageType())

        val command = RenderCommand.newBuilder()
            .also {
                JsonFormat.parser().ignoringUnknownFields().merge(
                    """
                    {"schemaVersion":2,"commandId":"c1","kind":"SET_AUTOPILOT",
                     "x":10,"y":20,"targetId":"t1","type":"COMMAND"}
                    """.trimIndent(),
                    it,
                )
            }
            .build()
        assertEquals(RenderCommandKind.SET_AUTOPILOT, command.kind)
        assertTrue(command.hasX())
        assertEquals(10, command.x)
        assertEquals("t1", command.targetId)
        assertEquals(RenderMessageType.COMMAND, command.messageType())

        val ack = CommandAck.newBuilder()
            .also {
                JsonFormat.parser().ignoringUnknownFields().merge(
                    """{"schemaVersion":2,"commandId":"c1","accepted":true,"type":"COMMAND_ACK"}""",
                    it,
                )
            }
            .build()
        assertTrue(ack.accepted)
        assertEquals(RenderMessageType.COMMAND_ACK, ack.messageType())

        val error = RenderProtocolError.newBuilder()
            .also {
                JsonFormat.parser().ignoringUnknownFields().merge(
                    """{"schemaVersion":2,"code":"INCOMPATIBLE_SCHEMA","message":"bad","type":"PROTOCOL_ERROR"}""",
                    it,
                )
            }
            .build()
        assertEquals("INCOMPATIBLE_SCHEMA", error.code)
        assertEquals(RenderMessageType.PROTOCOL_ERROR, error.messageType())
    }

    @Test
    fun `generated kotlin dsl builds a point`() {
        val p = renderPoint {
            x = 1.5f
            y = -2.5f
        }
        assertEquals(1.5f, p.x)
        assertEquals(-2.5f, p.y)
    }

    @Test
    fun `optional enabled preserves the v1 true default`() {
        val withoutField = RenderChoice.newBuilder()
            .also { JsonFormat.parser().merge("""{"id":"a","text":"b"}""", it) }
            .build()
        assertFalse(withoutField.hasEnabled())
        assertTrue(withoutField.enabledOrDefault())

        val explicitFalse = RenderChoice.newBuilder()
            .also { JsonFormat.parser().merge("""{"id":"a","text":"b","enabled":false}""", it) }
            .build()
        assertTrue(explicitFalse.hasEnabled())
        assertFalse(explicitFalse.enabledOrDefault())
    }
}
