package org.oncraft.net.tls

import org.oncraft.core.errors.Result
import org.oncraft.net.NetAuth
import org.oncraft.net.NetErrorCode
import org.oncraft.net.NetProtocolException
import java.nio.file.Path
import javax.net.ssl.SSLContext

/**
 * Optional TLS and shared-secret configuration for the framed network transport.
 *
 * A server needs a key store (PKCS12 or JKS) containing its certificate and private key. A client
 * needs a trust store for self-signed or private certificates; without one it uses the JDK default
 * trust store. [sslContext] lets a caller supply an already initialised context instead of files,
 * which is useful for tests and for platforms that own their key material.
 *
 * [sharedSecret] is an application-layer token, not a TLS password. It is carried by
 * `clientHello.authToken` inside the encrypted channel. Use `:net-mode`'s `sharedSecret`
 * argument to enforce it; this property is a convenience for demos and factories.
 *
 * Passwords and the shared secret are never printed: [toString] redacts both. No exception thrown
 * by this module includes a password or token value.
 */
data class TlsConfig(
    val enabled: Boolean = true,
    val keyStorePath: Path? = null,
    val keyStorePassword: CharArray? = null,
    val keyPassword: CharArray? = null,
    val trustStorePath: Path? = null,
    val trustStorePassword: CharArray? = null,
    val requireClientAuth: Boolean = false,
    val protocols: List<String> = DEFAULT_PROTOCOLS,
    val sslContext: SSLContext? = null,
    val sharedSecret: String? = null,
    val serverName: String? = null,
) {
    /** Validates a server configuration: a certificate and private key are mandatory. */
    fun validateServer(): Result<Unit> {
        if (!enabled) return failure("TLS is disabled for this server")
        if (sslContext == null && keyStorePath == null) {
            return failure("TLS server requires keyStorePath or sslContext")
        }
        if (sslContext == null && keyStorePath != null && keyStorePassword == null) {
            return failure("TLS keyStorePassword is required with keyStorePath")
        }
        if (trustStorePath != null && trustStorePassword == null) {
            return failure("TLS trustStorePassword is required with trustStorePath")
        }
        return validateCommon()
    }

    /** Validates a client configuration. A client may rely on the JDK default trust store. */
    fun validateClient(): Result<Unit> {
        if (!enabled) return failure("TLS is disabled for this client")
        if (keyStorePath != null && keyStorePassword == null) {
            return failure("TLS keyStorePassword is required with keyStorePath")
        }
        if (trustStorePath != null && trustStorePassword == null) {
            return failure("TLS trustStorePassword is required with trustStorePath")
        }
        return validateCommon()
    }

    private fun validateCommon(): Result<Unit> {
        if (protocols.isEmpty()) return failure("TLS protocols must not be empty")
        val unsupported = protocols.filterNot { it in ALLOWED_PROTOCOLS }
        if (unsupported.isNotEmpty()) {
            return failure(
                "Unsupported TLS protocol(s) ${unsupported.joinToString()}; " +
                    "allowed: ${ALLOWED_PROTOCOLS.joinToString()}",
            )
        }
        if (sharedSecret != null) {
            when (val token = NetAuth.validateRequiredToken(sharedSecret)) {
                is Result.Failure -> return token
                is Result.Success -> Unit
            }
        }
        val name = serverName
        if (name != null) {
            if (name.isBlank()) return failure("TLS serverName must not be blank")
            if (name.any { it.isISOControl() }) {
                return failure("TLS serverName must not contain control characters")
            }
        }
        return Result.Success(Unit)
    }

    override fun toString(): String = buildString {
        append("TlsConfig(enabled=").append(enabled)
        append(", keyStorePath=").append(keyStorePath)
        append(", keyStorePassword=").append(if (keyStorePassword != null) REDACTED else "null")
        append(", keyPassword=").append(if (keyPassword != null) REDACTED else "null")
        append(", trustStorePath=").append(trustStorePath)
        append(", trustStorePassword=").append(if (trustStorePassword != null) REDACTED else "null")
        append(", requireClientAuth=").append(requireClientAuth)
        append(", protocols=").append(protocols)
        append(", sslContext=").append(if (sslContext != null) "provided" else "null")
        append(", sharedSecret=").append(if (sharedSecret != null) REDACTED else "null")
        append(", serverName=").append(serverName)
        append(')')
    }

    companion object {
        /** TLS 1.3 first, TLS 1.2 as the compatibility fallback. Older versions are not allowed. */
        val DEFAULT_PROTOCOLS: List<String> = listOf("TLSv1.3", "TLSv1.2")

        val ALLOWED_PROTOCOLS: Set<String> = DEFAULT_PROTOCOLS.toSet()

        private const val REDACTED = "<redacted>"

        private fun failure(message: String): Result.Failure =
            Result.Failure(NetProtocolException(NetErrorCode.TLS_CONFIGURATION, message))
    }
}
