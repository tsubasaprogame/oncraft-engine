package org.oncraft.ui.desktop.quest

import org.oncraft.event.model.EventFactory
import org.oncraft.session.api.quest.QuestCommand
import org.oncraft.session.api.quest.QuestOutcome
import org.oncraft.session.api.quest.QuestSession

internal suspend fun QuestSession.dispatchAtCurrentRevision(
    activityId: String,
    command: (commandId: String, activityId: String, expectedRevision: Long) -> QuestCommand,
): QuestOutcome {
    val expectedRevision = snapshot(activityId).revision
    return dispatch(command(EventFactory.nextId(), activityId, expectedRevision))
}
