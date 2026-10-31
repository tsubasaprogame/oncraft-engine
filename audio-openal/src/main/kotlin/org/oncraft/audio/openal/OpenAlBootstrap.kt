package org.oncraft.audio.openal

import org.oncraft.audio.AudioEngine

/** Fail-safe application entry-point integration; domain code never depends on this class. */
object OpenAlBootstrap {
    @Synchronized
    fun install() {
        var backend: OpenAlBackend? = null
        var installAttempted = false
        try {
            backend = OpenAlBackend.create()
            installAttempted = true
            AudioEngine.install(backend)
        } catch (failure: Exception) {
            cleanupFailedInstall(backend, installAttempted)
            warn(failure)
        } catch (failure: LinkageError) {
            cleanupFailedInstall(backend, installAttempted)
            warn(failure)
        }
    }

    private fun cleanupFailedInstall(backend: OpenAlBackend?, installAttempted: Boolean) {
        if (installAttempted) {
            AudioEngine.close()
        } else {
            backend?.close()
        }
    }

    private fun warn(failure: Throwable) {
        System.err.println(
            "OpenAL disabled: ${failure.message ?: failure.javaClass.simpleName}",
        )
    }
}
