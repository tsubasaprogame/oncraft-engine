package org.oncraft.ai.onnx

import org.junit.jupiter.api.Assumptions
import org.oncraft.core.errors.Result
import java.io.InputStream
import kotlin.test.assertEquals

internal fun fixtureBytes(name: String): ByteArray {
    val stream: InputStream = checkNotNull(OnnxSessionTest::class.java.getResourceAsStream("/onnx/$name")) {
        "Missing ONNX test fixture /onnx/$name"
    }
    return stream.use { it.readBytes() }
}

/**
 * Creates a native environment, or aborts the test when ONNX Runtime's native library is not
 * available on the host. Model, config and tensor tests never need this helper.
 */
internal fun createEnvironmentOrSkip(): OnnxEnvironment {
    val result = OnnxEnvironment.create()
    if (result is Result.Failure) {
        Assumptions.assumeTrue(
            false,
            "ONNX Runtime native library unavailable: ${result.error.message}",
        )
    }
    return (result as Result.Success).value
}

internal fun assertOnnxCode(expected: OnnxErrorCode, result: Result<*>) {
    val failure = result as? Result.Failure
        ?: error("Expected failure $expected, got $result")
    val exception = failure.error as? OnnxException
        ?: error("Expected OnnxException, got ${failure.error}")
    assertEquals(expected, exception.code, "Unexpected code: ${exception.message}")
}

internal fun runIdentity(session: OnnxSession, values: FloatArray): FloatArray {
    val output = session.run(mapOf("X" to OnnxTensorValue.float(listOf(2, 3), values))).getOrThrow()
    return output.getValue("Y").floats()
}
