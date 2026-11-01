package org.oncraft.replay.save

import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * TD-230 Фаза 3: автосейв.
 *
 * Главное требование — **не падать**. Автосейв пишется в моменты, когда игрок
 * не ждёт, и исключение здесь означает потерю сохранения (или сессии).
 * Поэтому каждый негативный сценарий проверяется явно: нет файла, файл битый,
 * формат новее, нечитаемый резерв.
 */
class AutoSaveServiceTest {

    private val dir: Path = createTempDirectory("oncraft-autosave")

    @AfterTest
    fun cleanUp() {
        runCatching {
            Files.walk(dir).sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
        }
    }

    private fun service() = AutoSaveService(dir)

    private fun save(tick: Long = 100, seed: Long = 42, system: String = "sol") = AutoSave(
        tick = tick,
        seed = seed,
        systemId = system,
        systemState = "{\"systemId\":\"sol\",\"tick\":$tick}",
        playerState = "{\"credits\":100}",
        createdAtUtc = "2026-10-22T00:00:00Z",
    )

    @Test
    fun `written save can be read back identically`() {
        val svc = service()

        assertTrue(svc.write(save()))
        val loaded = svc.read()

        assertNotNull(loaded)
        assertEquals(100L, loaded.tick)
        assertEquals(42L, loaded.seed)
        assertEquals("sol", loaded.systemId)
        assertEquals(AutoSave.CURRENT_FORMAT_VERSION, loaded.formatVersion)
    }

    @Test
    fun `read returns null when no file exists`() {
        assertNull(service().read(), "отсутствие автосейва — штатная ситуация, не ошибка")
        assertFalse(service().exists())
    }

    @Test
    fun `exists reports after write and after delete`() {
        val svc = service()
        assertFalse(svc.exists())

        svc.write(save())
        assertTrue(svc.exists())

        svc.delete()
        assertFalse(svc.exists())
    }

    @Test
    fun `corrupted file falls back to the backup`() {
        val svc = service()
        svc.write(save(tick = 1))
        // Второй write сдвигает первую версию в .bak
        svc.write(save(tick = 2))

        // Портим основной файл — читатель обязан взять резерв.
        Files.writeString(dir.resolve("autosave.json"), "{ broken json")

        val loaded = svc.read()

        assertNotNull(loaded, "резерв спасает от порчи основного файла")
        assertEquals(1L, loaded.tick, "в резерве предыдущая версия")
    }

    @Test
    fun `newer format version is refused predictably`() {
        val svc = service()
        svc.write(save())
        val path = dir.resolve("autosave.json")
        val text = Files.readString(path)
            .replace(
                "\"formatVersion\" : ${AutoSave.CURRENT_FORMAT_VERSION}",
                "\"formatVersion\" : 999",
            )
        Files.writeString(path, text)

        assertNull(
            svc.read(),
            "файл новее читателя — предсказуемый отказ, а не падение разбора",
        )
    }

    @Test
    fun `no temp file is left after a successful write`() {
        val svc = service()
        svc.write(save())

        assertFalse(
            Files.exists(dir.resolve("autosave.json.tmp")),
            "временный файл убран после перемещения",
        )
    }

    @Test
    fun `write overwrites previous save`() {
        val svc = service()
        svc.write(save(tick = 10))
        svc.write(save(tick = 20))

        assertEquals(20L, svc.read()?.tick)
    }

    @Test
    fun `directory is created on demand`() {
        val nested = dir.resolve("a").resolve("b")
        val svc = AutoSaveService(nested)

        assertTrue(svc.write(save()))
        assertTrue(Files.exists(nested.resolve("autosave.json")))
    }

    @Test
    fun `json round-trip helpers keep nested structures`() {
        val svc = service()
        val data = mapOf("ships" to listOf("a", "b"), "tick" to 7)

        val json = svc.toJson(data)
        val back = svc.fromJson(json, Map::class.java)

        assertTrue(json.contains("\"tick\":7"), "ключи в стабильном порядке")
        assertEquals(7, back["tick"])
    }

    @Test
    fun `backup is created only when a previous save exists`() {
        val svc = service()
        svc.write(save(tick = 1))

        assertFalse(Files.exists(dir.resolve("autosave.json.bak")), "первая запись без резерва")

        svc.write(save(tick = 2))
        assertTrue(Files.exists(dir.resolve("autosave.json.bak")), "вторая запись делает резерв")
    }
}
