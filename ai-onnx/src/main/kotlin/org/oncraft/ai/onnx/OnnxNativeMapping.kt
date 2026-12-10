package org.oncraft.ai.onnx

import ai.onnxruntime.OnnxJavaType

internal fun TensorType.toOnnxJavaType(): OnnxJavaType = when (this) {
    TensorType.FLOAT -> OnnxJavaType.FLOAT
    TensorType.INT64 -> OnnxJavaType.INT64
    TensorType.INT32 -> OnnxJavaType.INT32
    TensorType.BOOL -> OnnxJavaType.BOOL
}

internal fun OnnxJavaType.toTensorTypeOrNull(): TensorType? = when (this) {
    OnnxJavaType.FLOAT -> TensorType.FLOAT
    OnnxJavaType.INT64 -> TensorType.INT64
    OnnxJavaType.INT32 -> TensorType.INT32
    OnnxJavaType.BOOL -> TensorType.BOOL
    else -> null
}

internal fun LongArray.toShapeList(): List<Long> = List(size) { this[it] }
