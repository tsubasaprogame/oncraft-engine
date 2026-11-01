package org.oncraft.i18n

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.util.Properties

class MessagesRUHelpTest {

    @Test
    fun check_ru_help_keys_loaded() {
        val cl = javaClass.classLoader
        val stream = cl?.getResourceAsStream("i18n/messages_ru.properties")
        val props = Properties()
        stream!!.use { it -> props.load(java.io.InputStreamReader(it, Charsets.UTF_8)) }
        
        println("RU bundle size: ${props.size}")
        
        val keys = listOf("cli.help.general", "cli.help.multiplayer_header", "cli.help.flight",
                          "cli.help.save", "cli.help.load", "cli.help.player", "cli.help.player_short",
                          "cli.help.exit", "cli.help.quit")
        keys.forEach { key ->
            val v: String? = props.getProperty(key)
            println("  $key = ${v?.take(80) ?: "NULL"}")
        }
    }
}
