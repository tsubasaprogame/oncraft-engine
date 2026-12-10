package org.oncraft.ai.onnx

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OnnxValue
import ai.onnxruntime.OrtException
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import org.oncraft.core.errors.Result
import java.nio.ByteBuffer
import java.nio.FloatBuffer
import java.nio.IntBuffer
import java.nio.LongBuffer
import java.nio.file.Path
import java.util.Collections
import java.util.LinkedHashMap
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * A loaded ONNX model with validated input/output metadata.
 *
 * ## Threading
 *
 * Calls to [run] are **serialized per session** by an internal lock. This is the documented
 * contract: concurrent callers block and run one after another; they are never rejected for
 * concurrency. Create several sessions if independent parallel inference is required. Session
 * options default to one intra-op and one inter-op thread, so one call does not create a large
 * thread pool.
 *
 * ## Lifecycle
 *
 * A session owns its native ONNX Runtime session. [close] is idempotent, closes the native session
 * once and blocks until an in-flight [run] completes. After close, [run] fails with
 * [OnnxErrorCode.CLOSED]. Closing the owning [OnnxEnvironment] closes this session too.
 */
class OnnxSession internal constructor(
    private val environment: OnnxEnvironment,
    private val nativeSession: OrtSession,
    /** Model file used for path loading, or `null` for byte loading. */
    val modelPath: Path?,
    inputs: Map<String, OnnxTensorInfo>,
    outputs: Map<String, OnnxTensorInfo>,
) : AutoCloseable {
    private val lock = ReentrantLock()
    private var closed = false

    /** Immutable model input metadata in stable name order. */
    val inputs: Map<String, OnnxTensorInfo> = immutableOrdered(inputs)

    /** Immutable model output metadata in stable name order. */
    val outputs: Map<String, OnnxTensorInfo> = immutableOrdered(outputs)

    /** Declared input names in stable order. */
    val inputNames: Set<String> get() = inputs.keys

    /** Declared output names in stable order. */
    val outputNames: Set<String> get() = outputs.keys

    /** True after [close]. */
    val isClosed: Boolean get() = lock.withLock { closed }

    /**
     * Runs one inference.
     *
     * Every declared input must be supplied exactly once by name; unknown or missing names fail
     * before native inference with [OnnxErrorCode.UNKNOWN_INPUT] or
     * [OnnxErrorCode.MISSING_INPUT]. Types, rank and fixed dimensions are validated against model
     * metadata and fail with [OnnxErrorCode.INVALID_INPUT]. Dynamic dimensions (`-1`) accept any
     * concrete size.
     *
     * The returned map contains all declared outputs in stable name order. Output values are
     * copied out of native memory before the native result is released, so they stay valid after
     * this call returns.
     */
    fun run(inputs: Map<String, OnnxTensorValue>): Result<Map<String, OnnxTensorValue>> {
        return lock.withLock {
            if (closed) {
                return@withLock onnxFailure(OnnxErrorCode.CLOSED, "ONNX session is closed")
            }
            try {
                Result.Success(runLocked(inputs))
            } catch (e: OnnxException) {
                Result.Failure(e)
            } catch (e: Exception) {
                onnxFailure(
                    OnnxErrorCode.SESSION,
                    "ONNX inference failed for ${label()}",
                    e,
                )
            }
        }
    }

    private fun runLocked(inputs: Map<String, OnnxTensorValue>): Map<String, OnnxTensorValue> {
        val unknown = inputs.keys.sorted().firstOrNull { name -> name !in this.inputs }
        if (unknown != null) {
            throw OnnxException(
                OnnxErrorCode.UNKNOWN_INPUT,
                "Unknown ONNX input '$unknown'; model declares ${this.inputs.keys}",
            )
        }
        val missing = this.inputs.keys.firstOrNull { name -> name !in inputs }
        if (missing != null) {
            throw OnnxException(
                OnnxErrorCode.MISSING_INPUT,
                "Missing ONNX input '$missing'; model requires ${this.inputs.keys}",
            )
        }

        val nativeInputs = LinkedHashMap<String, OnnxTensor>()
        try {
            for ((name, expected) in this.inputs) {
                val value = inputs.getValue(name)
                if (value.type != expected.type) {
                    throw OnnxException(
                        OnnxErrorCode.INVALID_INPUT,
                        "ONNX input '$name' expects ${expected.type}, got ${value.type}",
                    )
                }
                if (!shapeMatches(expected.shape, value.shape)) {
                    throw OnnxException(
                        OnnxErrorCode.INVALID_INPUT,
                        "ONNX input '$name' expects shape ${expected.shape}, got ${value.shape}",
                    )
                }
                val tensor = try {
                    createNativeTensor(value)
                } catch (e: OrtException) {
                    throw OnnxException(
                        OnnxErrorCode.INVALID_INPUT,
                        "ONNX input '$name' could not be converted to a native tensor",
                        e,
                    )
                } catch (e: Exception) {
                    throw OnnxException(
                        OnnxErrorCode.INVALID_INPUT,
                        "ONNX input '$name' could not be converted to a native tensor",
                        e,
                    )
                }
                nativeInputs[name] = tensor
            }

            val result = try {
                nativeSession.run(nativeInputs)
            } catch (e: OrtException) {
                throw OnnxException(
                    OnnxErrorCode.SESSION,
                    "ONNX inference failed for ${label()}",
                    e,
                )
            }
            result.use { output -> return readOutputs(output) }
        } finally {
            nativeInputs.values.forEach { tensor -> runCatching { tensor.close() } }
        }
    }

    private fun createNativeTensor(value: OnnxTensorValue): OnnxTensor {
        val shape = value.shape.toLongArray()
        val environment = environment.nativeEnvironment
        return when (value.type) {
            TensorType.FLOAT -> OnnxTensor.createTensor(
                environment,
                FloatBuffer.wrap(value.floatData()),
                shape,
            )
            TensorType.INT64 -> OnnxTensor.createTensor(
                environment,
                LongBuffer.wrap(value.longData()),
                shape,
            )
            TensorType.INT32 -> OnnxTensor.createTensor(
                environment,
                IntBuffer.wrap(value.intData()),
                shape,
            )
            TensorType.BOOL -> OnnxTensor.createTensor(
                environment,
                ByteBuffer.wrap(value.boolBytes()),
                shape,
                value.type.toOnnxJavaType(),
            )
        }
    }

    private fun readOutputs(result: OrtSession.Result): Map<String, OnnxTensorValue> {
        val values = LinkedHashMap<String, OnnxTensorValue>()
        for ((name, expected) in outputs) {
            val value = result.get(name).orElse(null)
                ?: throw OnnxException(
                    OnnxErrorCode.INVALID_OUTPUT,
                    "ONNX model did not produce output '$name'",
                )
            values[name] = readOutput(name, expected, value)
        }
        return Collections.unmodifiableMap(values)
    }

    private fun readOutput(
        name: String,
        expected: OnnxTensorInfo,
        value: OnnxValue,
    ): OnnxTensorValue {
        val tensor = value as? OnnxTensor
            ?: throw OnnxException(
                OnnxErrorCode.INVALID_OUTPUT,
                "ONNX output '$name' is not a dense tensor",
            )
        val info = tensor.info as? TensorInfo
            ?: throw OnnxException(
                OnnxErrorCode.INVALID_OUTPUT,
                "ONNX output '$name' has no tensor metadata",
            )
        val type = info.type.toTensorTypeOrNull()
            ?: throw OnnxException(
                OnnxErrorCode.INVALID_OUTPUT,
                "ONNX output '$name' has unsupported type ${info.type}",
            )
        if (type != expected.type) {
            throw OnnxException(
                OnnxErrorCode.INVALID_OUTPUT,
                "ONNX output '$name' declares ${expected.type}, but native output is $type",
            )
        }
        val shape = info.shape.toShapeList()
        if (shape.any { it < 0L }) {
            throw OnnxException(
                OnnxErrorCode.INVALID_OUTPUT,
                "ONNX output '$name' has a non-concrete runtime shape $shape",
            )
        }

        return try {
            when (type) {
                TensorType.FLOAT -> {
                    val buffer = tensor.floatBuffer
                    val data = FloatArray(buffer.remaining())
                    buffer.get(data)
                    OnnxTensorValue.float(shape, data)
                }
                TensorType.INT64 -> {
                    val buffer = tensor.longBuffer
                    val data = LongArray(buffer.remaining())
                    buffer.get(data)
                    OnnxTensorValue.int64(shape, data)
                }
                TensorType.INT32 -> {
                    val buffer = tensor.intBuffer
                    val data = IntArray(buffer.remaining())
                    buffer.get(data)
                    OnnxTensorValue.int32(shape, data)
                }
                TensorType.BOOL -> {
                    val buffer = tensor.byteBuffer
                    val bytes = ByteArray(buffer.remaining())
                    buffer.get(bytes)
                    OnnxTensorValue.bool(shape, BooleanArray(bytes.size) { bytes[it].toInt() != 0 })
                }
            }
        } catch (e: Exception) {
            throw OnnxException(
                OnnxErrorCode.INVALID_OUTPUT,
                "ONNX output '$name' could not be copied from native memory",
                e,
            )
        }
    }

    /**
     * Releases the native session. Idempotent; waits for an in-flight [run] to finish. A native
     * close failure is not rethrown because the handle is already considered closed.
     */
    override fun close() {
        val native = lock.withLock {
            if (closed) return
            closed = true
            nativeSession
        }
        environment.unregister(this)
        runCatching { native.close() }
    }

    private fun label(): String = modelPath?.toString() ?: "<in-memory model>"

    private fun shapeMatches(expected: List<Long>, actual: List<Long>): Boolean {
        if (expected.size != actual.size) return false
        for (index in expected.indices) {
            val fixed = expected[index]
            if (fixed >= 0L && fixed != actual[index]) return false
        }
        return true
    }

    private fun immutableOrdered(
        source: Map<String, OnnxTensorInfo>,
    ): Map<String, OnnxTensorInfo> {
        val ordered = LinkedHashMap<String, OnnxTensorInfo>()
        for (name in source.keys.sorted()) ordered[name] = source.getValue(name)
        return Collections.unmodifiableMap(ordered)
    }
}
