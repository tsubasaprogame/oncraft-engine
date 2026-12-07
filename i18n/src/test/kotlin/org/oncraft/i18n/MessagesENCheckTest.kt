package org.oncraft.i18n

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.util.Properties

class MessagesENCheckTest {

    @Test
    fun check_en_help_keys() {
        val cl = javaClass.classLoader
        val stream = cl?.getResourceAsStream("i18n/messages_en.properties")
        val props = Properties()
        stream!!.use { it -> props.load(java.io.InputStreamReader(it, Charsets.UTF_8)) }
        
        println("EN bundle size: ${props.size}")
        println("cli.help.general: [${props.getProperty("cli.help.general")}]")
        println("cli.help.multiplayer_header: [${props.getProperty("cli.help.multiplayer_header")}]")
        println("cli.help.flight: [${props.getProperty("cli.help.flight")}]")
        println("cli.help.save: [${props.getProperty("cli.help.save")}]")
    }
}
