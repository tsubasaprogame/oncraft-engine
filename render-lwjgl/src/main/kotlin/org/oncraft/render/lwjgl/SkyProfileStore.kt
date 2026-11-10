package org.oncraft.render.lwjgl

import java.nio.file.Files
import java.nio.file.Path

/** Keeps the last valid profile and checks watched edits at most once per second. */
class SkyProfileStore(
    initial: SkyProfile,
    private val path: Path? = null,
    private val watch: Boolean = false,
    private val nanoTime: () -> Long = System::nanoTime,
) {
    private var lastValid = initial
    private var lastContent: ByteArray? = null
    private var lastCheck = nanoTime()

    init {
        if (path != null) reload()
    }

    fun current(): SkyProfile {
        if (path == null || !watch) return lastValid
        val now = nanoTime()
        if (now - lastCheck < 1_000_000_000L) return lastValid
        lastCheck = now
        reload()
        return lastValid
    }

    private fun reload() {
        val source = path ?: return
        try {
            val content = Files.readAllBytes(source)
            if (lastContent.contentEquals(content)) return
            lastContent = content
            lastValid = SkyProfileLoader.load(content)
        } catch (failure: Exception) {
            System.err.println("Sky profile was not replaced: $source: ${failure.message}")
        }
    }

    private fun ByteArray?.contentEquals(other: ByteArray): Boolean =
        this != null && java.util.Arrays.equals(this, other)
}
