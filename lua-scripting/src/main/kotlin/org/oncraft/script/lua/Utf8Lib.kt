package org.oncraft.script.lua

import org.luaj.vm2.LuaError
import org.luaj.vm2.LuaString
import org.luaj.vm2.LuaTable
import org.luaj.vm2.LuaValue
import org.luaj.vm2.Varargs
import org.luaj.vm2.lib.TwoArgFunction
import org.luaj.vm2.lib.VarArgFunction

/**
 * Small deterministic UTF-8 library.
 *
 * LuaJ 3.0.1 does not ship the Lua 5.3 `utf8` library, so the sandbox provides the safe subset
 * used by gameplay scripts: `char`, `codepoint`, `codes`, `len`, `offset` and `charpattern`.
 * It operates directly on Lua byte strings and never uses the platform default charset.
 */
internal class Utf8Lib : TwoArgFunction() {
    override fun call(modname: LuaValue, env: LuaValue): LuaValue {
        val table = LuaTable()
        table.set("char", charFunction())
        table.set(
            "charpattern",
            LuaString.valueOf(
                byteArrayOf(
                    0x5B, // [
                    0x00,
                    0x2D, // -
                    0x7F,
                    0xC2.toByte(),
                    0x2D, // -
                    0xF4.toByte(),
                    0x5D, // ]
                    0x5B, // [
                    0x80.toByte(),
                    0x2D, // -
                    0xBF.toByte(),
                    0x5D, // ]
                    0x2A, // *
                ),
            ),
        )
        table.set("codepoint", codepointFunction())
        table.set("codes", codesFunction())
        table.set("len", lenFunction())
        table.set("offset", offsetFunction())
        env.set("utf8", table)
        return table
    }

    private fun charFunction(): VarArgFunction = object : VarArgFunction() {
        override fun invoke(args: Varargs): Varargs {
            val bytes = ArrayList<Byte>()
            for (index in 1..args.narg()) {
                val codePoint = args.checkint(index)
                encode(codePoint, bytes)
            }
            return LuaString.valueOf(bytes.toByteArray())
        }
    }

    private fun lenFunction(): VarArgFunction = object : VarArgFunction() {
        override fun invoke(args: Varargs): Varargs {
            val string = args.checkstring(1)
            val length = string.m_length
            if (length == 0) return LuaValue.valueOf(0)
            val start = resolveIndex(args.optint(2, 1), length)
            val end = resolveIndex(args.optint(3, -1), length)
            if (start > end) return LuaValue.valueOf(0)
            var position = start
            var count = 0
            while (position <= end) {
                val decoded = decodeAt(string.m_bytes, string.m_offset, length, position)
                    ?: return LuaValue.varargsOf(LuaValue.NIL, LuaValue.valueOf(position))
                position = decoded.next
                count++
            }
            return LuaValue.valueOf(count)
        }
    }

    private fun codepointFunction(): VarArgFunction = object : VarArgFunction() {
        override fun invoke(args: Varargs): Varargs {
            val string = args.checkstring(1)
            val length = string.m_length
            val start = resolveIndex(args.optint(2, 1), length)
            val end = resolveIndex(args.optint(3, start), length)
            val values = ArrayList<LuaValue>()
            var position = start
            while (position <= end) {
                val decoded = decodeAt(string.m_bytes, string.m_offset, length, position)
                    ?: throw LuaError("invalid UTF-8 code")
                values += LuaValue.valueOf(decoded.codePoint)
                position = decoded.next
            }
            return LuaValue.varargsOf(values.toTypedArray())
        }
    }

    private fun offsetFunction(): VarArgFunction = object : VarArgFunction() {
        override fun invoke(args: Varargs): Varargs {
            val string = args.checkstring(1)
            val n = args.checkint(2)
            val length = string.m_length
            val defaultStart = if (n >= 0) 1 else length + 1
            val start = resolveIndex(args.optint(3, defaultStart), length)
            val result = offset(string, n, start) ?: return LuaValue.NIL
            return LuaValue.valueOf(result)
        }
    }

    private fun codesFunction(): VarArgFunction = object : VarArgFunction() {
        override fun invoke(args: Varargs): Varargs {
            val string = args.checkstring(1)
            return LuaValue.varargsOf(iterator(), string, LuaValue.ZERO)
        }
    }

    private fun iterator(): VarArgFunction = object : VarArgFunction() {
        override fun invoke(args: Varargs): Varargs {
            val string = args.checkstring(1)
            val control = args.checkint(2)
            val length = string.m_length
            val nextIndex = control + 1
            if (nextIndex > length) return LuaValue.NONE
            val decoded = decodeAt(string.m_bytes, string.m_offset, length, nextIndex)
                ?: throw LuaError("invalid UTF-8 code")
            return LuaValue.varargsOf(
                LuaValue.valueOf(nextIndex),
                LuaValue.valueOf(decoded.codePoint),
            )
        }
    }

