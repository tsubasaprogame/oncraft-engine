package org.oncraft.asset.pipeline

import java.io.Closeable
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.util.Arrays
import java.util.HexFormat
import kotlin.io.path.createDirectories

/**
 * Кулинарный формат v1: заголовок `OCPK`, детерминированный индекс,
 * выровненные payload-блобы без сжатия.
 *
 * Формат описан в [docs/ASSET-PACK.md]. Все числа little-endian. Индекс
 * отсортирован по id как по беззнаковым UTF-8 байтам, поэтому одинаковый
 * набор входов всегда даёт одинаковые байты файла.
 */
object AssetPackFormat {
    const val MAGIC: String = "OCPK"
    const val VERSION: Int = 1

    /** Размер заголовка и префикса одной записи индекса. */
    const val HEADER_SIZE: Int = 64
    const val ENTRY_PREFIX_SIZE: Int = 64

    /** Payload начинается и каждый следующий blob — с границы 64 байта. */
    const val PAYLOAD_ALIGNMENT: Int = 64

    /** Верхняя граница, защищающая reader от гигантского индекса. */
    const val MAX_ENTRY_COUNT: Int = 1_000_000
    const val MAX_INDEX_BYTES: Long = 64L * 1024 * 1024

    internal val MAGIC_BYTES: ByteArray = MAGIC.toByteArray(StandardCharsets.US_ASCII)
}

/** Логический вид cooked-ресурса в паке. */
enum class AssetPackKind(val code: Int) {
    TEXTURE(1),
    MODEL(2),
    AUDIO(3),
    RAW(4),
    ;

    companion object {
        fun fromCode(code: Int): AssetPackKind? = entries.firstOrNull { it.code == code }
    }
}

/** Ошибка сборки или чтения пака: битый заголовок, индекс, payload или хэш. */
class AssetPackException(message: String, cause: Throwable? = null) :
    RuntimeException(message, cause)

/**
 * Вход writer'а: готовые cooked-байты, а не путь. Хэш считается по [bytes],
 * поэтому writer не зависит от файловой системы.
 */
data class AssetPackInput(
    val id: String,
    val kind: AssetPackKind,
    val bytes: ByteArray,
    val sourcePath: String? = null,
    val metadata: String? = null,
)

/**
 * Запись индекса, прочитанная reader'ом.
 *
 * [sha256] — lowercase hex для логов и JSON-описаний, [digest] — те же 32
 * байта в бинарном виде. Payload по индексу не загружается: reader читает его
 * только в [AssetPackReader.payload].
 */
class AssetPackEntry internal constructor(
    val id: String,
    val kind: AssetPackKind,
    val byteLength: Long,
    val sha256: String,
    val sourcePath: String?,
    val metadata: String?,
    val payloadOffset: Long,
    internal val digest: ByteArray,
) {
    override fun toString(): String =
        "AssetPackEntry(id=$id, kind=$kind, byteLength=$byteLength, payloadOffset=$payloadOffset)"
}

/**
 * Собирает пак из явного списка входов.
 *
 * Writer валидирует id и раскладку, сортирует записи по беззнаковым UTF-8
 * байтам id, считает SHA-256 и пишет один буфер. [write] использует
 * tmp-файл и atomic move с fallback, как остальные save-пути проекта.
 */
class AssetPackWriter(entries: List<AssetPackInput>) {

    private val sorted: List<PreparedEntry>

    init {
        val seen = HashSet<String>()
        val prepared = ArrayList<PreparedEntry>(entries.size)
        for (entry in entries) {
            if (entry.id.isEmpty()) {
                throw AssetPackException("asset pack id must not be empty")
            }
            if (!seen.add(entry.id)) {
                throw AssetPackException("duplicate asset pack id '${entry.id}'")
            }
            val idBytes = entry.id.toByteArray(StandardCharsets.UTF_8)
            if (idBytes.size > 0xFFFF) {
                throw AssetPackException("asset pack id is too long: ${idBytes.size} bytes")
            }
            val sourceBytes = entry.sourcePath?.toByteArray(StandardCharsets.UTF_8) ?: ByteArray(0)
            if (sourceBytes.size > 0xFFFF) {
                throw AssetPackException("source path for '${entry.id}' is too long")
            }
            val metadataBytes = entry.metadata?.toByteArray(StandardCharsets.UTF_8) ?: ByteArray(0)
            if (metadataBytes.size > Int.MAX_VALUE) {
                throw AssetPackException("metadata for '${entry.id}' is too long")
            }
            prepared += PreparedEntry(
                idBytes = idBytes,
                sourceBytes = sourceBytes,
                metadataBytes = metadataBytes,
                kind = entry.kind,
                payload = entry.bytes,
                digest = Sha256.digest(entry.bytes),
            )
        }
        sorted = prepared.sortedWith { left, right ->
            Arrays.compareUnsigned(left.idBytes, right.idBytes)
        }
    }

