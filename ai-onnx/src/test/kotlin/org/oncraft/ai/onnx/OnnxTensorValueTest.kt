package org.oncraft.ai.onnx

import org.junit.jupiter.api.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class OnnxTensorValueTest {

    @Test
    fun `float tensors expose shape rank and a copy of the data`() {
        val source = floatArrayOf(1f, 2f, 3f, 4f, 5f, 6f)
        val value = OnnxTensorValue.float(listOf(2, 3), source)

        assertEquals(TensorType.FLOAT, value.type)
        assertEquals(listOf(2L, 3L), value.shape)
        assertEquals(2, value.rank)
        assertEquals(6L, value.elementCount)
        assertContentEquals(source, value.floats())

        source[0] = 99f
        assertContentEquals(floatArrayOf(1f, 2f, 3f, 4f, 5f, 6f), value.floats())
    }

    @Test
    fun `scalars use an empty shape with one element`() {
        val scalar = OnnxTensorValue.float(emptyList(), floatArrayOf(7f))

        assertEquals(0, scalar.rank)
        assertEquals(1L, scalar.elementCount)
        assertTrue(scalar.shape.isEmpty())
        assertContentEquals(floatArrayOf(7f), scalar.floats())
    }

    @Test
    fun `zero sized dimensions are supported`() {
        val empty = OnnxTensorValue.float(listOf(0, 3), FloatArray(0))

        assertEquals(0L, empty.elementCount)
        assertContentEquals(FloatArray(0), empty.floats())
    }

    @Test
    fun `int64 int32 and bool tensors round trip`() {
        val longs = OnnxTensorValue.int64(listOf(3), longArrayOf(1L, -2L, 3L))
        val ints = OnnxTensorValue.int32(listOf(2), intArrayOf(4, 5))
        val bools = OnnxTensorValue.bool(listOf(2), booleanArrayOf(true, false))

        assertContentEquals(longArrayOf(1L, -2L, 3L), longs.longs())
        assertContentEquals(intArrayOf(4, 5), ints.ints())
        assertContentEquals(booleanArrayOf(true, false), bools.bools())
        assertContentEquals(byteArrayOf(1, 0), bools.boolBytes())
    }

    @Test
    fun `mismatched element counts are rejected`() {
        val error = assertFailsWith<IllegalArgumentException> {
            OnnxTensorValue.float(listOf(2, 3), floatArrayOf(1f, 2f))
        }
        assertTrue(error.message!!.contains("requires 6 elements"))
    }

    @Test
    fun `negative dynamic dimensions are rejected for values`() {
        assertFailsWith<IllegalArgumentException> {
            OnnxTensorValue.float(listOf(-1, 3), floatArrayOf(1f, 2f, 3f))
        }
    }

    @Test
    fun `rank above eight is rejected`() {
        assertFailsWith<IllegalArgumentException> {
            OnnxTensorValue.float(List(9) { 1L }, floatArrayOf(1f))
        }
    }

    @Test
    fun `non finite floats are legal onnx values`() {
        val value = OnnxTensorValue.float(
            listOf(3),
            floatArrayOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY),
        )

        val data = value.floats()
        assertTrue(data[0].isNaN())
        assertEquals(Float.POSITIVE_INFINITY, data[1])
        assertEquals(Float.NEGATIVE_INFINITY, data[2])
    }

    @Test
    fun `accessors reject the wrong tensor type`() {
        val value = OnnxTensorValue.float(listOf(1), floatArrayOf(1f))

        assertFailsWith<IllegalStateException> { value.longs() }
        assertFailsWith<IllegalStateException> { value.ints() }
        assertFailsWith<IllegalStateException> { value.bools() }
    }

    @Test
    fun `shape list is defensive`() {
        val shape = mutableListOf(1L, 2L)
        val value = OnnxTensorValue.float(shape, floatArrayOf(1f, 2f))

        shape[0] = 9L

        assertEquals(listOf(1L, 2L), value.shape)
        assertFailsWith<UnsupportedOperationException> {
            (value.shape as MutableList<Long>)[0] = 9L
        }
    }

    @Test
    fun `equality uses type shape and elements`() {
        val first = OnnxTensorValue.int32(listOf(2), intArrayOf(1, 2))
        val second = OnnxTensorValue.int32(listOf(2), intArrayOf(1, 2))
        val different = OnnxTensorValue.int32(listOf(2), intArrayOf(1, 3))

        assertEquals(first, second)
        assertEquals(first.hashCode(), second.hashCode())
        assertNotEquals(first, different)
    }
}
