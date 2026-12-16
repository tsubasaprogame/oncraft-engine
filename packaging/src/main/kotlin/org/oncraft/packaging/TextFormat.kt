package org.oncraft.packaging

/** Normalizes generated Windows text files to CRLF so they are byte-identical on every checkout. */
internal fun windowsLines(text: String): String =
    text.replace("\r\n", "\n")
        .replace('\r', '\n')
        .trimEnd('\n')
        .replace("\n", "\r\n") + "\r\n"
