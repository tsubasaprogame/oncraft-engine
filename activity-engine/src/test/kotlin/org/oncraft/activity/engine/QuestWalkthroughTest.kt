package org.oncraft.activity.engine

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import com.fasterxml.jackson.module.kotlin.readValue
import org.junit.jupiter.api.Test
import org.oncraft.activity.model.Activity
import org.oncraft.activity.model.ActivityRegistry
import org.oncraft.activity.model.ActivityState
import org.oncraft.activity.model.StepPhase
import java.io.File

/**
 * TD-227: СИМУЛЯТОР ПРОХОЖДЕНИЯ — то, что видит игрок на каждом клике.
 *
 * В отличие от [CorelibValidatorTest] (проверяет структуру JSON) и
 * [FinaleBalanceTest] (гоняет финалы по стратегиям), этот тест печатает
 * ПОЛНЫЙ пользовательский путь: шаг → текст → кнопки → куда ведёт.
 *
 * Зачем: три раунда подряд баги находились только в игре («Без сна ведёт
 * не туда», «обучение не появляется», «кнопки бьют вразнобой»), потому что
 * никто не смотрел на граф переходов целиком.
 *
 * Запуск с выводом:
 *   ./gradlew :activity-engine:test --tests "*QuestWalkthroughTest*" -i
 * Отчёт пишется в build/quest-walkthrough.txt
 */
class QuestWalkthroughTest {

    private val mapper = ObjectMapper()
        .registerModule(KotlinModule.Builder().build())
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

    private val activity: Activity by lazy {
        val file = File(javaClass.classLoader.getResource("corelib.json")!!.file)
        mapper.readValue(file.readText())
    }

    @Test
    fun `print full walkthrough of every reachable step`() {
        val out = StringBuilder()
        val steps = activity.steps.associateBy { it.id }

        out.appendLine("=".repeat(90))
        out.appendLine("ПРОХОЖДЕНИЕ corelib — что видит игрок")
        out.appendLine("=".repeat(90))
        out.appendLine()

        // Обходим в порядке появления в JSON — так читается как сценарий.
        activity.steps.forEach { step ->
            out.appendLine("-".repeat(90))
            out.appendLine("ШАГ: ${step.id}")
            out.appendLine("  день=${step.day}  фаза=${step.phase}")
            val scene = step.sceneText ?: ""
            if (scene.isBlank()) {
                out.appendLine("  !! ТЕКСТА НЕТ")
            } else {
                out.appendLine("  ТЕКСТ (${scene.length} симв):")
                scene.lines().forEach { out.appendLine("    | $it") }
            }
            if (step.choices.isEmpty()) {
                out.appendLine("  КНОПОК НЕТ — терминальный шаг")
            } else {
                out.appendLine("  КНОПКИ:")
                step.choices.forEach { c ->
                    val target = c.nextStepId
                    val t = target?.let { steps[it] }
                    val targetInfo = when {
                        target == null -> "ЗАВЕРШЕНИЕ"
                        t == null -> "!!! ШАГ НЕ СУЩЕСТВУЕТ: $target"
                        else -> "$target [${t.phase} d${t.day}]"
                    }
                    val acts = c.onComplete.map { it.type.name }
                    out.appendLine("    • «${c.text}»  →  $targetInfo")
                    if (acts.isNotEmpty()) {
                        out.appendLine("        действия: ${acts.joinToString(", ")}")
                    }
                }
            }
            out.appendLine()
        }

        out.appendLine("=".repeat(90))
        out.appendLine("ПРОВЕРКИ")
        out.appendLine("=".repeat(90))

        // 1. Каждый шаг с CHOICE должен иметь кнопки
        val noButtons = activity.steps.filter {
            it.condition.type.name == "CHOICE" && it.choices.isEmpty()
        }
        out.appendLine("1. Шаги CHOICE без кнопок (софтлок): ${noButtons.size}")
        noButtons.forEach { out.appendLine("   !! ${it.id}") }

        // 2. Все шаги с фазой EVENING должны иметь текст, отличный от «Ночь»
        val evenings = activity.steps.filter { it.phase == StepPhase.EVENING }
        out.appendLine("2. Шаги EVENING (${evenings.size}): ведут ли тексты правильно?")
        evenings.forEach { s ->
            val first = s.sceneText?.lines()?.firstOrNull()?.take(50) ?: "<нет текста>"
            out.appendLine("   ${s.id}: $first")
        }

        // 3. Структура дня: MORNING → SLEEP → (EVENING) → NIGHT_LORE
        out.appendLine("3. Поток по дням:")
        val byDay = activity.steps.groupBy { it.day }.toSortedMap()
        byDay.forEach { (day, list) ->
            val seq = list.map { "${it.id}:${it.phase}" }.joinToString(" → ")
            out.appendLine("   день $day: $seq")
        }

        // 4. Кнопки «Поздно»/«Без сна»: куда ведут и есть ли NO_SLEEP
        out.appendLine("4. Кнопки сна:")
        activity.steps.filter { it.id.endsWith("_sleep") }.forEach { s ->
            s.choices.forEach { c ->
                val hasNoSleep = c.onComplete.any { it.type.name == "NO_SLEEP" }
                val marker = when {
                    c.id.contains("nosleep") && !hasNoSleep -> " !! НЕТ NO_SLEEP"
                    c.id.contains("late") && hasNoSleep -> " !! ЛИШНИЙ NO_SLEEP"
                    else -> ""
                }
                out.appendLine("   ${c.id} → ${c.nextStepId}$marker")
            }
        }

        val report = out.toString()
        println(report)
        writeReport(report)
    }

    @Test
    fun `no step is a dead end without text`() {
        val empty = activity.steps.filter { it.sceneText.isNullOrBlank() }
        kotlin.test.assertTrue(
            empty.isEmpty(),
            "Шаги без текста: ${empty.map { it.id }}",
        )
    }

    @Test
    fun `every sleep button either leads to night or has NO_SLEEP`() {
        val problems = mutableListOf<String>()
        activity.steps.filter { it.id.endsWith("_sleep") }.forEach { step ->
            step.choices.forEach { c ->
                val next = c.nextStepId ?: return@forEach
                val hasNoSleep = c.onComplete.any { it.type.name == "NO_SLEEP" }
                val leadsEvening = next.contains("_evening")
                // «Поздно»/«Без сна» обязаны иметь NO_SLEEP только если претендуют
                // на ролл. «Поздно» — половинное действие без ролла, это норма.
                if (c.id.contains("nosleep") && !hasNoSleep) {
                    problems += "${step.id}.${c.id}: нет NO_SLEEP, но это 'Без сна'"
                }
                if (c.id.contains("nosleep") && leadsEvening && !hasNoSleep) {
                    problems += "${step.id}.${c.id}: ведёт в вечер без ролла"
                }
            }
        }
        kotlin.test.assertTrue(problems.isEmpty(), problems.joinToString("\n"))
    }

    private fun writeReport(text: String) {
        val candidates = listOf(
            File("build/quest-walkthrough.txt"),
            File("../build/quest-walkthrough.txt"),
            File("activity-engine/build/quest-walkthrough.txt"),
        )
        candidates.forEach { f ->
            runCatching {
                f.parentFile?.mkdirs()
                f.writeText(text)
                println("[walkthrough] отчёт записан: ${f.absolutePath}")
                return
            }
        }
    }
}
