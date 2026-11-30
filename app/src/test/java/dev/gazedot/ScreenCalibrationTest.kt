package dev.gazedot

import org.junit.Assert.*
import org.junit.Test

class ScreenCalibrationTest {
    @Test fun actualOldMappingJumpDoesNotBlockRecalibrationOrEnableClick() {
        val anchors=listOf(.08,.5,.92).flatMap { x -> listOf(.08,.5,.92).map { y ->
            Anchor(sample(0,x,y).features!!,x,y)
        } }
        val model=GazeModel.fit(anchors)!!
        val pipeline=GazePipeline()
        fun observed(x:Double)=EyeObservation(EyeState.OPEN,sample(0,x,.5).features,.22,.22)
        pipeline.process(1000,1000,observed(.08),model,false)
        val jumped=pipeline.process(1100,1100,observed(.92),model,false)
        assertEquals(TrackingQuality.UNCERTAIN,jumped.quality)
        assertNotNull(jumped.calibrationFeatures(1100,0))
        assertTrue(jumped.actions.isEmpty())
    }
    @Test fun recalibrationCollectsTheSameRawEyesRegardlessOfOldScreenMappingJumps() {
        val clean=ScreenCalibration(0);val badOldModel=ScreenCalibration(0)
        var t=0L
        repeat(9) {
            val target=clean.targets[clean.index];t+=650
            repeat(24) {
                val s=sample(t,target.first,target.second)
                clean.observe(s,t,target,"missing")
                badOldModel.observe(s.copy(quality=TrackingQuality.UNCERTAIN,rawPoint=10.0 to -10.0),t,target,"missing")
                t+=50
            }
        }
        assertEquals(9,badOldModel.completedCount)
        val baseline=clean.review!!.model!!; val refit=badOldModel.review!!.model!!
        for((x,y) in clean.targets) {
            val f=sample(0,x,y).features!!
            assertEquals(baseline.predict(f),refit.predict(f))
        }
    }
    @Test fun uncertainFramesWithoutValidEyeFeaturesAreStillExcluded() {
        val c=ScreenCalibration(0)
        c.observe(sample(650,.5,.5).copy(quality=TrackingQuality.UNCERTAIN,features=null),650,.5 to .5,"blink settling")
        c.observe(sample(700,.5,.5).copy(quality=TrackingQuality.CLOSED),700,.5 to .5,"closed")
        assertEquals(0,c.count)
    }
    @Test fun delayedFirstDrawDoesNotCollectUndisplayedTargetFrames() {
        val c=ScreenCalibration(0,requirePresentation=true);val target=.5 to .5
        c.observe(sample(2000,.5,.5),2000,target,"missing")
        assertEquals(0,c.count)
        c.targetPresented(0,2000)
        c.targetPresented(0,2500) // redraw must not restart the settle timer
        c.observe(sample(2550,.5,.5),2600,target,"missing")
        assertEquals(0,c.count)
        c.observe(sample(2600,.5,.5),2600,target,"missing")
        assertEquals(1,c.count)
    }
    @Test fun highFrameRateCannotFinishTargetInABurst() {
        val c=ScreenCalibration(0);val target=.5 to .5
        for(t in 650L..880L step 10) c.observe(sample(t,.5,.5),t,target,"missing")
        assertEquals(5,c.count);assertEquals(0,c.completedCount)
        for(t in 900L..1800L step 50) c.observe(sample(t,.5,.5),t,target,"missing")
        assertEquals(1,c.completedCount)
    }
    @Test fun nextTargetWaitsForItsOwnPresentationAndSettle() {
        val c=ScreenCalibration(0,requirePresentation=true);val target=.5 to .5
        c.targetPresented(0,0)
        for(t in 600L..1750L step 50) c.observe(sample(t,.5,.5),t,target,"missing")
        assertEquals(1,c.index)
        c.observe(sample(2500,.08,.5),2500,.08 to .5,"missing")
        assertEquals(0,c.count)
        c.targetPresented(0,2500) // stale draw notification for previous point
        c.targetPresented(1,2600)
        c.observe(sample(3150,.08,.5),3200,.08 to .5,"missing")
        assertEquals(0,c.count)
        c.observe(sample(3200,.08,.5),3200,.08 to .5,"missing")
        assertEquals(1,c.count)
    }
    @Test fun futureFrameCannotLockOutNormalCameraFrames() {
        val c=ScreenCalibration(0);val target=.5 to .5
        c.observe(sample(999999,.5,.5),650,target,"missing")
        c.observe(sample(700,.5,.5),700,target,"missing")
        assertEquals(1,c.count)
    }
    private fun sample(t:Long,x:Double,y:Double)=GazeSample(t,TrackingQuality.OUT_OF_RANGE,
        EyeFeatures((x-.5)*.3,(y-.5)*.2,.5,.5,.3,head=null),null,null,0f,emptyList())
    private fun complete(c:ScreenCalibration,start:Long=0):Long {
        var t=start
        repeat(9) {
            val target=c.targets[c.index];t+=650
            repeat(24) { c.observe(sample(t,target.first,target.second),t,target,"missing");t+=50 }
        }
        return t
    }
    @Test fun fullNinePointFlowWorksWithoutHeadPoseAndReachesAllDirections() {
        val c=ScreenCalibration(0);complete(c)
        assertEquals(9,c.completedCount)
        val result=c.review!!
        assertNotNull(result.report,result.model)
        for((x,y) in c.targets) {
            val point=result.model!!.predict(sample(0,x,y).features!!)!!
            assertEquals(x,point.first,.015);assertEquals(y,point.second,.015)
        }
        assertTrue(result.rms!!<.01)
    }
    @Test fun duplicateStaleAndBlinkFramesDoNotBecomeSamplesOrEraseShortProgress() {
        val c=ScreenCalibration(0);val target=.5 to .5
        for(t in 650L..1000L step 50) c.observe(sample(t,.5,.5),t,target,"missing")
        assertEquals(8,c.count)
        c.observe(sample(1000,.5,.5),1050,target,"missing")
        assertEquals(8,c.count)
        c.observe(GazeSample(1100,TrackingQuality.CLOSED,null,null,null,0f,emptyList()),1100,target,"blink")
        assertEquals(8,c.count)
        c.observe(sample(1200,.5,.5),1200,target,"missing")
        assertEquals(8,c.count)
        c.observe(sample(1350,.5,.5),1350,target,"missing")
        assertEquals(9,c.count)
        c.observe(sample(1400,.5,.5),2200,target,"stale")
        assertEquals(9,c.count)
        c.observe(null,3000,target,"lost")
        assertEquals(0,c.count)
    }
    @Test fun retryReplacesOnlySelectedTargetAndKeepsOtherEight() {
        val c=ScreenCalibration(0);var t=complete(c);val before=c.fixations()
        c.retry(3,t);assertNull(c.review);assertEquals(8,c.completedCount)
        val target=c.targets[3];t+=650
        repeat(24) { c.observe(sample(t,target.first,target.second),t,target,"missing");t+=50 }
        assertNotNull(c.review!!.model);assertEquals(9,c.completedCount)
        for(i in before.indices) if(i!=3) assertSame(before[i],c.fixations()[i])
        assertNotSame(before[3],c.fixations()[3])
    }
    @Test fun stationaryEyesNeverProduceAFabricatedMapping() {
        val c=ScreenCalibration(0);var t=0L
        repeat(9) {
            val target=c.targets[c.index];t+=650
            repeat(24) { c.observe(sample(t,.5,.5),t,target,"missing");t+=50 }
        }
        assertNull(c.review!!.model);assertTrue(c.review!!.report.contains("범위"))
        assertEquals(9,c.completedCount)
    }
    @Test fun aSingleOutlierDoesNotDominateTargetMedian() {
        val c=ScreenCalibration(0);var t=0L
        repeat(9) {
            val target=c.targets[c.index];t+=650
            repeat(24) { i ->
                val f=sample(t,target.first,target.second)
                c.observe(if(i==4) f.copy(features=f.features!!.copy(x=3.0,y=-3.0)) else f,t,target,"missing")
                t+=50
            }
        }
        assertNotNull(c.review!!.model);assertTrue(c.review!!.rms!!<.01)
    }
}
