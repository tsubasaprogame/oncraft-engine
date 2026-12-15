package org.oncraft.editor.preview

import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.oncraft.core.errors.Result
import org.oncraft.scene.model.SceneDocument

/** Observable viewport preview lifecycle. */
sealed interface PreviewState {
    /** No document to preview (DEMO/LIVE or SCENE before a document is loaded). */
    data object Idle : PreviewState

    /** A request is queued, debouncing or running in the preview process. */
    data object Rendering : PreviewState

    /** The last render succeeded. */
    data class Ready(val image: PreviewImage) : PreviewState

    /** The last render failed; [reason] is shown in the viewport overlay. */
    data class Unavailable(val reason: String) : PreviewState
}

/**
 * Coalescing state holder between the viewport and a [ScenePreviewRenderer].
 *
 * Requests are debounced ([debounceMillis], 250 ms by default) and only the
 * latest scene revision is rendered. Starting a new request cancels the process
 * of an in-flight render; its late result is discarded by revision. Rendering
 * always runs on [dispatcher] (IO by default), never on the Compose thread.
 */
class PreviewController(
    private val renderer: ScenePreviewRenderer,
    private val debounceMillis: Long = DEFAULT_DEBOUNCE_MILLIS,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + dispatcher),
) : AutoCloseable {

    private data class Request(
        val revision: Long,
        val document: SceneDocument,
        val camera: PreviewCamera,
        val width: Int,
        val height: Int,
        val debounceMillis: Long,
    )

    private val _state = MutableStateFlow<PreviewState>(PreviewState.Idle)
    val state: StateFlow<PreviewState> = _state.asStateFlow()

    private val revision = AtomicLong(0L)
    private val requests = Channel<Request>(Channel.CONFLATED)
    private val worker = scope.launch { consume() }

    /**
     * Queue a render for [document]; repeated calls collapse into one.
     *
     * [debounceMillis] overrides the controller default for this request, so
     * interactive camera updates can use a shorter window than scene edits.
     */
    fun request(
        document: SceneDocument,
        camera: PreviewCamera,
        width: Int,
        height: Int,
        debounceMillis: Long = this.debounceMillis,
    ) {
        val next = revision.incrementAndGet()
        _state.value = PreviewState.Rendering
        renderer.cancelActive()
        requests.trySend(
            Request(
                revision = next,
                document = document,
                camera = camera.clamp,
                width = width,
                height = height,
                debounceMillis = debounceMillis,
            ),
        )
    }

    /** Drop the pending request and show [PreviewState.Idle]. */
    fun clear() {
        revision.incrementAndGet()
        renderer.cancelActive()
        _state.value = PreviewState.Idle
    }

    override fun close() {
        revision.incrementAndGet()
        renderer.cancelActive()
        requests.close()
        worker.cancel()
        scope.cancel()
    }

    private suspend fun consume() {
        for (request in requests) {
            if (request.debounceMillis > 0) delay(request.debounceMillis)
            if (revision.get() != request.revision) continue

            _state.value = PreviewState.Rendering
            val result = withContext(dispatcher) {
                renderer.render(
                    document = request.document,
                    camera = request.camera,
                    width = request.width,
                    height = request.height,
                    revision = request.revision,
                )
            }
            if (revision.get() != request.revision) continue

            _state.value = when (result) {
                is Result.Success -> PreviewState.Ready(result.value)
                is Result.Failure -> PreviewState.Unavailable(
                    result.error.message ?: result.error.javaClass.simpleName,
                )
            }
        }
    }

    companion object {
        const val DEFAULT_DEBOUNCE_MILLIS: Long = 250L
    }
}
