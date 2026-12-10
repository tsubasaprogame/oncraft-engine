package org.oncraft.world.pocket

import kotlin.system.exitProcess

/** Process entry point; exits non-zero only on failure. */
fun main(args: Array<String>) {
    val code = PocketWorldsCli.run(args)
    if (code != 0) {
        exitProcess(code)
    }
}
