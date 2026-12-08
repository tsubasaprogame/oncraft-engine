package org.oncraft.editor.edit

import java.nio.file.Files
import java.nio.file.Path
import java.util.Comparator
import org.junit.jupiter.api.Test
import org.oncraft.editor.data.SceneDocumentEditorSource
import org.oncraft.scene.model.SceneComponent
import org.oncraft.scene.model.SceneDocument
import org.oncraft.scene.model.SceneDocumentService
import org.oncraft.scene.model.SceneEntity
import org.oncraft.scene.model.ScenePropertyValue
import org.oncraft.scene.model.SceneTransform
import org.oncraft.scene.model.SceneVector3
import org.oncraft.scene.reflection.BuiltInSceneDescriptors
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

class SceneEditSessionTest {

    private val service = SceneDocumentService()

    private fun baseDocument(): SceneDocument = SceneDocument(
        id = "edit-test",
        name = "Edit Test",
        entities = listOf(
            SceneEntity(id = "world", name = "World", order = 0),
            SceneEntity(
                id = "water",
                name = "Water",
                parentId = "world",
                order = 0,
                transform = SceneTransform(position = SceneVector3(0.0, 24.5, 0.0)),
                components = mapOf(
                    BuiltInSceneDescriptors.WATER to SceneComponent(
                        properties = mapOf(
                            "enabled" to ScenePropertyValue.boolean(true),
                            "waterLevel" to ScenePropertyValue.float(24.5),
                        ),
                    ),
                ),
            ),
            SceneEntity(
                id = "terrain",
                name = "Terrain",
                parentId = "world",
                order = 1,
                components = mapOf(
                    BuiltInSceneDescriptors.TERRAIN to SceneComponent(
                        properties = mapOf(
                            "chunksX" to ScenePropertyValue.integer(64),
                            "chunkCount" to ScenePropertyValue.integer(4096),
                        ),
                    ),
                ),
            ),
            SceneEntity(
                id = "lighting",
                name = "Lighting",
                parentId = "world",
                order = 2,
                components = mapOf(
                    BuiltInSceneDescriptors.LIGHTING to SceneComponent(
                        properties = mapOf(
                            "shadowResolution" to ScenePropertyValue.integer(2048),
                        ),
                    ),
                ),
            ),
        ),
    )

    private fun tempSceneFile(doc: SceneDocument = baseDocument()): Path {
        val dir = Files.createTempDirectory("editor-edit-session")
        val path = dir.resolve("edit-test.scene.json")
        service.save(path, doc).getOrThrow()
        return path
    }

    private fun session(path: Path? = null, doc: SceneDocument = baseDocument()): SceneEditSession =
        SceneEditSession(doc, service = service, path = path)

    @Test
    fun `transform property rename and active commands are copy on write`() {
        val original = baseDocument()
        val session = session(tempSceneFile(original), original)
        val idsBefore = session.document.entities.map { it.id }

        val moved = session.execute(
            SceneEditCommand.SetTransform(
                "water",
                TransformChannel.POSITION,
                SceneVector3(1.0, 2.0, 3.0),
            ),
        )
        assertTrue(moved is SceneEditOutcome.Applied)
        assertEquals(SceneVector3(1.0, 2.0, 3.0), session.document.entity("water")?.transform?.position)
        assertEquals(24.5, original.entity("water")?.transform?.position?.y)
        assertEquals(idsBefore, session.document.entities.map { it.id })
        assertNotSame(original, session.document)

        val level = session.execute(
            SceneEditCommand.SetProperty(
                entityId = "water",
                componentId = BuiltInSceneDescriptors.WATER,
                propertyName = "waterLevel",
                value = ScenePropertyValue.float(30.0),
            ),
        )
        assertTrue(level is SceneEditOutcome.Applied)
        assertEquals(30.0, session.document.entity("water")?.property("water", "waterLevel")?.number)
        assertEquals(24.5, original.entity("water")?.property("water", "waterLevel")?.number)

        assertTrue(
            session.execute(SceneEditCommand.RenameEntity("water", "Lake")) is SceneEditOutcome.Applied,
        )
        assertEquals("Lake", session.document.entity("water")?.name)

        assertTrue(
            session.execute(SceneEditCommand.SetEntityActive("water", false)) is SceneEditOutcome.Applied,
        )
        assertEquals(false, session.document.entity("water")?.active)
        assertTrue(original.entity("water")?.active == true)
        assertEquals(4, session.undoDepth)
    }

