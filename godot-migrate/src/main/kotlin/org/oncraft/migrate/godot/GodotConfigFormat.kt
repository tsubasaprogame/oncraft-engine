package org.oncraft.migrate.godot

import java.nio.file.Files
import java.nio.file.Path

/**
 * One `key=value` entry from a Godot `project.godot` file.
 *
 * [value] is the logical value: multiline dictionaries, arrays and constructor
 * calls are joined with `\n` until brackets, parentheses and strings balance.
 * [line] is the 1-based line where the entry starts.
 */
internal data class GodotConfigEntry(
    val section: String?,
    val key: String,
    val value: String,
    val line: Int,
)

/** Parsed config file plus the lines that could not be interpreted. */
internal data class GodotConfigDocument(
    val entries: List<GodotConfigEntry>,
    val malformedLines: List<Int>,
)

/**
 * Small, forgiving reader for the INI-like `project.godot` format.
 *
 * It deliberately is not a Godot resource parser: it understands sections,
 * `key=value` lines, quoted strings, comments and balanced constructor values
 * (`{...}`, `[...]`, `Object(...)`, `PackedStringArray(...)`). Unknown syntax is
 * reported, never thrown, so a real project still produces a usable report.
 */
internal object GodotConfigFormat {
    private const val COMMENT_SEMICOLON = ';'
    private const val COMMENT_HASH = '#'

    fun readFile(path: Path): GodotConfigDocument = read(Files.readString(path, Charsets.UTF_8))

    fun read(text: String): GodotConfigDocument {
        val normalized = text.replace("\r\n", "\n").replace('\r', '\n')
        val lines = normalized.split('\n')
        val entries = ArrayList<GodotConfigEntry>()
        val malformed = ArrayList<Int>()
        var section: String? = null
        var index = 0
        while (index < lines.size) {
            val stripped = lines[index].trim()
            val lineNumber = index + 1
            if (stripped.isEmpty() || stripped[0] == COMMENT_SEMICOLON || stripped[0] == COMMENT_HASH) {
                index += 1
                continue
            }
            if (stripped.startsWith("[") && stripped.endsWith("]")) {
                section = stripped.substring(1, stripped.length - 1).trim()
                index += 1
                continue
            }
            val equals = stripped.indexOf('=')
            if (equals <= 0) {
                malformed += lineNumber
                index += 1
                continue
            }
            val key = stripped.substring(0, equals).trim()
            val builder = StringBuilder(stripped.substring(equals + 1).trim())
            var consumed = 1
            while (isUnclosed(builder.toString()) && index + consumed < lines.size) {
                builder.append('\n').append(lines[index + consumed])
                consumed += 1
            }
            entries += GodotConfigEntry(section, key, builder.toString().trim(), lineNumber)
            index += consumed
        }
        return GodotConfigDocument(entries, malformed)
    }

    /**
     * Splits [text] on [delimiter] while ignoring delimiters inside strings and
     * nested `()`, `[]` or `{}` groups. Empty pieces are dropped.
     */
    fun splitTopLevel(text: String, delimiter: Char = ','): List<String> {
        val parts = ArrayList<String>()
        var start = 0
        var depth = 0
        var inString = false
        var escaped = false
        for (index in text.indices) {
            val ch = text[index]
            if (inString) {
                when {
                    escaped -> escaped = false
                    ch == '\\' -> escaped = true
                    ch == '"' -> inString = false
                }
                continue
            }
            when (ch) {
                '"' -> inString = true
                '(', '[', '{' -> depth += 1
                ')', ']', '}' -> if (depth > 0) depth -= 1
                delimiter -> if (depth == 0) {
                    val piece = text.substring(start, index).trim()
                    if (piece.isNotEmpty()) parts += piece
                    start = index + 1
                }
            }
        }
        val tail = text.substring(start).trim()
        if (tail.isNotEmpty()) parts += tail
        return parts
    }

