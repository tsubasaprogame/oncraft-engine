package org.oncraft.demo.bot

import java.nio.file.Path
import kotlin.system.exitProcess

fun main() {
    val runDir = System.getProperty("oncraft.demo.runDir")?.let(Path::of)
        ?: Path.of("build", "demo-bot", "runs", "manual-${System.currentTimeMillis()}")
    val failed = DemoJournal(runDir).use { journal ->
        val result = runCatching {
            RenderClientDemoTransport(configuredPort()).use { transport ->
                DemoScenario(
                    commander = DemoCommander(transport, journal),
                    waiter = SnapshotWaiter(transport, journal),
                    transport = transport,
                    journal = journal,
                ).run()
            }
        }
        result.onSuccess { journal.pass(stages = 7) }
            .onFailure { journal.fail(it) }
        result.isFailure
    }
    if (failed) exitProcess(1)
}

private fun configuredPort(): Int {
    val value = System.getProperty("oncraft.render.port") ?: return 4747
    return value.toIntOrNull()?.takeIf { it in 1..65535 }
        ?: throw IllegalArgumentException("Invalid oncraft.render.port: $value")
}
