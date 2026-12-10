package org.oncraft.ai.onnx

import java.util.Collections

/**
 * Immutable dense tensor supplied to [OnnxSession.run].
 *
 * Values are always a flattened, row-major array; [shape] determines how ONNX Runtime interprets
 * them. Construction validates that the element count equals the product of the dimensions, that
 * every dimension is non-negative and that the rank does not exceed [ONNX_MAX_RANK]. NaN and
 * infinite floats are **allowed**: they are legal ONNX values and some models intentionally
 * propagate them. Validation does not reject non-finite data.
 *
 * Use the factories [float], [int64], [int32] and [bool]. Arrays are copied; mutating the source
 * array after construction does not modify the value.
 */
class OnnxTensorValue private constructor(
    val type: TensorType,
    shape: List<Long>,
    values: Any?,
) {
    /** Defensive, unmodifiable copy of the shape. */
    val shape: List<Long> = Collections.unmodifiableList(ArrayList(shape))

    /** Number of dimensions. */
    val rank: Int get() = shape.size

    /** Number of elements, equal to the product of [shape] (a scalar has one element). */
    val elementCount: Long

    private val floats: FloatArray?
    private val longs: LongArray?
    private val ints: IntArray?
    private val bools: BooleanArray?

    init {
        require(shape.size <= ONNX_MAX_RANK) {
            "shape rank ${shape.size} exceeds the ONNX maximum of $ONNX_MAX_RANK"
        }
        require(shape.all { it >= 0L }) {
            "input shapes must be concrete and non-negative: $shape"
        }

        var count = 1L
        for (dimension in shape) {
            count = try {
                Math.multiplyExact(count, dimension)
            } catch (e: ArithmeticException) {
                throw IllegalArgumentException("shape element count overflows Long: $shape", e)
            }
        }
        elementCount = count

        floats = (values as? FloatArray)?.copyOf()
        longs = (values as? LongArray)?.copyOf()
        ints = (values as? IntArray)?.copyOf()
        bools = (values as? BooleanArray)?.copyOf()

        val provided = listOfNotNull(floats, longs, ints, bools)
        require(provided.size == 1) { "exactly one typed value array is required" }

        val actualSize = when (type) {
            TensorType.FLOAT -> requireNotNull(floats).size.toLong()
            TensorType.INT64 -> requireNotNull(longs).size.toLong()
            TensorType.INT32 -> requireNotNull(ints).size.toLong()
            TensorType.BOOL -> requireNotNull(bools).size.toLong()
        }
        require(actualSize == elementCount) {
            "shape $shape requires $elementCount elements, but ${actualSize} were provided"
        }
    }

    /** Copy of the values as floats. Throws [IllegalStateException] for another [type]. */
    fun floats(): FloatArray {
        check(type == TensorType.FLOAT) { "Tensor type is $type, not FLOAT" }
        return requireNotNull(floats).copyOf()
    }

    /** Copy of the values as longs. Throws [IllegalStateException] for another [type]. */
    fun longs(): LongArray {
        check(type == TensorType.INT64) { "Tensor type is $type, not INT64" }
        return requireNotNull(longs).copyOf()
    }

    /** Copy of the values as ints. Throws [IllegalStateException] for another [type]. */
    fun ints(): IntArray {
        check(type == TensorType.INT32) { "Tensor type is $type, not INT32" }
        return requireNotNull(ints).copyOf()
    }

    /** Copy of the values as booleans. Throws [IllegalStateException] for another [type]. */
    fun bools(): BooleanArray {
        check(type == TensorType.BOOL) { "Tensor type is $type, not BOOL" }
        return requireNotNull(bools).copyOf()
    }

    internal fun floatData(): FloatArray = requireNotNull(floats)

    internal fun longData(): LongArray = requireNotNull(longs)

    internal fun intData(): IntArray = requireNotNull(ints)

    internal fun boolData(): BooleanArray = requireNotNull(bools)

    /** One byte per element, `1` for true and `0` for false, as ONNX Runtime expects. */
    internal fun boolBytes(): ByteArray {
        val source = requireNotNull(bools)
        return ByteArray(source.size) { index -> if (source[index]) 1 else 0 }
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is OnnxTensorValue) return false
        if (type != other.type || shape != other.shape) return false
        return when (type) {
            TensorType.FLOAT -> floats().contentEquals(other.floats())
            TensorType.INT64 -> longs().contentEquals(other.longs())
            TensorType.INT32 -> ints().contentEquals(other.ints())
            TensorType.BOOL -> bools().contentEquals(other.bools())
        }
    }

    override fun hashCode(): Int {
        var result = type.hashCode()
        result = 31 * result + shape.hashCode()
        result = 31 * result + when (type) {
            TensorType.FLOAT -> floats().contentHashCode()
            TensorType.INT64 -> longs().contentHashCode()
            TensorType.INT32 -> ints().contentHashCode()
            TensorType.BOOL -> bools().contentHashCode()
        }
        return result
    }

    override fun toString(): String =
        "OnnxTensorValue(type=$type, shape=$shape, elementCount=$elementCount)"

    companion object {
        /** Creates a FLOAT tensor from a flattened array. */
        fun float(shape: List<Long>, values: FloatArray): OnnxTensorValue =
            OnnxTensorValue(TensorType.FLOAT, shape, values)

        /** Creates an INT64 tensor from a flattened array. */
        fun int64(shape: List<Long>, values: LongArray): OnnxTensorValue =
            OnnxTensorValue(TensorType.INT64, shape, values)

        /** Creates an INT32 tensor from a flattened array. */
        fun int32(shape: List<Long>, values: IntArray): OnnxTensorValue =
            OnnxTensorValue(TensorType.INT32, shape, values)

        /** Creates a BOOL tensor from a flattened array. */
        fun bool(shape: List<Long>, values: BooleanArray): OnnxTensorValue =
            OnnxTensorValue(TensorType.BOOL, shape, values)
    }
}
