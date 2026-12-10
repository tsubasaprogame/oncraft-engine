package org.oncraft.ai.onnx

import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtException
import ai.onnxruntime.OrtLoggingLevel
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import org.oncraft.core.errors.Result
import java.nio.file.Files
import java.nio.file.Path
import java.util.LinkedHashMap
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Owner of local ONNX Runtime sessions.
 *
 * The foundation is CPU-only. It registers no GPU execution provider, never downloads a model and
 * never opens a network connection. An environment can load a model from [Path] or from bytes and
 * tracks the sessions it created so [close] can release them.
 *
 * ## Native lifecycle
 *
 * ONNX Runtime's Java binding owns a process-wide native environment and loads its native library
 * on first use. This class deliberately keeps no global mutable state of its own: each instance is
 * an explicit, closeable wrapper. The underlying ONNX Runtime environment lives until JVM shutdown
 * (its own shutdown hook); [close] only marks this wrapper closed and closes its sessions. The
 * native library cannot be unloaded from a running JVM, and ORT 1.11+ documents
 * `OrtEnvironment.close()` as a no-op.
 *
 * Closing an environment closes every session it created. Closing a session twice is safe. After
 * [close], [load] fails with [OnnxErrorCode.CLOSED].
 */
class OnnxEnvironment private constructor(
    internal val nativeEnvironment: OrtEnvironment,
) : AutoCloseable {
    private val lock = ReentrantLock()
    private val sessions = HashSet<OnnxSession>()
    private var closed = false

    /** ONNX Runtime native version string. */
    val version: String get() = nativeEnvironment.version

    /** True after [close]. */
    val isClosed: Boolean get() = lock.withLock { closed }

    /**
     * Loads a model from [OnnxConfig.modelPath].
     *
     * Returns [OnnxErrorCode.MODEL_NOT_FOUND] when no path is configured or the path is not an
     * existing regular file, [OnnxErrorCode.INVALID_MODEL] for unreadable or unsupported models,
     * [OnnxErrorCode.SESSION] for rejected session options and [OnnxErrorCode.NATIVE] when the
     * native runtime cannot load.
     */
    fun load(config: OnnxConfig): Result<OnnxSession> {
        if (isClosed) return onnxFailure(OnnxErrorCode.CLOSED, "ONNX environment is closed")
        val path = config.modelPath
            ?: return onnxFailure(
                OnnxErrorCode.MODEL_NOT_FOUND,
                "OnnxConfig.modelPath is not set; use load(config, bytes) for in-memory models",
            )
        val regularFile = try {
            Files.isRegularFile(path)
        } catch (e: Exception) {
            return onnxFailure(OnnxErrorCode.MODEL_NOT_FOUND, "ONNX model path is not readable: $path", e)
        }
        if (!regularFile) {
            return onnxFailure(OnnxErrorCode.MODEL_NOT_FOUND, "ONNX model file does not exist: $path")
        }
        return create(config, path, null)
    }

    /**
     * Loads a model from a byte array. [OnnxConfig.modelPath] is ignored; pass a path only if the
     * same configuration object is also used for path loading.
     *
     * Empty bytes fail with [OnnxErrorCode.INVALID_MODEL]. The array is not retained after the
     * native session has been created.
     */
    fun load(config: OnnxConfig, bytes: ByteArray): Result<OnnxSession> {
        if (isClosed) return onnxFailure(OnnxErrorCode.CLOSED, "ONNX environment is closed")
        if (bytes.isEmpty()) {
            return onnxFailure(OnnxErrorCode.INVALID_MODEL, "ONNX model bytes are empty")
        }
        return create(config, null, bytes)
    }

    private fun create(
        config: OnnxConfig,
        path: Path?,
        bytes: ByteArray?,
    ): Result<OnnxSession> {
        if (isClosed) return onnxFailure(OnnxErrorCode.CLOSED, "ONNX environment is closed")

        val options = OrtSession.SessionOptions()
        try {
            try {
                options.setIntraOpNumThreads(config.intraOpThreads)
                options.setInterOpNumThreads(config.interOpThreads)
                options.setOptimizationLevel(config.optimizationLevel.toNative())
                options.setExecutionMode(config.executionMode.toNative())
                options.setMemoryPatternOptimization(config.memoryPattern)
            } catch (e: OrtException) {
                return onnxFailure(OnnxErrorCode.SESSION, "ONNX session options were rejected", e)
            }

            val nativeSession = try {
                if (bytes != null) {
                    nativeEnvironment.createSession(bytes, options)
                } else {
                    nativeEnvironment.createSession(requireNotNull(path).toString(), options)
                }
            } catch (e: OrtException) {
                return onnxFailure(OnnxErrorCode.INVALID_MODEL, "ONNX model could not be loaded", e)
            } catch (e: IllegalArgumentException) {
                return onnxFailure(OnnxErrorCode.INVALID_MODEL, "ONNX model path or bytes are invalid", e)
            } catch (e: RuntimeException) {
                return onnxFailure(OnnxErrorCode.INVALID_MODEL, "ONNX model could not be loaded", e)
            } catch (e: LinkageError) {
                return onnxFailure(
                    OnnxErrorCode.NATIVE,
                    "ONNX Runtime native library is unavailable on this host",
                    e,
                )
            }

            try {
                val inputs = readMetadata(nativeSession, input = true)
                val outputs = readMetadata(nativeSession, input = false)
                val session = OnnxSession(this, nativeSession, path, inputs, outputs)
                if (!register(session)) {
                    session.close()
                    return onnxFailure(
                        OnnxErrorCode.CLOSED,
                        "ONNX environment was closed while a model was loading",
                    )
                }
                return Result.Success(session)
            } catch (e: OnnxException) {
                runCatching { nativeSession.close() }
                return Result.Failure(e)
            } catch (e: Exception) {
                runCatching { nativeSession.close() }
                return onnxFailure(
                    OnnxErrorCode.INVALID_MODEL,
                    "ONNX model metadata could not be read",
                    e,
                )
            }
        } finally {
            runCatching { options.close() }
        }
    }

    private fun readMetadata(
        session: OrtSession,
        input: Boolean,
    ): Map<String, OnnxTensorInfo> {
        val raw = try {
            if (input) session.inputInfo else session.outputInfo
        } catch (e: OrtException) {
            throw OnnxException(
                OnnxErrorCode.INVALID_MODEL,
                "ONNX model metadata could not be read",
                e,
            )
        }

        val metadata = LinkedHashMap<String, OnnxTensorInfo>()
        for (name in raw.keys.sorted()) {
            val node = raw.getValue(name)
            val info = node.info as? TensorInfo
                ?: throw OnnxException(
                    OnnxErrorCode.INVALID_MODEL,
                    "ONNX ${kind(input)} '$name' is not a dense tensor",
                )
            val type = info.type.toTensorTypeOrNull()
                ?: throw OnnxException(
                    OnnxErrorCode.INVALID_MODEL,
                    "ONNX ${kind(input)} '$name' has unsupported type ${info.type}; " +
                        "supported types are FLOAT, INT64, INT32 and BOOL",
                )
            val shape = info.shape.toShapeList()
            if (shape.any { it < -1L }) {
                throw OnnxException(
                    OnnxErrorCode.INVALID_MODEL,
                    "ONNX ${kind(input)} '$name' has an invalid shape $shape",
                )
            }
            metadata[name] = OnnxTensorInfo(name = name, type = type, shape = shape)
        }
        if (!input && metadata.isEmpty()) {
            throw OnnxException(OnnxErrorCode.INVALID_MODEL, "ONNX model declares no outputs")
        }
        return metadata
    }

    private fun kind(input: Boolean): String = if (input) "input" else "output"

    internal fun register(session: OnnxSession): Boolean = lock.withLock {
        if (closed) {
            false
        } else {
            sessions.add(session)
            true
        }
    }

    internal fun unregister(session: OnnxSession) {
        lock.withLock { sessions.remove(session) }
    }

    /**
     * Closes all sessions created by this environment and blocks future loads.
     *
     * Idempotent. The process-wide ONNX Runtime environment is not torn down; see the class
     * documentation for the native lifecycle.
     */
    override fun close() {
        val openSessions = lock.withLock {
            if (closed) return
            closed = true
            val copy = sessions.toList()
            sessions.clear()
            copy
        }
        openSessions.forEach { session -> session.close() }
    }

    companion object {
        private const val ENVIRONMENT_NAME: String = "oncraft-ai-onnx"

        /**
         * Creates a CPU-only environment.
         *
         * Returns [OnnxErrorCode.NATIVE] when ONNX Runtime's native library cannot be loaded on the
         * host. This is a normal, recoverable condition: games may fall back to the deterministic
         * offline runtime in `:ai-core` or another adapter.
         */
        fun create(): Result<OnnxEnvironment> = try {
            val native = OrtEnvironment.getEnvironment(
                OrtLoggingLevel.ORT_LOGGING_LEVEL_WARNING,
                ENVIRONMENT_NAME,
            )
            Result.Success(OnnxEnvironment(native))
        } catch (e: LinkageError) {
            onnxFailure(
                OnnxErrorCode.NATIVE,
                "ONNX Runtime native library could not be loaded on this host",
                e,
            )
        } catch (e: Exception) {
            onnxFailure(OnnxErrorCode.NATIVE, "ONNX Runtime environment could not be created", e)
        }
    }
}

private fun OnnxOptimizationLevel.toNative(): OrtSession.SessionOptions.OptLevel =
    when (this) {
        OnnxOptimizationLevel.NONE -> OrtSession.SessionOptions.OptLevel.NO_OPT
        OnnxOptimizationLevel.BASIC -> OrtSession.SessionOptions.OptLevel.BASIC_OPT
        OnnxOptimizationLevel.EXTENDED -> OrtSession.SessionOptions.OptLevel.EXTENDED_OPT
        OnnxOptimizationLevel.ALL -> OrtSession.SessionOptions.OptLevel.ALL_OPT
    }

private fun OnnxExecutionMode.toNative(): OrtSession.SessionOptions.ExecutionMode =
    when (this) {
        OnnxExecutionMode.SEQUENTIAL -> OrtSession.SessionOptions.ExecutionMode.SEQUENTIAL
        OnnxExecutionMode.PARALLEL -> OrtSession.SessionOptions.ExecutionMode.PARALLEL
    }
