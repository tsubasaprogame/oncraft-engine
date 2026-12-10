package org.oncraft.net.tls

import org.oncraft.core.errors.Result
import org.oncraft.net.NetErrorCode
import org.oncraft.net.NetProtocolException
import java.nio.file.Files
import java.nio.file.Path
import java.security.KeyStore
import java.security.SecureRandom
import javax.net.ssl.KeyManager
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.TrustManagerFactory

/**
 * Builds JDK [SSLContext] instances from [TlsConfig].
 *
 * Only the JDK provider is used; this module adds no runtime dependency. Keystore loading accepts
 * PKCS12 and JKS. Errors identify the file and the failing operation but never include a
 * password, key password or shared secret.
 */
internal object TlsContexts {
    fun context(config: TlsConfig, server: Boolean): Result<SSLContext> {
        config.sslContext?.let { return Result.Success(it) }
        return try {
            val keyManagers = keyManagers(config, server)
            val trustManagers = trustManagers(config)
            val context = SSLContext.getInstance("TLS")
            context.init(keyManagers, trustManagers, SecureRandom())
            Result.Success(context)
        } catch (error: Exception) {
            Result.Failure(
                NetProtocolException(
                    NetErrorCode.TLS_CONFIGURATION,
                    "Failed to initialise TLS context: ${error.message ?: error.javaClass.simpleName}",
                    error,
                ),
            )
        }
    }

    private fun keyManagers(config: TlsConfig, server: Boolean): Array<KeyManager>? {
        val path = config.keyStorePath ?: return null
        if (!server && config.keyStorePassword == null) return null
        val store = loadKeyStore(path, config.keyStorePassword)
        val factory = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
        val keyPassword = config.keyPassword ?: config.keyStorePassword
        factory.init(store, keyPassword)
        return factory.keyManagers
    }

    private fun trustManagers(config: TlsConfig): Array<TrustManager>? {
        val path = config.trustStorePath ?: return null
        val store = loadKeyStore(path, config.trustStorePassword)
        val factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        factory.init(store)
        return factory.trustManagers
    }

    private fun loadKeyStore(path: Path, password: CharArray?): KeyStore {
        if (!Files.isRegularFile(path)) {
            throw NetProtocolException(
                NetErrorCode.TLS_CONFIGURATION,
                "TLS keystore not found: $path",
            )
        }
        val preferred = preferredType(path)
        if (preferred != null) {
            return readKeyStore(path, preferred, password)
        }
        return try {
            readKeyStore(path, "PKCS12", password)
        } catch (first: Exception) {
            try {
                readKeyStore(path, "JKS", password)
            } catch (second: Exception) {
                second.addSuppressed(first)
                throw second
            }
        }
    }

    private fun readKeyStore(path: Path, type: String, password: CharArray?): KeyStore {
        val store = KeyStore.getInstance(type)
        Files.newInputStream(path).use { input ->
            store.load(input, password)
        }
        return store
    }

    private fun preferredType(path: Path): String? {
        val name = path.fileName?.toString()?.lowercase() ?: return null
        return when (name.substringAfterLast('.', "")) {
            "jks" -> "JKS"
            "p12", "pfx", "pkcs12" -> "PKCS12"
            else -> null
        }
    }
}
