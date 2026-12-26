package com.sal7one.hearth.bench

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class TemperatureTest {
    @Test fun severeHeatCancelsTheInFlightWorker() = runBlocking {
        var released = false
        val failure = runCatching {
            withTimeout(5000) {
                monitorTemperature({ 3 }, 1) {
                    try {
                        awaitCancellation()
                    } finally {
                        released = true
                    }
                }
            }
        }.exceptionOrNull()
        assertTrue(failure is IllegalStateException && failure.message.orEmpty().contains("too warm"))
        assertTrue(released)
    }

    @Test fun moderateHeatPreservesTheMeasurement() = runBlocking {
        val sampled = CompletableDeferred<Unit>()
        val result = withTimeout(5000) {
            monitorTemperature({ sampled.complete(Unit); 2 }, 1) {
                sampled.await()
                17
            }
        }
        assertEquals(17, result)
    }
}
