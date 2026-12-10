package org.oncraft.template

import kotlin.system.exitProcess

fun main(args: Array<String>) {
    exitProcess(TemplateCli().run(args))
}
