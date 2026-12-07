package org.oncraft.activity.engine

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.oncraft.activity.model.ActiveActivity
import org.oncraft.activity.model.ActivityState
import org.oncraft.activity.model.GroupActivity
import org.oncraft.stat.model.ResourceSchema
import org.oncraft.stat.model.StatConfig
import org.oncraft.stat.model.StatId
import org.oncraft.stat.model.StatParameterSpec
import org.oncraft.stat.model.StatRollSpec
import org.oncraft.stat.model.StatSchema

/**
 * ACTIVITY Фаза 4b: `teamSum` учитывает напарников.
 *
 * До этого шага «команда» складывалась как игрок + боты соцдействий,
 * и `TeamSumAtLeast` в коопе считал бы её по одному человеку.
 *
 * Главный риск — **посчитать себя дважды**: мой прогресс уже в `playerSum`,
 * а `group.boards` содержит доску каждого, включая мою. Порог команды
 * сработал бы вдвое раньше, чем задумал автор.
 */
class CoopTeamSumTest {

    private fun statConfig(vararg params: Pair<String, Int>) = StatConfig(
        schema = StatSchema(
            parameters = params.mapIndexed { i, (id, start) ->
                StatParameterSpec(
                    id = StatId(id),
                    name = id,
                    start = start,
                    displayOrder = i,
                    icon = "",
                )
            },
            active = params.map { StatId(it.first) }.toSet(),
            defaultThreshold = 50,
            defaultPersonalFailBelow = 25,
            skewedMin = 0,
            skewedMax = 100,
            teamThresholds = mapOf(4 to 100),
        ),
        resources = ResourceSchema(emptyList()),
        roll = StatRollSpec(),
    )

    private fun active(questStats: Map<String, Int>) = ActiveActivity(
        activityId = "q",
        currentStepId = "s1",
        questStats = questStats,
    )

    private fun stateOf(vararg actives: Pair<String, ActiveActivity>) = ActivityState(
        active = actives.toMap(),
    )

    private fun context(
        self: ActiveActivity,
        group: GroupActivity?,
        config: StatConfig,
        accepted: Set<String> = emptySet(),
        selfId: String? = "me",
    ) = DataDrivenFinaleResolver.buildContext(
        active = self,
        statConfig = config,
        group = group,
        acceptedPlayerIds = accepted,
        selfPlayerId = selfId,
    )

    // ── 1. Соло не меняется ──────────────────────────────────────────────

    @Test
    fun `solo without group keeps the old sum`() {
        val cfg = statConfig("speed" to 10, "stability" to 20)
        val mine = active(mapOf("speed" to 30, "stability" to 40))

        val ctx = context(mine, group = null, config = cfg)

        assertEquals(30 + 40, ctx.teamSum, "Соло: только мои статы")
    }

    @Test
    fun `solo group adds nothing`() {
        // Соло-группа не должна прибавлять даже при наличии shared-состояния.
        val cfg = statConfig("speed" to 0)
        val mine = active(mapOf("speed" to 5))
        val group = GroupActivity(shared = stateOf("me" to mine))

        val ctx = context(mine, group, cfg)

        assertEquals(5, ctx.teamSum)
    }

    // ── 2. Кооп: напарники прибавляются ──────────────────────────────────

    @Test
    fun `partners add their stats`() {
        val cfg = statConfig("speed" to 0)
        val mine = active(mapOf("speed" to 10))
        val partner = active(mapOf("speed" to 7))

        val group = GroupActivity()
            .withStateOf("me", stateOf("q" to mine), forceCoop = true)
            .withStateOf("bob", stateOf("q" to partner), forceCoop = true)

        val ctx = context(mine, group, cfg, accepted = setOf("me", "bob"))

        assertEquals(17, ctx.teamSum, "10 моих + 7 напарника")
    }

    @Test
    fun `self is not counted twice`() {
        // Ключевое свойство шага: мой прогресс уже в playerSum.
        val cfg = statConfig("speed" to 0)
        val mine = active(mapOf("speed" to 10))

        val group = GroupActivity()
            .withStateOf("me", stateOf("q" to mine), forceCoop = true)

        val ctx = context(mine, group, cfg, accepted = setOf("me"))

        assertEquals(10, ctx.teamSum, "Один игрок — одна сумма, не двадцать")
    }

    @Test
    fun `three players sum correctly`() {
        val cfg = statConfig("speed" to 0)
        val mine = active(mapOf("speed" to 10))
        val group = GroupActivity()
            .withStateOf("me", stateOf("q" to mine), forceCoop = true)
            .withStateOf("bob", stateOf("q" to active(mapOf("speed" to 5))), forceCoop = true)
            .withStateOf("eve", stateOf("q" to active(mapOf("speed" to 3))), forceCoop = true)

        val ctx = context(mine, group, cfg, accepted = setOf("me", "bob", "eve"))

        assertEquals(18, ctx.teamSum)
    }

    // ── 3. Защиты ────────────────────────────────────────────────────────

    @Test
    fun `partner without this quest contributes nothing`() {
        // Игрок в группе, но квест не открывал — его доски для квеста нет.
        val cfg = statConfig("speed" to 0)
        val mine = active(mapOf("speed" to 10))

        val group = GroupActivity()
            .withStateOf("me", stateOf("q" to mine), forceCoop = true)
            .withStateOf("bob", ActivityState.EMPTY, forceCoop = true)

        val ctx = context(mine, group, cfg, accepted = setOf("me", "bob"))

        assertEquals(10, ctx.teamSum, "Не открыл квест — не участвует")
    }

    @Test
    fun `unknown self id adds no partners instead of doubling`() {
        // Без id себя нельзя понять, кого исключать. Безопаснее не считать
        // никого, чем посчитать себя дважды и сломать порог.
        val cfg = statConfig("speed" to 0)
        val mine = active(mapOf("speed" to 10))
        val group = GroupActivity()
            .withStateOf("me", stateOf("q" to mine), forceCoop = true)

        val ctx = context(mine, group, cfg, accepted = setOf("me"), selfId = null)

        assertEquals(10, ctx.teamSum)
    }

    @Test
    fun `bots still count alongside partners`() {
        // Старое поведение (боты соцдействий) не должно исчезнуть.
        val cfg = statConfig("speed" to 0)
        val mine = active(mapOf("speed" to 10)).copy(
            botStats = mapOf("bot_1" to mapOf("speed" to 4)),
        )
        val group = GroupActivity()
            .withStateOf("me", stateOf("q" to mine), forceCoop = true)
            .withStateOf("bob", stateOf("q" to active(mapOf("speed" to 6))), forceCoop = true)

        val ctx = context(mine, group, cfg, accepted = setOf("me", "bob"))

        assertEquals(10 + 4 + 6, ctx.teamSum, "Игрок + бот + напарник")
    }
}