    /**
     * Собрать канонические байты пака.
     *
     * @throws AssetPackException если раскладка не помещается в поддерживаемый
     *   диапазон (текущая реализация возвращает один [ByteArray])
     */
    fun toByteArray(): ByteArray {
        var indexSize = 0L
        for (entry in sorted) {
            indexSize = addExact(
                indexSize,
                AssetPackFormat.ENTRY_PREFIX_SIZE.toLong() +
                    entry.idBytes.size + entry.sourceBytes.size + entry.metadataBytes.size,
                "asset pack index is too large",
            )
        }

        val indexEnd = addExact(
            AssetPackFormat.HEADER_SIZE.toLong(),
            indexSize,
            "asset pack index is too large",
        )
        val payloadOffset = alignUp(indexEnd, AssetPackFormat.PAYLOAD_ALIGNMENT)

        var cursor = payloadOffset
        for (entry in sorted) {
            entry.payloadOffset = cursor
            cursor = addExact(cursor, entry.payload.size.toLong(), "asset pack payload is too large")
            cursor = alignUp(cursor, AssetPackFormat.PAYLOAD_ALIGNMENT)
        }
        // Последний blob не дополняется до границы: fileSize — реальный конец.
        val fileSize = if (sorted.isEmpty()) {
            payloadOffset
        } else {
            sorted.last().payloadOffset + sorted.last().payload.size
        }
        if (fileSize > Int.MAX_VALUE) {
            throw AssetPackException(
                "asset pack is ${fileSize} bytes; the Kotlin v1 writer is limited to 2 GiB",
            )
        }

        val bytes = ByteArray(fileSize.toInt())
        writeHeader(bytes, sorted.size, indexSize, payloadOffset, fileSize)

        var indexCursor = AssetPackFormat.HEADER_SIZE
        for (entry in sorted) {
            entry.writeIndex(bytes, indexCursor)
            indexCursor += AssetPackFormat.ENTRY_PREFIX_SIZE +
                entry.idBytes.size + entry.sourceBytes.size + entry.metadataBytes.size
        }
        if (indexCursor.toLong() != indexEnd) {
            throw AssetPackException("internal index size mismatch")
        }

        for (entry in sorted) {
            entry.payload.copyInto(bytes, entry.payloadOffset.toInt())
        }
        return bytes
    }

    /**
     * Записать пак атомарно: соседний tmp-файл, затем move с заменой.
     *
     * @return нормализованный путь записанного файла
     */
    fun write(path: Path): Path {
        val target = path.toAbsolutePath().normalize()
        target.parent?.createDirectories()
        val bytes = toByteArray()
        val tmp = Files.createTempFile(target.parent, ".asset-pack-", ".tmp")
        try {
            Files.write(tmp, bytes)
            moveReplacing(tmp, target)
        } finally {
            Files.deleteIfExists(tmp)
        }
        return target
    }

    private fun writeHeader(
        bytes: ByteArray,
        entryCount: Int,
        indexSize: Long,
        payloadOffset: Long,
        fileSize: Long,
    ) {
        AssetPackFormat.MAGIC_BYTES.copyInto(bytes, 0)
        bytes.putU16Le(4, AssetPackFormat.VERSION)
        bytes.putU16Le(6, 0) // flags
        bytes.putU32Le(8, entryCount.toLong())
        bytes.putU32Le(12, AssetPackFormat.HEADER_SIZE.toLong())
        bytes.putU64Le(16, AssetPackFormat.HEADER_SIZE.toLong())
        bytes.putU64Le(24, indexSize)
        bytes.putU64Le(32, payloadOffset)
        bytes.putU64Le(40, fileSize)
        // 48..63 зарезервированы и остаются нулями.
    }

