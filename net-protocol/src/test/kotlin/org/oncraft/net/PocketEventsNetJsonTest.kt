package org.oncraft.net

import org.oncraft.core.errors.Result
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class PocketEventsNetJsonTest {

    @Test
    fun `pocket events request and page round trip with strict fields`() {
        val request = NetEnvelope(
            type = NetPayloadType.POCKET_EVENTS_REQUEST,
            sessionId = "s1",
            playerId = "p1",
            sequence = 1,
            tick = 2,
            payload = PocketEventsRequest(10L, 1L, 32, PocketEventsScope.CURRENT_POCKET),
        )
        val encoded = NetJson.encode(request)
        assertIs<Result.Success<String>>(encoded)
        val decoded = NetJson.decode(encoded.value)
        assertIs<Result.Success<NetEnvelope>>(decoded)
        assertEquals(request, decoded.value)

        val page = NetEnvelope(
            type = NetPayloadType.POCKET_EVENTS_PAGE,
            sessionId = "s1",
            playerId = "host",
            sequence = 3,
            tick = 2,
            payload = PocketEventsPage(
                requestId = 10L,
                cursor = 1L,
                nextSequence = 2L,
                gap = false,
                oldestRetainedSequence = 1L,
                pocketId = "default",
                pocketGeneration = 0L,
                scope = PocketEventsScope.CURRENT_POCKET,
                events = listOf(PocketEventRecord(1L, 2L, "default", 1L, "e1", "t", "p", "LOCAL_POCKET")),
            ),
        )
        val encodedPage = NetJson.encode(page)
        assertIs<Result.Success<String>>(encodedPage)
        val decodedPage = NetJson.decode(encodedPage.value)
        assertIs<Result.Success<NetEnvelope>>(decodedPage)
        assertEquals(page, decodedPage.value)
    }

    @Test
    fun `pocket events request rejects invalid bounds and unknown fields`() {
        val bad = """{"schemaVersion":1,"type":"pocketEventsRequest","sessionId":"s1","playerId":"p1","sequence":1,"tick":1,"payload":{"requestId":0,"cursor":1,"limit":32,"scope":"CAMPAIGN"}}"""
        assertTrue(NetJson.decode(bad) is Result.Failure)

        val oversize = """{"schemaVersion":1,"type":"pocketEventsRequest","sessionId":"s1","playerId":"p1","sequence":1,"tick":1,"payload":{"requestId":1,"cursor":1,"limit":33,"scope":"CAMPAIGN"}}"""
        assertTrue(NetJson.decode(oversize) is Result.Failure)

        val unknown = """{"schemaVersion":1,"type":"pocketEventsRequest","sessionId":"s1","playerId":"p1","sequence":1,"tick":1,"payload":{"requestId":1,"cursor":1,"limit":32,"scope":"CAMPAIGN","extra":1}}"""
        assertTrue(NetJson.decode(unknown) is Result.Failure)

        val badPage = """{"schemaVersion":1,"type":"pocketEventsPage","sessionId":"s1","playerId":"host","sequence":1,"tick":1,"payload":{"requestId":1,"cursor":1,"nextSequence":2,"gap":false,"oldestRetainedSequence":1,"scope":"CAMPAIGN","events":[{"sequence":1,"hostTick":1,"sourcePocketId":"p","localTick":1,"eventId":"e","type":"t","payload":"","scope":"LOCAL_POCKET"}]}}"""
        // campaign page cannot contain LOCAL_POCKET entries
        assertTrue(NetJson.decode(badPage) is Result.Failure)
    }

    @Test
    fun `session enforces pocket events request response direction after handshake`() {
        val pair = LoopbackSession.pair("player-1", serverPlayerId = "host")
        assertTrue(pair.server.connect().isSuccess())
        val hello = pair.client.connect().getOrThrow()!!
        assertEquals(NetPayloadType.CLIENT_HELLO, hello.type)
        assertEquals(1, pair.client.deliver())
        val helloEvent = pair.server.receive().getOrThrow()
        assertTrue(helloEvent is NetEvent.Connected)
        assertEquals(1, pair.server.deliver())
        val welcomeEvent = pair.client.receive().getOrThrow()
        assertTrue(welcomeEvent is NetEvent.Connected)
        val ready = pair.client.sendReady().getOrThrow()
        assertEquals(NetPayloadType.CLIENT_READY, ready.type)
        assertEquals(1, pair.client.deliver())
        val readyEvent = pair.server.receive().getOrThrow()
        assertTrue(readyEvent is NetEvent.Ready)

        // Client -> server request is accepted.
        val req = pair.client.send(PocketEventsRequest(1L, 1L, 10, PocketEventsScope.CAMPAIGN)).getOrThrow()
        assertEquals(NetPayloadType.POCKET_EVENTS_REQUEST, req.type)
        assertEquals(1, pair.client.deliver())
        val reqEvent = pair.server.receive().getOrThrow()
        assertIs<NetEvent.PocketEventsRequested>(reqEvent)
        assertEquals(1L, reqEvent.request.requestId)

        // Server -> client page is accepted.
        val page = PocketEventsPage(1L, 1L, 1L, false, scope = PocketEventsScope.CAMPAIGN)
        val pageEnv = pair.server.send(page).getOrThrow()
        assertEquals(NetPayloadType.POCKET_EVENTS_PAGE, pageEnv.type)
        assertEquals(1, pair.server.deliver())
        val pageEvent = pair.client.receive().getOrThrow()
        assertIs<NetEvent.PocketEventsPageReceived>(pageEvent)

        // Wrong direction: server sending request is role-rejected at session.
        val badReq = pair.server.send(PocketEventsRequest(2L, 1L, 10, PocketEventsScope.CAMPAIGN)).getOrThrow()
        assertEquals(1, pair.server.deliver())
        assertTrue(pair.client.receive() is Result.Failure)

        // Wrong direction: client sending page is role-rejected at session.
        val badPageEnv = pair.client.send(page).getOrThrow()
        assertEquals(1, pair.client.deliver())
        assertTrue(pair.server.receive() is Result.Failure)
    }
    @Test
    fun deniedPageAndCursorBounds() {
        val page = PocketEventsPage(1L,1L,1L,false,denied=true,scope=PocketEventsScope.CURRENT_POCKET)
        fun env(p: PocketEventsPage) = NetEnvelope(type=NetPayloadType.POCKET_EVENTS_PAGE,sessionId="s",playerId="host",sequence=1,tick=1,payload=p)
        assertIs<Result.Success<String>>(NetJson.encode(env(page)))
        assertIs<Result.Failure>(NetJson.encode(env(page.copy(pocketId="secret",pocketGeneration=1L))))
        assertIs<Result.Failure>(NetJson.encode(env(page.copy(nextSequence=2L))))
        val good = PocketEventsPage(1L,1L,3L,true,oldestRetainedSequence=2L,scope=PocketEventsScope.CAMPAIGN,events=listOf(PocketEventRecord(2L,2L,"a",1L,"id","t","p","CAMPAIGN")))
        assertIs<Result.Success<String>>(NetJson.encode(env(good)))
        assertIs<Result.Failure>(NetJson.encode(env(good.copy(gap=false))))
        assertIs<Result.Failure>(NetJson.encode(env(good.copy(events=listOf(good.events[0].copy(eventId="x".repeat(129)))))))
        assertIs<Result.Failure>(NetJson.encode(env(good.copy(events=List(33){good.events[0]}))))
    }
}