    /** Returns the index of the first top-level [delimiter], or -1. */
    fun findTopLevel(text: String, delimiter: Char): Int {
        var depth = 0
        var inString = false
        var escaped = false
        for (index in text.indices) {
            val ch = text[index]
            if (inString) {
                when {
                    escaped -> escaped = false
                    ch == '\\' -> escaped = true
                    ch == '"' -> inString = false
                }
                continue
            }
            when (ch) {
                '"' -> inString = true
                '(', '[', '{' -> depth += 1
                ')', ']', '}' -> if (depth > 0) depth -= 1
                delimiter -> if (depth == 0) return index
            }
        }
        return -1
    }

    /** Removes quotes and decodes the escapes used by Godot config strings. */
    fun unquote(raw: String): String {
        var text = raw.trim()
        while (text.length > 1 && (text[0] == '&' || text[0] == '^' || text[0] == '~')) {
            text = text.substring(1)
        }
        if (text.length < 2 || text.first() != '"' || text.last() != '"') return text
        val result = StringBuilder(text.length - 2)
        var index = 1
        while (index < text.length - 1) {
            val ch = text[index]
            if (ch == '\\' && index + 1 < text.length - 1) {
                when (val next = text[index + 1]) {
                    'n' -> result.append('\n')
                    'r' -> result.append('\r')
                    't' -> result.append('\t')
                    '"' -> result.append('"')
                    '\\' -> result.append('\\')
                    else -> result.append(next)
                }
                index += 2
            } else {
                result.append(ch)
                index += 1
            }
        }
        return result.toString()
    }

    /** Parses a Godot integer (decimal or `0x` hexadecimal). */
    fun parseLong(raw: String?): Long? {
        val text = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val negative = text.startsWith('-')
        val digits = if (negative) text.substring(1) else text
        val value = when {
            digits.startsWith("0x", ignoreCase = true) -> digits.substring(2).toLongOrNull(16)
            else -> digits.toLongOrNull()
                ?: digits.toDoubleOrNull()?.takeIf { it % 1.0 == 0.0 }?.toLong()
        } ?: return null
        return if (negative) -value else value
    }

    /** Parses a Godot float; non-finite and malformed values return `null`. */
    fun parseFloat(raw: String?): Float? {
        val value = raw?.trim()?.takeIf { it.isNotEmpty() }?.toFloatOrNull() ?: return null
        return if (value.isFinite()) value else null
    }

    /** Parses `PackedStringArray("4.2", "GL Compatibility")`. */
    fun parseStringArray(raw: String?): List<String> {
        val text = raw?.trim() ?: return emptyList()
        val open = text.indexOf('(')
        val close = text.lastIndexOf(')')
        if (open < 0 || close <= open) return emptyList()
        return splitTopLevel(text.substring(open + 1, close))
            .map(::unquote)
            .filter { it.isNotEmpty() }
    }

    /** Parses an untyped Godot dictionary literal into key → raw value. */
    fun parseDictionary(raw: String): Map<String, String>? {
        val text = raw.trim()
        if (!text.startsWith("{") || !text.endsWith("}")) return null
        val result = LinkedHashMap<String, String>()
        for (entry in splitTopLevel(text.substring(1, text.length - 1))) {
            val colon = findTopLevel(entry, ':')
            if (colon <= 0) continue
            val key = unquote(entry.substring(0, colon))
            val value = entry.substring(colon + 1).trim()
            result[key] = value
        }
        return result
    }

    private fun isUnclosed(value: String): Boolean {
        var depth = 0
        var inString = false
        var escaped = false
        for (ch in value) {
            if (inString) {
                when {
                    escaped -> escaped = false
                    ch == '\\' -> escaped = true
                    ch == '"' -> inString = false
                }
                continue
            }
            when (ch) {
                '"' -> inString = true
                '(', '[', '{' -> depth += 1
                ')', ']', '}' -> if (depth > 0) depth -= 1
            }
        }
        return inString || depth > 0
    }
}
