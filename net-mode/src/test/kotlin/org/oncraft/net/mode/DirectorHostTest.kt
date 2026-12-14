package org.oncraft.net.mode

import org.junit.jupiter.api.Test
import org.oncraft.net.NetCommand
import org.oncraft.net.NetErrorCode
import org.oncraft.uicontrol.AuditOutcome
import org.oncraft.uicontrol.DirectorLedger
import org.oncraft.uicontrol.Effect
import org.oncraft.uicontrol.EffectBudget
import org.oncraft.uicontrol.Principal
import org.oncraft.uicontrol.UiControlError
import org.oncraft.uicontrol.UiRole
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class DirectorHostTest {

    private fun effect(
        effectId: String,
        commandId: String,
        vararg params: Pair<String, String>,
    ) = NetCommand(
        type = NetCommand.EFFECT_TYPE,
        effectId = effectId,
        commandId = commandId,
        params = mapOf(*params),
    )

    private fun control(
        tokens: Map<String, Principal>,
        budget: EffectBudget = EffectBudget.DEFAULT,
        applied: MutableList<Effect> = mutableListOf(),
    ): DirectorControl = DirectorControl(
        registry = CapabilityRegistry(tokens),
        budget = budget,
        sink = { _, effect -> applied += effect },
    )

    private fun handshake(host: NetworkHost, client: NetworkClient) = awaitCondition(
        message = "handshake did not complete",
    ) {
        client.poll()
        host.poll()
        client.ready
    }

    private fun awaitEffects(host: NetworkHost, count: Int) = awaitCondition(
        message = "effect frame did not reach the host",
    ) {
        host.poll()
        host.pendingEffectCount == count
    }

    @Test
    fun `director effect applies once and a repeated command id is replayed`() {
        val applied = mutableListOf<Effect>()
        val director = control(
            mapOf("dir-token" to Principal("director-1", UiRole.DIRECTOR)),
            applied = applied,
        )
        val host = NetworkHost.bind(port = 0, director = director).getOrThrow()
        val client = NetworkClient.connect(
            "director-1",
            host.port,
            capabilityToken = "dir-token",
        ).getOrThrow()
        try {
            handshake(host, client)
            val command = effect("grant_credits", "cmd-1", "amount" to "250")

            client.sendInput(listOf(command)).getOrThrow()
            awaitEffects(host, 1)
            host.tick().getOrThrow()

            assertEquals<List<Effect>>(listOf(Effect.GrantCredits(250)), applied)
            assertEquals(listOf(Effect.GrantCredits(250)), host.appliedDirectorEffects())

            client.sendInput(listOf(command)).getOrThrow()
            awaitEffects(host, 1)
            host.tick().getOrThrow()

            assertEquals(1, applied.size, "a repeated command id must not reach the sink twice")
            assertEquals(
                listOf(AuditOutcome.Applied, AuditOutcome.Replayed),
                host.directorAudit().map { it.outcome },
            )
            assertEquals(1, host.directorAudit().count { it.outcome == AuditOutcome.Applied })
        } finally {
            runCatching { client.close() }
            host.close()
        }
    }

    @Test
    fun `spectator and player tokens cannot submit effect commands`() {
        val applied = mutableListOf<Effect>()
        val director = control(
            mapOf(
                "view-token" to Principal("viewer-1", UiRole.SPECTATOR),
                "player-token" to Principal("agent-1", UiRole.PLAYER),
            ),
            applied = applied,
        )
        val host = NetworkHost.bind(port = 0, director = director).getOrThrow()
        val spectator = NetworkClient.connect(
            "viewer-1",
            host.port,
            capabilityToken = "view-token",
        ).getOrThrow()
        val player = NetworkClient.connect(
            "agent-1",
            host.port,
            capabilityToken = "player-token",
        ).getOrThrow()
        try {
            handshake(host, spectator)
            handshake(host, player)

            spectator.sendInput(listOf(effect("set_flag", "s-1", "key" to "story.intro", "value" to "done"))).getOrThrow()
            awaitEffects(host, 1)
            host.tick().getOrThrow()
            player.sendInput(listOf(effect("grant_credits", "p-1", "amount" to "5"))).getOrThrow()
            awaitEffects(host, 1)
            host.tick().getOrThrow()

            assertTrue(applied.isEmpty(), "no effect may reach the sink for these roles")
            assertEquals(
                listOf(UiControlError.NotPermitted, UiControlError.NotPermitted),
                host.directorAudit().map { it.error },
            )
            assertEquals(0, host.directorAudit().count { it.outcome == AuditOutcome.Applied })
        } finally {
            runCatching { spectator.close() }
            runCatching { player.close() }
            host.close()
        }
    }

    @Test
    fun `effect frame without a capability token is refused and leaves the world alone`() {
        val applied = mutableListOf<Effect>()
        val host = NetworkHost.bind(
            port = 0,
            director = control(emptyMap(), applied = applied),
        ).getOrThrow()
        val client = NetworkClient.connect("player-1", host.port).getOrThrow()
        try {
            handshake(host, client)
            client.sendInput(listOf(effect("grant_credits", "cmd-1", "amount" to "999"))).getOrThrow()

            awaitCondition(message = "untokened effect was not refused") {
                host.poll()
                host.rejections.any { it.code == NetErrorCode.AUTH_REQUIRED }
            }
            assertTrue(applied.isEmpty())
            assertEquals(0, host.pendingEffectCount)
            assertTrue(host.directorAudit().isEmpty())
        } finally {
            runCatching { client.close() }
            host.close()
        }
    }

    @Test
    fun `unknown effect and over budget commands never reach the sink`() {
        val applied = mutableListOf<Effect>()
        val director = control(
            mapOf("dir-token" to Principal("director-2", UiRole.DIRECTOR)),
            budget = EffectBudget(perTick = 1, perSession = 8),
            applied = applied,
        )
        val host = NetworkHost.bind(port = 0, director = director).getOrThrow()
        val client = NetworkClient.connect(
            "director-2",
            host.port,
            capabilityToken = "dir-token",
        ).getOrThrow()
        try {
            handshake(host, client)

            client.sendInput(listOf(effect("reboot_world", "cmd-1"))).getOrThrow()
            awaitEffects(host, 1)
            host.tick().getOrThrow()

            client.sendInput(
                listOf(
                    effect("grant_credits", "cmd-2", "amount" to "10"),
                    effect("spawn_patrol", "cmd-3", "count" to "2"),
                ),
            ).getOrThrow()
            awaitEffects(host, 1)
            host.tick().getOrThrow()

            assertEquals<List<Effect>>(listOf(Effect.GrantCredits(10)), applied)
            assertEquals(
                listOf(
                    UiControlError.UnknownEffect,
                    null,
                    UiControlError.BudgetExceeded,
                ),
                host.directorAudit().map { it.error },
            )
            assertEquals(1, host.directorAudit().count { it.outcome == AuditOutcome.Applied })
        } finally {
            runCatching { client.close() }
            host.close()
        }
    }

    @Test
    fun `mixed effect and world commands are rejected as a whole`() {
        val applied = mutableListOf<Effect>()
        val director = control(
            mapOf("dir-token" to Principal("director-3", UiRole.DIRECTOR)),
            applied = applied,
        )
        val host = NetworkHost.bind(port = 0, director = director).getOrThrow()
        val client = NetworkClient.connect(
            "director-3",
            host.port,
            capabilityToken = "dir-token",
        ).getOrThrow()
        try {
            handshake(host, client)
            client.sendInput(
                listOf(
                    NetCommand("thrust", mapOf("amount" to "1")),
                    effect("grant_credits", "cmd-1", "amount" to "10"),
                ),
            ).getOrThrow()

            awaitCondition(message = "mixed frame was not rejected") {
                host.poll()
                host.rejections.any { it.message.contains("mix") }
            }
            assertEquals(0, host.pendingInputCount)
            assertEquals(0, host.pendingEffectCount)
            assertTrue(applied.isEmpty())
        } finally {
            runCatching { client.close() }
            host.close()
        }
    }

    @Test
    fun `unknown capability token closes the connection without leaking it`() {
        val host = NetworkHost.bind(
            port = 0,
            director = control(mapOf("dir-token" to Principal("director-4", UiRole.DIRECTOR))),
        ).getOrThrow()
        val client = NetworkClient.connect(
            "intruder-1",
            host.port,
            capabilityToken = "forged-token",
        ).getOrThrow()
        try {
            awaitCondition(message = "forged capability token was not rejected") {
                client.poll()
                host.poll()
                host.rejections.any { it.code == NetErrorCode.AUTH_FAILED }
            }
            val rejection = host.rejections.first { it.code == NetErrorCode.AUTH_FAILED }
            assertTrue(
                !rejection.message.contains("forged-token"),
                "diagnostics must not echo the token: ${rejection.message}",
            )
            assertEquals(0, host.connectedClientCount)
        } finally {
            runCatching { client.close() }
            host.close()
        }
    }

    @Test
    fun `audit keeps the applied effect and its ledger capacity is bounded`() {
        val applied = mutableListOf<Effect>()
        val director = DirectorControl(
            registry = CapabilityRegistry(
                mapOf("dir-token" to Principal("director-5", UiRole.DIRECTOR)),
            ),
            sink = { _, effect -> applied += effect },
            idempotencyCapacity = 1,
        )
        val host = NetworkHost.bind(port = 0, director = director).getOrThrow()
        val client = NetworkClient.connect(
            "director-5",
            host.port,
            capabilityToken = "dir-token",
        ).getOrThrow()
        try {
            handshake(host, client)
            client.sendInput(listOf(effect("broadcast_message", "cmd-1", "text" to "hi"))).getOrThrow()
            awaitEffects(host, 1)
            host.tick().getOrThrow()
            client.sendInput(listOf(effect("broadcast_message", "cmd-2", "text" to "again"))).getOrThrow()
            awaitEffects(host, 1)
            host.tick().getOrThrow()

            assertEquals<List<Effect>>(
                listOf(Effect.BroadcastMessage("hi"), Effect.BroadcastMessage("again")),
                applied,
            )
            assertEquals(DirectorLedger.DEFAULT_IDEMPOTENCY_CAPACITY, 4096)
            assertEquals(2, host.directorAudit().size)
            assertIs<AuditOutcome>(host.directorAudit().last().outcome)
        } finally {
            runCatching { client.close() }
            host.close()
        }
    }
}
