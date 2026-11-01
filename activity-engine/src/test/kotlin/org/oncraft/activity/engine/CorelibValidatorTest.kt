package org.oncraft.activity.engine

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import com.fasterxml.jackson.module.kotlin.readValue
import org.junit.jupiter.api.Test
import org.oncraft.activity.model.Activity
import java.io.File
import kotlin.test.assertTrue

class CorelibValidatorTest {

    private val mapper = ObjectMapper()
        .registerModule(KotlinModule.Builder().build())
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

    private val activity: Activity by lazy {
        val file = File(javaClass.classLoader.getResource("corelib.json")!!.file)
        mapper.readValue(file.readText())
    }

    @Test
    fun `all nextStepIds must exist`() {
        val allIds = activity.steps.map { it.id }.toSet()
        val broken = mutableListOf<String>()

        activity.steps.forEach { step ->
            step.choices.forEach { choice ->
                val next = choice.nextStepId
                if (next != null && next !in allIds) {
                    broken += "Step '${step.id}' choice '${choice.id}' -> '$next' (NOT FOUND)"
                }
            }
        }

        assertTrue(broken.isEmpty(), "Broken nextStepIds:\n${broken.joinToString("\n")}")
    }

    @Test
    fun `all steps must be reachable from d0_prologue`() {
        val reachable = mutableSetOf<String>()
        val queue = ArrayDeque<String>()
        queue.add("d0_prologue")

        while (queue.isNotEmpty()) {
            val id = queue.removeFirst()
            if (id in reachable) continue
            reachable.add(id)

            val step = activity.steps.find { it.id == id } ?: continue
            step.choices.forEach { choice ->
                choice.nextStepId?.let { queue.add(it) }
            }
        }

        // Терминальные финальные шаги (finale_submit/refuse/desert) достигаются через FinaleResolver,
        // а не через цепочку шагов — исключаем их из проверки достижимости
        val finaleTerminalSteps = setOf("finale_submit", "finale_refuse", "finale_desert")
        val unreachable = (activity.steps.map { it.id }.toSet() - reachable) - finaleTerminalSteps
        if (unreachable.isNotEmpty()) {
            println("=== All step IDs: ${activity.steps.map { it.id }}")
            println("=== Reachable: $reachable")
            println("=== Unreachable: $unreachable")
        }
        assertTrue(unreachable.isEmpty(), "Unreachable steps:\n${unreachable.joinToString("\n")}")
    }

    @Test
    fun `no duplicate step ids`() {
        val duplicates = activity.steps
            .groupBy { it.id }
            .filterValues { it.size > 1 }
            .keys
        assertTrue(duplicates.isEmpty(), "Duplicate step ids: $duplicates")
    }

    @Test
    fun `no duplicate choice ids within a step`() {
        val issues = mutableListOf<String>()
        activity.steps.forEach { step ->
            val dups = step.choices
                .groupBy { it.id }
                .filterValues { it.size > 1 }
                .keys
            if (dups.isNotEmpty()) issues += "Step '${step.id}' has duplicate choices: $dups"
        }
        assertTrue(issues.isEmpty(), issues.joinToString("\n"))
    }

    @Test
    fun `every day has morning and sleep steps`() {
        val days = activity.steps.mapNotNull { it.day }.distinct().filter { it > 0 }
        val missing = mutableListOf<String>()

        days.forEach { day ->
            val daySteps = activity.steps.filter { it.day == day }
            val hasMorning = daySteps.any { it.id.contains("_morning") }
            val hasSleep = daySteps.any { it.id.contains("_sleep") }
            if (!hasMorning) missing += "Day $day: no _morning step"
            if (!hasSleep) missing += "Day $day: no _sleep step"
        }

        assertTrue(missing.isEmpty(), missing.joinToString("\n"))
    }

    @Test
    fun `all finals are reachable`() {
        // Проверяем, что есть хотя бы один шаг с кнопками финала
        val finaleStep = activity.steps.find { it.id == "d5_final" || it.id == "d5_trigger" }
        assertTrue(finaleStep != null, "No finale step (d5_final or d5_trigger)")

        val finaleChoices = finaleStep!!.choices.map { it.id }
        assertTrue(
            finaleChoices.any { it.contains("submit") },
            "No 'submit' choice in finale step: $finaleChoices"
        )
        assertTrue(
            finaleChoices.any { it.contains("refuse") },
            "No 'refuse' choice in finale step: $finaleChoices"
        )
        assertTrue(
            finaleChoices.any { it.contains("desert") },
            "No 'desert' choice in finale step: $finaleChoices"
        )
    }

    @Test
    fun `all stat actions reference valid stats`() {
        val validStats = setOf("stability", "speed", "compat", "energy", "burnout", "bid")
        val issues = mutableListOf<String>()

        activity.steps.forEach { step ->
            step.choices.forEach { choice ->
                choice.onComplete.forEach { action ->
                    val actionStr = action.toString()
                    if (actionStr.contains("statId=")) {
                        val match = Regex("""statId=([a-z_]+)""").find(actionStr)
                        val stat = match?.groupValues?.get(1)
                        if (stat != null && stat !in validStats && stat != "null") {
                            issues += "Step '${step.id}' choice '${choice.id}' -> unknown stat: '$stat'"
                        }
                    }
                }
            }
        }
        assertTrue(issues.isEmpty(), issues.joinToString("\n"))
    }
}
