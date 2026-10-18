package org.oncraft.ui.desktop

/**
 * TD-131: маппинг внутренних ID ботов на отображаемые имена.
 *
 * Внутри движка, в JSON и в сейвах используются bot_1 / bot_2 / bot_3
 * (ключи Map botStats, social_used_day_N) — ренейм сломал бы сейвы.
 * В UI показываем человеческие имена, совпадающие с d5_assembly
 * («k0s, mur1 и gr1m прислали свои коммиты»).
 */
object BotNames {

    fun display(botId: String): String = when (botId) {
        "bot_1" -> "k0s"
        "bot_2" -> "mur1"
        "bot_3" -> "gr1m"
        else -> botId
    }
}
