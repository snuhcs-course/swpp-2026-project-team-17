package dev.gazedot
import org.junit.Assert.*
import org.junit.Test
class AnrSessionMatchTest {
    private val sessions = listOf(ProcessSession("old", 10, 100), ProcessSession("new", 20, 200))
    @Test fun matchesOriginalSessionBeforeNextLaunch() { assertEquals("old", AnrSessionMatch.find(sessions,10,150)) }
    @Test fun rejectsPidReusedAfterAnotherSessionStarted() { assertNull(AnrSessionMatch.find(sessions,10,250)) }
    @Test fun ignoresExitBeforeEnrollment() { assertNull(AnrSessionMatch.find(sessions,10,50)) }
    @Test fun handlesRepeatedPidInTrackedSessions() { assertEquals("new", AnrSessionMatch.find(listOf(ProcessSession("old",10,100),ProcessSession("new",10,200)),10,250)) }
    @Test fun signatureCannotBeReusedForPrediction() {
        assertNotEquals(InstallationProof.canonical("1","n","{}".toByteArray()), InstallationProof.canonical("1","n","{}".toByteArray(),"/v1/telemetry/sessions"))
    }
}
