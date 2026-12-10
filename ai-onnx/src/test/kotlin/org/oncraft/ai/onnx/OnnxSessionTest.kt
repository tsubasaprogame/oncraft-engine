package org.oncraft.ai.onnx

import org.junit.jupiter.api.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class OnnxSessionTest {

    @Test
    fun `loads a model and exposes stable input and output metadata`() {
        createEnvironmentOrSkip().use { environment ->
            environment.load(OnnxConfig(), fixtureBytes("identity_float.onnx")).getOrThrow().use { session ->
                val input = session.inputs.getValue("X")
                val output = session.outputs.getValue("Y")

                assertEquals(TensorType.FLOAT, input.type)
                assertEquals(listOf(2L, 3L), input.shape)
                assertEquals(TensorType.FLOAT, output.type)
                assertEquals(listOf(2L, 3L), output.shape)
                assertEquals(listOf("X"), session.inputs.keys.toList())
                assertEquals(listOf("Y"), session.outputs.keys.toList())
            }
        }
    }

    @Test
    fun `identity model returns its input and can be reused`() {
        createEnvironmentOrSkip().use { environment ->
            environment.load(OnnxConfig(), fixtureBytes("identity_float.onnx")).getOrThrow().use { session ->
                val first = floatArrayOf(1f, 2f, 3f, 4f, 5f, 6f)
                val second = floatArrayOf(-1f, -2f, -3f, -4f, -5f, -6f)

                assertContentEquals(first, runIdentity(session, first))
                assertContentEquals(second, runIdentity(session, second))
                assertContentEquals(first, runIdentity(session, first))
            }
        }
    }

    @Test
    fun `add model computes element wise sums`() {
        createEnvironmentOrSkip().use { environment ->
            environment.load(OnnxConfig(), fixtureBytes("add_float.onnx")).getOrThrow().use { session ->
                val output = session.run(
                    mapOf(
                        "A" to OnnxTensorValue.float(listOf(2, 2), floatArrayOf(1f, 2f, 3f, 4f)),
                        "B" to OnnxTensorValue.float(listOf(2, 2), floatArrayOf(5f, 6f, 7f, 8f)),
                    ),
                ).getOrThrow().getValue("C")

                assertContentEquals(floatArrayOf(6f, 8f, 10f, 12f), output.floats())
            }
        }
    }

    @Test
    fun `matmul model computes the known product`() {
        createEnvironmentOrSkip().use { environment ->
            environment.load(OnnxConfig(), fixtureBytes("matmul_float.onnx")).getOrThrow().use { session ->
                val output = session.run(
                    mapOf(
                        "A" to OnnxTensorValue.float(
                            listOf(2, 3),
                            floatArrayOf(1f, 2f, 3f, 4f, 5f, 6f),
                        ),
                        "B" to OnnxTensorValue.float(
                            listOf(3, 2),
                            floatArrayOf(7f, 8f, 9f, 10f, 11f, 12f),
                        ),
                    ),
                ).getOrThrow().getValue("C")

                assertEquals(listOf(2L, 2L), output.shape)
                assertContentEquals(floatArrayOf(58f, 64f, 139f, 154f), output.floats())
            }
        }
    }

    @Test
    fun `int64 and bool tensors round trip through inference`() {
        createEnvironmentOrSkip().use { environment ->
            environment.load(OnnxConfig(), fixtureBytes("identity_int64.onnx")).getOrThrow().use { session ->
                val input = OnnxTensorValue.int64(listOf(3), longArrayOf(1L, -2L, 3L))
                val output = session.run(mapOf("X" to input)).getOrThrow().getValue("Y")

                assertEquals(TensorType.INT64, output.type)
                assertContentEquals(longArrayOf(1L, -2L, 3L), output.longs())
            }

            environment.load(OnnxConfig(), fixtureBytes("identity_bool.onnx")).getOrThrow().use { session ->
                val input = OnnxTensorValue.bool(listOf(2), booleanArrayOf(true, false))
                val output = session.run(mapOf("X" to input)).getOrThrow().getValue("Y")

                assertEquals(TensorType.BOOL, output.type)
                assertContentEquals(booleanArrayOf(true, false), output.bools())
            }
        }
    }

    @Test
    fun `dynamic dimensions accept any concrete size`() {
        createEnvironmentOrSkip().use { environment ->
            environment.load(OnnxConfig(), fixtureBytes("identity_dynamic.onnx")).getOrThrow().use { session ->
                val input = session.inputs.getValue("X")
                assertTrue(input.dynamic)

                val two = OnnxTensorValue.float(listOf(2, 3), FloatArray(6) { it.toFloat() })
                val four = OnnxTensorValue.float(listOf(4, 3), FloatArray(12) { it.toFloat() })

                assertContentEquals(
                    two.floats(),
                    session.run(mapOf("X" to two)).getOrThrow().getValue("Y").floats(),
                )
                assertContentEquals(
                    four.floats(),
                    session.run(mapOf("X" to four)).getOrThrow().getValue("Y").floats(),
                )
            }
        }
    }

    @Test
    fun `unknown inputs fail with unknown input`() {
        createEnvironmentOrSkip().use { environment ->
            environment.load(OnnxConfig(), fixtureBytes("identity_float.onnx")).getOrThrow().use { session ->
                assertOnnxCode(
                    OnnxErrorCode.UNKNOWN_INPUT,
                    session.run(mapOf("Z" to OnnxTensorValue.float(listOf(2, 3), FloatArray(6)))),
                )
            }
        }
    }

    @Test
    fun `missing inputs fail with missing input`() {
        createEnvironmentOrSkip().use { environment ->
            environment.load(OnnxConfig(), fixtureBytes("identity_float.onnx")).getOrThrow().use { session ->
                assertOnnxCode(OnnxErrorCode.MISSING_INPUT, session.run(emptyMap()))
            }
        }
    }

    @Test
    fun `wrong shape fails with invalid input`() {
        createEnvironmentOrSkip().use { environment ->
            environment.load(OnnxConfig(), fixtureBytes("identity_float.onnx")).getOrThrow().use { session ->
                assertOnnxCode(
                    OnnxErrorCode.INVALID_INPUT,
                    session.run(mapOf("X" to OnnxTensorValue.float(listOf(3, 2), FloatArray(6)))),
                )
            }
        }
    }

    @Test
    fun `wrong type fails with invalid input`() {
        createEnvironmentOrSkip().use { environment ->
            environment.load(OnnxConfig(), fixtureBytes("identity_float.onnx")).getOrThrow().use { session ->
                assertOnnxCode(
                    OnnxErrorCode.INVALID_INPUT,
                    session.run(mapOf("X" to OnnxTensorValue.int32(listOf(2, 3), IntArray(6)))),
                )
            }
        }
    }

    @Test
    fun `closed sessions reject inference and close repeatedly`() {
        createEnvironmentOrSkip().use { environment ->
            val session = environment.load(OnnxConfig(), fixtureBytes("identity_float.onnx")).getOrThrow()

            session.close()
            session.close()

            assertTrue(session.isClosed)
            assertOnnxCode(
                OnnxErrorCode.CLOSED,
                session.run(mapOf("X" to OnnxTensorValue.float(listOf(2, 3), FloatArray(6)))),
            )
        }
    }

    @Test
    fun `concurrent runs are serialized by the session`() {
        createEnvironmentOrSkip().use { environment ->
            environment.load(OnnxConfig(), fixtureBytes("identity_float.onnx")).getOrThrow().use { session ->
                val executor = Executors.newFixedThreadPool(4)
                try {
                    val start = CountDownLatch(1)
                    val futures = (0 until 16).map { task ->
                        executor.submit<Boolean> {
                            start.await()
                            val values = FloatArray(6) { index ->
                                (task * 100 + index).toFloat()
                            }
                            (0 until 5).all {
                                val output = runIdentity(session, values)
                                output.contentEquals(values)
                            }
                        }
                    }
                    start.countDown()

                    assertTrue(futures.all { future -> future.get(30, TimeUnit.SECONDS) })
                } finally {
                    executor.shutdownNow()
                }
            }
        }
    }

    @Test
    fun `session construction does not close the environment`() {
        createEnvironmentOrSkip().use { environment ->
            environment.load(OnnxConfig(), fixtureBytes("identity_float.onnx")).getOrThrow().use { session ->
                assertTrue(!environment.isClosed)
                assertTrue(!session.isClosed)
            }
            assertTrue(!environment.isClosed)
        }
    }

    @Test
    fun `tensor value factories do not expose mutable state`() {
        val input = floatArrayOf(1f, 2f)
        val value = OnnxTensorValue.float(listOf(2), input)
        input[0] = 9f

        assertContentEquals(floatArrayOf(1f, 2f), value.floats())
        assertFailsWith<UnsupportedOperationException> {
            (value.shape as MutableList<Long>).add(3L)
        }
    }
}
