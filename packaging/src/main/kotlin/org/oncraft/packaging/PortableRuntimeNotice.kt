package org.oncraft.packaging

import java.nio.charset.StandardCharsets

/** Loads the scoped OpenJDK runtime notice shipped in the portable package. */
object PortableRuntimeNotice {
    private const val RESOURCE = "/org/oncraft/packaging/OPENJDK-RUNTIME-NOTICE.txt"

    fun render(): String {
        val stream = PortableRuntimeNotice::class.java.getResourceAsStream(RESOURCE)
            ?: error("Packaging resource is missing: $RESOURCE")
        return windowsLines(stream.use { it.readBytes().toString(StandardCharsets.UTF_8) })
    }
}
