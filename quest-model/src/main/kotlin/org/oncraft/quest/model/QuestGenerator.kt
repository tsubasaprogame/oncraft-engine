package org.oncraft.quest.model

import org.oncraft.core.errors.Result

interface QuestGenerator {
    val id: String
    suspend fun generate(prompt: String): Result<Quest>
}
