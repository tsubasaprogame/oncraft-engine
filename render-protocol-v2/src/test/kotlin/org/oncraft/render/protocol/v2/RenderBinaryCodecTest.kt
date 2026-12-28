package org.oncraft.render.protocol.v2

import org.junit.jupiter.api.Test
import org.oncraft.render.api.CommandAck
import org.oncraft.render.api.RenderChoice
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderCommandKind
import org.oncraft.render.api.RenderColor
import org.oncraft.render.api.RenderJson
import org.oncraft.render.api.RenderOrigin
import org.oncraft.render.api.RenderParticleEmitter
import org.oncraft.render.api.RenderProtocolError
import org.oncraft.render.api.RenderSkinnedMeshKind
import org.oncraft.render.api.RenderVector3
import org.oncraft.render.api.RenderSnapshot
import org.oncraft.render.api.RenderSnapshotDelta
import org.oncraft.render.api.RenderShipDelta
import org.oncraft.render.api.RenderWorldPhase
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RenderBinaryCodecTest {
    private val fixtures: Path = Path.of(
        System.getProperty("oncraft.projectRoot") ?: ".",
        "render-client-rs",
        "fixtures",
    )

    private fun fixture(name: String): String =
        Files.readString(fixtures.resolve(name)).trimEnd('\r', '\n')

    private fun snapshot(): RenderSnapshot =
        assertIs<RenderSnapshot>(RenderJson.decodeServerMessage(fixture("snapshot-v1.json")))

    private fun skinnedSnapshot(): RenderSnapshot =
        assertIs<RenderSnapshot>(RenderJson.decodeServerMessage(fixture("skinned-snapshot-v1.json")))

    private fun modelInstanceSnapshot(): RenderSnapshot =
        assertIs<RenderSnapshot>(RenderJson.decodeServerMessage(fixture("model-instances-snapshot-v1.json")))

    private fun modelAnimationSnapshot(): RenderSnapshot =
        assertIs<RenderSnapshot>(RenderJson.decodeServerMessage(fixture("model-animation-snapshot-v1.json")))

    private fun roundTrip(snapshot: RenderSnapshot): RenderSnapshot {
        val frame = RenderBinaryFrame.encode(RenderBinaryCodec.snapshotEnvelope(snapshot).toByteArray())
        val envelope = RenderBinaryCodec.decodeEnvelopeFrame(frame)
        return assertIs<RenderSnapshot>(RenderBinaryCodec.decodeServerMessage(envelope))
    }

    @Test
    fun `snapshot round trips through the real v1 fixture`() {
        val original = snapshot()

        val decoded = roundTrip(original)

        assertEquals(original.sequence, decoded.sequence)
        assertEquals(original.tick, decoded.tick)
        assertEquals(original.systemId, decoded.systemId)
        assertEquals(original.worldPhase, decoded.worldPhase)
        assertEquals(original.ships.map { it.id }, decoded.ships.map { it.id })
        assertEquals(original.bodies.map { it.id }, decoded.bodies.map { it.id })
        assertEquals(original.jumpPoints.map { it.id }, decoded.jumpPoints.map { it.id })
        assertEquals(original.interaction?.player?.reputation, decoded.interaction?.player?.reputation)
        assertEquals(original.interaction?.credits, decoded.interaction?.credits)
        assertEquals(original.interaction?.activities?.map { it.activityId }, decoded.interaction?.activities?.map { it.activityId })
        assertEquals(RenderWorldPhase.PLANNING, decoded.worldPhase)
        // Writers keep the v1 DTO value; the envelope carries schema 2.
        assertEquals(1, decoded.schemaVersion)
        assertEquals(original.type, decoded.type)
        assertNull(decoded.renderOrigin)
        assertNull(decoded.spaceUnit)
    }

    @Test
    fun `snapshot render origin and space unit survive binary transport`() {
        val original = snapshot().copy(
            renderOrigin = RenderOrigin(1024.0, -512.0, 0.125),
            spaceUnit = 1000.0,
        )

        val decoded = roundTrip(original)

        assertEquals(original.renderOrigin, decoded.renderOrigin)
        assertEquals(1024.0, decoded.renderOrigin!!.x)
        assertEquals(-512.0, decoded.renderOrigin!!.y)
        assertEquals(0.125, decoded.renderOrigin!!.z)
        assertEquals(1000.0, decoded.spaceUnit)
    }

    @Test
    fun `delta round trips and keeps optional presence`() {
        val delta = RenderSnapshotDelta(
            sequence = 7,
            baseSequence = 6,
            tick = 70,
            ships = listOf(
                RenderShipDelta(
                    id = "player",
                    position = org.oncraft.render.api.RenderPoint(12f, 34f),
                    hullHp = 90,
                    clearsAutopilot = true,
                ),
            ),
            removedShipIds = listOf("gone"),
            clearsCombat = true,
        )

        val frame = RenderBinaryFrame.encode(RenderBinaryCodec.deltaEnvelope(delta).toByteArray())
        val decoded = assertIs<RenderSnapshotDelta>(
            RenderBinaryCodec.decodeServerMessage(RenderBinaryCodec.decodeEnvelopeFrame(frame)),
        )

        assertEquals(7, decoded.sequence)
        assertEquals(6, decoded.baseSequence)
        assertEquals(70, decoded.tick)
        assertEquals("player", decoded.ships.single().id)
        assertEquals(90, decoded.ships.single().hullHp)
        assertNull(decoded.ships.single().shieldHp)
        assertTrue(decoded.ships.single().clearsAutopilot)
        assertEquals(listOf("gone"), decoded.removedShipIds)
        assertTrue(decoded.clearsCombat)
        assertEquals(org.oncraft.render.api.RenderMessageType.SNAPSHOT_DELTA, decoded.type)
    }

    @Test
    fun `command round trips`() {
        val command = assertIs<RenderCommand>(
            runCatching { RenderJson.decodeCommand(fixture("command-v1.json")) }.getOrThrow(),
        )

        val frame = RenderBinaryFrame.encode(RenderBinaryCodec.commandEnvelope(command).toByteArray())
        val decoded = RenderBinaryCodec.decodeCommand(RenderBinaryCodec.decodeEnvelopeFrame(frame))

        assertEquals(command, decoded)
        assertEquals(RenderCommandKind.SET_AUTOPILOT, decoded.kind)
        assertEquals(10, decoded.x)
        assertEquals(10, decoded.y)
    }

    @Test
    fun `ack round trips`() {
        val ack = assertIs<CommandAck>(
            RenderJson.decodeServerMessage(fixture("command-ack-v1.json")),
        )

        val frame = RenderBinaryFrame.encode(RenderBinaryCodec.ackEnvelope(ack).toByteArray())
        val decoded = assertIs<CommandAck>(
            RenderBinaryCodec.decodeServerMessage(RenderBinaryCodec.decodeEnvelopeFrame(frame)),
        )

        assertEquals("fixture-set-autopilot-1", decoded.commandId)
        assertTrue(decoded.accepted)
        assertNull(decoded.code)
        assertEquals(org.oncraft.render.api.RenderMessageType.COMMAND_ACK, decoded.type)
    }

    @Test
    fun `protocol error round trips`() {
        val error = assertIs<RenderProtocolError>(
            RenderJson.decodeServerMessage(fixture("protocol-error-v1.json")),
        )

        val frame = RenderBinaryFrame.encode(RenderBinaryCodec.errorEnvelope(error).toByteArray())
        val decoded = assertIs<RenderProtocolError>(
            RenderBinaryCodec.decodeServerMessage(RenderBinaryCodec.decodeEnvelopeFrame(frame)),
        )

        assertEquals("INVALID_MESSAGE", decoded.code)
        assertEquals(error.message, decoded.message)
        assertEquals(org.oncraft.render.api.RenderMessageType.PROTOCOL_ERROR, decoded.type)
    }

    @Test
    fun `hello round trips`() {
        val hello = RenderHello(
            protocolVersion = 2,
            capabilities = listOf("binary", "snapshot-delta"),
            client = "oncraft-native/test",
        )

        val frame = RenderBinaryFrame.encode(RenderBinaryCodec.helloEnvelope(hello).toByteArray())
        val decoded = RenderBinaryCodec.decodeHello(RenderBinaryCodec.decodeEnvelopeFrame(frame))

        assertEquals(hello, decoded)
    }

    @Test
    fun `decoding ignores unknown json fields and applies v1 defaults`() {
        // Unknown fields, absent schemaVersion, absent RenderChoice.enabled and
        // an unknown message-level field all come through the proto JSON layer.
        val json = """
            {
              "sequence": 3,
              "tick": 4,
              "systemId": "sol",
              "worldPhase": "PLANNING",
              "ships": [],
              "bodies": [],
              "futureField": {"nested": true},
              "interaction": {
                "credits": 0,
                "dialogue": {
                  "sessionId": "s",
                  "dialogueId": "d",
                  "npcId": "n",
                  "title": "t",
                  "speaker": "sp",
                  "body": "b",
                  "choices": [{"id": "ok", "text": "yes"}]
                }
              }
            }
        """.trimIndent()
        val builder = org.oncraft.render.schema.v2.RenderSnapshot.newBuilder()
        com.google.protobuf.util.JsonFormat.parser()
            .ignoringUnknownFields()
            .merge(json, builder)
        val envelope = org.oncraft.render.schema.v2.RenderEnvelope.newBuilder()
            .setSnapshot(builder)
            .build()

        val decoded = assertIs<RenderSnapshot>(RenderBinaryCodec.decodeServerMessage(envelope))

        assertEquals(2, decoded.schemaVersion, "absent schemaVersion must decode as 2")
        val choice: RenderChoice = decoded.interaction!!.dialogue!!.choices.single()
        assertEquals(true, choice.enabled, "v1 RenderChoice.enabled defaults to true")
        assertEquals(org.oncraft.render.api.RenderMessageType.SNAPSHOT, decoded.type)
    }

    @Test
    fun `envelope without a message is rejected`() {
        val empty = org.oncraft.render.schema.v2.RenderEnvelope.newBuilder()
            .setSchemaVersion(2)
            .build()

        assertFailsWith<RenderCodecException> {
            RenderBinaryCodec.decodeServerMessage(empty)
        }
        assertFailsWith<RenderCodecException> {
            RenderBinaryCodec.decodeCommand(empty)
        }
        assertFailsWith<RenderCodecException> {
            RenderBinaryCodec.decodeHello(empty)
        }
    }

    @Test
    fun `wrong envelope variant is rejected`() {
        val hello = RenderBinaryCodec.helloEnvelope(RenderHello())
        assertFailsWith<RenderCodecException> { RenderBinaryCodec.decodeCommand(hello) }
        val command = RenderBinaryCodec.commandEnvelope(
            RenderCommand(commandId = "c", kind = RenderCommandKind.START_TURN),
        )
        assertFailsWith<RenderCodecException> { RenderBinaryCodec.decodeServerMessage(command) }
        assertFailsWith<RenderCodecException> { RenderBinaryCodec.decodeHello(command) }
    }

    @Test
    fun `invalid protobuf payload is rejected`() {
        assertFailsWith<RenderCodecException> {
            RenderBinaryCodec.decodeEnvelope(byteArrayOf(0x7F, 0x7F, 0x7F))
        }
    }

    @Test
    fun `golden cross-language fixture is deterministic`() {
        // Include the additive v1 floating-origin fields so the cross-language
        // fixture guards them too.
        val original = snapshot().copy(
            renderOrigin = RenderOrigin(1024.0, -512.0, 0.125),
            spaceUnit = 1000.0,
        )
        val envelope = RenderBinaryCodec.snapshotEnvelope(original)
        val frame = RenderBinaryFrame.encode(envelope.toByteArray())
        val canonicalJson = RenderBinaryCodec.canonicalEnvelopeJson(envelope) + "\n"

        val binPath = fixtures.resolve("envelope-v2.bin")
        val jsonPath = fixtures.resolve("envelope-v2.json")
        if (System.getProperty("oncraft.writeFixtures") == "true") {
            Files.write(binPath, frame)
            Files.writeString(jsonPath, canonicalJson)
        }

        assertTrue(Files.exists(binPath), "missing $binPath; run with -Doncraft.writeFixtures=true")
        assertTrue(Files.exists(jsonPath), "missing $jsonPath; run with -Doncraft.writeFixtures=true")
        assertEquals(frame.toList(), Files.readAllBytes(binPath).toList())
        // Git may check the text fixture out with CRLF on Windows; the canonical
        // envelope JSON is LF-only, so compare normalized line endings.
        assertEquals(canonicalJson, Files.readString(jsonPath).replace("\r\n", "\n"))

        val decoded = assertIs<RenderSnapshot>(
            RenderBinaryCodec.decodeServerMessage(
                RenderBinaryCodec.decodeEnvelopeFrame(Files.readAllBytes(binPath)),
            ),
        )
        assertEquals("sol", decoded.systemId)
        assertEquals(11, decoded.bodies.size)
        assertEquals(200, decoded.ships.single().maxHullHp)
        assertEquals(RenderOrigin(1024.0, -512.0, 0.125), decoded.renderOrigin)
        assertEquals(1000.0, decoded.spaceUnit)
    }

    @Test
    fun `skinned bar and capsule entities round trip through binary v2`() {
        val original = skinnedSnapshot()

        val decoded = roundTrip(original)

        assertEquals(original.skinnedEntities, decoded.skinnedEntities)
        assertEquals(
            listOf(RenderSkinnedMeshKind.BAR, RenderSkinnedMeshKind.CAPSULE),
            decoded.skinnedEntities.map { it.mesh },
        )
        val capsule = decoded.skinnedEntities[1]
        assertEquals("skinned-capsule", capsule.id)
        assertEquals(32, capsule.palette.size)
        assertEquals(2, capsule.palette.size / 16)
        assertEquals(-0.4, capsule.rotation.y)
        assertEquals(0.35f, capsule.metallic)
        assertEquals(0.25f, capsule.roughness)
        assertEquals(0.5, capsule.palette[29])
    }

    @Test
    fun `model instances round trip through binary v2`() {
        val original = modelInstanceSnapshot()
        assertEquals(3, original.modelInstances.size)

        val decoded = roundTrip(original)

        assertEquals(original.modelInstances, decoded.modelInstances)
        assertEquals("ship", decoded.modelInstances[0].modelId)
        assertEquals("station", decoded.modelInstances[2].modelId)
        assertEquals("ships", decoded.modelInstances[0].layer)
        assertEquals(0.8f, decoded.modelInstances[0].tint?.r)
        assertEquals(0.2f, decoded.modelInstances[1].emissive?.g)
        assertEquals(2.0, decoded.modelInstances[2].scale.x)
    }

    @Test
    fun `model instance animation and attachments round trip through binary v2`() {
        val original = modelAnimationSnapshot()
        assertEquals(3, original.modelInstances.size)

        val decoded = roundTrip(original)

        assertEquals(original.modelInstances, decoded.modelInstances)
        val animated = decoded.modelInstances[0]
        assertEquals("idle", animated.clip)
        assertEquals(0.25, animated.clipTime)
        assertEquals("wave", animated.nextClip)
        assertEquals(0.1, animated.nextClipTime)
        assertEquals(0.4, animated.blendWeight)
        val torch = animated.attachments.single()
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

        val shield = decoded.modelInstances[1].attachments.single()
        assertEquals("hand_l", shield.bone)
        assertEquals("shield", shield.modelId)
        assertNull(shield.clip)
        assertNull(shield.clipTime)
        assertNull(decoded.modelInstances[2].clip)
        assertTrue(decoded.modelInstances[2].attachments.isEmpty())
        assertNull(decoded.modelInstances[1].nextClip)
    }

    @Test
    fun `particle emitters round trip through binary v2`() {
        val original = snapshot().copy(
            particleEmitters = listOf(
                RenderParticleEmitter(
                    id = "engine",
                    presetId = "thruster",
                    seed = -9_007_199_254_740_991L,
                    ageSeconds = 12.5,
                    position = RenderVector3(16_000.5, 2.0, -80.25),
                    rotation = RenderVector3(0.1, 0.2, 0.3),
                    attachId = "ship-a",
                    attachBone = "Nozzle",
                    scale = 1.5,
                    tint = RenderColor(1f, 0.5f, 0.25f, 0.75f),
                ),
                RenderParticleEmitter(
                    id = "world",
                    presetId = "smoke",
                    seed = 7,
                    ageSeconds = 0.25,
                ),
            ),
        )

        val decoded = roundTrip(original)

        assertEquals(original.particleEmitters, decoded.particleEmitters)
        val attached = decoded.particleEmitters[0]
        assertEquals("thruster", attached.presetId)
        assertEquals("ship-a", attached.attachId)
        assertEquals("Nozzle", attached.attachBone)
        assertEquals(1.5, attached.scale)
        assertEquals(0.75f, attached.tint?.a)
        val world = decoded.particleEmitters[1]
        assertNull(world.attachId)
        assertNull(world.attachBone)
        assertNull(world.scale)
        assertNull(world.tint)

        val canonical = RenderBinaryCodec.canonicalEnvelopeJson(
            RenderBinaryCodec.snapshotEnvelope(original),
        )
        assertTrue(canonical.contains("\"presetId\": \"thruster\""), canonical)
        assertTrue(canonical.contains("\"attachBone\": \"Nozzle\""), canonical)

        // The committed golden frame predates the particle channel: encoding
        // the same snapshot again must not gain any bytes.
        val old = snapshot().copy(
            renderOrigin = RenderOrigin(1024.0, -512.0, 0.125),
            spaceUnit = 1000.0,
        )
        assertTrue(old.particleEmitters.isEmpty())
        val oldCanonical = RenderBinaryCodec.canonicalEnvelopeJson(
            RenderBinaryCodec.snapshotEnvelope(old),
        )
        assertTrue(!oldCanonical.contains("particleEmitters"), oldCanonical)
        val frame = RenderBinaryFrame.encode(
            RenderBinaryCodec.snapshotEnvelope(old).toByteArray(),
        )
        assertEquals(
            Files.readAllBytes(fixtures.resolve("envelope-v2.bin")).toList(),
            frame.toList(),
        )
        val decodedOld = assertIs<RenderSnapshot>(
            RenderBinaryCodec.decodeServerMessage(
                RenderBinaryCodec.decodeEnvelopeFrame(
                    Files.readAllBytes(fixtures.resolve("envelope-v2.bin")),
                ),
            ),
        )
        assertTrue(decodedOld.particleEmitters.isEmpty())
    }

    @Test
    fun `rich text round trips through binary v2 without touching old payloads`() {
        val original = snapshot().copy(
            interaction = snapshot().interaction!!.copy(
                dialogue = org.oncraft.render.api.RenderDialogue(
                    sessionId = "s",
                    dialogueId = "d",
                    npcId = "n",
                    title = "Title",
                    speaker = "Speaker",
                    body = "Body 3",
                    choices = listOf(
                        RenderChoice(
                            id = "c1",
                            text = "Pay 100 credits",
                            richText = org.oncraft.render.api.RenderRichText(
                                listOf(
                                    org.oncraft.render.api.RenderTextSegment("Pay "),
                                    org.oncraft.render.api.RenderTextSegment(
                                        "100 credits",
                                        token = "credits",
                                        bold = true,
                                    ),
                                ),
                            ),
                        ),
                    ),
                    richBody = org.oncraft.render.api.RenderRichText(
                        listOf(
                            org.oncraft.render.api.RenderTextSegment("Body "),
                            org.oncraft.render.api.RenderTextSegment("3", token = "day"),
                        ),
                    ),
                ),
                activities = listOf(
                    org.oncraft.render.api.RenderActivitySummary(
                        activityId = "a1",
                        title = "T",
                        status = org.oncraft.render.api.RenderActivityStatus.ACTIVE,
                        richObjective = org.oncraft.render.api.RenderRichText(
                            listOf(
                                org.oncraft.render.api.RenderTextSegment("Bring 2"),
                                org.oncraft.render.api.RenderTextSegment(" ore", token = "item"),
                            ),
                        ),
                    ),
                ),
            ),
        )

        val decoded = roundTrip(original)

        assertEquals(
            original.interaction!!.dialogue!!.richBody,
            decoded.interaction!!.dialogue!!.richBody,
        )
        assertEquals(
            original.interaction!!.dialogue!!.choices,
            decoded.interaction!!.dialogue!!.choices,
        )
        assertEquals(
            original.interaction!!.activities.single().richObjective,
            decoded.interaction!!.activities.single().richObjective,
        )
        assertEquals(
            original.interaction!!.dialogue!!.body,
            decoded.interaction!!.dialogue!!.body,
        )
        assertNull(decoded.interaction!!.dialogue!!.richTitle)
        assertNull(decoded.interaction!!.activities.single().richBody)

        val canonical = RenderBinaryCodec.canonicalEnvelopeJson(
            RenderBinaryCodec.snapshotEnvelope(original),
        )
        assertTrue(canonical.contains("\"richBody\""), canonical)
        assertTrue(canonical.contains("\"richObjective\""), canonical)

        // Old payloads carry no rich keys in canonical JSON.
        val oldCanonical = RenderBinaryCodec.canonicalEnvelopeJson(
            RenderBinaryCodec.snapshotEnvelope(snapshot()),
        )
        assertTrue(!oldCanonical.contains("rich"), oldCanonical)
    }

    @Test
    fun `empty model instance channel stays absent in binary v2`() {
        val original = snapshot()
        assertTrue(original.modelInstances.isEmpty())

        val decoded = roundTrip(original)

        assertTrue(decoded.modelInstances.isEmpty())
        assertTrue(decoded.skinnedEntities.isEmpty())
    }

    @Test
    fun `empty skinned channel leaves the old v2 payload byte-identical`() {
        // The committed golden frame predates the skinned channel, so encoding
        // the same snapshot again must not gain any bytes.
        val original = snapshot().copy(
            renderOrigin = RenderOrigin(1024.0, -512.0, 0.125),
            spaceUnit = 1000.0,
        )
        assertTrue(original.skinnedEntities.isEmpty(), "fixture must not carry skinned entities")
        val frame = RenderBinaryFrame.encode(RenderBinaryCodec.snapshotEnvelope(original).toByteArray())

        assertEquals(
            Files.readAllBytes(fixtures.resolve("envelope-v2.bin")).toList(),
            frame.toList(),
        )

        // An old binary payload without the field decodes as an empty channel.
        val old = assertIs<RenderSnapshot>(
            RenderBinaryCodec.decodeServerMessage(
                RenderBinaryCodec.decodeEnvelopeFrame(
                    Files.readAllBytes(fixtures.resolve("envelope-v2.bin")),
                ),
            ),
        )
        assertTrue(old.skinnedEntities.isEmpty())
    }

    @Test
    fun `skinned cross-language fixture is deterministic`() {
        val original = skinnedSnapshot()
        val envelope = RenderBinaryCodec.snapshotEnvelope(original)
        val frame = RenderBinaryFrame.encode(envelope.toByteArray())
        val canonicalJson = RenderBinaryCodec.canonicalEnvelopeJson(envelope) + "\n"

        val binPath = fixtures.resolve("skinned-envelope-v2.bin")
        val jsonPath = fixtures.resolve("skinned-envelope-v2.json")
        if (System.getProperty("oncraft.writeFixtures") == "true") {
            Files.write(binPath, frame)
            Files.writeString(jsonPath, canonicalJson)
        }

        assertTrue(Files.exists(binPath), "missing $binPath; run with -Doncraft.writeFixtures=true")
        assertTrue(Files.exists(jsonPath), "missing $jsonPath; run with -Doncraft.writeFixtures=true")
        assertEquals(frame.toList(), Files.readAllBytes(binPath).toList())
        assertEquals(canonicalJson, Files.readString(jsonPath).replace("\r\n", "\n"))

        val decoded = assertIs<RenderSnapshot>(
            RenderBinaryCodec.decodeServerMessage(
                RenderBinaryCodec.decodeEnvelopeFrame(Files.readAllBytes(binPath)),
            ),
        )
        assertEquals(original.skinnedEntities, decoded.skinnedEntities)
        assertEquals(
            listOf(RenderSkinnedMeshKind.BAR, RenderSkinnedMeshKind.CAPSULE),
            decoded.skinnedEntities.map { it.mesh },
        )
    }

    @Test
    fun `frame writer and reader round trip`() {
        val payload = byteArrayOf(1, 2, 3)
        val output = ByteArrayOutputStream()
        RenderBinaryFrame.write(output, payload)

        val decoded = RenderBinaryFrame.read(ByteArrayInputStream(output.toByteArray()))

        assertEquals(payload.toList(), decoded?.toList())
        assertNull(RenderBinaryFrame.read(ByteArrayInputStream(ByteArray(0))))
    }

    @Test
    fun `frame validation rejects bad magic`() {
        val bad = byteArrayOf(0x4F, 0x43, 0x32, 0x01, 0, 0, 0, 1, 9)
        assertFailsWith<RenderBinaryFrame.BadMagic> {
            RenderBinaryFrame.read(ByteArrayInputStream(bad))
        }
    }

    @Test
    fun `frame validation rejects zero length`() {
        val zero = RenderBinaryFrame.MAGIC + byteArrayOf(0, 0, 0, 0)
        assertFailsWith<RenderBinaryFrame.ZeroLength> {
            RenderBinaryFrame.read(ByteArrayInputStream(zero))
        }
    }

    @Test
    fun `frame validation rejects oversized payload before reading it`() {
        val length = RenderBinaryFrame.MAX_PAYLOAD_BYTES + 1
        val header = RenderBinaryFrame.MAGIC + byteArrayOf(
            (length ushr 24).toByte(),
            (length ushr 16).toByte(),
            (length ushr 8).toByte(),
            length.toByte(),
        )
        val error = assertFailsWith<RenderBinaryFrame.TooLarge> {
            RenderBinaryFrame.read(ByteArrayInputStream(header))
        }
        assertEquals(length.toLong(), error.bytes)
    }

    @Test
    fun `frame validation rejects truncated header and payload`() {
        assertFailsWith<RenderBinaryFrame.Truncated> {
            RenderBinaryFrame.read(ByteArrayInputStream(RenderBinaryFrame.MAGIC))
        }
        val headerOnly = RenderBinaryFrame.MAGIC + byteArrayOf(0, 0, 0, 4) + byteArrayOf(1, 2)
        assertFailsWith<RenderBinaryFrame.Truncated> {
            RenderBinaryFrame.read(ByteArrayInputStream(headerOnly))
        }
    }

    @Test
    fun `frame writer rejects empty and oversized payloads`() {
        assertFailsWith<IllegalArgumentException> { RenderBinaryFrame.encode(ByteArray(0)) }
        assertFailsWith<IllegalArgumentException> {
            RenderBinaryFrame.encode(ByteArray(RenderBinaryFrame.MAX_PAYLOAD_BYTES + 1))
        }
    }

    @Test
    fun `decodeEnvelopeFrame validates magic and declared length`() {
        val frame = RenderBinaryFrame.encode(RenderBinaryCodec.snapshotEnvelope(snapshot()).toByteArray())
        assertFailsWith<RenderCodecException> {
            RenderBinaryCodec.decodeEnvelopeFrame(frame.copyOf().also { it[0] = 0 })
        }
        assertFailsWith<RenderCodecException> {
            RenderBinaryCodec.decodeEnvelopeFrame(byteArrayOf(1, 2, 3))
        }
        val lengthCorrupted = frame.copyOf().also { bytes ->
            bytes[4] = 0
            bytes[5] = 0
            bytes[6] = 0
            bytes[7] = 1
        }
        assertFailsWith<RenderCodecException> {
            RenderBinaryCodec.decodeEnvelopeFrame(lengthCorrupted)
        }
    }

    @Test
    fun `shader material id survives binary transport`() {
        val cases = listOf(
            "shader-material-id-absent.json" to null,
            "shader-material-id-set-a.json" to "mat_a",
            "shader-material-id-set-b.json" to "mat_b",
            "shader-material-id-absent.json" to null,
        )
        for ((name, expected) in cases) {
            val original = assertIs<RenderSnapshot>(RenderJson.decodeServerMessage(fixture(name)))
            assertEquals(expected, original.modelInstances.single().shaderMaterialId)
            val decoded = roundTrip(original)
            assertEquals(expected, decoded.modelInstances.single().shaderMaterialId)
            assertEquals(original.modelInstances, decoded.modelInstances)
        }
        assertFailsWith<Exception> { RenderJson.decodeServerMessage(fixture("shader-material-id-invalid.json")) }

        // Invalid value inside a real binary/proto envelope must be rejected at typed decode.
        val valid = assertIs<RenderSnapshot>(RenderJson.decodeServerMessage(fixture("shader-material-id-set-a.json")))
        val validEnvelope = RenderBinaryCodec.decodeEnvelopeFrame(
            RenderBinaryFrame.encode(RenderBinaryCodec.snapshotEnvelope(valid).toByteArray())
        )
        val validSnapshot = validEnvelope.snapshot
        for (bad in listOf("bad id", "")) {
            val mutated = org.oncraft.render.schema.v2.RenderEnvelope.newBuilder(validEnvelope)
                .setSnapshot(validSnapshot.toBuilder().apply {
                    setModelInstances(0, getModelInstances(0).toBuilder().setShaderMaterialId(bad).build())
                }.build())
                .build()
            val frame = RenderBinaryFrame.encode(mutated.toByteArray())
            val decodedEnvelope = RenderBinaryCodec.decodeEnvelopeFrame(frame)
            assertFailsWith<Exception> { RenderBinaryCodec.decodeServerMessage(decodedEnvelope) }
        }
    }
}