    @Test
    fun `undo redo and revert restore documents and dirty state`() {
        val path = tempSceneFile()
        val session = session(path)
        val baseline = session.document

        session.execute(SceneEditCommand.RenameEntity("water", "Lake"))
        assertTrue(session.dirty)
        assertTrue(session.canUndo)

        assertTrue(session.undo() is SceneEditOutcome.Applied)
        assertEquals(baseline, session.document)
        assertFalse(session.dirty)
        assertTrue(session.canRedo)

        assertTrue(session.redo() is SceneEditOutcome.Applied)
        assertEquals("Lake", session.document.entity("water")?.name)
        assertTrue(session.dirty)

        session.execute(SceneEditCommand.SetEntityActive("water", false))
        assertTrue(session.revertAll() is SceneEditOutcome.Applied)
        assertEquals(baseline, session.document)
        assertFalse(session.dirty)
        assertFalse(session.canUndo)
        assertFalse(session.canRedo)
    }

    @Test
    fun `history is bounded`() {
        val session = SceneEditSession(
            initialDocument = baseDocument(),
            service = service,
            path = tempSceneFile(),
            historyLimit = 3,
        )

        repeat(5) { index ->
            val result = session.execute(SceneEditCommand.RenameEntity("water", "Lake $index"))
            assertTrue(result is SceneEditOutcome.Applied)
        }

        assertEquals(3, session.undoDepth)
        assertTrue(session.undo() is SceneEditOutcome.Applied)
        assertTrue(session.undo() is SceneEditOutcome.Applied)
        assertTrue(session.undo() is SceneEditOutcome.Applied)
        assertFalse(session.canUndo)
        assertEquals("Lake 1", session.document.entity("water")?.name)
        assertTrue(session.undo() is SceneEditOutcome.Rejected)
    }

    @Test
    fun `invalid transform property enum and name are rejected atomically`() {
        val original = baseDocument()
        val session = session(tempSceneFile(original), original)

        val nonFinite = session.execute(
            SceneEditCommand.SetTransform(
                "water",
                TransformChannel.POSITION,
                SceneVector3(Double.NaN, 0.0, 0.0),
            ),
        )
        assertRejected(nonFinite, SceneEditErrorCode.NON_FINITE_VALUE)

        val negativeScale = session.execute(
            SceneEditCommand.SetTransform(
                "water",
                TransformChannel.SCALE,
                SceneVector3(-1.0, 1.0, 1.0),
            ),
        )
        assertRejected(negativeScale, SceneEditErrorCode.OUT_OF_RANGE)

        val wrongType = session.execute(
            SceneEditCommand.SetProperty(
                "water",
                BuiltInSceneDescriptors.WATER,
                "waterLevel",
                ScenePropertyValue.string("30"),
            ),
        )
        assertRejected(wrongType, SceneEditErrorCode.INVALID_TYPE)

        val range = session.execute(
            SceneEditCommand.SetProperty(
                "water",
                BuiltInSceneDescriptors.WATER,
                "waterLevel",
                ScenePropertyValue.float(1_000_000_000.0),
            ),
        )
        assertRejected(range, SceneEditErrorCode.OUT_OF_RANGE)

        val enum = session.execute(
            SceneEditCommand.SetProperty(
                "lighting",
                BuiltInSceneDescriptors.LIGHTING,
                "shadowResolution",
                ScenePropertyValue.integer(1234),
            ),
        )
        assertRejected(enum, SceneEditErrorCode.INVALID_ENUM)

        val readOnly = session.execute(
            SceneEditCommand.SetProperty(
                "terrain",
                BuiltInSceneDescriptors.TERRAIN,
                "chunkCount",
                ScenePropertyValue.integer(2),
            ),
        )
        assertRejected(readOnly, SceneEditErrorCode.READ_ONLY_FIELD)

        val blank = session.execute(SceneEditCommand.RenameEntity("water", "   "))
        assertRejected(blank, SceneEditErrorCode.BLANK_NAME)

        val unknown = session.execute(SceneEditCommand.SetEntityActive("missing", false))
        assertRejected(unknown, SceneEditErrorCode.UNKNOWN_ENTITY)

        assertEquals(original, session.document)
        assertFalse(session.dirty)
        assertFalse(session.canUndo)
    }

