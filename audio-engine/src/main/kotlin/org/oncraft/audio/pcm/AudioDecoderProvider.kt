package org.oncraft.audio.pcm

import java.io.File

/**
 * Pluggable audio decoder provider.
 *
 * Implementations are discovered through
 * `META-INF/services/org.oncraft.audio.pcm.AudioDecoderProvider`. A provider
 * module is optional: without it the matching extensions are simply not
 * available and the factory reports an [UnsupportedAudioCodecException].
 *
 * The provider must stay stateless: one provider instance may open multiple
 * files and each [decode] call returns an independent [PcmDecoder].
 */
interface AudioDecoderProvider {
    /** Stable identifier used in diagnostics, for example `openal-wav`. */
    val id: String

    /** Lowercase file extensions without the leading dot, for example `wav`. */
    val extensions: Set<String>

    /** MIME types this provider claims, for example `audio/wav`. */
    val mimeTypes: Set<String>

    /**
     * False when the provider is registered but its backend cannot be used in
     * this runtime (for example a native library missing for the platform).
     * The registry drops unavailable providers, so the extension behaves as if
     * the provider were not installed. The default is true.
     */
    val isAvailable: Boolean
        get() = true

    /**
     * Tie-breaker when two providers claim the same extension. A higher value
     * wins; the default is 0. The bundled permissive native decoders use a
     * higher priority than optional LGPL providers, so the permissive path is
     * preferred when both are installed.
     */
    val priority: Int
        get() = 0

    /** Opens [file] and returns a new decoder. Throws [java.io.IOException] on invalid input. */
    fun decode(file: File): PcmDecoder
}
