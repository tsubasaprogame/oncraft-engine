package org.oncraft.event.engine

import org.oncraft.event.model.QuestStartedEvent
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class LoggingEventListenerTest {

    @Test
    fun `writer is called with event info`() {
        var lastMessage = ""
        val loggingListener = LoggingEventListener(
            writer = { lastMessage = it },
            prefix = "[test]"
        )

        loggingListener.onEvent(QuestStartedEvent("e1", 1000L, "q1", "Title"))

        assertEquals("[test] QuestStartedEvent: QuestStartedEvent(eventId=e1, timestampMs=1000, questId=q1, title=Title)", lastMessage)
    }
}