    private class PreparedEntry(
        val idBytes: ByteArray,
        val sourceBytes: ByteArray,
        val metadataBytes: ByteArray,
        val kind: AssetPackKind,
        val payload: ByteArray,
        val digest: ByteArray,
    ) {
        var payloadOffset: Long = 0

        fun writeIndex(bytes: ByteArray, offset: Int) {
            bytes.putU64Le(offset, payloadOffset)
            bytes.putU64Le(offset + 8, payload.size.toLong())
            digest.copyInto(bytes, offset + 16)
            bytes.putU32Le(offset + 48, metadataBytes.size.toLong())
            bytes.putU16Le(offset + 52, idBytes.size)
            bytes.putU16Le(offset + 54, sourceBytes.size)
            bytes[offset + 56] = kind.code.toByte()
            bytes[offset + 57] = 0 // flags
            bytes.putU16Le(offset + 58, 0)
            bytes.putU32Le(offset + 60, 0)
            var cursor = offset + AssetPackFormat.ENTRY_PREFIX_SIZE
            idBytes.copyInto(bytes, cursor)
            cursor += idBytes.size
            sourceBytes.copyInto(bytes, cursor)
            cursor += sourceBytes.size
            metadataBytes.copyInto(bytes, cursor)
        }
    }
}

/**
 * Reader валидирует заголовок и индекс при открытии, а payload читает и
 * проверяет по SHA-256 только по запросу. Закрывать после использования:
 * path-based reader держит [FileChannel].
 */
