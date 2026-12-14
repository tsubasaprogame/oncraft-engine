package org.oncraft.net.render

import org.oncraft.core.errors.Result
import org.oncraft.net.NetAuth
import org.oncraft.net.NetCommand
import org.oncraft.net.NetErrorCode
import org.oncraft.net.discovery.LanBeacon
import org.oncraft.net.discovery.RoomAdvertisement
import org.oncraft.net.mode.HeartbeatOptions
import org.oncraft.net.mode.InboundRateLimiterFactory
import org.oncraft.net.mode.NetworkClient
import org.oncraft.net.mode.NetworkHost
import org.oncraft.net.mode.PlaintextNetTransportFactory
import org.oncraft.net.mode.ReconnectPolicy
import org.oncraft.net.mode.TokenBucketRateLimiter
import org.oncraft.net.mode.WorldSnapshot
import org.oncraft.net.prediction.RemoteInterpolationConfig
import org.oncraft.net.tls.TlsClientTransportFactory
import org.oncraft.net.tls.TlsConfig
import org.oncraft.net.tls.TlsServerFactory
import java.io.IOException
import java.io.PrintStream
import java.net.InetAddress
import java.nio.file.Paths
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.LockSupport

/**
 * Headless network render demo.
 *
 * Modes:
 * - `--host` starts only the authoritative host (optionally with bot clients);
 * - `--client` connects to a remote host and serves the mapped snapshot over the render TCP port;
 * - `--solo` starts host, one local client, optional bots and the render server in one process.
 *
 * `--net-input` replaces the deterministic local-client script with the coalesced vehicle input
 * received from the native render client. The caller loop reads that input at most once per host
 * tick and sends at most one network input frame, so socket bursts cannot flood the host.
 *
 * `--prediction` enables deterministic client-side prediction for the local client. Each local
 * input frame is applied to a [NetPredictionSession] exactly once and once per host tick, and the
 * merged view (predicted local player + latest authoritative remote players) is published instead
 * of the raw server snapshot. `--prediction-delay-ticks N` buffers server snapshots for `N` ticks
 * before reconciling them, which makes the reconciliation path visible on loopback.
 * `--interpolation-delay-ticks N` implies `--prediction` and samples remote players from a bounded
 * authoritative history `N` ticks behind the newest snapshot instead of freezing them at snapshot
 * rate; the local predicted player is unchanged.
 *
 * Clients enable liveness pings and automatic reconnect by default (`--no-heartbeat`,
 * `--no-reconnect` opt out). A reconnect installs a fresh session under the same player id; the
 * host grace window keeps the player state while the demo pauses input, resets snapshot/prediction
 * observation for the new session and resumes the tick loop. The host closes connections that stay
 * silent past `--heartbeat-ticks`, which also bounds half-open TCP sockets.
 *
 * Socket threads never run simulation or mapping. The caller loop below owns every host tick,
 * network poll, render mapping and render publish. Fixed-step pacing uses a monotonic clock only
 * for orchestration; the world itself advances exactly once per loop iteration.
 */
