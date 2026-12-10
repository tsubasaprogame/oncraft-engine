package org.oncraft.demo.bot

import org.oncraft.render.api.CommandAck
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderJson
import java.io.BufferedWriter
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption.CREATE
import java.nio.file.StandardOpenOption.TRUNCATE_EXISTING
import java.nio.file.StandardOpenOption.WRITE

class DemoJournal(
    runDir: Path,
    private val console: PrintStream = System.out,
) : AutoCloseable {
    private val jsonl: BufferedWriter
    private val readable: BufferedWriter
    private var nextSequence = 1L

    init {
        Files.createDirectories(runDir)
        jsonl = Files.newBufferedWriter(runDir.resolve("events.jsonl"), CREATE, TRUNCATE_EXISTING, WRITE)
        readable = Files.newBufferedWriter(runDir.resolve("demo.log"), CREATE, TRUNCATE_EXISTING, WRITE)
    }

    fun command(stage: DemoStage, command: RenderCommand, tick: Long? = null) {
        val fields = buildMap {
            put("commandId", command.commandId)
            put("kind", command.kind.name)
            putNotNull("x", command.x)
            putNotNull("y", command.y)
            putNotNull("slotIndex", command.slotIndex)
            putNotNull("targetId", command.targetId)
            putNotNull("sessionId", command.sessionId)
            putNotNull("choiceId", command.choiceId)
            putNotNull("quantity", command.quantity)
        }
        record(stage, "COMMAND", command.kind.name, tick, fields)
    }

    fun acknowledgement(stage: DemoStage, ack: CommandAck, tick: Long? = null) {
        val fields = buildMap {
            put("commandId", ack.commandId)
            put("accepted", ack.accepted.toString())
            putNotNull("code", ack.code)
            putNotNull("message", ack.message)
        }
        record(stage, "ACK", "ack ${ack.commandId}", tick, fields)
    }

    fun transition(
        stage: DemoStage,
        message: String,
        tick: Long? = null,
        fields: Map<String, String> = emptyMap(),
    ) = record(stage, "TRANSITION", message, tick, fields)

    fun error(
        stage: DemoStage,
        message: String,
        tick: Long? = null,
        fields: Map<String, String> = emptyMap(),
    ) = record(stage, "ERROR", message, tick, fields)

    @Synchronized
    fun heartbeat(
        stage: DemoStage,
        description: String,
        lastHeartbeatTick: Long,
        tick: Long,
    ): Boolean {
        val waitingTicks = tick - lastHeartbeatTick
        if (waitingTicks < HEARTBEAT_TICKS) return false
        record(
            stage,
            "HEARTBEAT",
            description,
            tick,
            mapOf("waitingTicks" to waitingTicks.toString()),
        )
        return true
    }

    fun pass(stages: Int) {
        record(null, "PASS", "Demo completed", null, mapOf("stages" to stages.toString()))
    }

    fun fail(error: Throwable) {
        val stage = (error as? DemoException)?.stage
        record(
            stage,
            "FAIL",
            error.message ?: error.javaClass.simpleName,
            null,
            mapOf("errorType" to error.javaClass.simpleName),
        )
    }

    @Synchronized
    private fun record(
        stage: DemoStage?,
        type: String,
        message: String,
        tick: Long?,
        fields: Map<String, String>,
    ) {
        val event = DemoEvent(nextSequence++, tick, stage, type, message, fields)
        jsonl.write(RenderJson.encode(event))
        jsonl.newLine()
        jsonl.flush()

        val details = fields.entries.joinToString(" ") { (key, value) -> "$key=$value" }
        val tickText = tick?.let { " tick=$it" }.orEmpty()
        val line = buildString {
            append('[').append(stage?.name ?: type).append("] ")
            append(message.replace('\n', ' ').replace('\r', ' '))
            append(tickText)
            if (details.isNotEmpty()) append(' ').append(details)
        }
        readable.write(line)
        readable.newLine()
        readable.flush()
        console.println(line)
    }

    override fun close() {
        try {
            jsonl.close()
        } finally {
            readable.close()
        }
    }

    private fun MutableMap<String, String>.putNotNull(key: String, value: Any?) {
        if (value != null) put(key, value.toString())
    }

    private companion object {
        const val HEARTBEAT_TICKS = 90L
    }
}

class StateChangeLogger(private val journal: DemoJournal) {
    private val previousValues = mutableMapOf<String, String>()

    @Synchronized
    fun log(stage: DemoStage, key: String, value: String, tick: Long? = null): Boolean {
        val stateKey = "${stage.name}:$key"
        if (previousValues[stateKey] == value) return false
        previousValues[stateKey] = value
        journal.transition(stage, key, tick, mapOf("value" to value))
        return true
    }
}
