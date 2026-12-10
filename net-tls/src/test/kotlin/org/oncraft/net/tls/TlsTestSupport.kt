package org.oncraft.net.tls

import org.oncraft.core.errors.Result
import org.oncraft.net.NetEnvelope
import org.oncraft.net.NetErrorCode
import org.oncraft.net.NetProtocolException
import org.oncraft.net.mode.FramedNetTransport
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.security.KeyStore
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import kotlin.test.fail

internal const val TEST_KEYSTORE_PASSWORD = "changeit"

internal fun testKeystorePath(): Path {
    val resource = TlsTestSupport::class.java.getResource("/tls/test-keystore.p12")
        ?: fail("test keystore is missing from test resources")
    return Paths.get(resource.toURI())
}

internal fun serverTlsConfig(
    requireClientAuth: Boolean = false,
    protocols: List<String> = TlsConfig.DEFAULT_PROTOCOLS,
    sharedSecret: String? = null,
): TlsConfig {
    val path = testKeystorePath()
    return TlsConfig(
        enabled = true,
        keyStorePath = path,
        keyStorePassword = TEST_KEYSTORE_PASSWORD.toCharArray(),
        keyPassword = TEST_KEYSTORE_PASSWORD.toCharArray(),
        trustStorePath = path,
        trustStorePassword = TEST_KEYSTORE_PASSWORD.toCharArray(),
        requireClientAuth = requireClientAuth,
        protocols = protocols,
        sharedSecret = sharedSecret,
    )
}

internal fun clientTlsConfig(
    protocols: List<String> = TlsConfig.DEFAULT_PROTOCOLS,
    sharedSecret: String? = null,
): TlsConfig {
    val path = testKeystorePath()
    return TlsConfig(
        enabled = true,
        keyStorePath = path,
        keyStorePassword = TEST_KEYSTORE_PASSWORD.toCharArray(),
        keyPassword = TEST_KEYSTORE_PASSWORD.toCharArray(),
        trustStorePath = path,
        trustStorePassword = TEST_KEYSTORE_PASSWORD.toCharArray(),
        protocols = protocols,
        sharedSecret = sharedSecret,
    )
}

internal fun testSslContext(): SSLContext {
    val password = TEST_KEYSTORE_PASSWORD.toCharArray()
    val store = KeyStore.getInstance("PKCS12")
    Files.newInputStream(testKeystorePath()).use { store.load(it, password) }
    val keyManagers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
        .apply { init(store, password) }
    val trustManagers = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        .apply { init(store) }
    return SSLContext.getInstance("TLS").apply {
        init(keyManagers.keyManagers, trustManagers.trustManagers, SecureRandom())
    }
}

internal fun awaitCondition(
    timeoutMillis: Long = 5_000L,
    message: String = "condition was not met before timeout",
    condition: () -> Boolean,
): Boolean {
    val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
    while (System.nanoTime() < deadline) {
        if (condition()) return true
        Thread.sleep(1)
    }
    if (condition()) return true
    fail(message)
}

internal fun awaitEnvelope(
    transport: FramedNetTransport,
    timeoutMillis: Long = 5_000L,
): NetEnvelope? {
    val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
    while (System.nanoTime() < deadline) {
        when (val received = transport.receive()) {
            is Result.Failure -> return null
            is Result.Success -> received.value?.let { return it }
        }
        Thread.sleep(1)
    }
    return null
}

internal fun awaitClosed(
    transport: FramedNetTransport,
    timeoutMillis: Long = 5_000L,
): Boolean {
    val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
    while (System.nanoTime() < deadline) {
        if (transport.isClosed) return true
        when (val received = transport.receive()) {
            is Result.Failure -> return true
            is Result.Success -> Unit
        }
        Thread.sleep(1)
    }
    return transport.isClosed
}

internal fun failureCode(result: Result<*>): NetErrorCode {
    val failure = result as? Result.Failure ?: fail("Expected a failure, got $result")
    val error = failure.error as? NetProtocolException
        ?: fail("Expected NetProtocolException, got ${failure.error}")
    return error.code
}

private object TlsTestSupport
