package org.oncraft.asset.pipeline

import java.nio.charset.StandardCharsets
import java.util.Arrays

/**
 * Правила стабильных логических id, общие для manifest'а, OCPK writer'а и
 * runtime-слоя.
 *
 * Id — это не путь и не числовой индекс: он переживает переупаковку пака.
 * Ограничения совпадают с `idLength` в 64-байтовом префиксе записи OCPK:
 * непустая строка не длиннее [MAX_BYTES] в UTF-8. Порядок — беззнаковые
 * UTF-8 байты, а не UTF-16 code units, поэтому Kotlin и Rust сортируют
 * одинаково.
 */
object AssetIdRules {

    /** Столько же, сколько `u16` в поле `idLength`. */
    const val MAX_BYTES: Int = 0xFFFF

    /** Проверить id без исключения. */
    fun isValid(id: String): Boolean {
        if (id.isEmpty()) return false
        return id.toByteArray(StandardCharsets.UTF_8).size <= MAX_BYTES
    }

    /**
     * Проверить id и вернуть его UTF-8 байты — writer использует их и для
     * сортировки, и для записи индекса.
     *
     * @throws AssetPackException если id пустой или длиннее [MAX_BYTES]
     */
    fun requireValid(id: String): ByteArray {
        val bytes = id.toByteArray(StandardCharsets.UTF_8)
        if (bytes.isEmpty()) {
            throw AssetPackException("asset pack id must not be empty")
        }
        if (bytes.size > MAX_BYTES) {
            throw AssetPackException("asset pack id is too long: ${bytes.size} bytes")
        }
        return bytes
    }

    /** Сравнение в порядке OCPK-индекса (беззнаковые UTF-8 байты). */
    fun compare(left: String, right: String): Int =
        Arrays.compareUnsigned(
            left.toByteArray(StandardCharsets.UTF_8),
            right.toByteArray(StandardCharsets.UTF_8),
        )
}
