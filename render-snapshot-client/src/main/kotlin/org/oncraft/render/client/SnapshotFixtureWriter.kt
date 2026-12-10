package org.oncraft.render.client

import org.oncraft.render.api.RenderJson
import org.oncraft.render.api.RenderSnapshot
import java.nio.file.Files
import java.nio.file.Path

/**
 * Запись реальных снапшотов в фикстуры протокола.
 *
 * ## Зачем фикстуры из живого моста, а не написанные руками
 *
 * Rust-клиент (задача 3 плана wgpu) должен разбирать **тот же JSON**, что
 * присылает `:render-bridge`. Фикстура, сочинённая по схеме вручную,
 * проверяет только воображение автора: пропущенное поле, другой порядок
 * или иное представление `null` всплывёт уже в Rust-тестах, и причина
 * будет неочевидна.
 *
 * Поэтому фикстура снимается с живого моста и коммитится в репозиторий.
 * Rust-сторона сверяется с ней, а Kotlin-сторона держит тест, который
 * падает, если формат разошёлся.
 *
 * ## Почему строка, а не объект
 *
 * Фикстура — это **ровно та строка**, которая шла по проводу. Если её
 * сначала разобрать и записать заново, теряется то, что как раз надо
 * проверить: порядок полей, `null` против отсутствия, экранирование.
 */
object SnapshotFixtureWriter {

    /**
     * Записать строку снапшота как фикстуру.
     *
     * Строка проверяется разбором: битую фикстуру нельзя класть в репозиторий,
     * иначе Rust-тесты будут падать на данных, а не на коде.
     *
     * @throws IllegalArgumentException если строка не является снапшотом
     *   поддерживаемой схемы
     */
    fun write(rawLine: String, target: Path) {
        // Разбор обёрнут: Jackson бросает JsonParseException, а вызывающему
        // нужен один предсказуемый тип. Иначе проверка «битую фикстуру
        // не пишем» зависит от того, какая библиотека внутри.
        val decoded = decodeOrNull(rawLine)
            ?: throw IllegalArgumentException("Строка не является серверным сообщением: ${rawLine.take(80)}")
        require(decoded is RenderSnapshot) {
            "Ожидался снапшот, получено ${decoded::class.simpleName}"
        }
        Files.createDirectories(target.parent)
        Files.writeString(target, rawLine.trimEnd() + "\n", Charsets.UTF_8)
    }

    /** Записать снапшот, закодировав его тем же кодировщиком, что и мост. */
    fun write(snapshot: RenderSnapshot, target: Path) {
        write(RenderJson.encode(snapshot), target)
    }

    /**
     * Прочитать фикстуру и вернуть снапшот.
     *
     * Используется тестами: если файл перестал разбираться, это ломает
     * совместимость, и узнать об этом надо здесь, а не в Rust.
     */
    fun read(target: Path): RenderSnapshot {
        val line = Files.readString(target, Charsets.UTF_8).trim()
        val decoded = decodeOrNull(line)
            ?: throw IllegalArgumentException("Фикстура $target не разбирается как серверное сообщение")
        require(decoded is RenderSnapshot) {
            "Фикстура $target содержит ${decoded::class.simpleName}, а не снапшот"
        }
        return decoded
    }

    /** Разбор с приведением любого сбоя к null: тип ошибки решает вызывающий. */
    private fun decodeOrNull(line: String): Any? =
        runCatching { RenderJson.decodeServerMessage(line) }.getOrNull()
}
