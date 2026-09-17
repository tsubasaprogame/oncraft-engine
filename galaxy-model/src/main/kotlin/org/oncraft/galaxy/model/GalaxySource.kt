package org.oncraft.galaxy.model

import org.oncraft.core.errors.Result

interface GalaxySource {
    val id: String
    suspend fun load(): Result<Galaxy>
}
