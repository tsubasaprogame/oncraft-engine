package org.oncraft.render.lwjgl

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ModelAssetLoaderTest {
    private fun binary(primitives: Int = 2, magic: String = "OCM1", truncate: Boolean = false,
                       invalidIndex: Boolean = false): ByteArray {
        val buffer = ByteBuffer.allocate(4096).order(ByteOrder.LITTLE_ENDIAN)
        buffer.put(magic.toByteArray(Charsets.US_ASCII))
        buffer.putInt(primitives)
        repeat(primitives) { primitive ->
            buffer.putInt(3)
            buffer.putInt(3)
            repeat(3) { vertex ->
                buffer.putFloat(primitive + vertex + 0.5f)
                buffer.putFloat(2f)
                buffer.putFloat(3f)
                buffer.putFloat(0f)
                buffer.putFloat(1f)
                buffer.putFloat(0f)
                buffer.putFloat(vertex / 2f)
                buffer.putFloat(1f)
            }
            buffer.putInt(0)
            buffer.putInt(1)
            buffer.putInt(if (invalidIndex) 3 else 2)
        }
        val size = if (truncate) buffer.position() - 1 else buffer.position()
        return buffer.array().copyOf(size)
    }

    private fun packageRoot(binary: ByteArray = binary(), version: Int = 1): Path {
        val root = Files.createTempDirectory("ocm-test")
        val model = root.resolve("sample")
        Files.createDirectories(model)
        Files.write(model.resolve("geometry.bin"), binary)
        val primitives = (0 until 2).joinToString(",") {
            """{"vertexCount":3,"indexCount":3,"material":{"baseColorTexture":"basecolor-$it.png"}}"""
        }
        Files.writeString(model.resolve("manifest.json"), """
            {"formatVersion":$version,"modelId":"sample","geometry":"geometry.bin",
             "bounds":{"center":[0,0,0],"radius":1},"primitives":[$primitives]}
        """.trimIndent())
        return root
    }

    @Test
    fun `loads exact geometry and both materials`() {
        val model = ModelAssetLoader.load("sample", packageRoot().toString())
        assertEquals("sample", model.modelId)
        assertEquals(1f, model.bounds.radius)
        assertEquals(2, model.primitives.size)
        assertContentEquals(floatArrayOf(0.5f, 2f, 3f, 0f, 1f, 0f, 0f, 1f),
            model.primitives[0].vertices.copyOfRange(0, 8))
        assertContentEquals(intArrayOf(0, 1, 2), model.primitives[0].indices)
        assertEquals("basecolor-0.png", model.primitives[0].material.baseColorTexture)
        assertEquals("basecolor-1.png", model.primitives[1].material.baseColorTexture)
        assertEquals(listOf(1f, 1f, 1f, 1f), model.primitives[0].material.baseColorFactor)
    }

    @Test
    fun `rejects bad magic and unsupported manifest version`() {
        assertFailsWith<IllegalArgumentException> {
            ModelAssetLoader.load("sample", packageRoot(binary(magic = "BAD!")).toString())
        }
        assertFailsWith<IllegalArgumentException> {
            ModelAssetLoader.load("sample", packageRoot(version = 2).toString())
        }
    }

    @Test
    fun `rejects truncated vertices and out of range indices`() {
        assertFailsWith<IllegalArgumentException> {
            ModelAssetLoader.load("sample", packageRoot(binary(truncate = true)).toString())
        }
        assertFailsWith<IllegalArgumentException> {
            ModelAssetLoader.load("sample", packageRoot(binary(invalidIndex = true)).toString())
        }
    }

    @Test
    fun `loads the imported Earth resource`() {
        val earth = ModelAssetLoader.load("habitable")
        assertEquals("habitable", earth.modelId)
        assertEquals(1f, earth.bounds.radius)
        assertTrue(earth.primitives.isNotEmpty())
        assertTrue(earth.primitives[0].vertices.isNotEmpty())
        assertTrue(earth.primitives[0].indices.isNotEmpty())
        assertTrue(earth.primitives[0].vertices.all { it.isFinite() })
        assertEquals("basecolor-0.png", earth.primitives[0].material.baseColorTexture)
    }
}
