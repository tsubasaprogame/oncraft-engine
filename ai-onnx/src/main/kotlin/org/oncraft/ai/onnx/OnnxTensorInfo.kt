package org.oncraft.ai.onnx

import java.util.Collections

/** Maximum tensor rank accepted by ONNX Runtime (mirrors `TensorInfo.MAX_DIMENSIONS`). */
internal const val ONNX_MAX_RANK: Int = 8

/**
 * Metadata for one model input or output.
 *
 * [shape] uses ONNX conventions: `-1` marks a dynamic (symbolic) dimension. A rank-0 scalar has an
 * empty shape. Fixed dimensions are never negative. The list is a defensive, unmodifiable copy.
 */
class OnnxTensorInfo(
    val name: String,
    val type: TensorType,
    shape: List<Long>,
) {
    /** Defensive, unmodifiable copy of the declared shape. */
    val shape: List<Long> = Collections.unmodifiableList(ArrayList(shape))

    init {
        require(name.isNotBlank()) { "name must not be blank" }
        require(this.shape.size <= ONNX_MAX_RANK) {
            "shape rank ${this.shape.size} exceeds the ONNX maximum of $ONNX_MAX_RANK"
        }
        require(this.shape.all { it >= -1L }) {
            "shape dimensions must be >= -1: ${this.shape}"
        }
    }

    /** Number of dimensions. */
    val rank: Int get() = shape.size

    /** True when at least one dimension is dynamic. */
    val dynamic: Boolean get() = shape.any { it < 0L }

    /** True when dimension [index] is dynamic. */
    fun isDynamic(index: Int): Boolean = shape[index] < 0L

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is OnnxTensorInfo) return false
        return name == other.name && type == other.type && shape == other.shape
    }

    override fun hashCode(): Int {
        var result = name.hashCode()
        result = 31 * result + type.hashCode()
        result = 31 * result + shape.hashCode()
        return result
    }

    override fun toString(): String = "OnnxTensorInfo(name='$name', type=$type, shape=$shape)"
}
