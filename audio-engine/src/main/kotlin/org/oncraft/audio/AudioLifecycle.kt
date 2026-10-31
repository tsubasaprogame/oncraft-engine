package org.oncraft.audio

/** Guarantees backend cleanup for every application exit after installation. */
object AudioLifecycle {
    fun <T> run(install: () -> Unit, block: () -> T): T {
        install()
        return try {
            block()
        } finally {
            AudioEngine.close()
        }
    }
}
