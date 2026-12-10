package org.oncraft.ai.onnx

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OnnxEnvironmentTest {

    @Test
    fun `environment creates a native runtime and reports its version`() {
        createEnvironmentOrSkip().use { environment ->
            assertFalse(environment.isClosed)
            assertTrue(environment.version.isNotBlank())
        }
    }

    @Test
    fun `close is idempotent`() {
        val environment = createEnvironmentOrSkip()

        environment.close()
        environment.close()

        assertTrue(environment.isClosed)
    }

    @Test
    fun `loading without a path fails with model not found`() {
        createEnvironmentOrSkip().use { environment ->
            assertOnnxCode(OnnxErrorCode.MODEL_NOT_FOUND, environment.load(OnnxConfig()))
        }
    }

    @Test
    fun `missing model file fails with model not found`(@TempDir tempDir: Path) {
        createEnvironmentOrSkip().use { environment ->
            assertOnnxCode(
                OnnxErrorCode.MODEL_NOT_FOUND,
                environment.load(OnnxConfig(modelPath = tempDir.resolve("missing.onnx"))),
            )
        }
    }

    @Test
    fun `empty model bytes fail with invalid model`() {
        createEnvironmentOrSkip().use { environment ->
            assertOnnxCode(
                OnnxErrorCode.INVALID_MODEL,
                environment.load(OnnxConfig(), ByteArray(0)),
            )
        }
    }

    @Test
    fun `garbage model bytes fail with invalid model`() {
        createEnvironmentOrSkip().use { environment ->
            assertOnnxCode(
                OnnxErrorCode.INVALID_MODEL,
                environment.load(OnnxConfig(), byteArrayOf(1, 2, 3, 4, 5)),
            )
        }
    }

    @Test
    fun `loading after close fails with closed`() {
        val environment = createEnvironmentOrSkip()
        environment.close()

        assertOnnxCode(
            OnnxErrorCode.CLOSED,
            environment.load(OnnxConfig(), fixtureBytes("identity_float.onnx")),
        )
        assertOnnxCode(OnnxErrorCode.CLOSED, environment.load(OnnxConfig()))
    }

    @Test
    fun `closing an environment closes its sessions`() {
        val environment = createEnvironmentOrSkip()
        val session = environment.load(OnnxConfig(), fixtureBytes("identity_float.onnx")).getOrThrow()

        environment.close()

        assertTrue(session.isClosed)
        assertOnnxCode(
            OnnxErrorCode.CLOSED,
            session.run(mapOf("X" to OnnxTensorValue.float(listOf(2, 3), FloatArray(6)))),
        )
    }

    @Test
    fun `loads a model from a path and keeps the path as metadata`(@TempDir tempDir: Path) {
        val path = tempDir.resolve("identity.onnx")
        Files.write(path, fixtureBytes("identity_float.onnx"))

        createEnvironmentOrSkip().use { environment ->
            environment.load(OnnxConfig(modelPath = path)).getOrThrow().use { session ->
                assertEquals(path, session.modelPath)
                assertEquals(setOf("X"), session.inputNames)
                assertEquals(setOf("Y"), session.outputNames)
            }
        }
    }

    @Test
    fun `byte loading ignores a null path and labels the model`() {
        createEnvironmentOrSkip().use { environment ->
            environment.load(OnnxConfig(), fixtureBytes("identity_float.onnx")).getOrThrow().use { session ->
                assertEquals(null, session.modelPath)
            }
        }
    }
}
