package org.oncraft.net.tls

import org.oncraft.core.errors.Result
import org.oncraft.net.NetEnvelope
import org.oncraft.net.NetErrorCode
import org.oncraft.net.NetProtocolException
import org.oncraft.net.mode.FramedNetTransport
import org.oncraft.net.mode.FramedServer
import org.oncraft.net.mode.NetClientTransportFactory
import org.oncraft.net.mode.NetFrames
import org.oncraft.net.mode.NetServerFactory
import org.oncraft.net.mode.TcpNetTransport
import org.oncraft.net.mode.TcpServer
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketException
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket

/**
 * TLS server listener for [org.oncraft.net.mode.NetworkHost].
 *
 * The listener binds to `127.0.0.1` (loopback) or the address supplied by [bind]. A plaintext
 * client that connects to this port fails the TLS handshake on the reader thread; it never
 * reaches `NetSession`, so no protocol frame or world state is produced.
 */
class TlsServer private constructor(
    private val serverSocket: SSLServerSocket,
    private val maxFrameBytes: Int,
) : FramedServer {
    /** Actual bound port. Never `0` once [bind] returned. */
    override val port: Int get() = serverSocket.localPort

    val host: String get() = serverSocket.inetAddress.hostAddress

    override fun accept(): Result<TlsNetTransport> = try {
        val socket = serverSocket.accept() as SSLSocket
        socket.tcpNoDelay = true
        socket.keepAlive = true
        Result.Success(TlsNetTransport(socket, maxFrameBytes))
    } catch (error: SocketException) {
        if (serverSocket.isClosed) {
            Result.Failure(
                NetProtocolException(NetErrorCode.TRANSPORT_CLOSED, "TLS listener is closed"),
            )
        } else {
            Result.Failure(
                NetProtocolException(
                    NetErrorCode.TRANSPORT_IO,
                    "TLS accept failed: ${error.message}",
                    error,
                ),
            )
        }
    } catch (error: IOException) {
        Result.Failure(
            NetProtocolException(
                NetErrorCode.TRANSPORT_IO,
                "TLS accept failed: ${error.message}",
                error,
            ),
        )
    }

    override fun close() {
        runCatching { serverSocket.close() }
    }

    companion object {
        /**
         * Binds an SSL server socket. [port] `0` asks the OS for an ephemeral port.
         * [address] defaults to loopback; pass a LAN address explicitly for a LAN session.
         */
        fun bind(
            config: TlsConfig,
            port: Int = 0,
            maxFrameBytes: Int = NetFrames.MAX_FRAME_BYTES,
            address: InetAddress = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)),
        ): Result<TlsServer> {
            if (port !in 0..65_535) {
                return failure(NetErrorCode.INVALID_FIELD, "TLS port must be in 0..65535, got $port")
            }
            if (maxFrameBytes <= 0) {
                return failure(
                    NetErrorCode.INVALID_FIELD,
                    "maxFrameBytes must be > 0, got $maxFrameBytes",
                )
            }
            when (val valid = config.validateServer()) {
                is Result.Failure -> return valid
                is Result.Success -> Unit
            }
            val context = when (val built = TlsContexts.context(config, server = true)) {
                is Result.Failure -> return built
                is Result.Success -> built.value
            }
            return try {
                val socket = context.serverSocketFactory.createServerSocket() as SSLServerSocket
                socket.reuseAddress = true
                socket.needClientAuth = config.requireClientAuth
                when (val protocols = TlsProtocols.apply(socket, config.protocols)) {
                    is Result.Failure -> {
                        runCatching { socket.close() }
                        return protocols
                    }
                    is Result.Success -> Unit
                }
                socket.bind(InetSocketAddress(address, port), 16)
                Result.Success(TlsServer(socket, maxFrameBytes))
            } catch (error: Exception) {
                failure(
                    NetErrorCode.TLS_CONFIGURATION,
                    "Failed to bind TLS listener on ${address.hostAddress}:$port: " +
                        (error.message ?: error.javaClass.simpleName),
                    error,
                )
            }
        }

        private fun failure(
            code: NetErrorCode,
            message: String,
            cause: Throwable? = null,
        ): Result.Failure = Result.Failure(NetProtocolException(code, message, cause))
    }
}

/**
 * TLS implementation of [FramedNetTransport].
 *
 * Frames still use [NetFrames]: the SSL socket encrypts the same length-prefixed JSON bytes, so
 * decrypted frame bytes are identical to the plaintext transport. Reader and writer daemon
 * threads are owned by [TcpNetTransport]; handshake failures surface as transport failures.
 */
