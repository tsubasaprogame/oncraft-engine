package org.oncraft.dialogue.engine

import org.oncraft.core.errors.Result
import org.oncraft.dialogue.model.DialogueAction

/**
 * Применяет DialogueAction к игровому состоянию.
 *
 * Реализация — в :app (PlayerDialogueActionApplier).
 * :dialogue-engine НЕ знает про PlayerEngine/MissionEngine.
 *
 * Возвращает Result — чтобы можно было диагностировать (нет кредитов,
 * неизвестный templateId и т.д.).
 */
interface DialogueActionApplier {
    suspend fun apply(action: DialogueAction, tick: Long = 0L): Result<Unit>
}
