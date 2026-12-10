package org.oncraft.net.render

import kotlin.system.exitProcess

fun main(args: Array<String>) {
    exitProcess(NetRenderCli().run(args))
}
