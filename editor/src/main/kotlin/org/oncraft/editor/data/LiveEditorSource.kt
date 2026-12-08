package org.oncraft.editor.data

import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import org.oncraft.editor.model.ConsoleLevel
import org.oncraft.render.api.CommandAck
import org.oncraft.render.api.RENDER_SCHEMA_VERSION
import org.oncraft.render.api.RenderProtocolError
import org.oncraft.render.api.RenderServerMessage
import org.oncraft.render.api.RenderSnapshot
import org.oncraft.render.api.RenderSnapshotDelta
import org.oncraft.render.api.applyDelta

/**
 * Read-only live source backed by the versioned render contract.
 *
 * One daemon worker owns the socket. A [LiveSnapshotFeed] connects, streams
 * snapshots/deltas and returns on disconnect; the worker then waits
 * [reconnectDelayMs] and retries. The UI thread never blocks on I/O.
 *
 * Deltas are applied to the last full snapshot. A delta without a matching
 * base closes the feed so the reconnect gets a full snapshot from the bridge.
 * Nothing is ever written back to the bridge.
 */
class LiveEditorSource(
    private val feedFactory: LiveSnapshotFeedFactory,
    private val mapper: LiveSceneMapper = LiveSceneMapper(),
    private val reconnectDelayMs: Long = 1_000L,
) : EditorSceneSource {

    constructor(port: Int = EDITOR_RENDER_PORT) : this(RenderContractFeedFactory(port))

    override val mode: EditorSourceMode = EditorSourceMode.LIVE

    private val _state = MutableStateFlow(
        EditorSourceState(
            status = EditorSourceStatus(
                mode = EditorSourceMode.LIVE,
                connection = EditorConnectionState.DISCONNECTED,
                detail = "not connected",
            ),
        ),
    )

    override val state: StateFlow<EditorSourceState> = _state

    // No replay: switching Demo -> Live must not duplicate old connection logs.
    // Status is a StateFlow, so the current connection state is never lost.
    private val _events = MutableSharedFlow<EditorSourceEvent>(
        replay = 0,
        extraBufferCapacity = 64,
    )

    override val events: SharedFlow<EditorSourceEvent> = _events

    private val running = AtomicBoolean(false)
    private val activeFeed = AtomicReference<LiveSnapshotFeed?>(null)
    private val feedLock = Any()

    @Volatile
    private var worker: Thread? = null

    override fun start() {
        if (!running.compareAndSet(false, true)) return
        worker = thread(isDaemon = true, name = "editor-live-source") { runLoop() }
    }

    override fun stop() {
        if (!running.compareAndSet(true, false)) return
        synchronized(feedLock) {
            activeFeed.getAndSet(null)?.close()
        }
        worker?.interrupt()
        worker?.join(STOP_JOIN_MILLIS)
        worker = null
        _state.value = EditorSourceState(
            status = _state.value.status.copy(
                connection = EditorConnectionState.DISCONNECTED,
                detail = "stopped",
            ),
            scene = _state.value.scene,
        )
    }

    private fun runLoop() {
        log(ConsoleLevel.INFO, "live source: connecting to render contract")
        var lastSnapshot: RenderSnapshot? = null

        while (running.get()) {
            // A new connection always starts from a full snapshot; never apply
            // a delta from the new socket to a stale pre-disconnect frame.
            lastSnapshot = null
            lastLoggedSystem = null
            updateStatus(
                connection = EditorConnectionState.CONNECTING,
                detail = "connecting to render bridge",
            )
            var feed: LiveSnapshotFeed? = null
            try {
                feed = feedFactory.open()
                synchronized(feedLock) {
                    if (!running.get()) {
                        feed.close()
                        return
                    }
                    activeFeed.set(feed)
                }
                log(ConsoleLevel.INFO, "live source: connected — waiting for snapshot")
                updateStatus(
                    connection = EditorConnectionState.CONNECTED,
                    detail = "connected — waiting for snapshot",
                )

                feed.read(object : LiveSnapshotHandler {
                    override fun onMessage(message: RenderServerMessage) {
                        when (message) {
                            is RenderSnapshot -> {
                                if (!checkSchema(message.schemaVersion, "snapshot")) return
                                lastSnapshot = message
                                publish(message)
                            }
                            is RenderSnapshotDelta -> {
                                if (!checkSchema(message.schemaVersion, "delta")) return
                                val base = lastSnapshot
                                if (base == null) {
                                    log(
                                        ConsoleLevel.WARN,
                                        "live source: delta seq ${message.sequence} before a full snapshot — reconnecting",
                                    )
                                    closeActiveFeed()
                                    return
                                }
                                val next = base.applyDelta(message)
                                if (next == null) {
                                    log(
                                        ConsoleLevel.WARN,
                                        "live source: delta base ${message.baseSequence} != ${base.sequence} — reconnecting for a full snapshot",
                                    )
                                    closeActiveFeed()
                                    return
                                }
                                lastSnapshot = next
                                publish(next)
                            }
                            is RenderProtocolError -> onProtocolError(message)
                            is CommandAck -> Unit
                        }
                    }

                    override fun onProtocolError(error: RenderProtocolError) {
                        val level = if (error.code == "INCOMPATIBLE_SCHEMA") {
                            ConsoleLevel.ERROR
                        } else {
                            ConsoleLevel.WARN
                        }
                        log(level, "render protocol ${error.code}: ${error.message}")
                        updateStatus(
                            connection = if (level == ConsoleLevel.ERROR) {
                                EditorConnectionState.ERROR
                            } else {
                                _state.value.status.connection
                            },
                            detail = "protocol error ${error.code}",
                        )
                    }
                })

                if (running.get()) {
                    log(ConsoleLevel.WARN, "live source: connection ended — retrying")
                }
            } catch (_: InterruptedException) {
                break
            } catch (error: Exception) {
                if (running.get()) {
                    log(
                        ConsoleLevel.ERROR,
                        "live source: connection failed — ${error.message ?: error.javaClass.simpleName}",
                    )
                }
            } finally {
                synchronized(feedLock) {
                    activeFeed.compareAndSet(feed, null)
                }
                runCatching { feed?.close() }
            }

            if (!running.get()) break
            updateStatus(
                connection = EditorConnectionState.DISCONNECTED,
                detail = "disconnected — retrying in ${reconnectDelayMs}ms",
            )
            try {
                Thread.sleep(reconnectDelayMs)
            } catch (_: InterruptedException) {
                break
            }
        }

        if (!running.get()) {
            updateStatus(
                connection = EditorConnectionState.DISCONNECTED,
                detail = "stopped",
            )
        }
    }

    private fun checkSchema(schemaVersion: Int, kind: String): Boolean {
        if (schemaVersion == RENDER_SCHEMA_VERSION) return true
        val message = "Expected $RENDER_SCHEMA_VERSION but received $schemaVersion ($kind)"
        log(ConsoleLevel.ERROR, "render protocol INCOMPATIBLE_SCHEMA: $message")
        updateStatus(
            connection = EditorConnectionState.ERROR,
            detail = "incompatible render schema",
        )
        return false
    }

    private fun publish(snapshot: RenderSnapshot) {
        val scene = mapper.map(snapshot)
        _state.value = EditorSourceState(
            status = EditorSourceStatus(
                mode = EditorSourceMode.LIVE,
                connection = EditorConnectionState.CONNECTED,
                detail = "connected · seq ${snapshot.sequence} · tick ${snapshot.tick}",
                sequence = snapshot.sequence,
                tick = snapshot.tick,
            ),
            scene = scene,
        )
        // The first frame after every connection is useful in the console;
        // per-tick frames are not.
        if (lastLoggedSystem != snapshot.systemId) {
            lastLoggedSystem = snapshot.systemId
            log(
                ConsoleLevel.INFO,
                "live snapshot — system ${snapshot.systemId} · tick ${snapshot.tick} · " +
                    "${snapshot.ships.size} ships · ${snapshot.bodies.size} bodies",
            )
        }
    }

    private fun closeActiveFeed() {
        synchronized(feedLock) {
            activeFeed.get()?.close()
        }
    }

    private fun updateStatus(
        connection: EditorConnectionState,
        detail: String,
    ) {
        val current = _state.value
        _state.value = current.copy(
            status = current.status.copy(
                connection = connection,
                detail = detail,
            ),
        )
    }

    private fun log(level: ConsoleLevel, message: String) {
        _events.tryEmit(EditorSourceEvent.Log(level, message))
    }

    @Volatile
    private var lastLoggedSystem: String? = null

    private companion object {
        const val STOP_JOIN_MILLIS = 500L
    }
}
