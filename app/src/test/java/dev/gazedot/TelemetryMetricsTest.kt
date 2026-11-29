package dev.gazedot
import org.junit.Assert.*
import org.junit.Test

class TelemetryMetricsTest {
    @Test fun oneAttemptIsCountedOnceNotOncePerCallback() {
        val events=listOf("requested","completed").flatMap { result ->
            TelemetryMetrics.derive("control_result",mapOf("action" to "click","result" to result,"duration_ms" to 84L))
        }
        assertEquals(1,events.count { it.first=="feature_usage" })
        assertEquals(1,events.count { it.first=="response_time" })
        assertEquals(84L,events.last().second["duration_ms"])
    }
    @Test fun blockedAttemptsAreNotCompletedFeatureUses() {
        assertTrue(TelemetryMetrics.derive("control_result",mapOf("action" to "scroll","result" to "blocked")).isEmpty())
    }
    @Test fun cancellationIsTimedAndNotReportedAsSuccess() {
        val events=TelemetryMetrics.derive("control_result",mapOf("action" to "scroll","result" to "cancelled","duration_ms" to 120L))
        assertEquals("cancelled",events.single().second["result"])
    }
    @Test fun textAndVoiceAreCountedWithoutTheirContents() {
        for(name in listOf("text_entry_open","text_write_requested","prediction_requested","voice_start","calibration_start","tracking_start")) {
            val event=TelemetryMetrics.derive(name,mapOf("text" to "PRIVATE MESSAGE")).single()
            assertEquals("feature_usage",event.first)
            assertFalse(event.second.toString().contains("PRIVATE"))
        }
    }
}
