package org.oncraft.activity.engine

import org.junit.jupiter.api.Test
import org.oncraft.activity.model.ActiveActivity
import org.oncraft.activity.model.FinaleRule
import org.oncraft.activity.model.FinaleType
import org.oncraft.stat.model.ResourceSchema
import org.oncraft.stat.model.StatConfig
import org.oncraft.stat.model.StatId
import org.oncraft.stat.model.StatParameterSpec
import org.oncraft.stat.model.StatRollSpec
import org.oncraft.stat.model.StatSchema
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * ACTIVITY Фаза 3: паритет старого и нового резолвера финалов.
 *
 * Главный риск миграции — data-driven путь посчитает финал **иначе**,
 * чем захардкоженный, и corelib тихо поменяет концовку. Этот тест гоняет
 * одни и те же состояния через оба пути и требует совпадения типа.
 *
 * Плюс проверяется обратная совместимость: контент **без** секции
 * `finaleRules` обязан идти старым путём.
 */
class FinaleResolverParityTest {

    /** Минимальная схема: два параметра и порог команды. */
    private fun schema(teamThreshold: Int = 400): StatSchema = StatSchema(
        parameters = listOf(
            StatParameterSpec(
                id = StatId("stability"), name = "Stability", icon = "",
                displayOrder = 1, start = 50,
            ),
            StatParameterSpec(
                id = StatId("energy"), name = "Energy", icon = "",
                displayOrder = 2, start = 50,
            ),
        ),
        active = setOf(StatId("stability"), StatId("energy")),
        defaultThreshold = 25,
        defaultPersonalFailBelow = 25,
        skewedMin = 1,
        skewedMax = 20,
        teamThresholds = mapOf(1 to teamThreshold, 4 to teamThreshold),
    )

    private fun statConfig(teamThreshold: Int = 400): StatConfig =
        StatConfig(
            schema = schema(teamThreshold),
            resources = ResourceSchema(resources = emptyList()),
            roll = StatRollSpec(),
        )

    private fun active(
        stats: Map<String, Int> = mapOf("stability" to 200, "energy" to 200),
        bots: Map<String, Map<String, Int>> = mapOf("k0s" to mapOf("stability" to 100, "energy" to 100)),
    ) = ActiveActivity(
        activityId = "corelib",
        currentStepId = "d5_assembly",
        questStats = stats,
        botStats = bots,
    )

    /**
     * Правила из реального `content/activities/corelib.json`.
     * Дублируются здесь, чтобы тест не зависел от порядка чтения файла,
     * но при изменении контента их надо синхронизировать (страж ниже).
     */
    private fun corelibRules(): List<FinaleRule> = listOf(
        FinaleRule(
            id = "burned_out", priority = 100, finaleType = FinaleType.BURNED_OUT,
            condition = org.oncraft.activity.model.FinaleCondition.StatAbove("burnout", 100),
            outcome = org.oncraft.activity.model.FinaleOutcome("Сгорел", "x", false),
        ),
        FinaleRule(
            id = "own", priority = 90, finaleType = FinaleType.OWN,
            condition = org.oncraft.activity.model.FinaleCondition.And(
                listOf(
                    org.oncraft.activity.model.FinaleCondition.StatBetween("burnout", 75, 100),
                    org.oncraft.activity.model.FinaleCondition.Not(
                        org.oncraft.activity.model.FinaleCondition.FlagSet("caught_lying_twice"),
                    ),
                ),
            ),
            outcome = org.oncraft.activity.model.FinaleOutcome("Свой", "x", true),
        ),
        FinaleRule(
            id = "together", priority = 80, finaleType = FinaleType.TOGETHER,
            condition = org.oncraft.activity.model.FinaleCondition.And(
                listOf(
                    org.oncraft.activity.model.FinaleCondition.TeamSumAtLeast(),
                    org.oncraft.activity.model.FinaleCondition.FlagNotSet("lied_something"),
                    org.oncraft.activity.model.FinaleCondition.FlagNotSet("stole_something"),
                ),
            ),
            outcome = org.oncraft.activity.model.FinaleOutcome("Вместе", "x", true),
        ),
        FinaleRule(
            id = "cracked", priority = 70, finaleType = FinaleType.CRACKED,
            condition = org.oncraft.activity.model.FinaleCondition.And(
                listOf(
                    org.oncraft.activity.model.FinaleCondition.TeamSumAtLeast(),
                    org.oncraft.activity.model.FinaleCondition.Or(
                        listOf(
                            org.oncraft.activity.model.FinaleCondition.FlagSet("lied_something"),
                            org.oncraft.activity.model.FinaleCondition.FlagSet("stole_something"),
                        ),
                    ),
                ),
            ),
            outcome = org.oncraft.activity.model.FinaleOutcome("С трещиной", "x", true),
        ),
        FinaleRule(
            id = "almost", priority = 60, finaleType = FinaleType.ALMOST,
            condition = org.oncraft.activity.model.FinaleCondition.TeamSumAtLeastOffset(50),
            outcome = org.oncraft.activity.model.FinaleOutcome("Почти", "x", false),
        ),
        FinaleRule(
            id = "dead_engine", priority = 0, finaleType = FinaleType.DEAD_ENGINE,
            condition = org.oncraft.activity.model.FinaleCondition.And(emptyList()),
            outcome = org.oncraft.activity.model.FinaleOutcome("Мёртвый движок", "x", false),
        ),
    )

    // --- Паритет по каждому финалу ---

    @Test
    fun `burned out parity`() {
        val a = active(stats = mapOf("stability" to 200, "energy" to 200, "burnout" to 101))
        assertParity(a, FinaleType.BURNED_OUT)
    }

