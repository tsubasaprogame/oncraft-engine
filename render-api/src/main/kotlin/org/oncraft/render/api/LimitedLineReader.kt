package org.oncraft.render.api

import java.io.InputStream
import java.io.InputStreamReader

const val DEFAULT_RENDER_LINE_LIMIT: Int = 8 * 1024 * 1024

class LineTooLongException(limit: Int) : Exception("Input line exceeds $limit characters")

/** Reads UTF-8 JSON Lines without allowing an unbounded allocation. */
class LimitedLineReader(input: InputStream, private val limit: Int = DEFAULT_RENDER_LINE_LIMIT) {
    private val reader = InputStreamReader(input, Charsets.UTF_8)

    fun readLine(): String? {
        val out = StringBuilder()
        while (true) {
            val next = reader.read()
            if (next == -1) return if (out.isEmpty()) null else out.toString()
            if (next == '\n'.code) return out.toString()
            if (next == '\r'.code) continue
            if (out.length == limit) throw LineTooLongException(limit)
            out.append(next.toChar())
        }
    }
}
