package org.oncraft.audio.pcm

import java.io.IOException

/**
 * Raised when a file extension has no registered [AudioDecoderProvider].
 *
 * This is an ordinary [IOException], so the audio backend treats it like any
 * other unreadable file: it logs a warning and skips playback instead of
 * crashing. The message names both the bundled native codec library and the
 * optional LGPL module so a missing MP3/FLAC decoder is diagnosable without
 * reading the source.
 */
class UnsupportedAudioCodecException(
    val extension: String,
    val availableExtensions: Set<String> = emptySet(),
) : IOException(buildMessage(extension, availableExtensions)) {
    private companion object {
        fun buildMessage(extension: String, available: Set<String>): String = buildString {
            append("Unsupported audio format '")
            append(extension.ifBlank { "<none>" })
            append("': no decoder provider is installed.")
            append(" Available codecs: ")
            append(available.sorted().joinToString(", ").ifEmpty { "none" })
            append('.')
            append(
                " MP3/FLAC playback requires the bundled native codec library or the optional" +
                    " :audio-codecs-lgpl module (LGPL-2.1); neither is available.",
            )
        }
    }
}
