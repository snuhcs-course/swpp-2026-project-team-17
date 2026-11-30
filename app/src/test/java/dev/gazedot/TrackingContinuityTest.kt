package dev.gazedot

import org.junit.Assert.*
import org.junit.Test

class TrackingContinuityTest {
    private fun eye(x: Double) = EyeFeatures(x, 0.0, .5, .5, .3)
    private fun model() = GazeModel.fit(listOf(-.05, 0.0, .05).flatMap { x ->
        listOf(-.04, 0.0, .04).map { y -> Anchor(EyeFeatures(x, y, .5, .5, .3), .5+x*6, .5+y*7) }
    })!!
    private fun open(x: Double) = EyeObservation(EyeState.OPEN, eye(x), .2, .2)
    private val lost = EyeObservation(EyeState.LOST, null, 0.0, 0.0)

    @Test fun briefLossHoldsDisplayButNeverClicksAndRecoveryDoesNotSnap() {
        val p=GazePipeline(); val m=model()
        val before=p.process(1000,1000,open(0.0),m,true).point!!
        val missing=p.process(1100,1100,lost,m,true)
        assertEquals(before,missing.point)
        assertEquals(TrackingQuality.LOST,missing.quality)
        assertNull(missing.calibrationFeatures(1100,0))
        assertFalse(missing.actions.any { it is EyeAction.Click || it is EyeAction.Scroll })
        val back=p.process(1200,1200,open(.05),m,true)
        assertTrue(back.point!!.first > before.first)
        assertTrue(back.point.first < back.rawPoint!!.first)
        assertEquals(TrackingQuality.UNCERTAIN,back.quality)
    }

    @Test fun sustainedLossHidesPointerAndEventuallyDiscardsHistory() {
        val p=GazePipeline(); val m=model()
        p.process(1000,1000,open(0.0),m,true)
        for(t in 1300L..2500L step 100) assertNull(p.process(t,t,lost,m,true).point)
        val back=p.process(2600,2600,open(.05),m,true)
        assertEquals(back.rawPoint!!.first,back.point!!.first,1e-6)
        assertEquals(0f,back.dwellProgress)
    }

    @Test fun staleAndDuplicateFramesDoNotResetGoodFilterOrAuthorizeActions() {
        val p=GazePipeline(); val m=model()
        p.process(1000,1000,open(0.0),m,true)
        for((t,now) in listOf(1000L to 1100L, 1050L to 1551L)) {
            val s=p.process(t,now,open(.05),m,true)
            assertNull(s.point)
            assertEquals(TrackingQuality.STALE,s.quality)
            assertFalse(s.actions.any { it is EyeAction.Click || it is EyeAction.Scroll })
        }
        val back=p.process(1600,1600,open(.05),m,true)
        assertTrue(back.point!!.first < back.rawPoint!!.first)
        assertEquals(TrackingQuality.UNCERTAIN,back.quality)
    }

    @Test fun changingModelStillClearsHistoryImmediately() {
        val p=GazePipeline()
        p.process(1000,1000,open(0.0),model(),false)
        val next=p.process(1100,1100,open(.05),model(),false)
        assertEquals(next.rawPoint!!.first,next.point!!.first,1e-6)
    }

    @Test fun repeatedUncertainFramesDoNotStarveValidOpenObservations() {
        val p=GazePipeline(); val m=model()
        p.process(1000,1000,open(0.0),m,true)
        var accepted=0
        for(i in 1..30) {
            val t=1000L+i*50
            val uncertain=i%3==1
            val observation=if(uncertain) EyeObservation(EyeState.UNCERTAIN,null,.13,.13) else open(.05)
            val s=p.process(t,t,observation,m,true)
            if(uncertain) {
                assertNull(s.features)
                assertFalse(s.actions.any { it is EyeAction.Click || it is EyeAction.Scroll })
            } else {
                assertNotNull("valid open frame must not enter false blink settling",s.rawPoint)
                assertNotNull(s.features)
                accepted++
            }
        }
        assertEquals(20,accepted)
        val end=p.process(2550,2550,open(.05),m,false)
        assertEquals(end.rawPoint!!.first,end.point!!.first,.005)
    }

    @Test fun realClosureStillRejectsReopeningArtifactsFor150ms() {
        val p=GazePipeline(); val m=model()
        p.process(1000,1000,open(0.0),m,false)
        p.process(1050,1050,EyeObservation(EyeState.CLOSED,null,.05,.05),m,false)
        assertNull(p.process(1100,1100,open(.05),m,false).rawPoint)
        assertNull(p.process(1200,1200,open(.05),m,false).rawPoint)
        assertNotNull(p.process(1250,1250,open(.05),m,false).rawPoint)
    }
}
