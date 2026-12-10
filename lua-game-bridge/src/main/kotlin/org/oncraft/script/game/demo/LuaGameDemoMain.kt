package org.oncraft.script.game.demo

import kotlin.system.exitProcess

/** Entry point for `:lua-game-bridge:run`. */
fun main(args: Array<String>) {
    exitProcess(LuaGameDemoCli().run(args))
}
