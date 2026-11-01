package org.oncraft.app.save.sections

import kotlinx.coroutines.runBlocking
import org.oncraft.core.errors.Result
import org.oncraft.galaxy.engine.GalaxyEngineAPI
import org.oncraft.galaxy.model.GalaxyState
import org.oncraft.save.model.SaveSection

/**
 * Адаптер: GalaxyEngine -> SaveSection.
 *
 * galaxyId — id текущей галактики (для load — загрузить galaxy.json).
 */
class GalaxySaveSection(
    private val engine: GalaxyEngineAPI,
    private val currentGalaxyId: () -> String?
) : SaveSection {

    override val sectionId: String = "galaxy"
    override val sectionVersion: Int = 1

    override fun serialize(): Any {
        val galaxyId = currentGalaxyId()
        val state: GalaxyState? = if (galaxyId != null) {
            when (val r = runBlocking { engine.current() }) {
                is Result.Success -> r.value
                is Result.Failure -> null
            }
        } else null

        return GalaxySectionData(galaxyId = galaxyId, state = state)
    }
}

data class GalaxySectionData(
    val galaxyId: String?,
    val state: GalaxyState?
)
