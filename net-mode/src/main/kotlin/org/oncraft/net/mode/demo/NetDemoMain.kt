package org.oncraft.net.mode.demo

import kotlin.system.exitProcess

/** Entry point for `:net-mode:run`. */
fun main(args: Array<String>) {
    exitProcess(NetDemoCli().run(args))
}
