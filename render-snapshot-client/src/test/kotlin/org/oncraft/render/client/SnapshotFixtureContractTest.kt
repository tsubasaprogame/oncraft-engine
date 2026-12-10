package org.oncraft.render.client

import org.oncraft.render.api.RenderJson
import org.oncraft.render.api.RenderSnapshot
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Страж формата протокола на закоммиченной фикстуре.
 *
 * ## Зачем тест читает файл из репозитория
 *
 * `render-snapshot-client/fixtures/snapshot-v1.json` снят с живого
 * `:render-bridge` и лежит в репозитории. Rust-клиент (задача 3 плана wgpu)
 * будет разбирать именно его. Если формат изменится молча — поле
 * переименовано, `null` превратился в отсутствующий ключ, поменялся
 * тип, — сломается Rust, и причина будет неочевидна.
 *
 * Поэтому любая правка контракта обязана валить **этот** тест. Он и есть
 * точка, где расхождение обнаруживается сразу, а не через месяц.
 *
 * ## Почему проверки не «снимок всего файла»
 *
 * Точное сравнение с эталонной строкой ломается от любой безобидной
 * правки порядка полей и провоцирует «обновить эталон» не глядя.
 * Проверяется то, что действительно является контрактом: наличие полей,
 * их типы и значения, которые мост обязан присылать.
 */
class SnapshotFixtureContractTest {

    private val fixture: Path = Paths.get("fixtures/snapshot-v1.json")

    private fun rawLine(): String {
        assertTrue(Files.exists(fixture), "фикстура протокола отсутствует: $fixture")
        return Files.readString(fixture, Charsets.UTF_8).trim()
    }

    @Test
    fun `fixture decodes as a snapshot with the shared decoder`() {
        val decoded = RenderJson.decodeServerMessage(rawLine())

        assertTrue(decoded is RenderSnapshot, "фикстура должна содержать снапшот")
    }

    @Test
    fun `fixture carries the fields rust will rely on`() {
        val snapshot = RenderJson.decodeServerMessage(rawLine()) as RenderSnapshot

        assertEquals(1L, snapshot.sequence, "sequence: монотонный номер кадра")
        assertEquals(0L, snapshot.tick, "tick: игровое время")
        assertEquals("sol", snapshot.systemId, "systemId: система")
        assertEquals(1, snapshot.ships.size, "в фикстуре должен быть корабль игрока")

        val player = snapshot.ships.single()
        assertTrue(player.player, "корабль игрока обязан быть помечен player=true")
        assertEquals(200, player.maxHullHp, "maxHullHp: паспорт корабля")
        assertTrue(player.modelId.isNotBlank(), "modelId нужен рендеру для выбора меша")
        assertTrue(player.modules.isNotEmpty(), "модули нужны для оружия и энергии")
    }

    @Test
    fun `fixture lists bodies so the scene is not empty`() {
        val snapshot = RenderJson.decodeServerMessage(rawLine()) as RenderSnapshot

        assertEquals(11, snapshot.bodies.size, "11 небесных тел в sol")
        assertTrue(
            snapshot.bodies.all { it.id.isNotBlank() },
            "у каждого тела должен быть id",
        )
    }

    @Test
    fun `fixture is valid single-line json lines`() {
        // JSON Lines: один кадр — одна строка. Перевод строки внутри
        // сломал бы разбор на любой стороне, включая Rust.
        val line = rawLine()

        assertTrue(line.startsWith("{"), "строка должна начинаться с объекта")
        assertTrue(line.endsWith("}"), "строка должна заканчиваться объектом")
        assertTrue(!line.contains("\n"), "внутри фикстуры не должно быть переводов строк")
    }

    @Test
    fun `fixture survives a round trip through the encoder`() {
        // Кодировщик моста и декодер клиента обязаны сходиться: если
        // round-trip меняет данные, Rust увидит не то, что прислал Kotlin.
        val snapshot = RenderJson.decodeServerMessage(rawLine()) as RenderSnapshot

        val reencoded = RenderJson.encode(snapshot)
        val restored = RenderJson.decodeServerMessage(reencoded)

        assertEquals(snapshot, restored)
    }
}
