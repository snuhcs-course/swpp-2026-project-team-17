package dev.gazedot

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.hypot

class ValidatedMappingTest {
    private val targets=listOf(.5 to .5,.08 to .5,.92 to .5,.5 to .08,.5 to .92,.08 to .08,.92 to .08,.92 to .92,.08 to .92)
    private fun features(x:Double,y:Double,curved:Boolean):EyeFeatures {
        val fy=(y-.5)/2
        val fx=(x-.5)/(2+if(curved) 2*fy else 0.0)
        return EyeFeatures(fx,fy,.5,.5,.3)
    }
    private fun groups(trainCurved:Boolean,validationCurved:Boolean)=targets.map { (x,y) ->
        CalibrationFixation(List(24) { i -> features(x,y,if(i<16) trainCurved else validationCurved) },x,y)
    }
    @Test fun crossAxisDistortionIsCorrectedOnlyAfterUnfittedFramesImprove() {
        val groups=groups(true,true)
        val result=ScreenCalibration.fit(groups)
        assertNotNull(result.model)
        assertTrue(result.report.contains("곡선"))
        val affine=GazeModel.fit(groups.map { Anchor(medianFeatures(it.samples.take(16)),it.x,it.y) })!!
        for((x,y) in listOf(.0 to .0,1.0 to 1.0,0.0 to 1.0,1.0 to .0,.3 to .7,.7 to .3)) {
            val f=features(x,y,true)
            val p=result.model!!.predictBase(f)!!
            assertEquals(x,p.first,.015);assertEquals(y,p.second,.015)
            val old=affine.predictBase(f)!!
            assertTrue(hypot(p.first-x,p.second-y)<hypot(old.first-x,old.second-y))
        }
        val f=features(.3,.7,true)
        assertEquals(result.model!!.predictBase(f),result.model.withScreenCorrection(0.0,0.0)!!.predictBase(f))
    }
    @Test fun cleanLinearCalibrationRetainsOriginalMapping() {
        val result=ScreenCalibration.fit(groups(false,false))
        assertTrue(result.report.contains("선형"))
        for((x,y) in targets) {
            val p=result.model!!.predictBase(features(x,y,false))!!
            assertEquals(x,p.first,.01);assertEquals(y,p.second,.01)
        }
    }
    @Test fun curveThatFitsTrainingButFailsLaterSamplesIsNotSelected() {
        val result=ScreenCalibration.fit(groups(true,false))
        assertNotNull(result.model)
        assertTrue(result.report.contains("선형"))
    }
    @Test fun noDiscontinuityOrClampingAtMeasuredFeatureBoundary() {
        val model=ScreenCalibration.fit(groups(true,true)).model!!
        val left=model.predictBase(features(.92-1e-6,.5,true))!!
        val right=model.predictBase(features(.92+1e-6,.5,true))!!
        assertTrue(hypot(left.first-right.first,left.second-right.second)<.00001)
        assertTrue(model.predictBase(features(1.05,.5,true))!!.first>1.0)
    }
}
