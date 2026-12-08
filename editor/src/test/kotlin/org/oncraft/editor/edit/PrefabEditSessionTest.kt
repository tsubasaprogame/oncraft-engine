package org.oncraft.editor.edit

import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.oncraft.editor.data.BundledPrefabs
import org.oncraft.scene.model.SceneDocument
import org.oncraft.scene.model.SceneDocumentService
import org.oncraft.scene.model.SceneEntity
import org.oncraft.scene.prefab.PrefabInstanceSpec
import org.oncraft.scene.prefab.ScenePrefab
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PrefabEditSessionTest {

    @TempDir
    lateinit var tempDir: Path

    private val service = SceneDocumentService()

    private fun baseDocument(): SceneDocument = SceneDocument(
        id = "prefab-edit",
        name = "Prefab Edit",
        entities = listOf(SceneEntity(id = "world", name = "World")),
    )

    private fun writableFile(): Path {
        val path = tempDir.resolve("prefab-edit.scene.json")
        service.save(path, baseDocument()).getOrThrow()
        return path
    }

    private fun bundledPrefab(): ScenePrefab {
        val library = BundledPrefabs.load()
        assertEquals(emptyList(), library.errors)
        return library.prefabs.single()
    }

    private fun session(path: Path = writableFile(), readOnly: Boolean = false): SceneEditSession {
        return SceneEditSession(
            initialDocument = baseDocument(),
            service = service,
            path = path,
            readOnlyReason = if (readOnly) "bundled classpath scene is read-only" else null,
        )
    }

    @Test
    fun `prefab insertion is one undoable dirty command`() {
        val path = writableFile()
        val session = session(path)
        val prefab = bundledPrefab()
        val baseline = session.document

        val outcome = session.execute(
            SceneEditCommand.InsertPrefab(
                prefab = prefab,
                spec = PrefabInstanceSpec(instanceId = "outpost-a", order = 1),
            ),
        )

        assertTrue(outcome is SceneEditOutcome.Applied, "insertion failed: $outcome")
        assertEquals(baseline.entities.size + prefab.entities.size, session.document.entities.size)
        assertEquals(1, session.undoDepth)
        assertTrue(session.dirty)
        assertTrue(session.document.entity("outpost-a/outpost") != null)
        val rock = session.document.entity("outpost-a/outpost/rocks/rock-a")
        assertTrue(rock != null)
        val rocks = session.document.entity(rock.parentId.orEmpty())
        assertTrue(rocks != null)
        assertEquals("outpost-a/outpost", rocks.parentId)
        assertTrue(session.document.entity("outpost-a/outpost/pool") != null)

        assertTrue(session.undo() is SceneEditOutcome.Applied)
        assertEquals(baseline, session.document)
        assertFalse(session.dirty)
        assertTrue(session.canRedo)

        assertTrue(session.redo() is SceneEditOutcome.Applied)
        assertEquals(baseline.entities.size + prefab.entities.size, session.document.entities.size)
        assertTrue(session.dirty)

        val saved = session.save()
        assertTrue(saved is SceneSaveOutcome.Saved)
        val reloaded = service.load(path).getOrThrow()
        assertEquals(baseline.entities.size + prefab.entities.size, reloaded.entities.size)
    }

    @Test
    fun `repeated instance id is rejected without touching the document`() {
        val session = session()
        val prefab = bundledPrefab()
        val spec = PrefabInstanceSpec(instanceId = "outpost-a", order = 1)

        assertTrue(session.execute(SceneEditCommand.InsertPrefab(prefab, spec)) is SceneEditOutcome.Applied)
        val afterFirst = session.document
        val undoDepth = session.undoDepth

        val repeated = session.execute(SceneEditCommand.InsertPrefab(prefab, spec))

        assertTrue(repeated is SceneEditOutcome.Rejected)
        assertEquals(SceneEditErrorCode.PREFAB_INSTANCE_COLLISION, repeated.error.code)
        assertEquals(afterFirst, session.document)
        assertEquals(undoDepth, session.undoDepth)
    }

    @Test
    fun `different instance ids insert deterministic distinct entities`() {
        val session = session()
        val prefab = bundledPrefab()

        assertTrue(
            session.execute(
                SceneEditCommand.InsertPrefab(
                    prefab,
                    PrefabInstanceSpec(instanceId = "outpost-a", order = 1),
                ),
            ) is SceneEditOutcome.Applied,
        )
        assertTrue(
            session.execute(
                SceneEditCommand.InsertPrefab(
                    prefab,
                    PrefabInstanceSpec(instanceId = "outpost-b", order = 2),
                ),
            ) is SceneEditOutcome.Applied,
        )

        val ids = session.document.entities.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        assertEquals(prefab.entities.size * 2, ids.count { it.startsWith("outpost-") })
        assertTrue(session.document.entity("outpost-a/outpost") != null)
        assertTrue(session.document.entity("outpost-b/outpost") != null)
    }

    @Test
    fun `read only session refuses prefab insertion`() {
        val session = session(readOnly = true)
        val prefab = bundledPrefab()
        val before = session.document

        val outcome = session.execute(
            SceneEditCommand.InsertPrefab(prefab, PrefabInstanceSpec(instanceId = "outpost-a")),
        )

        assertTrue(outcome is SceneEditOutcome.Rejected)
        assertEquals(SceneEditErrorCode.READ_ONLY_DOCUMENT, outcome.error.code)
        assertEquals(before, session.document)
        assertFalse(session.canUndo)
        assertFalse(session.dirty)
    }
}
