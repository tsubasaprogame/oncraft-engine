package org.oncraft.behavior

import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

internal class ProbeNode(
    id: String,
    private val script: (tick: Int) -> BehaviorStatus,
) : BaseNode(id) {
    var ticks: Int = 0
        private set

    var resets: Int = 0
        private set

    override fun doTick(context: BehaviorContext): BehaviorStatus {
        ticks += 1
        return script(ticks)
    }

    override fun reset() {
        resets += 1
    }
}

internal fun assertBehaviorError(
    code: BehaviorErrorCode,
    block: () -> Unit,
) {
    val error = assertFailsWith<BehaviorException>(block = block)
    assertEquals(code, error.code)
}
