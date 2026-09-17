package org.oncraft.app.save.sections

import kotlinx.coroutines.runBlocking
import org.oncraft.core.errors.Result
import org.oncraft.player.engine.PlayerEngineAPI
import org.oncraft.player.model.PlayerState
import org.oncraft.save.model.SaveSection

/**
 * Адаптер: PlayerEngine -> SaveSection.
 * Сериализует текущий PlayerState в секцию "player".
 */
class PlayerSaveSection(
    private val engine: PlayerEngineAPI
) : SaveSection {

    override val sectionId: String = "player"
    override val sectionVersion: Int = 1

    override fun serialize(): Any {
        val state: PlayerState = when (val r = runBlocking { engine.current() }) {
            is Result.Success -> r.value
            is Result.Failure -> throw IllegalStateException(
                "Cannot read player state: ${r.error.message}"
            )
        }
        return state
    }
}
