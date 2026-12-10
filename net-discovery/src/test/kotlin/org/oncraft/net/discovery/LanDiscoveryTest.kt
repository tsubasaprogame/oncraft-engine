package org.oncraft.net.discovery

import org.junit.jupiter.api.Test
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class LanDiscoveryTest {

    @Test
    fun `a beacon announcement is discovered with the datagram source address`() {
        val listener = LanDiscovery.open(0).getOrThrow()
        val beacon = LanBeacon.open().getOrThrow()
        try {
            val room = RoomAdvertisement(
                name = "Test room",
                gamePort = 4747,
                players = 2,
                maxPlayers = 8,
                tls = true,
                authRequired = true,
            )
            beacon.announce(room, InetSocketAddress("127.0.0.1", listener.port)).getOrThrow()

            var found: DiscoveredRoom? = null
            val count = listener.collect(2_000) { found = it }.getOrThrow()

            assertEquals(1, count)
            val discovered = assertNotNull(found)
            assertEquals("Test room", discovered.name)
            assertEquals("127.0.0.1", discovered.host)
            assertEquals(4747, discovered.gamePort)
            assertEquals(2, discovered.players)
            assertEquals(8, discovered.maxPlayers)
            assertTrue(discovered.tls)
            assertTrue(discovered.authRequired)
        } finally {
            beacon.close()
            listener.close()
        }
    }

    @Test
    fun `repeated announcements are de-duplicated by host port and name`() {
        val listener = LanDiscovery.open(0).getOrThrow()
        val beacon = LanBeacon.open().getOrThrow()
        try {
            val target = InetSocketAddress("127.0.0.1", listener.port)
            val room = RoomAdvertisement("Duplicate", 4747)
            repeat(3) { beacon.announce(room, target).getOrThrow() }

            val count = listener.collect(1_000).getOrThrow()
            assertEquals(1, count)
        } finally {
            beacon.close()
            listener.close()
        }
    }

    @Test
    fun `foreign malformed and unsupported datagrams are ignored`() {
        val listener = LanDiscovery.open(0).getOrThrow()
        val sender = DatagramSocket()
        val beacon = LanBeacon.open().getOrThrow()
        try {
            val target = InetSocketAddress("127.0.0.1", listener.port)
            val garbage = listOf(
                "hello".toByteArray(),
                "{}".toByteArray(),
                """{"magic":"oncraft-lan","schemaVersion":2,"type":"room","name":"x","gamePort":1,"players":0,"maxPlayers":8,"tls":false,"authRequired":false}"""
                    .toByteArray(),
                """{"magic":"other","schemaVersion":1,"type":"room"}""".toByteArray(),
                ByteArray(3_000) { 1 },
            )
            garbage.forEach { bytes ->
                sender.send(DatagramPacket(bytes, bytes.size, target))
            }

            beacon.announce(RoomAdvertisement("Valid", 4747), target).getOrThrow()
            var found: DiscoveredRoom? = null
            val count = listener.collect(2_000) { found = it }.getOrThrow()

            assertEquals(1, count)
            assertEquals("Valid", assertNotNull(found).name)
        } finally {
            beacon.close()
            sender.close()
            listener.close()
        }
    }

    @Test
    fun `room advertisements validate their fields`() {
        assertFailsWith<IllegalArgumentException> {
            RoomAdvertisement(name = "", gamePort = 4747)
        }
        assertFailsWith<IllegalArgumentException> {
            RoomAdvertisement(name = "x".repeat(RoomAdvertisement.MAX_NAME_LENGTH + 1), gamePort = 4747)
        }
        assertFailsWith<IllegalArgumentException> {
            RoomAdvertisement(name = "ok", gamePort = 0)
        }
        assertFailsWith<IllegalArgumentException> {
            RoomAdvertisement(name = "ok", gamePort = 4747, players = 9, maxPlayers = 8)
        }
    }

    @Test
    fun `collect rejects a non-positive timeout`() {
        val listener = LanDiscovery.open(0).getOrThrow()
        try {
            assertTrue(listener.collect(0) is org.oncraft.core.errors.Result.Failure)
        } finally {
            listener.close()
        }
    }
}
