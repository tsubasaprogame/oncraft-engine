package org.oncraft.net.mode

import org.oncraft.core.errors.Result
import org.oncraft.net.NetTransport
import java.net.InetAddress

/**
 * Framed transport with the small lifecycle hooks [NetworkHost] and [NetworkClient] need on top
 * of the transport-agnostic [NetTransport] contract.
 *
 * `:net-mode` ships a plaintext TCP implementation; `:net-tls` adds an SSL implementation without
 * changing the frame codec, the protocol envelopes or the deterministic world.
 */
interface FramedNetTransport : NetTransport {
    /** True after the transport stopped accepting new frames. */
    val isClosed: Boolean

    /** Waits until every accepted frame has been flushed; returns `false` on timeout. */
    fun awaitFlushed(timeoutMillis: Long): Boolean
}

/** A listener that produces [FramedNetTransport] connections for [NetworkHost]. */
interface FramedServer : AutoCloseable {
    /** Actual bound port. Never `0` once the factory returned successfully. */
    val port: Int

    /** Blocks until a client connects or the listener is closed. */
    fun accept(): Result<FramedNetTransport>
}

/**
 * Binds the server side of a framed transport.
 *
 * The address overload is the LAN-capable entry point used by [NetworkHost.bind]. The default
 * implementation ignores [address] and delegates to the historical loopback signature so existing
 * third-party factories keep working; the bundled plaintext and TLS factories override it.
 */
fun interface NetServerFactory {
    fun bind(port: Int, maxFrameBytes: Int): Result<FramedServer>

    /** Binds [address]:[port]. Defaults to the legacy signature for source compatibility. */
    fun bind(address: InetAddress, port: Int, maxFrameBytes: Int): Result<FramedServer> =
        bind(port, maxFrameBytes)
}

/** Opens the client side of a framed transport. */
fun interface NetClientTransportFactory {
    fun connect(
        host: String,
        port: Int,
        connectTimeoutMillis: Int,
        maxFrameBytes: Int,
    ): Result<FramedNetTransport>
}

/**
 * Default plaintext loopback TCP transport.
 *
 * The plaintext path is the historical default: [NetworkHost.bind] and [NetworkClient.connect]
 * use this factory unless a caller supplies another one, so existing frame bytes and behaviour
 * are unchanged.
 */
object PlaintextNetTransportFactory : NetServerFactory, NetClientTransportFactory {
    override fun bind(port: Int, maxFrameBytes: Int): Result<FramedServer> =
        when (val bound = TcpServer.bind(port, maxFrameBytes)) {
            is Result.Failure -> bound
            is Result.Success -> Result.Success(bound.value)
        }

    override fun bind(
        address: InetAddress,
        port: Int,
        maxFrameBytes: Int,
    ): Result<FramedServer> =
        when (val bound = TcpServer.bind(address, port, maxFrameBytes)) {
            is Result.Failure -> bound
            is Result.Success -> Result.Success(bound.value)
        }

    override fun connect(
        host: String,
        port: Int,
        connectTimeoutMillis: Int,
        maxFrameBytes: Int,
    ): Result<FramedNetTransport> =
        when (
            val opened = TcpNetTransport.connect(
                port = port,
                host = host,
                connectTimeoutMillis = connectTimeoutMillis,
                maxFrameBytes = maxFrameBytes,
            )
        ) {
            is Result.Failure -> opened
            is Result.Success -> Result.Success(opened.value)
        }
}