class TlsNetTransport internal constructor(
    private val sslSocket: SSLSocket,
    maxFrameBytes: Int = NetFrames.MAX_FRAME_BYTES,
) : FramedNetTransport {
    private val delegate = TcpNetTransport(sslSocket, maxFrameBytes)

    /** Negotiated protocol, or `null` before the handshake has completed. */
    val negotiatedProtocol: String? get() = runCatching { sslSocket.session.protocol }.getOrNull()

    override fun send(envelope: NetEnvelope): Result<Unit> = delegate.send(envelope)

    override fun receive(): Result<NetEnvelope?> = delegate.receive()

    override val isClosed: Boolean get() = delegate.isClosed

    override fun awaitFlushed(timeoutMillis: Long): Boolean = delegate.awaitFlushed(timeoutMillis)

    override fun close() {
        delegate.close()
    }

    companion object {
        /**
         * Opens a TLS client connection. The handshake is performed by the transport reader
         * thread, so this call never waits for the peer and cannot deadlock an in-process host
         * that is only polled by the caller.
         */
        fun connect(
            config: TlsConfig,
            host: String = TcpServer.LOOPBACK,
            port: Int,
            connectTimeoutMillis: Int = 5_000,
            maxFrameBytes: Int = NetFrames.MAX_FRAME_BYTES,
        ): Result<TlsNetTransport> {
            if (port !in 1..65_535) {
                return failure(
                    NetErrorCode.INVALID_FIELD,
                    "TLS client port must be in 1..65535, got $port",
                )
            }
            if (connectTimeoutMillis <= 0) {
                return failure(
                    NetErrorCode.INVALID_FIELD,
                    "connectTimeoutMillis must be > 0, got $connectTimeoutMillis",
                )
            }
            if (maxFrameBytes <= 0) {
                return failure(
                    NetErrorCode.INVALID_FIELD,
                    "maxFrameBytes must be > 0, got $maxFrameBytes",
                )
            }
            when (val valid = config.validateClient()) {
                is Result.Failure -> return valid
                is Result.Success -> Unit
            }
            val context = when (val built = TlsContexts.context(config, server = false)) {
                is Result.Failure -> return built
                is Result.Success -> built.value
            }
            return try {
                val socket = context.socketFactory.createSocket() as SSLSocket
                socket.tcpNoDelay = true
                socket.keepAlive = true
                when (val protocols = TlsProtocols.apply(socket, config.protocols)) {
                    is Result.Failure -> {
                        runCatching { socket.close() }
                        return protocols
                    }
                    is Result.Success -> Unit
                }
                TlsProtocols.configureClient(socket, host, config.serverName)
                socket.connect(InetSocketAddress(host, port), connectTimeoutMillis)
                Result.Success(TlsNetTransport(socket, maxFrameBytes))
            } catch (error: Exception) {
                failure(
                    NetErrorCode.TRANSPORT_IO,
                    "Failed to connect TLS client to $host:$port: " +
                        (error.message ?: error.javaClass.simpleName),
                    error,
                )
            }
        }

        private fun failure(
            code: NetErrorCode,
            message: String,
            cause: Throwable? = null,
        ): Result.Failure = Result.Failure(NetProtocolException(code, message, cause))
    }
}

/** [NetServerFactory] backed by [TlsServer]. */
class TlsServerSocketFactory(private val config: TlsConfig) : NetServerFactory {
    override fun bind(port: Int, maxFrameBytes: Int): Result<FramedServer> =
        when (val bound = TlsServer.bind(config, port, maxFrameBytes)) {
            is Result.Failure -> bound
            is Result.Success -> Result.Success(bound.value)
        }

    override fun bind(
        address: InetAddress,
        port: Int,
        maxFrameBytes: Int,
    ): Result<FramedServer> =
        when (val bound = TlsServer.bind(config, port, maxFrameBytes, address)) {
            is Result.Failure -> bound
            is Result.Success -> Result.Success(bound.value)
        }
}

/** [NetClientTransportFactory] backed by [TlsNetTransport]. */
class TlsSocketFactory(private val config: TlsConfig) : NetClientTransportFactory {
    override fun connect(
        host: String,
        port: Int,
        connectTimeoutMillis: Int,
        maxFrameBytes: Int,
    ): Result<FramedNetTransport> =
        when (
            val opened = TlsNetTransport.connect(
                config = config,
                host = host,
                port = port,
                connectTimeoutMillis = connectTimeoutMillis,
                maxFrameBytes = maxFrameBytes,
            )
        ) {
            is Result.Failure -> opened
            is Result.Success -> Result.Success(opened.value)
        }
}

/** Descriptive alias for [TlsServerSocketFactory]. */
typealias TlsServerFactory = TlsServerSocketFactory

/** Descriptive alias for [TlsSocketFactory]. */
typealias TlsClientTransportFactory = TlsSocketFactory

/** Protocol selection and client-side hostname verification. */
internal object TlsProtocols {
    fun apply(socket: SSLSocket, requested: List<String>): Result<Unit> =
        applyProtocols(socket.supportedProtocols, requested) { socket.enabledProtocols = it }

    fun apply(socket: SSLServerSocket, requested: List<String>): Result<Unit> =
        applyProtocols(socket.supportedProtocols, requested) { socket.enabledProtocols = it }

    fun configureClient(socket: SSLSocket, host: String, configuredName: String?) {
        // `parameters.protocols` already carries the subset selected by apply(...); do not reset
        // it here or a caller that requested only TLSv1.2 would silently get both versions.
        val parameters = socket.sslParameters
        parameters.endpointIdentificationAlgorithm = "HTTPS"
        val serverName = configuredName ?: host
        if (!isIpLiteral(serverName)) {
            runCatching { SNIHostName(serverName) }
                .getOrNull()
                ?.let { parameters.serverNames = listOf(it) }
        }
        socket.sslParameters = parameters
    }

    private fun applyProtocols(
        supported: Array<String>,
        requested: List<String>,
        set: (Array<String>) -> Unit,
    ): Result<Unit> {
        val enabled = requested.filter { it in supported }
        if (enabled.isEmpty()) {
            return Result.Failure(
                NetProtocolException(
                    NetErrorCode.TLS_CONFIGURATION,
                    "None of the requested TLS protocols ${requested.joinToString()} are " +
                        "supported by this JDK",
                ),
            )
        }
        return try {
            set(enabled.toTypedArray())
            Result.Success(Unit)
        } catch (error: IllegalArgumentException) {
            Result.Failure(
                NetProtocolException(
                    NetErrorCode.TLS_CONFIGURATION,
                    "Failed to enable TLS protocols ${requested.joinToString()}: ${error.message}",
                    error,
                ),
            )
        }
    }

    private fun isIpLiteral(value: String): Boolean =
        value.contains(':') || value.matches(Regex("[0-9]{1,3}(\\.[0-9]{1,3}){3}"))
}
