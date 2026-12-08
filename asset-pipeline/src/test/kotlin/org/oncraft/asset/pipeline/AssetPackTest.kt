package org.oncraft.asset.pipeline

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AssetPackTest {

    @Test
    fun `round trips payloads kinds source paths and metadata`() {
        val first = input("b/model", AssetPackKind.MODEL, "model-bytes".toByteArray(), source = "models/b.obj")
        val second = input(
            "a/texture",
            AssetPackKind.TEXTURE,
            byteArrayOf(0, 1, 2, 3, 4),
            source = "textures/a.png",
            metadata = """{"importerId":"png"}""",
        )

        val bytes = AssetPackWriter(listOf(first, second)).toByteArray()
        AssetPackReader.fromBytes(bytes).use { reader ->
            assertEquals(listOf("a/texture", "b/model"), reader.entries.map { it.id })
            assertEquals(AssetPackKind.TEXTURE, reader.entry("a/texture")?.kind)
            assertEquals("textures/a.png", reader.entry("a/texture")?.sourcePath)
            assertEquals("""{"importerId":"png"}""", reader.entry("a/texture")?.metadata)
            assertNull(reader.entry("b/model")?.metadata)
            assertContentEquals(second.bytes, reader.payload("a/texture"))
            assertContentEquals(first.bytes, reader.payload("b/model"))
            assertNull(reader.payload("missing"))
        }
    }

    @Test
    fun `same inputs in a different order produce identical bytes`() {
        val a = input("a", AssetPackKind.RAW, byteArrayOf(1))
        val b = input("b", AssetPackKind.AUDIO, byteArrayOf(2, 3))
        val c = input("c", AssetPackKind.MODEL, ByteArray(100) { it.toByte() })

        val left = AssetPackWriter(listOf(a, b, c)).toByteArray()
        val right = AssetPackWriter(listOf(c, a, b)).toByteArray()
        val reversed = AssetPackWriter(listOf(c, b, a)).toByteArray()

        assertContentEquals(left, right)
        assertContentEquals(left, reversed)
    }

    @Test
    fun `index is sorted by unsigned utf8 bytes not utf16 code units`() {
        // U+FFFF encodes as EF BF BF, the emoji as F0 9F 98 80.
        // UTF-16 compares the emoji's high surrogate 0xD83D before 0xFFFF,
        // so a naive String sort would invert these ids.
        val high = input("\uFFFF", AssetPackKind.RAW, byteArrayOf(1))
        val emoji = input("\uD83D\uDE00", AssetPackKind.RAW, byteArrayOf(2))

        val bytes = AssetPackWriter(listOf(emoji, high)).toByteArray()
        AssetPackReader.fromBytes(bytes).use { reader ->
            assertEquals(listOf("\uFFFF", "\uD83D\uDE00"), reader.entries.map { it.id })
        }
    }

    @Test
    fun `empty pack has a header only and parses`() {
        val bytes = AssetPackWriter(emptyList()).toByteArray()

        assertEquals(AssetPackFormat.HEADER_SIZE, bytes.size)
        AssetPackReader.fromBytes(bytes).use { reader ->
            assertTrue(reader.entries.isEmpty())
            assertEquals(bytes.size.toLong(), reader.fileSize)
        }
    }

    @Test
    fun `writer rejects duplicate ids`() {
        val duplicate = listOf(
            input("same", AssetPackKind.RAW, byteArrayOf(1)),
            input("same", AssetPackKind.TEXTURE, byteArrayOf(2)),
        )

        assertFailsWith<AssetPackException> {
            AssetPackWriter(duplicate)
        }
    }

    @Test
    fun `writer rejects blank id`() {
        assertFailsWith<AssetPackException> {
            AssetPackWriter(listOf(input("", AssetPackKind.RAW, byteArrayOf(1))))
        }
    }

    @Test
    fun `bad magic is rejected`() {
        val bytes = twoEntryPack()
        bytes[0] = 'X'.code.toByte()

        assertFailsWith<AssetPackException> {
            AssetPackReader.fromBytes(bytes)
        }
    }

    @Test
    fun `unsupported version is rejected`() {
        val bytes = twoEntryPack()
        bytes.putU16(4, AssetPackFormat.VERSION + 1)

        assertFailsWith<AssetPackException> {
            AssetPackReader.fromBytes(bytes)
        }
    }

    @Test
    fun `truncated header index and payload are rejected`() {
        val bytes = twoEntryPack()

        assertFailsWith<AssetPackException> {
            AssetPackReader.fromBytes(bytes.copyOf(10))
        }
        assertFailsWith<AssetPackException> {
            AssetPackReader.fromBytes(bytes.copyOf(AssetPackFormat.HEADER_SIZE + 8))
        }
        assertFailsWith<AssetPackException> {
            AssetPackReader.fromBytes(bytes.copyOf(bytes.size - 1))
        }
    }

    @Test
    fun `duplicate id inside the index is rejected`() {
        val bytes = twoEntryPack()
        val secondId = entryIndexOffsets(bytes)[1] + AssetPackFormat.ENTRY_PREFIX_SIZE
        bytes[secondId] = 'a'.code.toByte() // ids were "a" and "b"

        val error = assertFailsWith<AssetPackException> {
            AssetPackReader.fromBytes(bytes)
        }
        assertTrue(error.message!!.contains("duplicate"))
    }

    @Test
    fun `unsorted index is rejected`() {
        val bytes = twoEntryPack()
        val secondId = entryIndexOffsets(bytes)[1] + AssetPackFormat.ENTRY_PREFIX_SIZE
        bytes[secondId] = '0'.code.toByte()

        val error = assertFailsWith<AssetPackException> {
            AssetPackReader.fromBytes(bytes)
        }
        assertTrue(error.message!!.contains("sorted"))
    }

    @Test
    fun `unknown kind is rejected`() {
        val bytes = twoEntryPack()
        bytes[AssetPackFormat.HEADER_SIZE + 56] = 9

        assertFailsWith<AssetPackException> {
            AssetPackReader.fromBytes(bytes)
        }
    }

    @Test
    fun `payload offset and length outside the file are rejected`() {
        val bytes = twoEntryPack()
        // Huge, still 64-aligned length for the first entry.
        bytes.putU64(AssetPackFormat.HEADER_SIZE + 8, bytes.size.toLong() + 64)

        assertFailsWith<AssetPackException> {
            AssetPackReader.fromBytes(bytes)
        }
    }

    @Test
    fun `non canonical payload offset is rejected`() {
        val bytes = twoEntryPack()
        bytes.putU64(AssetPackFormat.HEADER_SIZE, AssetPackFormat.HEADER_SIZE.toLong())

        assertFailsWith<AssetPackException> {
            AssetPackReader.fromBytes(bytes)
        }
    }

    @Test
    fun `hash mismatch is detected lazily on payload access and by verifyHashes`() {
        val payload = byteArrayOf(1, 2, 3, 4, 5)
        val bytes = AssetPackWriter(
            listOf(input("texture", AssetPackKind.TEXTURE, payload)),
        ).toByteArray()
        bytes[bytes.size - 2] = (bytes[bytes.size - 2].toInt() xor 0x7F).toByte()

        // Index is still valid, so opening must not load or hash the payload.
        AssetPackReader.fromBytes(bytes).use { reader ->
            assertEquals(1, reader.entries.size)
            val error = assertFailsWith<AssetPackException> {
                reader.payload("texture")
            }
            assertTrue(error.message!!.contains("SHA-256"))
            assertFailsWith<AssetPackException> {
                reader.verifyHashes()
            }
        }
    }

    @Test
    fun `write is atomic and replaces an existing pack`(@TempDir dir: Path) {
        val target = dir.resolve("build/assets.ocpk")
        val first = AssetPackWriter(listOf(input("a", AssetPackKind.RAW, byteArrayOf(1))))
        first.write(target)
        assertContentEquals(first.toByteArray(), Files.readAllBytes(target))

        val second = AssetPackWriter(
            listOf(
                input("a", AssetPackKind.RAW, byteArrayOf(9)),
                input("b", AssetPackKind.AUDIO, byteArrayOf(8, 7)),
            ),
        )
        second.write(target)

        assertContentEquals(second.toByteArray(), Files.readAllBytes(target))
        val leftovers = Files.list(dir.resolve("build")).use { stream ->
            stream.map { it.fileName.toString() }.filter { it.endsWith(".tmp") }.toList()
        }
        assertTrue(leftovers.isEmpty(), "temporary files must be removed: $leftovers")
        AssetPackReader.open(target).use { reader ->
            assertContentEquals(byteArrayOf(9), reader.payload("a"))
        }
    }

    @Test
    fun `large entry round trips and stays aligned`() {
        val large = ByteArray(1_200_000) { index -> (index * 31 + 7).toByte() }
        val bytes = AssetPackWriter(
            listOf(
                input("small", AssetPackKind.RAW, byteArrayOf(1)),
                input("large/blob", AssetPackKind.TEXTURE, large),
            ),
        ).toByteArray()

        AssetPackReader.fromBytes(bytes).use { reader ->
            val entry = assertNotNull(reader.entry("large/blob"))
            assertEquals(0L, entry.payloadOffset % AssetPackFormat.PAYLOAD_ALIGNMENT)
            assertContentEquals(large, reader.payload(entry))
            assertContentEquals(byteArrayOf(1), reader.payload("small"))
        }
    }

    @Test
    fun `description json records every entry`() {
        val bytes = twoEntryPack()
        val description = AssetPackReader.fromBytes(bytes).use { reader ->
            AssetPackDescription.from(reader, Sha256.hash(bytes))
        }

        val parsed = AssetPackJson.fromJson(AssetPackJson.toJson(description))
        assertEquals("OCPK", parsed.format)
        assertEquals(AssetPackFormat.VERSION, parsed.version)
        assertEquals(Sha256.hash(bytes), parsed.fileSha256)
        assertEquals(listOf("a", "b"), parsed.entries.map { it.id })
        assertEquals(AssetPackKind.TEXTURE, parsed.entries.first().kind)
    }

    @Test
    fun `cooker packs a manifest and maps asset kinds`(@TempDir dir: Path) {
        val cooked = dir.resolve("cooked")
        cooked.resolve("textures").createDirectories()
        cooked.resolve("data").createDirectories()
        Files.write(cooked.resolve("textures/a.png"), byteArrayOf(1, 2, 3))
        Files.write(cooked.resolve("data/readme.txt"), "hello".toByteArray())

        val manifest = AssetManifest(
            assets = listOf(
                AssetEntry(
                    id = "data/readme",
                    type = AssetType.DATA,
                    sourcePath = "data/readme.txt",
                    importerId = "copy",
                    importerVersion = 1,
                    sourceHash = "abc",
                    artifactPath = "data/readme.txt",
                ),
                AssetEntry(
                    id = "textures/a",
                    type = AssetType.TEXTURE,
                    sourcePath = "textures/a.png",
                    importerId = "png",
                    importerVersion = 1,
                    sourceHash = "def",
                    artifactPath = "textures/a.png",
                ),
            ),
        )
        val manifestFile = dir.resolve("manifest.json")
        AssetJson.writeIfChanged(manifestFile, manifest)

        val result = AssetPackCooker.cook(manifestFile, cooked, dir.resolve("out.ocpk"))

        assertEquals(2, result.entries.size)
        assertEquals(listOf("data/readme", "textures/a"), result.entries.map { it.id })
        assertEquals(AssetPackKind.RAW, result.entries[0].kind)
        assertEquals(AssetPackKind.TEXTURE, result.entries[1].kind)
        AssetPackReader.open(result.output).use { reader ->
            assertContentEquals(byteArrayOf(1, 2, 3), reader.payload("textures/a"))
            val metadata = assertNotNull(reader.entry("textures/a")?.metadata)
            val metadataJson = AssetJson.mapper.readTree(metadata)
            assertEquals("png", metadataJson["importerId"].asText())
            assertEquals("def", metadataJson["sourceHash"].asText())
            reader.verifyHashes()
        }
    }

    private fun input(
        id: String,
        kind: AssetPackKind,
        bytes: ByteArray,
        source: String? = null,
        metadata: String? = null,
    ) = AssetPackInput(id = id, kind = kind, bytes = bytes, sourcePath = source, metadata = metadata)

    private fun twoEntryPack(): ByteArray = AssetPackWriter(
        listOf(
            input("a", AssetPackKind.TEXTURE, byteArrayOf(1, 2, 3)),
            input("b", AssetPackKind.RAW, byteArrayOf(4, 5, 6, 7)),
        ),
    ).toByteArray()

    private fun entryIndexOffsets(bytes: ByteArray): List<Int> {
        val count = u32(bytes, 8).toInt()
        val offsets = mutableListOf<Int>()
        var cursor = AssetPackFormat.HEADER_SIZE
        repeat(count) {
            offsets += cursor
            val idLength = u16(bytes, cursor + 52)
            val sourceLength = u16(bytes, cursor + 54)
            val metadataLength = u32(bytes, cursor + 48).toInt()
            cursor += AssetPackFormat.ENTRY_PREFIX_SIZE + idLength + sourceLength + metadataLength
        }
        return offsets
    }

    private fun u16(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or ((bytes[offset + 1].toInt() and 0xFF) shl 8)

    private fun u32(bytes: ByteArray, offset: Int): Long {
        var value = 0L
        for (index in 0 until 4) {
            value = value or ((bytes[offset + index].toLong() and 0xFF) shl (8 * index))
        }
        return value
    }

    private fun ByteArray.putU16(offset: Int, value: Int) {
        this[offset] = (value and 0xFF).toByte()
        this[offset + 1] = ((value ushr 8) and 0xFF).toByte()
    }

    private fun ByteArray.putU64(offset: Int, value: Long) {
        for (index in 0 until 8) {
            this[offset + index] = ((value ushr (8 * index)) and 0xFF).toByte()
        }
    }
}
