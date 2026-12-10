package org.oncraft.net.discovery

import kotlin.system.exitProcess

fun main(args: Array<String>) {
    exitProcess(DiscoveryCli().run(args))
}