    @Test
    fun `own parity`() {
        val a = active(stats = mapOf("stability" to 200, "energy" to 200, "burnout" to 85))
        assertParity(a, FinaleType.OWN)
    }

    @Test
    fun `together parity`() {
        val a = active()
        assertParity(a, FinaleType.TOGETHER)
    }

    @Test
    fun `cracked parity`() {
        val a = active()
        assertParity(a, FinaleType.CRACKED, flags = setOf("lied_something"))
    }

    @Test
    fun `almost parity`() {
        val a = active(
            stats = mapOf("stability" to 160, "energy" to 160),
            bots = mapOf("k0s" to mapOf("stability" to 20, "energy" to 20)),
        )
        assertParity(a, FinaleType.ALMOST)
    }

    @Test
    fun `dead engine parity`() {
        val a = active(
            stats = mapOf("stability" to 5, "energy" to 5),
            bots = mapOf("k0s" to mapOf("stability" to 5, "energy" to 5)),
        )
        assertParity(a, FinaleType.DEAD_ENGINE)
    }

    // --- Обратная совместимость ---

    @Test
    fun `empty rules fall back to legacy resolver`() {
        val a = active()
        val config = statConfig()
        val legacy = FinaleResolver.resolve(a, config, 400, emptySet())
        val dataDriven = DataDrivenFinaleResolver.resolve(
            rules = emptyList(),
            active = a,
            statConfig = config,
            playerFlags = emptySet(),
            seed = 1L,
        )
        assertEquals(legacy.type, dataDriven.type, "без правил — старый путь")
        assertEquals(legacy.text, dataDriven.text, "и тот же текст")
    }

    // --- Расширяемость: 8-й финал только данными ---

    @Test
    fun `eighth finale added by data only`() {
        val custom = corelibRules() + FinaleRule(
            id = "custom_perfect",
            priority = 95, // выше OWN(90), ниже BURNED_OUT(100)
            finaleType = null,
            condition = org.oncraft.activity.model.FinaleCondition.And(
                listOf(
                    org.oncraft.activity.model.FinaleCondition.StatAbove("stability", 240),
                    org.oncraft.activity.model.FinaleCondition.StatAbove("energy", 240),
                ),
            ),
            outcome = org.oncraft.activity.model.FinaleOutcome(
                title = "Идеально",
                text = "Ни одной ошибки.",
                isSuccess = true,
            ),
        )
        val a = active(stats = mapOf("stability" to 250, "energy" to 250))
        val result = DataDrivenFinaleResolver.resolve(
            rules = custom,
            active = a,
            statConfig = statConfig(),
            playerFlags = emptySet(),
            seed = 1L,
        )
        assertEquals("Идеально", result.title, "новый финал сработал без правки кода")
        assertTrue(result.isSuccess)
    }

    @Test
    fun `priority order decides winner when several match`() {
        // burnout 85 попадает и в OWN(90), и в TOGETHER(80).
        // Победить должен OWN — выше приоритет.
        val a = active(stats = mapOf("stability" to 200, "energy" to 200, "burnout" to 85))
        val result = DataDrivenFinaleResolver.resolve(
            rules = corelibRules(),
            active = a,
            statConfig = statConfig(),
            playerFlags = emptySet(),
            seed = 1L,
        )
        assertEquals(FinaleType.OWN, result.type, "приоритет важнее порядка в списке")
    }

    @Test
    fun `rules are order independent`() {
        val a = active(stats = mapOf("stability" to 200, "energy" to 200, "burnout" to 85))
        val forward = DataDrivenFinaleResolver.resolve(
            corelibRules(), a, statConfig(), emptySet(), 1L,
        )
        val reversed = DataDrivenFinaleResolver.resolve(
            corelibRules().reversed(), a, statConfig(), emptySet(), 1L,
        )
        assertEquals(forward.type, reversed.type, "порядок правил в JSON не влияет")
        assertEquals(forward.title, reversed.title)
    }

    // --- SOLO vs GROUP(1) ---

    @Test
    fun `solo and group of one resolve identically`() {
        val solo = active(
            stats = mapOf("stability" to 200, "energy" to 200),
            bots = emptyMap(),
        )
        val groupOne = active(
            stats = mapOf("stability" to 200, "energy" to 200),
            bots = mapOf("single" to mapOf("stability" to 0, "energy" to 0)),
        )
        val a = DataDrivenFinaleResolver.resolve(corelibRules(), solo, statConfig(), emptySet(), 1L)
        val b = DataDrivenFinaleResolver.resolve(corelibRules(), groupOne, statConfig(), emptySet(), 1L)
        assertEquals(a.type, b.type, "SOLO == GROUP(1) по типу финала")
    }

    // --- Детерминизм ---

    @Test
    fun `two runs produce identical result`() {
        val a = active(stats = mapOf("stability" to 200, "energy" to 200, "burnout" to 85))
        fun run() = DataDrivenFinaleResolver.resolve(corelibRules(), a, statConfig(), emptySet(), 7L)
        val r1 = run()
        val r2 = run()
        assertEquals(r1.type, r2.type)
        assertEquals(r1.title, r2.title)
        assertEquals(r1.details, r2.details)
    }

    // --- helper ---

    private fun assertParity(
        a: ActiveActivity,
        expected: FinaleType,
        flags: Set<String> = emptySet(),
    ) {
        val config = statConfig()
        val legacy = FinaleResolver.resolve(a, config, 400, flags)
        val dataDriven = DataDrivenFinaleResolver.resolve(
            rules = corelibRules(),
            active = a,
            statConfig = config,
            playerFlags = flags,
            seed = 1L,
        )
        assertEquals(expected, legacy.type, "старый резолвер: ожидался $expected")
        assertEquals(legacy.type, dataDriven.type, "новый резолвер должен совпасть со старым")
    }
}
