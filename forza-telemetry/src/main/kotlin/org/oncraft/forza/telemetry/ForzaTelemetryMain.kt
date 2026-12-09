package org.oncraft.forza.telemetry

import kotlin.system.exitProcess

/** Entry point for `:forza-telemetry:run`. */
fun main(args: Array<String>) {
    exitProcess(ForzaTelemetryCli().run(args))
}