class AssetPackReader private constructor(
    private val source: PayloadSource,
    val entries: List<AssetPackEntry>,
    val fileSize: Long,
) : Closeable {

    private val byId: Map<String, AssetPackEntry> = entries.associateBy { it.id }

    fun entry(id: String): AssetPackEntry? = byId[id]

    fun contains(id: String): Boolean = byId.containsKey(id)

    /** Payload по id или `null`, если записи нет. Хэш проверяется. */
    fun payload(id: String): ByteArray? = byId[id]?.let(::payload)

    /**
     * Прочитать payload записи и сверить SHA-256.
     *
     * @throws AssetPackException при несовпадении хэша, truncation или размере
     *   больше [Int.MAX_VALUE]
     */
    fun payload(entry: AssetPackEntry): ByteArray {
        if (entry.byteLength > Int.MAX_VALUE) {
            throw AssetPackException(
                "payload '${entry.id}' is ${entry.byteLength} bytes; Kotlin reader returns ByteArray",
            )
        }
        val bytes = source.read(entry.payloadOffset, entry.byteLength.toInt())
        val actual = Sha256.digest(bytes)
        if (!actual.contentEquals(entry.digest)) {
            throw AssetPackException(
                "SHA-256 mismatch for '${entry.id}': expected ${entry.sha256}, got ${hex(actual)}",
            )
        }
        return bytes
    }

    /** Проверить хэши всех payload'ов, ничего не кэшируя. */
    fun verifyHashes() {
        for (entry in entries) payload(entry)
    }

    override fun close() = source.close()

    companion object {
        /** Открыть пак по пути; payload не загружается. */
        fun open(path: Path): AssetPackReader {
            val target = path.toAbsolutePath().normalize()
            val channel = FileChannel.open(target, StandardOpenOption.READ)
            try {
                return parse(ChannelPayloadSource(channel, channel.size()))
            } catch (error: Throwable) {
                channel.close()
                throw error
            }
        }

        /** Разобрать пак из памяти (тесты, CLI, встраивание). */
        fun fromBytes(bytes: ByteArray): AssetPackReader =
            parse(ByteArrayPayloadSource(bytes))

        private fun parse(source: PayloadSource): AssetPackReader {
            val header = parseHeader(source)
            val indexBytes = if (header.indexSize == 0L) {
                ByteArray(0)
            } else {
                source.read(AssetPackFormat.HEADER_SIZE.toLong(), header.indexSize.toInt())
            }
            val entries = parseEntries(indexBytes, header)
            return AssetPackReader(source, entries, header.fileSize)
        }

        private fun parseHeader(source: PayloadSource): Header {
            if (source.size < AssetPackFormat.HEADER_SIZE) {
                throw AssetPackException(
                    "truncated asset pack header: ${source.size} bytes",
                )
            }
            val bytes = source.read(0, AssetPackFormat.HEADER_SIZE)
            if (!AssetPackFormat.MAGIC_BYTES.contentEquals(bytes.copyOfRange(0, 4))) {
                throw AssetPackException("bad asset pack magic, expected '${AssetPackFormat.MAGIC}'")
            }
            val version = bytes.u16(4)
            if (version != AssetPackFormat.VERSION) {
                throw AssetPackException(
                    "unsupported asset pack version $version, expected ${AssetPackFormat.VERSION}",
                )
            }
            if (bytes.u16(6) != 0) {
                throw AssetPackException("unsupported asset pack flags ${bytes.u16(6)}")
            }
            val entryCount = bytes.u32(8)
            if (entryCount > AssetPackFormat.MAX_ENTRY_COUNT) {
                throw AssetPackException("asset pack entry count $entryCount is too large")
            }
            val headerSize = bytes.u32(12)
            if (headerSize != AssetPackFormat.HEADER_SIZE.toLong()) {
                throw AssetPackException("unsupported asset pack header size $headerSize")
            }
            val indexOffset = bytes.u64(16)
            if (indexOffset != AssetPackFormat.HEADER_SIZE.toLong()) {
                throw AssetPackException("asset pack index must start at ${AssetPackFormat.HEADER_SIZE}")
            }
            val indexSize = bytes.u64(24)
            if (indexSize > AssetPackFormat.MAX_INDEX_BYTES) {
                throw AssetPackException("asset pack index is too large: $indexSize bytes")
            }
            val payloadOffset = bytes.u64(32)
            val fileSize = bytes.u64(40)
            if (fileSize != source.size) {
                throw AssetPackException(
                    "asset pack size mismatch: header says $fileSize, file has ${source.size}",
                )
            }
            for (index in 48 until AssetPackFormat.HEADER_SIZE) {
                if (bytes[index] != 0.toByte()) {
                    throw AssetPackException("reserved asset pack header bytes must be zero")
                }
            }
            if (entryCount < 0 || fileSize < AssetPackFormat.HEADER_SIZE) {
                throw AssetPackException("asset pack header values are out of range")
            }
            if (indexSize < entryCount * AssetPackFormat.ENTRY_PREFIX_SIZE.toLong()) {
                throw AssetPackException("truncated asset pack index for $entryCount entries")
            }
            val indexEnd = addExact(
                AssetPackFormat.HEADER_SIZE.toLong(),
                indexSize,
                "asset pack index offset overflow",
            )
            if (indexEnd > fileSize) {
                throw AssetPackException("truncated asset pack index: ends at $indexEnd, file is $fileSize")
            }
            if (payloadOffset < indexEnd) {
                throw AssetPackException("asset pack payload offset $payloadOffset overlaps the index")
            }
            if (payloadOffset % AssetPackFormat.PAYLOAD_ALIGNMENT != 0L) {
                throw AssetPackException(
                    "asset pack payload offset $payloadOffset is not " +
                        "${AssetPackFormat.PAYLOAD_ALIGNMENT}-byte aligned",
                )
            }
            if (payloadOffset != alignUp(indexEnd, AssetPackFormat.PAYLOAD_ALIGNMENT)) {
                throw AssetPackException(
                    "asset pack payload offset $payloadOffset is not canonical for index end $indexEnd",
                )
            }
            if (fileSize < payloadOffset) {
                throw AssetPackException("asset pack file size $fileSize ends before payload")
            }
            return Header(
                entryCount = entryCount.toInt(),
                indexSize = indexSize,
                payloadOffset = payloadOffset,
                fileSize = fileSize,
            )
        }

        private fun parseEntries(indexBytes: ByteArray, header: Header): List<AssetPackEntry> {
            val entries = ArrayList<AssetPackEntry>(header.entryCount)
            var cursor = 0
            var previousId: ByteArray? = null
            var expectedOffset = header.payloadOffset
            var lastEnd = header.payloadOffset

            repeat(header.entryCount) { number ->
                if (indexBytes.size - cursor < AssetPackFormat.ENTRY_PREFIX_SIZE) {
                    throw AssetPackException("truncated asset pack index at entry $number")
                }
                val payloadOffset = indexBytes.u64(cursor)
                val payloadLength = indexBytes.u64(cursor + 8)
                if (payloadOffset < 0 || payloadLength < 0) {
                    throw AssetPackException("asset pack entry $number has out-of-range offset/length")
                }
                val digest = indexBytes.copyOfRange(cursor + 16, cursor + 48)
                val metadataLength = indexBytes.u32(cursor + 48)
                val idLength = indexBytes.u16(cursor + 52)
                val sourceLength = indexBytes.u16(cursor + 54)
                val kindCode = indexBytes[cursor + 56].toInt() and 0xFF
                val flags = indexBytes[cursor + 57].toInt() and 0xFF
                val reservedA = indexBytes.u16(cursor + 58)
                val reservedB = indexBytes.u32(cursor + 60)

                if (idLength == 0) {
                    throw AssetPackException("asset pack entry $number has an empty id")
                }
                if (flags != 0 || reservedA != 0 || reservedB != 0L) {
                    throw AssetPackException("asset pack entry $number has unsupported flags/reserved bytes")
                }
                val kind = AssetPackKind.fromCode(kindCode)
                    ?: throw AssetPackException("asset pack entry $number has unknown kind $kindCode")

                val recordSize = AssetPackFormat.ENTRY_PREFIX_SIZE.toLong() +
                    idLength + sourceLength + metadataLength
                if (metadataLength > Int.MAX_VALUE || recordSize > Int.MAX_VALUE - cursor) {
                    throw AssetPackException("truncated asset pack index at entry $number")
                }
                val idStart = cursor + AssetPackFormat.ENTRY_PREFIX_SIZE
                val sourceStart = idStart + idLength
                val metadataStart = sourceStart + sourceLength
                val idBytes = indexBytes.copyOfRange(idStart, idStart + idLength)
                val id = decodeUtf8(idBytes, 0, idBytes.size)
                val sourcePath = if (sourceLength == 0) {
                    null
                } else {
                    decodeUtf8(indexBytes, sourceStart, sourceLength)
                }
                val metadata = if (metadataLength == 0L) {
                    null
                } else {
                    decodeUtf8(indexBytes, metadataStart, metadataLength.toInt())
                }

                if (previousId != null) {
                    val order = Arrays.compareUnsigned(previousId, idBytes)
                    if (order == 0) {
                        throw AssetPackException("duplicate asset pack id '$id'")
                    }
                    if (order > 0) {
                        throw AssetPackException("asset pack index is not sorted by id at '$id'")
                    }
                }
                previousId = idBytes

                if (payloadOffset != expectedOffset) {
                    throw AssetPackException(
                        "asset pack payload for '$id' starts at $payloadOffset, expected $expectedOffset",
                    )
                }
                if (payloadLength > Long.MAX_VALUE - payloadOffset) {
                    throw AssetPackException("asset pack payload for '$id' overflows the file range")
                }
                val end = payloadOffset + payloadLength
                if (end > header.fileSize) {
                    throw AssetPackException(
                        "asset pack payload for '$id' ends at $end, file is ${header.fileSize}",
                    )
                }
                lastEnd = end
                expectedOffset = alignUp(end, AssetPackFormat.PAYLOAD_ALIGNMENT)

                entries += AssetPackEntry(
                    id = id,
                    kind = kind,
                    byteLength = payloadLength,
                    sha256 = hex(digest),
                    sourcePath = sourcePath,
                    metadata = metadata,
                    payloadOffset = payloadOffset,
                    digest = digest,
                )
                cursor += recordSize.toInt()
            }

            if (cursor != indexBytes.size) {
                throw AssetPackException(
                    "asset pack index size mismatch: parsed $cursor of ${indexBytes.size} bytes",
                )
            }
            if (header.entryCount > 0 && lastEnd != header.fileSize) {
                throw AssetPackException(
                    "asset pack file size ${header.fileSize} does not match the last payload end $lastEnd",
                )
            }
            if (header.entryCount == 0 && header.fileSize != header.payloadOffset) {
                throw AssetPackException(
                    "empty asset pack file size ${header.fileSize} does not match payload offset " +
                        "${header.payloadOffset}",
                )
            }
            return entries
        }

        private fun decodeUtf8(bytes: ByteArray, offset: Int, length: Int): String {
            val decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            return try {
                decoder.decode(ByteBuffer.wrap(bytes, offset, length)).toString()
            } catch (error: CharacterCodingException) {
                throw AssetPackException("asset pack text is not valid UTF-8", error)
            }
        }
    }

    private data class Header(
        val entryCount: Int,
        val indexSize: Long,
        val payloadOffset: Long,
        val fileSize: Long,
    )
}

