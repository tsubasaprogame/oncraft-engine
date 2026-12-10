package org.oncraft.world.db

import java.nio.file.Path
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WorldDbEntityTest {

    private lateinit var database: WorldDatabase

    @BeforeTest
    fun setUp() {
        val path: Path = TestDirs.create("entities").resolve("world.db")
        database = WorldDatabase.open(path)
        database.createWorld(PocketWorldMeta("alpha", "Alpha", 1L, 0L))
    }

    @AfterTest
    fun tearDown() {
        database.close()
    }

    @Test
    fun `listEntities is ordered by entity index then generation`() {
        database.putEntity(EntityRecord("alpha", 2, 0, """{"name":"c"}"""))
        database.putEntity(EntityRecord("alpha", 0, 3, """{"name":"b"}"""))
        database.putEntity(EntityRecord("alpha", 0, 1, """{"name":"a"}"""))

        val keys = database.listEntities("alpha").map { it.entityIndex to it.generation }
        assertEquals(listOf(0 to 1, 0 to 3, 2 to 0), keys)
    }

    @Test
    fun `entity snapshot round-trips exact index generation and JSON`() {
        val entity = EntityRecord(
            worldId = "alpha",
            entityIndex = 17,
            generation = 42,
            componentsJson = """{"Position":{"x":1.5},"Name":"Тест"}""",
        )

        database.putEntity(entity)

        assertEquals(entity, database.getEntity("alpha", 17, 42))
        assertNull(database.getEntity("alpha", 17, 41))
        assertNull(database.getEntity("alpha", 18, 42))
    }

    @Test
    fun `putEntity upserts the exact key`() {
        database.putEntity(EntityRecord("alpha", 1, 1, """{"v":1}"""))
        database.putEntity(EntityRecord("alpha", 1, 1, """{"v":2}"""))

        assertEquals("""{"v":2}""", database.getEntity("alpha", 1, 1)?.componentsJson)
        assertEquals(1, database.listEntities("alpha").size)
    }

    @Test
    fun `replaceEntities applies the ordered set atomically`() {
        database.putEntity(EntityRecord("alpha", 9, 9, """{"old":true}"""))

        database.replaceEntities(
            "alpha",
            listOf(
                EntityRecord("alpha", 2, 0, """{"v":2}"""),
                EntityRecord("alpha", 0, 1, """{"v":1}"""),
            ),
        )

        assertEquals(
            listOf(
                EntityRecord("alpha", 0, 1, """{"v":1}"""),
                EntityRecord("alpha", 2, 0, """{"v":2}"""),
            ),
            database.listEntities("alpha"),
        )
        assertNull(database.getEntity("alpha", 9, 9))
    }

    @Test
    fun `replaceEntities rolls back on a duplicate key`() {
        val original = EntityRecord("alpha", 0, 0, """{"old":true}""")
        database.putEntity(original)

        val error = assertFailsWith<WorldDbException> {
            database.replaceEntities(
                "alpha",
                listOf(
                    EntityRecord("alpha", 1, 0, """{"a":1}"""),
                    EntityRecord("alpha", 1, 0, """{"a":2}"""),
                ),
            )
        }

        assertEquals(WorldDbErrorCode.INVALID, error.code)
        assertEquals(listOf(original), database.listEntities("alpha"))
        assertNull(database.getEntity("alpha", 1, 0))
    }

    @Test
    fun `replaceEntities rejects a foreign world record and rolls back`() {
        val original = EntityRecord("alpha", 0, 0, """{"old":true}""")
        database.putEntity(original)

        val error = assertFailsWith<WorldDbException> {
            database.replaceEntities(
                "alpha",
                listOf(
                    EntityRecord("alpha", 1, 0, """{"a":1}"""),
                    EntityRecord("other", 2, 0, """{"a":2}"""),
                ),
            )
        }

        assertEquals(WorldDbErrorCode.INVALID, error.code)
        assertEquals(listOf(original), database.listEntities("alpha"))
        assertTrue(database.getEntity("alpha", 1, 0) == null)
    }
}
