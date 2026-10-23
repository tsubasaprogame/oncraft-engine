package org.oncraft.tick.model

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

/**
 * Tests for ScheduledTask interface via DefaultScheduledTask implementation.
 */
class ScheduledTaskTest {

    private fun task(
        id: String = "test",
        priority: Int = 100,
        intervalTicks: Int = 10,
        enabled: Boolean = true,
        isActive: Boolean = true,
    ) = DefaultScheduledTask(
        id = id,
        priority = priority,
        intervalTicks = intervalTicks,
        enabled = enabled,
        isActive = isActive,
    )

    @Test
    fun `first run always triggers`() {
        val task = task()
        assertTrue(task.shouldRun(0, -1))
    }

    @Test
    fun `respects interval — not running too early`() {
        val task = task(intervalTicks = 10)
        assertFalse(task.shouldRun(5, 0))
        assertFalse(task.shouldRun(9, 0))
    }

    @Test
    fun `respects interval — running at exact interval`() {
        val task = task(intervalTicks = 10)
        assertTrue(task.shouldRun(10, 0))
    }

    @Test
    fun `disabled task never runs`() {
        val task = task(enabled = false)
        assertFalse(task.shouldRun(0, -1))
        assertFalse(task.shouldRun(100, -1))
    }

    @Test
    fun `inactive task never runs`() {
        val task = task(isActive = false)
        assertFalse(task.shouldRun(0, -1))
        assertFalse(task.shouldRun(100, -1))
    }

    @Test
    fun `enabled + active runs on interval`() {
        val task = task(enabled = true, isActive = true, intervalTicks = 5)
        assertFalse(task.shouldRun(3, 0))
        assertTrue(task.shouldRun(5, 0))
        assertTrue(task.shouldRun(10, 0))
    }

    @Test
    fun `blank id throws`() {
        assertThrows(IllegalArgumentException::class.java) {
            DefaultScheduledTask(id = "", priority = 10, intervalTicks = 1)
        }
    }

    @Test
    fun `zero interval throws`() {
        assertThrows(IllegalArgumentException::class.java) {
            DefaultScheduledTask(id = "test", priority = 10, intervalTicks = 0)
        }
    }

    @Test
    fun `negative interval throws`() {
        assertThrows(IllegalArgumentException::class.java) {
            DefaultScheduledTask(id = "test", priority = 10, intervalTicks = -1)
        }
    }

    @Test
    fun `onTick default is no-op`() {
        val task = task()
        val originalState = "original"
        val result = task.onTick(0, originalState)
        assertSame(originalState, result)
    }

    @Test
    fun `custom onTick transforms state`() {
        val task = object : ScheduledTask {
            override val id = "transform"
            override val priority = 50
            override val intervalTicks = 1
            override val enabled = true
            override val isActive = true

            override fun onTick(tick: Int, state: Any): Any {
                return (state as String) + "_ticked"
            }
        }

        val result = task.onTick(0, "hello")
        assertEquals("hello_ticked", result)
    }
}
