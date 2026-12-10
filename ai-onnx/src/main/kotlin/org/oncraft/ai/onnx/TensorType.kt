package org.oncraft.ai.onnx

/**
 * Dense tensor element types supported by this foundation.
 *
 * These are the ONNX tensor types with a direct, lossless JVM carrier. Strings, doubles, fp16,
 * bf16, int8/int16 and sparse/sequence/map values are deliberately out of scope until a concrete
 * model requires them.
 */
enum class TensorType {
    /** 32-bit IEEE-754 float, carried as [FloatArray]. */
    FLOAT,

    /** Signed 64-bit integer, carried as [LongArray]. */
    INT64,

    /** Signed 32-bit integer, carried as [IntArray]. */
    INT32,

    /** Boolean, carried as [BooleanArray] and encoded as one byte per element for ONNX. */
    BOOL,
}
