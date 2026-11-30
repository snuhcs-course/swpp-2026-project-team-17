package dev.gazedot

import org.junit.Assert.*
import org.junit.Test

class TrackingEpochsTest {
    @Test fun repeatedWindowChangesKeepInflightCoordinatesButBlockOldActions() {
        val epochs=TrackingEpochs()
        val pending=epochs.capture()
        repeat(20) { epochs.cancelActions() }
        assertTrue(epochs.acceptsFrame(pending))
        assertFalse(epochs.acceptsActions(pending))
        val fresh=epochs.capture()
        assertTrue(epochs.acceptsFrame(fresh))
        assertTrue(epochs.acceptsActions(fresh))
    }
    @Test fun cameraResetStillRejectsEveryOldResult() {
        val epochs=TrackingEpochs()
        val old=epochs.capture()
        epochs.resetTracking()
        assertFalse(epochs.acceptsFrame(old))
        assertFalse(epochs.acceptsActions(old))
        assertTrue(epochs.acceptsActions(epochs.capture()))
    }
    @Test fun navigationDuringPublicationCannotDispatchAlreadyComputedClick() {
        val epochs=TrackingEpochs()
        val result=epochs.capture()
        assertTrue(epochs.acceptsActions(result))
        epochs.cancelActions()
        assertTrue(epochs.acceptsFrame(result))
        assertFalse(epochs.acceptsActions(result))
    }
}
