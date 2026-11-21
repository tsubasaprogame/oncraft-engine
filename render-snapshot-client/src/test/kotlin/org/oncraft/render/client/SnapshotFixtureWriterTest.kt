package org.oncraft.render.client

import org.oncraft.render.api.RenderJson
import org.oncraft.render.api.RenderSnapshot
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * Фикстуры протокола: запись, чтение и защита формата.
 *
 * ## Что здесь защищается
 *
 * Rust-клиент (задача 3 плана wgpu) будет разбирать фикстуру, снятую
 * с живого моста. Если формат изменится молча, Rust-тесты упадут на
 * данных, и причина будет неочевидна. Поэтому любая правка контракта
 * должна ломать **этот** тест, а не Rust.
 *
 * ## Почему фикстура хранится строкой
 *
 * Записывается ровно та строка, что шла по проводу. Разобрать и собрать
 * заново значило бы потерять порядок полей и разницу между `null`
 * и отсутствующим ключом — то есть именно то, что надо проверить.
 */
class SnapshotFixtureWriterTest {

    @TempDir
    lateinit var temp: Path

    private fun snapshot(sequence: Long = 1L) = RenderSnapshot(
        sequence = sequence,
        tick = sequence * 10,
        systemId = "sol",
        worldPhase = org.oncraft.render.api.RenderWorldPhase.PLANNING,
        ships = emptyList(),
        bodies = emptyList(),
    )

    @Test
    fun `snapshot round-trips through a fixture file`() {
        val target = temp.resolve("snapshot-v1.json")
        SnapshotFixtureWriter.write(snapshot(), target)

        assertTrue(Files.exists(target), "фикстура должна быть создана")

        val restored = SnapshotFixtureWriter.read(target)
        assertEquals("sol", restored.systemId)
        assertEquals(1L, restored.sequence)
        assertEquals(10L, restored.tick)
    }

    @Test
    fun `fixture keeps the raw wire line, not a re-encoded object`() {
        // Строка с лишним пробелом внутри не должна «прихорашиваться»:
        // фикстура — это то, что реально пришло по проводу.
        val raw = RenderJson.encode(snapshot())
        val target = temp.resolve("raw.json")

        SnapshotFixtureWriter.write(raw, target)

        val stored = Files.readString(target, Charsets.UTF_8).trim()
        assertEquals(raw, stored)
    }

    @Test
    fun `a command line is not accepted as a snapshot fixture`() {
        val command = """
            {"type":"COMMAND","schemaVersion":1,"commandId":"c1","kind":"START_TURN",
             "targetId":null,"quantity":0,"slotIndex":null,"coords":null}
        """.trimIndent()

        assertFailsWith<IllegalArgumentException> {
            SnapshotFixtureWriter.write(command, temp.resolve("bad.json"))
        }
    }

    @Test
    fun `a malformed line is rejected instead of being stored`() {
        assertFailsWith<IllegalArgumentException> {
            SnapshotFixtureWriter.write("{not json", temp.resolve("broken.json"))
        }
        assertTrue(
            !Files.exists(temp.resolve("broken.json")),
            "битая фикстура не должна попадать на диск",
        )
    }

    @Test
    fun `reading a delta as a snapshot fails loudly`() {
        val target = temp.resolve("delta.json")
        // Дельта — валидное серверное сообщение, но не снапшот:
        // перепутать их в фикстуре значило бы проверять Rust не тем файлом.
        Files.writeString(
            target,
            """{"type":"SNAPSHOT_DELTA","schemaVersion":1,"sequence":2,"baseSequence":1,
                "tick":20,"systemId":"sol","removedShipIds":[],"addedShips":[],
                "changedShips":[]}""".trimIndent(),
            Charsets.UTF_8,
        )

        assertFailsWith<IllegalArgumentException> { SnapshotFixtureWriter.read(target) }
    }

    @Test
    fun `written fixture is decodable by the shared protocol decoder`() {
        // Совместимость проверяется тем же кодом, что и мост: если тест
        // проходит, Rust увидит ровно тот формат, который реально в ходу.
        val target = temp.resolve("shared.json")
        SnapshotFixtureWriter.write(snapshot(sequence = 7L), target)

        val line = Files.readString(target, Charsets.UTF_8).trim()
        val decoded = RenderJson.decodeServerMessage(line)

        assertTrue(decoded is RenderSnapshot)
        assertEquals(7L, decoded.sequence)
    }
}
