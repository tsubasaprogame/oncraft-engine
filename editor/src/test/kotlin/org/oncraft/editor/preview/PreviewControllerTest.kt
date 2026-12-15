package org.oncraft.editor.preview

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result
import org.oncraft.scene.model.SceneDocument

class PreviewControllerTest {

    private val document = SceneDocument(id = "test", name = "Test")

    @Test
    fun `rapid requests coalesce into one render`() {
        val renderer = FakeScenePreviewRenderer()
        val controller = PreviewController(renderer, debounceMillis = 100)
        try {
            repeat(8) {
                controller.request(document, PreviewCamera.DEFAULT, 64, 64)
            }

            assertTrue(waitUntil { renderer.calls == 1 }, "expected exactly one render, got ${renderer.calls}")
            assertTrue(waitUntil { controller.state.value is PreviewState.Ready })
            // No further renders arrive once the debounce window closed.
            Thread.sleep(150)
            assertEquals(1, renderer.calls)
        } finally {
            controller.close()
        }
    }

    @Test
    fun `new request cancels the in-flight render and renders the latest camera`() {
        val firstStarted = java.util.concurrent.CountDownLatch(1)
        val firstGate = java.util.concurrent.CountDownLatch(1)
        val renderer = object : ScenePreviewRenderer {
            val cameras = java.util.concurrent.CopyOnWriteArrayList<PreviewCamera>()
            override fun render(
                document: SceneDocument,
                camera: PreviewCamera,
                width: Int,
                height: Int,
            ): Result<PreviewImage> {
                cameras += camera
                if (cameras.size == 1) {
                    firstStarted.countDown()
                    firstGate.await()
                }
                return Result.Success(testPreviewImage())
            }

            override fun cancelActive() {
                firstGate.countDown()
            }
        }
        val controller = PreviewController(renderer, debounceMillis = 1)
        try {
            controller.request(document, PreviewCamera(yawDeg = 10f), 64, 64)
            assertTrue(firstStarted.await(5, java.util.concurrent.TimeUnit.SECONDS))
            controller.request(document, PreviewCamera(yawDeg = 70f), 64, 64)

            assertTrue(
                waitUntil { controller.state.value is PreviewState.Ready },
                "latest request must reach Ready",
            )
            assertEquals(2, renderer.cameras.size)
            assertEquals(70f, renderer.cameras.last().yawDeg)
        } finally {
            controller.close()
        }
    }

    @Test
    fun `renderer failure surfaces as unavailable with its reason`() {
        val renderer = FakeScenePreviewRenderer {
            Result.Failure(OnCraftError.SourceError("preview binary not found"))
        }
        val controller = PreviewController(renderer, debounceMillis = 1)
        try {
            controller.request(document, PreviewCamera.DEFAULT, 64, 64)

            assertTrue(waitUntil { controller.state.value is PreviewState.Unavailable })
            val state = controller.state.value as PreviewState.Unavailable
            assertEquals("preview binary not found", state.reason)
        } finally {
            controller.close()
        }
    }

    @Test
    fun `clear drops pending requests and returns to idle`() {
        val renderer = FakeScenePreviewRenderer()
        val controller = PreviewController(renderer, debounceMillis = 200)
        try {
            controller.request(document, PreviewCamera.DEFAULT, 64, 64)
            controller.clear()
            assertEquals(PreviewState.Idle, controller.state.value)
            Thread.sleep(300)
            assertEquals(0, renderer.calls)
        } finally {
            controller.close()
        }
    }

    @Test
    fun `monotonic request revisions reach the revision-aware renderer`() {
        val revisions = java.util.concurrent.CopyOnWriteArrayList<Long>()
        val renderer = object : ScenePreviewRenderer {
            override fun render(
                document: SceneDocument,
                camera: PreviewCamera,
                width: Int,
                height: Int,
            ): Result<PreviewImage> = error("controller must use the revision-aware overload")

            override fun render(
                document: SceneDocument,
                camera: PreviewCamera,
                width: Int,
                height: Int,
                revision: Long,
            ): Result<PreviewImage> {
                revisions += revision
                return Result.Success(testPreviewImage())
            }
        }
        val controller = PreviewController(renderer, debounceMillis = 1)
        try {
            repeat(3) { index ->
                controller.request(document, PreviewCamera(yawDeg = index * 10f), 64, 64)
                assertTrue(
                    waitUntil { revisions.size == index + 1 },
                    "expected revision ${index + 1}, got $revisions",
                )
                assertTrue(waitUntil { controller.state.value is PreviewState.Ready })
            }
            assertEquals(listOf(1L, 2L, 3L), revisions)
        } finally {
            controller.close()
        }
    }

    @Test
    fun `rapid edits coalesce and only render the latest revision`() {
        val revisions = java.util.concurrent.CopyOnWriteArrayList<Long>()
        val renderer = object : ScenePreviewRenderer {
            override fun render(
                document: SceneDocument,
                camera: PreviewCamera,
                width: Int,
                height: Int,
            ): Result<PreviewImage> = error("controller must use the revision-aware overload")

            override fun render(
                document: SceneDocument,
                camera: PreviewCamera,
                width: Int,
                height: Int,
                revision: Long,
            ): Result<PreviewImage> {
                revisions += revision
                return Result.Success(testPreviewImage())
            }
        }
        val controller = PreviewController(renderer, debounceMillis = 100)
        try {
            repeat(8) {
                controller.request(document, PreviewCamera(yawDeg = it * 5f), 64, 64)
            }
            assertTrue(waitUntil { controller.state.value is PreviewState.Ready })
            Thread.sleep(150)
            assertEquals(listOf(8L), revisions)
        } finally {
            controller.close()
        }
    }

    @Test
    fun `per-request debounce overrides the controller default for camera updates`() {
        val renderer = FakeScenePreviewRenderer()
        val controller = PreviewController(renderer, debounceMillis = 500)
        try {
            controller.request(
                document,
                PreviewCamera(yawDeg = 20f),
                64,
                64,
                debounceMillis = 1,
            )
            assertTrue(waitUntil { controller.state.value is PreviewState.Ready })
            assertEquals(1, renderer.calls)
        } finally {
            controller.close()
        }
    }

    @Test
    fun `request, clear and close cancel active work`() {
        val cancels = java.util.concurrent.atomic.AtomicInteger(0)
        val renderer = object : ScenePreviewRenderer {
            override fun render(
                document: SceneDocument,
                camera: PreviewCamera,
                width: Int,
                height: Int,
            ): Result<PreviewImage> = Result.Success(testPreviewImage())

            override fun cancelActive() {
                cancels.incrementAndGet()
            }
        }
        val controller = PreviewController(renderer, debounceMillis = 200)
        controller.request(document, PreviewCamera.DEFAULT, 64, 64)
        assertEquals(1, cancels.get())
        controller.clear()
        assertEquals(2, cancels.get())
        controller.close()
        assertEquals(3, cancels.get())
    }

    private fun waitUntil(timeoutMillis: Long = 5_000, condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return true
            Thread.sleep(5)
        }
        return condition()
    }
}
