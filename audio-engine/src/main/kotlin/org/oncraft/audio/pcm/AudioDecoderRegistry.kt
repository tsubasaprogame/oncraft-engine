package org.oncraft.audio.pcm

import java.io.File
import java.util.ServiceConfigurationError
import java.util.ServiceLoader

/**
 * Extension-to-provider index.
 *
 * The registry itself does no implicit discovery: callers pass the providers
 * they want. [discover] is the ServiceLoader helper used by the application
 * wiring. Duplicate extensions are resolved by [AudioDecoderProvider.priority]
 * (higher wins); equal priorities keep the first provider. A broken or
 * over-eager plugin therefore cannot take audio down at startup.
 */
class AudioDecoderRegistry(providers: Iterable<AudioDecoderProvider>) {
    private val byExtension = LinkedHashMap<String, AudioDecoderProvider>()

    init {
        providers.forEach { provider ->
            if (!provider.isAvailable) {
                warn("Audio decoder provider '${provider.id}' is unavailable in this runtime; skipping it.")
                return@forEach
            }
            val extensions = provider.extensions.mapNotNull(::normalizeExtension).distinct()
            if (extensions.isEmpty()) {
                warn("Audio decoder provider '${provider.id}' declares no usable extensions; ignoring it.")
                return@forEach
            }
            extensions.forEach { extension ->
                val existing = byExtension[extension]
                when {
                    existing == null -> byExtension[extension] = provider
                    provider.priority > existing.priority -> {
                        warn(
                            "Audio decoder provider '${provider.id}' (priority ${provider.priority}) " +
                                "replaces '${existing.id}' for '.$extension'.",
                        )
                        byExtension[extension] = provider
                    }
                    provider.id != existing.id -> warn(
                        "Audio decoder provider '${provider.id}' also claims '.$extension'; " +
                            "keeping '${existing.id}'.",
                    )
                }
            }
        }
    }

    /** Providers that contributed at least one extension, in configuration order. */
    val providers: List<AudioDecoderProvider>
        get() = byExtension.values.distinctBy { it.id }

    /** Lowercase extensions with a registered provider, without the leading dot. */
    val availableExtensions: Set<String>
        get() = byExtension.keys.toSet()

    /** MIME types claimed by the registered providers. */
    val availableMimeTypes: Set<String>
        get() = providers.flatMapTo(LinkedHashSet()) { it.mimeTypes }

    fun providerFor(extension: String): AudioDecoderProvider? =
        normalizeExtension(extension)?.let(byExtension::get)

    fun supports(file: File): Boolean = providerFor(file.extension) != null

    fun open(file: File): PcmDecoder {
        val extension = file.extension.lowercase()
        val provider = byExtension[extension]
            ?: throw UnsupportedAudioCodecException(extension, availableExtensions)
        return provider.decode(file)
    }

    private fun normalizeExtension(raw: String): String? =
        raw.trim().lowercase().removePrefix(".").takeIf { it.isNotEmpty() }

    private fun warn(message: String) {
        System.err.println("Audio codecs: $message")
    }

    companion object {
        /**
         * Discovers providers from `META-INF/services/org.oncraft.audio.pcm.AudioDecoderProvider`.
         *
         * A provider that fails to load is reported on stderr and skipped; the
         * remaining providers (and the built-in WAV/OGG ones) keep working.
         */
        fun discover(classLoader: ClassLoader = defaultClassLoader()): List<AudioDecoderProvider> {
            val discovered = LinkedHashMap<String, AudioDecoderProvider>()
            try {
                val iterator = ServiceLoader.load(AudioDecoderProvider::class.java, classLoader).iterator()
                while (true) {
                    val provider = try {
                        if (!iterator.hasNext()) break
                        iterator.next()
                    } catch (error: ServiceConfigurationError) {
                        System.err.println(
                            "Audio codecs: decoder provider discovery failed: ${error.message ?: error}",
                        )
                        break
                    }
                    discovered.putIfAbsent(provider.id, provider)
                }
            } catch (error: ServiceConfigurationError) {
                System.err.println(
                    "Audio codecs: decoder provider discovery failed: ${error.message ?: error}",
                )
            }
            return discovered.values.toList()
        }

        private fun defaultClassLoader(): ClassLoader =
            Thread.currentThread().contextClassLoader ?: AudioDecoderProvider::class.java.classLoader
    }
}
