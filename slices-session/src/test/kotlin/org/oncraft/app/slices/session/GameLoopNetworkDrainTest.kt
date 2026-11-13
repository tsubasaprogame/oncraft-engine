package org.oncraft.app.slices.session

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Test
import kotlin.test.assertTrue

/**
 * Приём сетевых действий встроен в игровой цикл.
 *
 * ## Дефект, который эти тесты держат
 *
 * `RemoteActionApplier.applyBatch` существовал и был покрыт тестами,
 * но его никто не вызывал в живом пути: метод есть, вызова нет.
 * Действия других участников доезжали до хоста и оставались в очереди.
 *
 * ## Почему `runOnce` не дренит
 *
 * `runOnce()` — шаг симуляции. Он вызывается и в тестах, и в записи
 * реплея, и должен оставаться свободным от сети. Дренаж живёт в
 * [GameLoop.loop], где есть корутинный контекст.
 */
class GameLoopNetworkDrainTest {

    private fun scope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Test
    fun `loop drains network on every turn`() = runBlocking {
        var drains = 0
        val loop = GameLoop(
            tickSource = { null },
            isPaused = { false },
            timeScale = { 1.0 },
            onTick = {},
            onNetworkDrain = { drains++ },
        )

        val job = scope().launch { loop.loop() }
        try {
            withTimeout(2_000) {
                while (drains < 3) delay(10)
            }
        } finally {
            loop.stop()
            job.cancel()
        }

        assertTrue(drains >= 3, "цикл обязан дренить сеть на каждом обороте, получено $drains")
    }

    @Test
    fun `a failing drain does not stop the loop`() = runBlocking {
        var attempts = 0
        val loop = GameLoop(
            tickSource = { null },
            isPaused = { false },
            timeScale = { 1.0 },
            onTick = {},
            onNetworkDrain = {
                attempts++
                if (attempts == 1) error("network down")
            },
        )

        val job = scope().launch { loop.loop() }
        try {
            withTimeout(2_000) {
                while (attempts < 3) delay(10)
            }
        } finally {
            loop.stop()
            job.cancel()
        }

        assertTrue(attempts >= 3, "сбой сети не должен останавливать цикл, попыток: $attempts")
    }

    @Test
    fun `drain is not called from runOnce`() {
        var drains = 0
        val loop = GameLoop(
            tickSource = { null },
            isPaused = { false },
            timeScale = { 1.0 },
            onTick = {},
            onNetworkDrain = { drains++ },
        )

        loop.runOnce()
        loop.runOnce()

        assertTrue(
            drains == 0,
            "runOnce — шаг симуляции, сеть в нём не трогается: иначе реплей начнёт зависеть от сокета",
        )
    }
}
