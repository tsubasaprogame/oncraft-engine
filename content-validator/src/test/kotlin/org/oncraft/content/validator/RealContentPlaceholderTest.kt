package org.oncraft.content.validator

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.oncraft.activity.model.Activity

/**
 * ACTIVITY Фаза 6: валидатор плейсхолдеров работает на **реальном контенте**.
 *
 * Аудит 2026-10-27 нашёл: `PlaceholderValidator` был написан и покрыт
 * тестами, но не вызывался ниоткуда, кроме теста. Опечатка `{credits_total}`
 * дошла бы до игрока.
 *
 * Здесь валидатор прогоняется по всем файлам `content/activities/`.
 * Третий тест — контрольный: он ломает копию реального файла и требует,
 * чтобы ошибка была найдена. Без него «0 ошибок» могло бы означать
 * «валидатор ничего не проверяет».
 */
class RealContentPlaceholderTest {

    private val mapper = ObjectMapper().registerModule(KotlinModule.Builder().build())

    private fun projectRoot(): Path {
        var dir = Path.of("").toAbsolutePath()
        while (!Files.exists(dir.resolve("settings.gradle.kts"))) {
            dir = dir.parent ?: error("project root not found")
        }
        return dir
    }

    private fun loadAll(): List<Pair<String, Activity>> {
        val dir = projectRoot().resolve("content/activities")
        assumeTrue(Files.isDirectory(dir), "Missing private content directory: $dir")
        return Files.list(dir).use { s ->
            s.filter { it.toString().endsWith(".json") }
                .map { it.fileName.toString() to mapper.readValue(Files.readString(it), Activity::class.java) }
                .toList()
        }
    }

    @Test
    fun `content has no placeholder errors`() {
        val problems = loadAll().flatMap { (name, act) ->
            PlaceholderValidator.validate(act)
                .filter { it.severity == Severity.ERROR }
                .map { "$name: ${it.message} (${it.value})" }
        }

        assertTrue(problems.isEmpty(), "Ошибки плейсхолдеров в контенте:\n${problems.joinToString("\n")}")
    }

    @Test
    fun `detective uses placeholders and they are valid`() {
        val act = loadAll().first { it.first == "detective_case.json" }.second
        val texts = act.steps.mapNotNull { it.sceneText }

        assertTrue(
            texts.any { it.contains("{credits}") },
            "Детектив должен использовать {credits} — иначе фича не проверена контентом",
        )
        assertTrue(PlaceholderValidator.validate(act).isEmpty())
    }

    @Test
    fun `validator reports a typo in a copy of real content`() {
        val act = loadAll().first { it.first == "detective_case.json" }.second
        val broken = act.copy(
            steps = act.steps.map { step ->
                step.copy(sceneText = step.sceneText?.replace("{credits}", "{credits_TYPO}"))
            },
        )

        val issues = PlaceholderValidator.validate(broken).filter { it.severity == Severity.ERROR }

        assertTrue(issues.isNotEmpty(), "Валидатор обязан ловить опечатку")
        assertTrue(issues.any { it.value == "{credits_TYPO}" }, "Опечатка должна быть названа")
    }
}