    private fun offset(string: LuaString, n: Int, start: Int): Int? {
        val bytes = string.m_bytes
        val offset = string.m_offset
        val length = string.m_length
        var position = start
        if (position < 1 || position > length + 1) return null

        if (n == 0) {
            if (position == length + 1) return length + 1
            while (position > 1 && isContinuation(bytes[offset + position - 1])) {
                position--
            }
            return position
        }

        while (position > 1 && position <= length && isContinuation(bytes[offset + position - 1])) {
            position--
        }

        if (n > 0) {
            var remaining = n
            while (remaining > 0) {
                if (position > length) return length + 1
                val decoded = decodeAt(bytes, offset, length, position) ?: return null
                if (remaining == 1) return position
                position = decoded.next
                remaining--
            }
            return position
        }

        var remaining = -n
        while (remaining > 0) {
            if (position <= 1) return null
            var previous = position - 1
            while (previous > 1 && isContinuation(bytes[offset + previous - 1])) {
                previous--
            }
            position = previous
            remaining--
        }
        return position
    }

    private fun resolveIndex(index: Int, length: Int): Int {
        val resolved = if (index < 0) length + index + 1 else index
        return resolved.coerceIn(1, length + 1)
    }

    private fun isContinuation(value: Byte): Boolean =
        (value.toInt() and 0xC0) == 0x80

    private fun encode(codePoint: Int, out: MutableList<Byte>) {
        if (codePoint < 0 || codePoint > 0x10FFFF || codePoint in 0xD800..0xDFFF) {
            LuaValue.error("invalid UTF-8 code point")
        }
        when {
            codePoint <= 0x7F -> out += codePoint.toByte()
            codePoint <= 0x7FF -> {
                out += (0xC0 or (codePoint ushr 6)).toByte()
                out += (0x80 or (codePoint and 0x3F)).toByte()
            }
            codePoint <= 0xFFFF -> {
                out += (0xE0 or (codePoint ushr 12)).toByte()
                out += (0x80 or ((codePoint ushr 6) and 0x3F)).toByte()
                out += (0x80 or (codePoint and 0x3F)).toByte()
            }
            else -> {
                out += (0xF0 or (codePoint ushr 18)).toByte()
                out += (0x80 or ((codePoint ushr 12) and 0x3F)).toByte()
                out += (0x80 or ((codePoint ushr 6) and 0x3F)).toByte()
                out += (0x80 or (codePoint and 0x3F)).toByte()
            }
        }
    }

    private fun decodeAt(bytes: ByteArray, offset: Int, length: Int, index: Int): Decoded? {
        if (index < 1 || index > length) return null
        val b0 = bytes[offset + index - 1].toInt() and 0xFF
        if (b0 < 0x80) return Decoded(b0, index + 1)

        if (b0 in 0xC2..0xDF) {
            if (index + 1 > length) return null
            val b1 = continuation(bytes, offset, index + 1) ?: return null
            return Decoded(((b0 and 0x1F) shl 6) or b1, index + 2)
        }

        if (b0 in 0xE0..0xEF) {
            if (index + 2 > length) return null
            val b1 = bytes[offset + index].toInt() and 0xFF
            val b2 = continuation(bytes, offset, index + 2) ?: return null
            val validSecond = when (b0) {
                0xE0 -> b1 in 0xA0..0xBF
                0xED -> b1 in 0x80..0x9F
                else -> b1 in 0x80..0xBF
            }
            if (!validSecond) return null
            val codePoint = ((b0 and 0x0F) shl 12) or ((b1 and 0x3F) shl 6) or b2
            return Decoded(codePoint, index + 3)
        }

        if (b0 in 0xF0..0xF4) {
            if (index + 3 > length) return null
            val b1 = bytes[offset + index].toInt() and 0xFF
            val b2 = continuation(bytes, offset, index + 2) ?: return null
            val b3 = continuation(bytes, offset, index + 3) ?: return null
            val validSecond = when (b0) {
                0xF0 -> b1 in 0x90..0xBF
                0xF4 -> b1 in 0x80..0x8F
                else -> b1 in 0x80..0xBF
            }
            if (!validSecond) return null
            val codePoint =
                ((b0 and 0x07) shl 18) or ((b1 and 0x3F) shl 12) or ((b2 and 0x3F) shl 6) or b3
            if (codePoint > 0x10FFFF) return null
            return Decoded(codePoint, index + 4)
        }

        return null
    }

    private fun continuation(bytes: ByteArray, offset: Int, index: Int): Int? {
        val value = bytes[offset + index - 1].toInt() and 0xFF
        return if (value in 0x80..0xBF) value and 0x3F else null
    }

    private data class Decoded(val codePoint: Int, val next: Int)
}