    @Test
    fun `bundled read only session refuses edit and save without touching the file`() {
        val path = SceneDocumentEditorSource.defaultScenePath()
            ?: error("bundled scene resource is not on the test classpath")
        val bytes = Files.readAllBytes(path)
        val document = service.load(path).getOrThrow()
        val session = SceneEditSession(
            initialDocument = document,
            service = service,
            path = path,
            readOnlyReason = SceneDocumentEditorSource.BUNDLED_READ_ONLY_REASON,
        )

        assertFalse(session.editable)
        assertFalse(session.saveEnabled)
        assertEquals(
            SceneDocumentEditorSource.BUNDLED_READ_ONLY_REASON,
            session.saveBlockedReason,
        )

        val edit = session.execute(SceneEditCommand.RenameEntity("water", "Lake"))
        assertRejected(edit, SceneEditErrorCode.READ_ONLY_DOCUMENT)
        val saved = session.save()
        assertTrue(saved is SceneSaveOutcome.Failed)
        assertEquals(SceneEditErrorCode.READ_ONLY_DOCUMENT, (saved as SceneSaveOutcome.Failed).error.code)

        assertTrue(bytes.contentEquals(Files.readAllBytes(path)), "read-only scene bytes changed")
        assertFalse(Files.exists(path.resolveSibling(path.fileName.toString() + ".tmp")))
    }

    @Test
    fun `save round trip uses the atomic service and clears dirty`() {
        val path = tempSceneFile()
        val session = session(path)
        session.execute(
            SceneEditCommand.SetProperty(
                "water",
                BuiltInSceneDescriptors.WATER,
                "waterLevel",
                ScenePropertyValue.float(31.5),
            ),
        )
        assertEquals(true, session.dirty)

        val outcome = session.save()
        assertTrue(outcome is SceneSaveOutcome.Saved)
        assertEquals(path, (outcome as SceneSaveOutcome.Saved).path)
        assertFalse(session.dirty)
        assertTrue(Files.exists(path))
        assertFalse(Files.exists(path.resolveSibling(path.fileName.toString() + ".tmp")))

        val reloaded = service.load(path).getOrThrow()
        assertEquals(31.5, reloaded.entity("water")?.property("water", "waterLevel")?.number)
        assertEquals(baseDocument().entities.map { it.id }, reloaded.entities.map { it.id })
    }

    @Test
    fun `save without a writable target keeps the document`() {
        val session = SceneEditSession(baseDocument(), service = service)
        val before = session.document
        session.execute(SceneEditCommand.RenameEntity("water", "Lake"))

        val outcome = session.save()
        assertTrue(outcome is SceneSaveOutcome.Failed)
        assertEquals(SceneEditErrorCode.NO_SAVE_TARGET, (outcome as SceneSaveOutcome.Failed).error.code)
        assertEquals("Lake", session.document.entity("water")?.name)
        assertTrue(session.dirty)
        assertSame(before.entity("terrain"), session.document.entity("terrain"))
    }

    private fun assertRejected(outcome: SceneEditOutcome, code: SceneEditErrorCode) {
        assertTrue(outcome is SceneEditOutcome.Rejected, "expected rejection but was $outcome")
        assertEquals(code, (outcome as SceneEditOutcome.Rejected).error.code)
    }

    @Suppress("unused")
    private fun deleteRecursively(dir: Path) {
        Files.walk(dir).use { stream ->
            stream.sorted(Comparator.reverseOrder()).forEach { path ->
                runCatching { Files.deleteIfExists(path) }
            }
        }
    }
}
