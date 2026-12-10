package org.oncraft.audio.pcm

import java.io.File

/** Test-only provider registered through META-INF/services in the test classpath. */
class FakeTestDecoderProvider : AudioDecoderProvider {
    override val id: String = "engine-test-fake"
    override val extensions: Set<String> = setOf("fake")
    override val mimeTypes: Set<String> = setOf("audio/x-fake")

    override fun decode(file: File): PcmDecoder = FakeTestDecoder()
}

private class FakeTestDecoder : PcmDecoder {
    override val format: PcmFormat = PcmFormat(8000, 1)

    override fun read(maxBytes: Int): ByteArray? = null

    override fun close() = Unit
}