class NetRenderCli(
    private val out: PrintStream = System.out,
    private val err: PrintStream = System.err,
) {
    fun run(args: Array<String>): Int {
        val options = try {
            parseOptions(args)
        } catch (error: IllegalArgumentException) {
            err.println("net-render-demo: ${error.message}")
            err.println(USAGE)
            return EXIT_USAGE
        }
        if (options.containsKey("help")) {
            out.println(USAGE)
            return EXIT_OK
        }
        val config = try {
            parseConfig(options)
        } catch (error: IllegalArgumentException) {
            err.println("net-render-demo: ${error.message}")
            err.println(USAGE)
            return EXIT_USAGE
        }
        return try {
            execute(config)
        } catch (error: Exception) {
            err.println("net-render-demo: ${error.message ?: error.javaClass.simpleName}")
            EXIT_FAILURE
        }
    }

    private fun execute(config: Config): Int {
        var host: NetworkHost? = null
        var render: NetRenderBridge? = null
        var beacon: LanBeacon? = null
        val clients = mutableListOf<NetworkClient>()
        return try {
            if (config.mode == RunMode.HOST || config.mode == RunMode.SOLO) {
                val serverFactory = config.tls?.let { TlsServerFactory(it) }
                    ?: PlaintextNetTransportFactory
                val rateLimiterFactory = if (config.rateLimitPerSecond > 0) {
                    InboundRateLimiterFactory {
                        TokenBucketRateLimiter(config.rateLimitPerSecond)
                    }
                } else {
                    InboundRateLimiterFactory.UNLIMITED
                }
                when (
                    val bound = NetworkHost.bind(
                        port = config.hostPort,
                        serverFactory = serverFactory,
                        sharedSecret = config.authToken,
                        bindAddress = config.bindAddress,
                        reconnectGraceTicks = config.graceTicks,
                        heartbeatTimeoutTicks = config.hostHeartbeatTicks,
                        rateLimiterFactory = rateLimiterFactory,
                    )
                ) {
                    is Result.Failure -> {
                        err.println("net-render-demo: cannot bind host: ${bound.error.message}")
                        return EXIT_IO
                    }
                    is Result.Success -> host = bound.value
                }
                if (config.announce) {
                    when (val opened = LanBeacon.open()) {
                        is Result.Failure -> {
                            err.println(
                                "net-render-demo: cannot open discovery beacon: " +
                                    opened.error.message,
                            )
                            return EXIT_IO
                        }
                        is Result.Success -> beacon = opened.value
                    }
                }
            }
            if (config.mode == RunMode.CLIENT || config.mode == RunMode.SOLO) {
                render = try {
                    NetRenderBridge(config.renderPort).also { it.start() }
                } catch (error: IOException) {
                    err.println("net-render-demo: cannot bind render port: ${error.message}")
                    return EXIT_IO
                }
            }

            val hostPort = host?.port ?: config.hostPort
            val localClient = if (config.mode == RunMode.HOST) {
                null
            } else {
                val connected = connectWithRetry(
                    config.playerId,
                    hostPort,
                    config,
                    spectator = config.spectator,
                )
                    ?: return EXIT_IO
                clients += connected
                connected
            }
            repeat(config.bots) { index ->
                val playerId = "bot-${index + 1}"
                val connected = connectWithRetry(playerId, hostPort, config)
                    ?: return EXIT_IO
                clients += connected
            }

            val prediction = if (config.prediction) {
                NetPredictionSession(
                    localPlayerId = config.playerId,
                    delayTicks = config.predictionDelayTicks,
                    remoteInterpolation = config.interpolationDelayTicks?.let {
                        RemoteInterpolationConfig(interpolationDelayTicks = it)
                    },
                )
            } else {
                null
            }
            val predictionInfo = if (prediction != null) {
                buildString {
                    append(" prediction=on delay=").append(prediction.delayTicks)
                    prediction.interpolation?.let {
                        append(" interpolation=on remoteDelay=").append(it.interpolationDelayTicks)
                    }
                }
            } else {
                ""
            }

            val securityInfo = buildString {
                append(" tls=").append(if (config.tls != null) "on" else "off")
                append(" auth=").append(if (config.authToken != null) "on" else "off")
                if (config.tls?.requireClientAuth == true) append(" client-auth=on")
            }
            val announceInfo = if (config.announce) {
                " announce=on room=\"${config.roomName}\" udp=${LanBeacon.DEFAULT_PORT}"
            } else {
                ""
            }
            val livenessInfo = buildString {
                if (config.mode != RunMode.HOST) {
                    append(" reconnect=").append(if (config.reconnect != null) "on" else "off")
                    append(" heartbeat=").append(if (config.heartbeat != null) "on" else "off")
                }
                append(" host-heartbeat-ticks=").append(config.hostHeartbeatTicks)
            }
            val spectatorInfo = if (config.spectator) " spectator=on" else ""
            when (config.mode) {
                RunMode.HOST -> out.println(
                    "net-render-demo: mode=host host=${config.bindAddress.hostAddress}:" +
                        "${host?.port} " +
                        "bots=${config.bots}$securityInfo$announceInfo$livenessInfo",
                )
                RunMode.CLIENT -> out.println(
                    "net-render-demo: mode=client host=${config.connectHost}:$hostPort " +
                        "render=127.0.0.1:${render?.localPort} player=${config.playerId} " +
                        "bots=${config.bots}$predictionInfo$securityInfo$livenessInfo" +
                        spectatorInfo,
                )
                RunMode.SOLO -> out.println(
                    "net-render-demo: mode=solo host=${config.bindAddress.hostAddress}:" +
                        "${host?.port} " +
                        "render=127.0.0.1:${render?.localPort} player=${config.playerId} " +
                        "bots=${config.bots}$predictionInfo$securityInfo$announceInfo$livenessInfo" +
                        spectatorInfo,
                )
            }

            if (!awaitReady(host, clients, HANDSHAKE_TIMEOUT_MILLIS)) {
                err.println(
                    "net-render-demo: handshake did not complete " +
                        "(ready=${clients.map { it.playerId to it.ready }})",
                )
                return EXIT_IO
            }

            val automatedClients = if (localClient == null) {
                clients.toList()
            } else {
                clients.filter { it !== localClient }
            }
            runLoop(
                mode = config.mode,
                host = host,
                localClient = localClient,
                automatedClients = automatedClients,
                render = render,
                automateLocal = config.mode == RunMode.SOLO && !config.netInput &&
                    !config.spectator,
                netInput = config.netInput,
                prediction = prediction,
                ticks = config.ticks,
                smoke = config.smoke,
                announce = beacon?.let {
                    AnnounceConfig(
                        beacon = it,
                        roomName = config.roomName,
                        tls = config.tls != null,
                        authRequired = config.authToken != null,
                    )
                },
            )
        } finally {
            clients.forEach { runCatching { it.close() } }
            beacon?.close()
            render?.close()
            host?.close()
        }
    }

    private fun runLoop(
        mode: RunMode,
        host: NetworkHost?,
        localClient: NetworkClient?,
        automatedClients: List<NetworkClient>,
        render: NetRenderBridge?,
        automateLocal: Boolean,
        netInput: Boolean,
        prediction: NetPredictionSession?,
        ticks: Long?,
        smoke: Boolean,
        announce: AnnounceConfig?,
    ): Int {
        val running = AtomicBoolean(true)
        val mainThread = Thread.currentThread()
        val hook = Thread(
            {
                running.set(false)
                runCatching { mainThread.join(SHUTDOWN_JOIN_MILLIS) }
            },
            "net-render-demo-shutdown",
        )
        runCatching { Runtime.getRuntime().addShutdownHook(hook) }

        var tick = 0L
        var lastPublishedTick = -1L
        var lastPublishedState: String? = null
        var lastObservedSnapshotTick = -1L
        var latestWorld: WorldSnapshot? = null
        var published = 0
        var publishedWithEntities = 0
        var lastEntities = 0
        var lastCamera = "none"
        var nextTickNanos = System.nanoTime()
        var announceErrorLogged = false
        var observedEpoch = localClient?.connectionEpoch ?: 0

        fun installNewSessionIfNeeded() {
            val client = localClient ?: return
            if (client.connectionEpoch == observedEpoch) return
            observedEpoch = client.connectionEpoch
            // A reconnect is a new session: snapshot history was cleared by the client and, when
            // the host restarted, its ticks may be lower than the ones already observed.
            lastObservedSnapshotTick = -1L
            latestWorld = null
            lastPublishedTick = -1L
            lastPublishedState = null
            prediction?.reset()
            out.println(
                "net-render-demo: new session ${client.sessionId} " +
                    "reconnects=${client.reconnectCount}",
            )
        }

        try {
            while (running.get() && (ticks == null || tick < ticks)) {
                tick += 1
                host?.poll()
                if (localClient?.closed == true) {
                    throw IllegalStateException(
                        "local client closed: " +
                            (localClient.lastError?.message ?: "connection lost"),
                    )
                }
                val localReadyAtTickStart = localClient?.canSendInput() == true

                var inputsSent = 0
                val localFrame = when {
                    localClient == null -> null
                    localClient.spectator -> null
                    netInput -> render?.latestInput()?.commands()
                    automateLocal -> script(automatedClients.size, tick)
                    else -> null
                }
                if (localClient != null && localFrame != null && localClient.canSendInput()) {
                    if (localClient.sendInput(localFrame) is Result.Success) {
                        inputsSent += 1
                        // Exactly the same frame the host receives, applied once per host tick.
                        prediction?.applyLocalInput(localFrame)
                    }
                }
                automatedClients.forEachIndexed { index, client ->
                    if (!client.canSendInput()) return@forEachIndexed
                    if (client.sendInput(script(index, tick)) is Result.Success) inputsSent += 1
                }

                if (host != null) {
                    if (inputsSent > 0) {
                        val arrived = await(IO_TIMEOUT_MILLIS) {
                            host.poll()
                            host.pendingInputCount >= inputsSent
                        }
                        if (!arrived) {
                            throw IllegalStateException(
                                "inputs for tick $tick did not arrive " +
                                    "(pending=${host.pendingInputCount}/$inputsSent)",
                            )
                        }
                    }
                    val report = host.tick().getOrThrow()
                    if (localClient != null) {
                        if (localReadyAtTickStart) {
                            val delivered = await(IO_TIMEOUT_MILLIS) {
                                host.poll()
                                localClient.poll()
                                localClient.latestSnapshot?.tick == report.tick ||
                                    !localClient.ready
                            }
                            if (!delivered) {
                                throw IllegalStateException(
                                    "snapshot for tick ${report.tick} did not reach " +
                                        "${localClient.playerId}",
                                )
                            }
                        } else {
                            // Reconnecting: the host keeps ticking, so this tick has no snapshot
                            // for this client. The next tick catches up through a new session.
                            localClient.poll()
                        }
                    }
                    automatedClients.forEach { it.poll() }

                    if (announce != null && (tick == 1L || tick % ANNOUNCE_EVERY_TICKS == 0L)) {
                        val room = RoomAdvertisement(
                            name = announce.roomName,
                            gamePort = host.port,
                            players = host.playerCount,
                            maxPlayers = host.maxPlayers,
                            tls = announce.tls,
                            authRequired = announce.authRequired,
                        )
                        when (val sent = announce.beacon.announce(room)) {
                            is Result.Failure -> if (!announceErrorLogged) {
                                err.println(
                                    "net-render-demo: discovery announce failed: " +
                                        sent.error.message,
                                )
                                announceErrorLogged = true
                            }
                            is Result.Success -> Unit
                        }
                    }
                } else {
                    localClient?.poll()
                    automatedClients.forEach { it.poll() }
                }

                installNewSessionIfNeeded()

                if (localClient != null) {
                    // Feed every new authoritative snapshot in order. The prediction session
                    // buffers them for its configured delay; without prediction the newest
                    // snapshot is mapped directly, exactly as before.
                    localClient.snapshots.forEach { networkSnapshot ->
                        if (networkSnapshot.tick <= lastObservedSnapshotTick) return@forEach
                        val world = NetWorldStateCodec.parse(networkSnapshot)
                        latestWorld = world
                        lastObservedSnapshotTick = networkSnapshot.tick
                        prediction?.offer(world)
                    }
                }

                if (localClient != null && render != null) {
                    val world = prediction?.mergedSnapshot() ?: latestWorld
                    val fresh = world != null && if (prediction != null) {
                        world.state != lastPublishedState
                    } else {
                        world.tick > lastPublishedTick
                    }
                    if (world != null && fresh) {
                        val renderSnapshot = NetRenderMapper.map(world, localClient.playerId)
                        if (renderSnapshot != null) {
                            render.publish(renderSnapshot)
                            published += 1
                            lastEntities = renderSnapshot.entities.size
                            lastCamera = renderSnapshot.camera?.mode?.name ?: "none"
                            if (renderSnapshot.entities.isNotEmpty()) publishedWithEntities += 1
                        }
                        lastPublishedTick = world.tick
                        lastPublishedState = world.state
                    }
                }

                if (tick == 1L || tick % LOG_EVERY_TICKS == 0L) {
                    logTick(mode, tick, host, localClient, lastEntities, lastCamera, published)
                    if (localClient?.spectator == true) {
                        logSpectator(host, localClient)
                    }
                    prediction?.let {
                        out.println("net-render-demo: prediction ${it.diagnosticText()}")
                    }
                }

                nextTickNanos += TICK_NANOS
                val remaining = nextTickNanos - System.nanoTime()
                if (remaining > 0L) {
                    LockSupport.parkNanos(remaining)
                } else {
                    nextTickNanos = System.nanoTime()
                }
            }

            if (smoke) {
                val served = if (render != null) {
                    publishedWithEntities > 0
                } else {
                    (host?.worldSnapshot()?.players?.isNotEmpty() == true)
                }
                if (!served) {
                    err.println(
                        "net-render-demo: smoke failed: no snapshot with entities was served " +
                            "(ticks=$tick published=$published)",
                    )
                    return EXIT_FAILURE
                }
                prediction?.let {
                    out.println("net-render-demo: prediction ${it.diagnosticText()}")
                }
                out.println(
                    "net-render-demo: smoke ok ticks=$tick published=$published " +
                        "entities=$lastEntities camera=$lastCamera mode=${mode.label}" +
                        (localClient?.takeIf { it.spectator }?.let { " spectator=on" } ?: "") +
                        (prediction?.let {
                            " prediction=${if (it.isInitialized) "on" else "off"}" +
                                " interpolation=${if (it.interpolation != null) "on" else "off"}"
                        } ?: ""),
                )
                return EXIT_OK
            }

            prediction?.let {
                out.println("net-render-demo: prediction ${it.diagnosticText()}")
            }
            out.println(
                "net-render-demo: final ticks=$tick published=$published " +
                    "entities=$lastEntities camera=$lastCamera mode=${mode.label}",
            )
            return EXIT_OK
        } finally {
            running.set(false)
            runCatching { Runtime.getRuntime().removeShutdownHook(hook) }
        }
    }

    private fun logTick(
        mode: RunMode,
        tick: Long,
        host: NetworkHost?,
        localClient: NetworkClient?,
        entities: Int,
        camera: String,
        published: Int,
    ) {
        val players = host?.worldSnapshot()?.players?.size ?: localClient?.latestSnapshot?.let {
            NetWorldStateCodec.parse(it).players.size
        } ?: 0
        val link = localClient?.let { client ->
            val state = when {
                client.reconnecting -> "reconnecting"
                client.ready -> "ready"
                else -> "connecting"
            }
            " connection=$state reconnects=${client.reconnectCount}"
        } ?: ""
        out.println(
            "net-render-demo: tick=$tick players=$players published=$published " +
                "entities=$entities camera=$camera mode=${mode.label}$link",
        )
    }

    private fun logSpectator(host: NetworkHost?, client: NetworkClient) {
        val snapshot = client.latestSnapshot
        // Lag is only knowable when the authoritative host runs in this process; for a remote
        // host we print "-" instead of inventing a number.
        val lag = if (host != null && snapshot != null) {
            (host.worldSnapshot().tick - snapshot.tick).coerceAtLeast(0)
        } else {
            null
        }
        val refusals = host?.rejections?.count { it.code == NetErrorCode.SPECTATOR_READ_ONLY }
        out.println(
            "net-render-demo: spectator lag=${lag ?: "-"} refusals=${refusals ?: "-"}",
        )
    }

    private fun NetworkClient.canSendInput(): Boolean =
        ready && !reconnecting && !closed

    private fun connectWithRetry(
        playerId: String,
        port: Int,
        config: Config,
        spectator: Boolean = false,
    ): NetworkClient? {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(CONNECT_TIMEOUT_MILLIS)
        var lastError: Throwable? = null
        val transportFactory = config.tls?.let { TlsClientTransportFactory(it) }
            ?: PlaintextNetTransportFactory
        while (System.nanoTime() < deadline) {
            when (
                val connected = NetworkClient.connect(
                    playerId = playerId,
                    port = port,
                    host = config.connectHost,
                    transportFactory = transportFactory,
                    sharedSecret = config.authToken,
                    spectator = spectator,
                    reconnect = config.reconnect,
                    heartbeat = config.heartbeat,
                )
            ) {
                is Result.Success -> return connected.value
                is Result.Failure -> {
                    lastError = connected.error
                    Thread.sleep(RETRY_DELAY_MILLIS)
                }
            }
        }
        err.println(
            "net-render-demo: cannot connect '$playerId' to ${config.connectHost}:$port: " +
                (lastError?.message ?: "timeout"),
        )
        return null
    }

    private fun awaitReady(
        host: NetworkHost?,
        clients: List<NetworkClient>,
        timeoutMillis: Long,
    ): Boolean {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        while (System.nanoTime() < deadline) {
            clients.forEach { it.poll() }
            host?.poll()
            if (clients.any { it.closed }) return false
            if (clients.all { it.ready } &&
                (host == null || host.readyPlayerIds.size == clients.size)
            ) {
                return true
            }
            Thread.sleep(1)
        }
        clients.forEach { it.poll() }
        host?.poll()
        return clients.all { it.ready } &&
            (host == null || host.readyPlayerIds.size == clients.size)
    }

    private fun await(timeoutMillis: Long, condition: () -> Boolean): Boolean {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        while (System.nanoTime() < deadline) {
            if (condition()) return true
            Thread.sleep(1)
        }
        return condition()
    }

    /**
     * Deterministic bot/local input script. The phase depends only on the player index and tick,
     * so two runs with the same tick count produce the same host world.
     */
    private fun script(playerIndex: Int, tick: Long): List<NetCommand> {
        val phase = ((tick + playerIndex * 7L) % 30L).toInt()
        val thrust = when {
            phase < 18 -> "1"
            phase < 24 -> "0.25"
            else -> "0"
        }
        val turn = when (((tick / 5L + playerIndex) % 4L).toInt()) {
            0 -> "1"
            1 -> "0"
            2 -> "-0.5"
            else -> "-1"
        }
        val commands = mutableListOf(
            NetCommand("thrust", mapOf("amount" to thrust)),
            NetCommand("turn", mapOf("amount" to turn)),
        )
        if ((tick + playerIndex * 3L) % 17L == 0L) {
            commands += NetCommand("brake", mapOf("amount" to "0.5"))
        }
        return commands
    }

    private fun parseConfig(options: Map<String, String>): Config {
        val modes = listOf(
            RunMode.HOST to options.containsKey("host"),
            RunMode.CLIENT to options.containsKey("client"),
            RunMode.SOLO to options.containsKey("solo"),
        ).filter { it.second }
        if (modes.size != 1) {
            throw IllegalArgumentException("choose exactly one of --host, --client, --solo")
        }
        val mode = modes.single().first
        val smoke = options.containsKey("smoke")
        if (smoke && mode == RunMode.HOST) {
            throw IllegalArgumentException("--smoke requires --solo or --client")
        }
        val netInput = options.containsKey("net-input")
        if (netInput && mode == RunMode.HOST) {
            throw IllegalArgumentException("--net-input requires --solo or --client")
        }
        val spectator = options.containsKey("spectator")
        if (spectator && mode == RunMode.HOST) {
            throw IllegalArgumentException("--spectator requires --solo or --client")
        }
        if (spectator && netInput) {
            throw IllegalArgumentException("--spectator cannot be combined with --net-input")
        }
        val interpolationRequested = options.containsKey("interpolation-delay-ticks")
        if (interpolationRequested && mode == RunMode.HOST) {
            throw IllegalArgumentException(
                "--interpolation-delay-ticks requires --solo or --client",
            )
        }
        // Remote interpolation implies prediction: it is only meaningful once the local client has
        // a prediction session to render beside.
        val prediction = options.containsKey("prediction") || interpolationRequested
        if (options.containsKey("prediction") && mode == RunMode.HOST) {
            throw IllegalArgumentException("--prediction requires --solo or --client")
        }
        if (spectator && prediction) {
            throw IllegalArgumentException("--spectator cannot be combined with --prediction")
        }
        if (!prediction && options.containsKey("prediction-delay-ticks")) {
            throw IllegalArgumentException("--prediction-delay-ticks requires --prediction")
        }
        val predictionDelayTicks = intOption(
            options,
            "prediction-delay-ticks",
            0,
            0,
            NetPredictionSession.MAX_DELAY_TICKS,
        )
        val interpolationDelayTicks = if (interpolationRequested) {
            intOption(
                options,
                "interpolation-delay-ticks",
                RemoteInterpolationConfig.DEFAULT_INTERPOLATION_DELAY_TICKS,
                0,
                RemoteInterpolationConfig.MAX_INTERPOLATION_DELAY_TICKS,
            )
        } else {
            null
        }
        val bots = intOption(options, "bots", 0, 0, if (mode == RunMode.HOST) 8 else 7)
        val hostPort = intOption(options, "host-port", 0, 0, 65_535)
        val renderPortDefault = if (mode == RunMode.CLIENT) DEFAULT_RENDER_PORT else 0
        val renderPort = intOption(options, "render-port", renderPortDefault, 0, 65_535)
        val playerId = options["player-id"] ?: DEFAULT_PLAYER_ID
        if (!PLAYER_ID.matches(playerId)) {
            throw IllegalArgumentException(
                "--player-id must match ${PLAYER_ID.pattern} (1..64 chars), got '$playerId'",
            )
        }
        if (mode == RunMode.CLIENT && hostPort == 0) {
            throw IllegalArgumentException("--client requires --host-port in 1..65535")
        }
        val ticks = when {
            options.containsKey("ticks") -> intOption(options, "ticks", 0, 1, MAX_TICKS).toLong()
            smoke -> DEFAULT_SMOKE_TICKS
            else -> null
        }
        val authToken = options["auth-token"]?.also { token ->
            when (val valid = NetAuth.validateRequiredToken(token)) {
                is Result.Failure -> throw IllegalArgumentException(valid.error.message)
                is Result.Success -> Unit
            }
        }
        val bindText = options["bind"]
        if (bindText != null && mode == RunMode.CLIENT) {
            throw IllegalArgumentException("--bind is a host/solo option")
        }
        val bindAddress = bindText?.let {
            try {
                InetAddress.getByName(it)
            } catch (error: Exception) {
                throw IllegalArgumentException("--bind is not a valid address: ${error.message}")
            }
        } ?: InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
        if (options.containsKey("connect") && mode != RunMode.CLIENT) {
            throw IllegalArgumentException("--connect is a client option")
        }
        val connectHost = options["connect"] ?: DEFAULT_CONNECT_HOST
        if (connectHost.isBlank()) throw IllegalArgumentException("--connect must not be blank")

        val announce = options.containsKey("announce")
        if (announce && mode == RunMode.CLIENT) {
            throw IllegalArgumentException("--announce is a host/solo option")
        }
        if (options.containsKey("room-name") && !announce) {
            throw IllegalArgumentException("--room-name requires --announce")
        }
        val roomName = options["room-name"] ?: DEFAULT_ROOM_NAME
        try {
            RoomAdvertisement(name = roomName, gamePort = 1)
        } catch (error: IllegalArgumentException) {
            throw IllegalArgumentException("--room-name ${error.message}")
        }
        val graceTicks = intOption(
            options,
            "grace-ticks",
            NetworkHost.DEFAULT_RECONNECT_GRACE_TICKS,
            0,
            MAX_GRACE_TICKS,
        )
        val rateLimitPerSecond = intOption(options, "rate-limit", 0, 0, MAX_RATE_LIMIT)

        val reconnectOptions = setOf(
            "reconnect-initial-delay-ms",
            "reconnect-max-delay-ms",
            "reconnect-attempts",
        )
        val noReconnect = options.containsKey("no-reconnect")
        val reconnectOptionPresent = reconnectOptions.any { options.containsKey(it) }
        if ((noReconnect || reconnectOptionPresent) && mode == RunMode.HOST) {
            throw IllegalArgumentException(
                "--no-reconnect and --reconnect-* are client/solo options",
            )
        }
        if (noReconnect && reconnectOptionPresent) {
            throw IllegalArgumentException("--no-reconnect cannot be combined with --reconnect-*")
        }
        val reconnect = if (noReconnect) {
            null
        } else {
            val initialDelay = intOption(
                options,
                "reconnect-initial-delay-ms",
                ReconnectPolicy.DEFAULT_INITIAL_DELAY_MILLIS.toInt(),
                0,
                MAX_RECONNECT_DELAY_MILLIS,
            ).toLong()
            ReconnectPolicy(
                initialDelayMillis = initialDelay,
                maxDelayMillis = intOption(
                    options,
                    "reconnect-max-delay-ms",
                    maxOf(ReconnectPolicy.DEFAULT_MAX_DELAY_MILLIS, initialDelay).toInt(),
                    0,
                    MAX_RECONNECT_DELAY_MILLIS,
                ).toLong(),
                maxAttempts = intOption(options, "reconnect-attempts", 0, 0, MAX_RECONNECT_ATTEMPTS),
            )
        }

        val noHeartbeat = options.containsKey("no-heartbeat")
        val heartbeatOptions = setOf("heartbeat-interval-ms", "heartbeat-timeout-ms")
        val heartbeatOptionPresent = heartbeatOptions.any { options.containsKey(it) }
        if ((noHeartbeat || heartbeatOptionPresent) && mode == RunMode.HOST) {
            throw IllegalArgumentException(
                "--no-heartbeat and --heartbeat-*-ms are client/solo options",
            )
        }
        if (noHeartbeat && heartbeatOptionPresent) {
            throw IllegalArgumentException("--no-heartbeat cannot be combined with --heartbeat-*-ms")
        }
        val heartbeat = if (noHeartbeat) {
            null
        } else {
            val interval = intOption(
                options,
                "heartbeat-interval-ms",
                HeartbeatOptions.DEFAULT_INTERVAL_MILLIS.toInt(),
                1,
                MAX_HEARTBEAT_MILLIS,
            ).toLong()
            HeartbeatOptions(
                intervalMillis = interval,
                timeoutMillis = intOption(
                    options,
                    "heartbeat-timeout-ms",
                    maxOf(HeartbeatOptions.DEFAULT_TIMEOUT_MILLIS, interval).toInt(),
                    1,
                    MAX_HEARTBEAT_MILLIS,
                ).toLong(),
            )
        }
        if (mode == RunMode.CLIENT && options.containsKey("heartbeat-ticks")) {
            throw IllegalArgumentException("--heartbeat-ticks is a host/solo option")
        }
        val defaultHostHeartbeatTicks =
            if (mode == RunMode.SOLO && heartbeat == null) {
                0
            } else {
                NetworkHost.DEFAULT_HEARTBEAT_TIMEOUT_TICKS
            }
        val hostHeartbeatTicks = intOption(
            options,
            "heartbeat-ticks",
            defaultHostHeartbeatTicks,
            0,
            MAX_GRACE_TICKS,
        )
        if (mode == RunMode.SOLO && heartbeat == null && hostHeartbeatTicks > 0) {
            throw IllegalArgumentException(
                "--heartbeat-ticks requires client heartbeats; drop --no-heartbeat " +
                    "or set --heartbeat-ticks 0",
            )
        }

        val tls = parseTls(options, mode, authToken)
        return Config(
            mode = mode,
            bindAddress = bindAddress,
            connectHost = connectHost,
            graceTicks = graceTicks,
            rateLimitPerSecond = rateLimitPerSecond,
            announce = announce,
            roomName = roomName,
            hostPort = hostPort,
            renderPort = renderPort,
            playerId = playerId,
            bots = bots,
            ticks = ticks,
            smoke = smoke,
            netInput = netInput,
            spectator = spectator,
            prediction = prediction,
            predictionDelayTicks = predictionDelayTicks,
            interpolationDelayTicks = interpolationDelayTicks,
            tls = tls,
            authToken = authToken,
            reconnect = reconnect,
            heartbeat = heartbeat,
            hostHeartbeatTicks = hostHeartbeatTicks,
        )
    }

    private fun parseTls(
        options: Map<String, String>,
        mode: RunMode,
        authToken: String?,
    ): TlsConfig? {
        val tlsOptions = setOf(
            "tls-keystore",
            "tls-password",
            "tls-truststore",
            "tls-trust-password",
            "tls-client-auth",
            "tls-server-name",
        )
        if (!options.containsKey("tls")) {
            val present = tlsOptions.filter { options.containsKey(it) }
            if (present.isNotEmpty()) {
                throw IllegalArgumentException(
                    "${present.joinToString { "--$it" }} require --tls",
                )
            }
            return null
        }
        if (mode == RunMode.CLIENT && options.containsKey("tls-client-auth")) {
            throw IllegalArgumentException("--tls-client-auth is a host/server option")
        }
        if (mode == RunMode.HOST || mode == RunMode.SOLO) {
            if (!options.containsKey("tls-keystore")) {
                throw IllegalArgumentException("--tls on a host requires --tls-keystore")
            }
            if (!options.containsKey("tls-password")) {
                throw IllegalArgumentException("--tls on a host requires --tls-password")
            }
        }
        if (options.containsKey("tls-trust-password") && !options.containsKey("tls-truststore")) {
            throw IllegalArgumentException("--tls-trust-password requires --tls-truststore")
        }
        val keyStore = options["tls-keystore"]?.let { Paths.get(it) }
        val password = options["tls-password"]?.toCharArray()
        val trustStore = options["tls-truststore"]?.let { Paths.get(it) } ?: keyStore
        val trustPassword = options["tls-trust-password"]?.toCharArray() ?: password
        val config = TlsConfig(
            enabled = true,
            keyStorePath = keyStore,
            keyStorePassword = password,
            keyPassword = password,
            trustStorePath = trustStore,
            trustStorePassword = trustPassword,
            requireClientAuth = options.containsKey("tls-client-auth"),
            sharedSecret = authToken,
            serverName = options["tls-server-name"],
        )
        val validation = if (mode == RunMode.CLIENT) {
            config.validateClient()
        } else {
            config.validateServer()
        }
        if (validation is Result.Failure) {
            throw IllegalArgumentException(validation.error.message)
        }
        return config
    }

    private fun intOption(
        options: Map<String, String>,
        name: String,
        default: Int,
        minimum: Int,
        maximum: Int,
    ): Int {
        val text = options[name] ?: return default
        val value = text.toIntOrNull()
        if (value == null || value !in minimum..maximum) {
            throw IllegalArgumentException(
                "--$name must be an integer in $minimum..$maximum, got '$text'",
            )
        }
        return value
    }

    private fun parseOptions(args: Array<String>): Map<String, String> {
        val options = LinkedHashMap<String, String>()
        var index = 0
        while (index < args.size) {
            val token = args[index]
            if (token == "--help" || token == "-h") {
                options["help"] = "true"
                index++
                continue
            }
            if (!token.startsWith("--")) {
                throw IllegalArgumentException("unexpected argument '$token'")
            }
            val equals = token.indexOf('=')
            val key: String
            val value: String?
            if (equals >= 0) {
                key = token.substring(2, equals)
                value = token.substring(equals + 1)
                index++
            } else {
                key = token.substring(2)
                if (key in FLAG_OPTIONS) {
                    value = null
                    index++
                } else {
                    if (index + 1 >= args.size) {
                        throw IllegalArgumentException("missing value for --$key")
                    }
                    value = args[index + 1]
                    index += 2
                }
            }
            if (key !in FLAG_OPTIONS && key !in VALUE_OPTIONS) {
                throw IllegalArgumentException("unknown option --$key")
            }
            if (key in FLAG_OPTIONS) {
                if (equals >= 0) {
                    throw IllegalArgumentException("--$key does not take a value")
                }
                if (options.put(key, "true") != null) {
                    throw IllegalArgumentException("duplicate option --$key")
                }
            } else {
                if (options.put(key, value ?: "") != null) {
                    throw IllegalArgumentException("duplicate option --$key")
                }
            }
        }
        return options
    }

    private enum class RunMode(val label: String) {
        HOST("host"),
        CLIENT("client"),
        SOLO("solo"),
    }

    private data class Config(
        val mode: RunMode,
        val hostPort: Int,
        val renderPort: Int,
        val playerId: String,
        val bots: Int,
        val ticks: Long?,
        val smoke: Boolean,
        val netInput: Boolean,
        val spectator: Boolean,
        val prediction: Boolean,
        val predictionDelayTicks: Int,
        val interpolationDelayTicks: Int?,
        val tls: TlsConfig?,
        val authToken: String?,
        val bindAddress: InetAddress,
        val connectHost: String,
        val graceTicks: Int,
        val rateLimitPerSecond: Int,
        val announce: Boolean,
        val roomName: String,
        val reconnect: ReconnectPolicy?,
        val heartbeat: HeartbeatOptions?,
        val hostHeartbeatTicks: Int,
    )

    /** Beacon plus the room metadata needed for one announcement. */
    private data class AnnounceConfig(
        val beacon: LanBeacon,
        val roomName: String,
        val tls: Boolean,
        val authRequired: Boolean,
    )

    companion object {
        const val EXIT_OK = 0
        const val EXIT_FAILURE = 1
        const val EXIT_USAGE = 2
        const val EXIT_IO = 3

        private const val DEFAULT_PLAYER_ID = "player-1"
        private const val DEFAULT_RENDER_PORT = 4747
        private const val DEFAULT_SMOKE_TICKS = 240L
        private const val MAX_TICKS = 100_000
        private const val DEFAULT_CONNECT_HOST = "127.0.0.1"
        private const val DEFAULT_ROOM_NAME = "OnCraft"
        private const val ANNOUNCE_EVERY_TICKS = 120L
        private const val MAX_GRACE_TICKS = 1_000_000
        private const val MAX_RATE_LIMIT = 100_000
        private const val MAX_RECONNECT_DELAY_MILLIS = 60_000
        private const val MAX_RECONNECT_ATTEMPTS = 10_000
        private const val MAX_HEARTBEAT_MILLIS = 300_000
        private const val HANDSHAKE_TIMEOUT_MILLIS = 5_000L
        private const val CONNECT_TIMEOUT_MILLIS = 5_000L
        private const val RETRY_DELAY_MILLIS = 50L
        private const val IO_TIMEOUT_MILLIS = 5_000L
        private const val SHUTDOWN_JOIN_MILLIS = 1_500L
        private const val LOG_EVERY_TICKS = 120L
        private const val TICK_NANOS = 1_000_000_000L / 60L
        private val PLAYER_ID = Regex("[A-Za-z0-9_.-]{1,64}")

        private val FLAG_OPTIONS = setOf(
            "host",
            "client",
            "solo",
            "smoke",
            "net-input",
            "prediction",
            "tls",
            "tls-client-auth",
            "announce",
            "no-reconnect",
            "no-heartbeat",
            "spectator",
        )
        private val VALUE_OPTIONS = setOf(
            "bots",
            "host-port",
            "render-port",
            "player-id",
            "ticks",
            "bind",
            "connect",
            "grace-ticks",
            "rate-limit",
            "room-name",
            "prediction-delay-ticks",
            "interpolation-delay-ticks",
            "reconnect-initial-delay-ms",
            "reconnect-max-delay-ms",
            "reconnect-attempts",
            "heartbeat-interval-ms",
            "heartbeat-timeout-ms",
            "heartbeat-ticks",
            "tls-keystore",
            "tls-password",
            "tls-truststore",
            "tls-trust-password",
            "tls-server-name",
            "auth-token",
        )

        const val USAGE: String = """usage:
  oncraft-net-render-demo --host [--bots N] [--host-port P]
  oncraft-net-render-demo --client --host-port P [--render-port P] [--player-id ID] [--bots N] [--spectator] [--net-input] [--prediction [--prediction-delay-ticks N] [--interpolation-delay-ticks N]] [--no-reconnect] [--no-heartbeat]
  oncraft-net-render-demo --solo [--render-port P] [--player-id ID] [--bots N] [--spectator] [--net-input] [--prediction [--prediction-delay-ticks N] [--interpolation-delay-ticks N]] [--no-reconnect] [--no-heartbeat]
  oncraft-net-render-demo --solo --spectator --smoke [--bots N] [--ticks N]

Modes:
  --host                 headless host-authoritative NetworkWorld fixed-step loop
  --client               connect to a host, map WorldSnapshot to RenderSnapshot and serve it
  --solo                 host + one local client + render server in one process
  --net-input            drive the local client from coalesced native SET_VEHICLE_INPUT commands
  --spectator            join as a read-only observer: snapshots only, no input accepted
  --prediction           predict the local player locally and reconcile against server snapshots
  --smoke                bounded run; exit 0 after at least one snapshot with entities
  --announce             host/solo: broadcast a LAN room announcement every two seconds
  --no-reconnect         client/solo: close on a transport failure instead of reconnecting
  --no-heartbeat         client/solo: disable liveness pings (and solo host idle expiry)
  --tls                  encrypt the host/client transport with JDK TLS
  --tls-client-auth      host requires a client certificate (configure --tls-truststore)
  --help                 print this help

Options:
  --bots N               deterministic bot clients (default 0, host max 8, solo/client max 7)
  --host-port P          host TCP port (default 0 -> ephemeral; --client requires 1..65535)
  --bind ADDRESS         host/solo bind address (default 127.0.0.1; 0.0.0.0 for LAN)
  --connect HOST         client host address (default 127.0.0.1)
  --grace-ticks N        keep a disconnected player for N host ticks (default 600, 0 = immediate)
  --rate-limit N         max inbound frames/second per connection (default 0 = unlimited)
  --reconnect-initial-delay-ms N
                         first reconnect delay (default 250, 0..60000)
  --reconnect-max-delay-ms N
                         reconnect backoff cap (default 2000, 0..60000)
  --reconnect-attempts N give up after N failed attempts (default 0 = retry until exit)
  --heartbeat-interval-ms N
                         client ping interval (default 2000, 1..300000)
  --heartbeat-timeout-ms N
                         close the client after N ms without any frame (default 6000)
  --heartbeat-ticks N    host/solo: drop a connection silent for N host ticks
                         (default 600, 0 = off; requires client heartbeats in solo)
  --room-name NAME       advertised room name (default OnCraft; requires --announce)
  --render-port P        render TCP port (default 0 for host/solo, 4747 for client)
  --player-id ID         local player id (default player-1)
  --ticks N              bound the loop to N ticks (--smoke defaults to 240)
  --prediction-delay-ticks N
                         buffer server snapshots for N ticks before reconciling (0..120, default 0)
  --interpolation-delay-ticks N
                         interpolate remote players N ticks behind authority (0..1000, typical 2);
                         implies --prediction and is off unless this flag is given
  --tls-keystore PATH    PKCS12/JKS keystore for --tls (host/solo require it)
  --tls-password VALUE   keystore and key password for --tls (never printed)
  --tls-truststore PATH  trusted certificates for --tls (defaults to --tls-keystore)
  --tls-trust-password VALUE
                         truststore password (defaults to --tls-password)
  --tls-server-name NAME SNI name override for --tls clients; verification uses the dialed host
  --auth-token TOKEN     shared secret sent in clientHello; hosts reject missing/wrong tokens
                         (works with or without --tls)

Render mapping: players are sorted by id, world x/y map to render x/z at a fixed height,
heading maps to yaw, and the camera chases the local player (ORBIT when that player is unknown).
Without --net-input solo mode keeps sending its deterministic local script. With --net-input
the local client sends at most one coalesced input frame per host tick.

Spectator (--solo or --client): the local client declares a read-only claim in clientHello,
is not added to the world and never sends input, so the camera stays in ORBIT. The host refuses
any frame from that connection with SPECTATOR_READ_ONLY and the window keeps rendering the
authoritative world. Diagnostics report the snapshot lag (host tick minus snapshot tick) and the
number of refused spectator frames; both are "-" when the host runs remotely.

Prediction (--solo or --client only): the local client applies each input frame to a local
prediction world immediately and reconciles against buffered server snapshots. The render
snapshot merges the predicted local player with remote players from the newest authoritative
snapshot; duplicate and older snapshots are ignored. Without --prediction the loop maps the
latest authoritative snapshot unchanged. --prediction-delay-ticks only has an effect together
with --prediction and simulates snapshot latency in this loopback demo.

Interpolation (--solo or --client only): --interpolation-delay-ticks enables remote-player
interpolation and implies --prediction. Remote players are sampled from a bounded authoritative
history at the latest server tick minus the configured delay; the local player stays predicted.
Without the flag remote players remain at the newest authoritative snapshot and the default
path is unchanged.
"""
    }
}
