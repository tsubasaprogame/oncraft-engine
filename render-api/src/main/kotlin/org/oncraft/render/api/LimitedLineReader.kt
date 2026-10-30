package org.oncraft.render.api

import java.io.InputStream
import java.io.InputStreamReader

class LineTooLongException : Exception("Input line exceeds 65536 characters")

/** Reads UTF-8 JSON Lines without allowing an unbounded allocation. */
class LimitedLineReader(input: InputStream, private val limit: Int = 65_536) {
    private val reader = InputStreamReader(input, Charsets.UTF_8)

    fun readLine(): String? {
        val out = StringBuilder()
        while (true) {
            val next = reader.read()
            if (next == -1) return if (out.isEmpty()) null else out.toString()
            if (next == '\n'.code) return out.toString()
            if (next == '\r'.code) continue
            if (out.length == limit) throw LineTooLongException()
            out.append(next.toChar())
        }
    }
}