private interface PayloadSource : Closeable {
    val size: Long

    fun read(offset: Long, length: Int): ByteArray

    override fun close() = Unit
}

private class ByteArrayPayloadSource(private val bytes: ByteArray) : PayloadSource {
    override val size: Long = bytes.size.toLong()

    override fun read(offset: Long, length: Int): ByteArray {
        if (offset < 0 || length < 0 || offset > size - length) {
            throw AssetPackException("payload range $offset+$length is outside the pack")
        }
        val start = offset.toInt()
        return bytes.copyOfRange(start, start + length)
    }
}

private class ChannelPayloadSource(
    private val channel: FileChannel,
    override val size: Long,
) : PayloadSource {

    override fun read(offset: Long, length: Int): ByteArray {
        if (offset < 0 || length < 0 || offset > size - length) {
            throw AssetPackException("payload range $offset+$length is outside the pack")
        }
        if (length == 0) return ByteArray(0)
        val buffer = ByteBuffer.allocate(length)
        var position = offset
        while (buffer.hasRemaining()) {
            val read = channel.read(buffer, position)
            if (read <= 0) {
                throw AssetPackException("truncated asset pack payload at offset $position")
            }
            position += read
        }
        return buffer.array()
    }

    override fun close() = channel.close()
}

internal fun alignUp(value: Long, alignment: Int): Long {
    val mask = alignment.toLong() - 1
    if (value > Long.MAX_VALUE - mask) {
        throw AssetPackException("asset pack size overflow while aligning $value")
    }
    return (value + mask) and mask.inv()
}

