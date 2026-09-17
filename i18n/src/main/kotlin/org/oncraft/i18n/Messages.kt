package org.oncraft.i18n

import java.io.InputStream
import java.util.Properties

/**
 * Message loader for different locales.
 * Reads from /i18n/messages_<locale>.properties files in the classpath.
 */
class Messages(private val locale: String) {
    
    private val bundle = Properties()
    
    init {
        loadBundle(locale)
    }
    
    private fun loadBundle(locale: String) {
        val fileName = "i18n/messages_$locale.properties"
        try {
            val inputStream: InputStream? = javaClass.classLoader?.getResourceAsStream(fileName)
            if (inputStream != null) {
                bundle.load(java.io.InputStreamReader(inputStream, Charsets.UTF_8))
                inputStream.close()
            }
        } catch (e: Exception) {
            // If loading fails, try fallback
        }
        
        // If still empty, try fallback to English
        if (bundle.isEmpty() && locale != "en") {
            loadBundle("en")
        }
    }
    
    /**
     * Get a message by key with optional arguments.
     * @param key The message key
     * @param args Optional arguments for string formatting
     * @return The localized message, or [key] if not found
     */
    fun get(key: String, vararg args: Any): String {
        var value = bundle.getProperty(key)
        
        // Fallback to English if key not found
        if (value == null && locale != "en") {
            loadBundle("en")
            value = bundle.getProperty(key)
        }
        
        val finalValue = value ?: "[$key]"
        
        // Convert {0}, {1} to %s, %s for String.format
        val formattedValue = finalValue.replace(Regex("\\{(\\d+)\\}"), "%s")
        return if (args.isEmpty()) formattedValue else String.format(formattedValue, *args)
    }
    
    /**
     * Check if a key exists in the bundle.
     */
    fun has(key: String): Boolean {
        return bundle.containsKey(key)
    }
    
    /**
     * Get the current locale.
     */
    fun locale(): String = locale
}

/**
 * Registry for managing Messages instances across different locales.
 */
object MessagesRegistry {
    
    private val cache = mutableMapOf<String, Messages>()
    
    /**
     * Get Messages for a specific locale.
     * Caches instances for performance.
     */
    fun forLocale(locale: String): Messages {
        return cache.getOrCompute(locale) { Messages(locale) }
    }
    
    /**
     * Get list of available locales.
     * Currently returns all locales that have properties files.
     */
    fun available(): List<String> {
        return listOf("en", "ru", "zh", "es", "de", "fr", "pt-BR", "ja", "ko", "it")
    }
    
    private fun <K, V> MutableMap<K, V>.getOrCompute(key: K, factory: (K) -> V): V {
        return this[key] ?: factory(key).also { this[key] = it }
    }
}
