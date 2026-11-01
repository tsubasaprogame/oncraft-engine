package org.oncraft.stat.model

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class StatConfigValidateTest {

    private fun baseParam(id: String, order: Int = 1) = StatParameterSpec(
        id = StatId(id),
        name = id,
        icon = "?",
        displayOrder = order,
        start = 15
    )

    private fun baseSchema(
        parameters: List<StatParameterSpec> = listOf(baseParam("stability")),
        active: Set<StatId> = setOf(StatId("stability")),
        teamThresholds: Map<Int, Int> = mapOf(1 to 240)
    ) = StatSchema(
        parameters = parameters,
        active = active,
        defaultThreshold = 50,
        defaultPersonalFailBelow = 25,
        skewedMin = 25,
        skewedMax = 49,
        teamThresholds = teamThresholds
    )

    private fun baseResources() = ResourceSchema(emptyList())

    private fun baseConfig(
        schema: StatSchema = baseSchema(),
        resources: ResourceSchema = baseResources(),
        roll: StatRollSpec = StatRollSpec()
    ) = StatConfig(schema, resources, roll)

    @Test
    fun valid_config_has_no_issues() {
        assertEquals(emptyList(), baseConfig().validate())
    }

    @Test
    fun active_references_unknown_id_is_error() {
        val schema = baseSchema(
            active = setOf(StatId("stability"), StatId("ghost"))
        )
        val issues = baseConfig(schema = schema).validate()
        assertTrue(issues.any { it.severity == StatSeverity.ERROR && "ghost" in it.message })
    }

    @Test
    fun team_thresholds_missing_player_1_is_error() {
        val schema = baseSchema(teamThresholds = mapOf(2 to 440))
        val issues = baseConfig(schema = schema).validate()
        assertTrue(issues.any { it.severity == StatSeverity.ERROR && "1 player" in it.message })
    }

    @Test
    fun team_threshold_non_positive_is_error() {
        val schema = baseSchema(teamThresholds = mapOf(1 to 0))
        val issues = baseConfig(schema = schema).validate()
        assertTrue(issues.any { it.severity == StatSeverity.ERROR && "must be > 0" in it.message })
    }

    @Test
    fun duplicate_parameter_ids_is_error() {
        val schema = baseSchema(
            parameters = listOf(baseParam("stability", 1), baseParam("stability", 2))
        )
        val issues = baseConfig(schema = schema).validate()
        assertTrue(issues.any { it.severity == StatSeverity.ERROR && "duplicate parameter" in it.message })
    }

    @Test
    fun resource_overlapping_parameter_is_error() {
        val res = ResourceSchema(listOf(
            ResourceSpec(
                id = StatId("stability"),
                name = "x",
                icon = "?",
                kind = StatKind.RESOURCE,
                displayOrder = 1,
                start = 100
            )
        ))
        val issues = baseConfig(resources = res).validate()
        assertTrue(issues.any { it.severity == StatSeverity.ERROR && "both parameters and resources" in it.message })
    }

    @Test
    fun resource_with_kind_parameter_is_error() {
        val res = ResourceSchema(listOf(
            ResourceSpec(
                id = StatId("energy"),
                name = "x",
                icon = "?",
                kind = StatKind.PARAMETER,
                displayOrder = 1,
                start = 100
            )
        ))
        val issues = baseConfig(resources = res).validate()
        assertTrue(issues.any { it.severity == StatSeverity.ERROR && "kind=PARAMETER" in it.message })
    }

    @Test
    fun invalid_roll_spec_failmax_ge_critmin_is_error() {
        val roll = StatRollSpec(failMax = 19, critMin = 19)
        val issues = baseConfig(roll = roll).validate()
        assertTrue(issues.any { it.severity == StatSeverity.ERROR && "failMax" in it.message })
    }

    @Test
    fun default_threshold_le_fail_below_is_error() {
        val schema = baseSchema().copy(
            defaultThreshold = 20,
            defaultPersonalFailBelow = 25
        )
        val issues = baseConfig(schema = schema).validate()
        assertTrue(issues.any { it.severity == StatSeverity.ERROR && "defaultThreshold" in it.message })
    }

    @Test
    fun unused_parameter_is_warning_not_error() {
        val schema = baseSchema(
            parameters = listOf(baseParam("stability"), baseParam("readability", 2)),
            active = setOf(StatId("stability"))
        )
        val issues = baseConfig(schema = schema).validate()
        assertTrue(issues.any { it.severity == StatSeverity.WARNING && "not in active" in it.message })
        assertTrue(issues.none { it.severity == StatSeverity.ERROR })
    }
}