private fun addExact(left: Long, right: Long, message: String): Long {
    if (right > 0 && left > Long.MAX_VALUE - right) throw AssetPackException(message)
    if (right < 0 && left < Long.MIN_VALUE - right) throw AssetPackException(message)
    return left + right
}

private fun hex(bytes: ByteArray): String = HexFormat.of().formatHex(bytes)

private fun ByteArray.u16(offset: Int): Int =
    (this[offset].toInt() and 0xFF) or ((this[offset + 1].toInt() and 0xFF) shl 8)

private fun ByteArray.u32(offset: Int): Long {
    var value = 0L
    for (index in 0 until 4) {
        value = value or ((this[offset + index].toLong() and 0xFF) shl (8 * index))
    }
    return value
}

private fun ByteArray.u64(offset: Int): Long {
    var value = 0L
    for (index in 0 until 8) {
        value = value or ((this[offset + index].toLong() and 0xFF) shl (8 * index))
    }
    return value
}

private fun ByteArray.putU16Le(offset: Int, value: Int) {
    this[offset] = (value and 0xFF).toByte()
    this[offset + 1] = ((value ushr 8) and 0xFF).toByte()
}

private fun ByteArray.putU32Le(offset: Int, value: Long) {
    for (index in 0 until 4) {
        this[offset + index] = ((value ushr (8 * index)) and 0xFF).toByte()
    }
}

private fun ByteArray.putU64Le(offset: Int, value: Long) {
    for (index in 0 until 8) {
        this[offset + index] = ((value ushr (8 * index)) and 0xFF).toByte()
    }
}
