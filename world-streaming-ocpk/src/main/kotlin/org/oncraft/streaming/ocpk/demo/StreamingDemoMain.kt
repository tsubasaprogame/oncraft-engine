package org.oncraft.streaming.ocpk.demo

import kotlin.system.exitProcess

fun main(args: Array<String>) {
    exitProcess(StreamingDemoCli().run(args))
}
