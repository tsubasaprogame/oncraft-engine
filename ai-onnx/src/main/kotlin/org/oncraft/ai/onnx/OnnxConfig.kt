package org.oncraft.ai.onnx

import java.nio.file.Path

/** Graph optimisation level passed to ONNX Runtime. */
enum class OnnxOptimizationLevel {
    /** No graph optimisation. */
    NONE,

    /** Basic constant folding, redundant-node elimination and similar rewrites. */
    BASIC,

    /** Basic plus more aggressive fusions. */
    EXTENDED,

    /** All optimisations, including layout transforms. */
    ALL,
}

/** Execution mode passed to ONNX Runtime. */
enum class OnnxExecutionMode {
    /** Execute graph nodes one at a time on the calling thread. */
    SEQUENTIAL,

    /** Allow ONNX Runtime to execute independent nodes in parallel. */
    PARALLEL,
}

/**
 * Immutable configuration for one local ONNX Runtime session.
 *
 * This foundation is intentionally CPU-only. There are no fields for execution providers, device
 * ids, endpoints, API keys or model downloads: no GPU provider is registered and the module never
 * opens a socket.
 *
 * [modelPath] is optional so one options object can be used for both [OnnxEnvironment.load] and
 * [OnnxEnvironment.load] with in-memory bytes. Path loading fails with
 * [OnnxErrorCode.MODEL_NOT_FOUND] when it is `null`; byte loading ignores it.
 *
 * Construction performs no I/O. Invalid values throw [IllegalArgumentException]: these are
 * programmer errors, not runtime inference failures.
 *
 * @param modelPath model file used by path loading; `null` for byte-only loading.
 * @param intraOpThreads threads used inside one operator. Default `1` (no intra-op pool).
 * @param interOpThreads threads used between independent operators. Default `1`.
 * @param optimizationLevel graph optimisation level.
 * @param executionMode sequential or parallel graph execution.
 * @param memoryPattern enable ONNX Runtime memory-pattern planning. Default `true`.
 */
data class OnnxConfig(
    val modelPath: Path? = null,
    val intraOpThreads: Int = DEFAULT_THREADS,
    val interOpThreads: Int = DEFAULT_THREADS,
    val optimizationLevel: OnnxOptimizationLevel = OnnxOptimizationLevel.BASIC,
    val executionMode: OnnxExecutionMode = OnnxExecutionMode.SEQUENTIAL,
    val memoryPattern: Boolean = true,
) {
    init {
        if (modelPath != null) {
            require(modelPath.toString().isNotBlank()) { "modelPath must not be blank" }
        }
        require(intraOpThreads >= 1) { "intraOpThreads must be >= 1" }
        require(interOpThreads >= 1) { "interOpThreads must be >= 1" }
    }

    companion object {
        /** Default for both thread-pool settings: the calling thread only. */
        const val DEFAULT_THREADS: Int = 1
    }
}
