package org.oncraft.ai.onnx

import org.oncraft.core.errors.Result

/**
 * Stable, machine-readable failures raised by the local ONNX Runtime foundation.
 *
 * Enum names are part of the public contract; callers may log or switch on them. Human-readable
 * exception messages are diagnostic and must not be parsed.
 */
enum class OnnxErrorCode {
    /** No model path was configured, or the configured path is not an existing regular file. */
    MODEL_NOT_FOUND,

    /** The model bytes are not valid ONNX, or the model uses an unsupported input/output type. */
    INVALID_MODEL,

    /** Session options were rejected or native inference failed after input validation. */
    SESSION,

    /** An input tensor has the wrong type, rank or fixed dimension than the model declares. */
    INVALID_INPUT,

    /** A model input declared by the session is absent from the input map. */
    MISSING_INPUT,

    /** The input map contains a name that the model does not declare. */
    UNKNOWN_INPUT,

    /** A model output could not be read as a supported dense tensor. */
    INVALID_OUTPUT,

    /** The environment or session was already closed. */
    CLOSED,

    /** The ONNX Runtime native library could not be loaded or initialised on this host. */
    NATIVE,
}

/**
 * Failure raised by `:ai-onnx`.
 *
 * It flows through [org.oncraft.core.errors.Result.Failure] like every other engine error. Messages
 * never contain model contents, tensor data or host credentials.
 */
class OnnxException(
    val code: OnnxErrorCode,
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause) {
    /** Stable textual form of [code], convenient for logs. */
    val stableCode: String get() = code.name
}

internal fun onnxFailure(
    code: OnnxErrorCode,
    message: String,
    cause: Throwable? = null,
): Result.Failure = Result.Failure(OnnxException(code, message, cause))
