package org.oncraft.net.prediction.demo

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PredictionSimulationDemoTest {

    @Test
    fun `headless host and predicting client track within tolerance`() {
        val report = PredictionSimulationDemo().run()

        assertTrue(report.passed, report.toText())
        assertTrue(report.snapshotsProduced > 0)
        assertTrue(report.snapshotsDelivered > 0)
        assertTrue(report.snapshotsDropped > 0)
        assertTrue(report.reconciliations > 0)
        assertTrue(report.stats.corrections > 0)
        assertTrue(report.stats.totalReplayCount > 0)
        assertTrue(report.stats.historySize in 0..120)
        assertTrue(report.maxLivePositionError <= 3.0, report.toText())
        assertTrue(report.maxReconcilePositionError <= 3.0, report.toText())
        assertTrue(report.finalLivePositionError <= 0.05, report.toText())
        assertTrue(report.finalReconcilePositionError <= 0.05, report.toText())
    }

    @Test
    fun `same script produces identical reports`() {
        val first = PredictionSimulationDemo().run().toText()
        val second = PredictionSimulationDemo().run().toText()
        assertEquals(first, second)
    }

    @Test
    fun `zero delay and no loss also pass`() {
        val report = PredictionSimulationDemo(
            PredictionSimulationConfig(
                ticks = 120,
                inputDelayTicks = 0,
                snapshotDelayTicks = 0,
                dropEveryNthSnapshot = 0,
                warmupTicks = 20,
                positionTolerance = 1e-4,
            ),
        ).run()
        assertTrue(report.passed, report.toText())
        assertEquals(0, report.snapshotsDropped)
        assertTrue(report.maxReconcilePositionError < 1e-4, report.toText())
    }
}
