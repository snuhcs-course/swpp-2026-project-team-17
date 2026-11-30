package dev.gazedot
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.hypot

class BinocularReliabilityTest {
    private fun eye(x:Double,y:Double,noise:Double=0.0)=EyeFeatures((x-.5)*.3,(y-.5)*.2,.5,.5,.3,
        leftX=(x-.5)*.3+noise*.03,leftY=(y-.5)*.2+noise*.001,
        rightX=(x-.5)*.3+noise*.002,rightY=(y-.5)*.2+noise*.02)
    private val targets=listOf(.08,.5,.92).flatMap { x->listOf(.08,.5,.92).map { y->x to y } }
    private val anchors=targets.map { (x,y)->Anchor(eye(x,y),x,y) }
    private val training=targets.flatMap { (x,y)->List(16) { i->Anchor(eye(x,y,if(i%2==0) -1.0 else 1.0),x,y) } }
    @Test fun lessReliableEyeDoesNotDominateEitherAxisOnUnseenSamples() {
        val weighted=GazeModel.fit(anchors,training)!!;val equal=GazeModel.fit(anchors)!!
        var weightedError=0.0;var equalError=0.0
        for((x,y) in listOf(.25 to .73,.7 to .3,.5 to .5)) for(n in listOf(-.7,.7,-.4,.4)) {
            val f=eye(x,y,n);val w=weighted.predictBase(f)!!;val e=equal.predictBase(f)!!
            weightedError+=hypot(w.first-x,w.second-y);equalError+=hypot(e.first-x,e.second-y)
        }
        assertTrue("weighted=$weightedError equal=$equalError",weightedError<equalError*.25)
    }
    @Test fun weightingDoesNotCompressEdgesOrLearnFromLiveFixations() {
        val m=GazeModel.fit(anchors,training)!!
        val baseline=m.predictBase(eye(.5,.5))!!
        for((x,y) in listOf(.01 to .01,.99 to .99,.01 to .99,.99 to .01)) {
            val p=m.predictBase(eye(x,y))!!
            assertEquals(x,p.first,.01);assertEquals(y,p.second,.01)
        }
        assertEquals(baseline,m.predictBase(eye(.5,.5)))
        assertEquals(m.predictBase(eye(.5,.5,1.0)),m.withScreenCorrection(0.0,0.0)!!.predictBase(eye(.5,.5,1.0)))
    }
    @Test fun evenSampleMedianDoesNotAlwaysChoosePositiveSideOfNoise() {
        val values=List(16) { eye(.5,.5,if(it%2==0) -1.0 else 1.0) }
        val m=medianFeatures(values)
        assertEquals(0.0,m.leftX,1e-12);assertEquals(0.0,m.rightY,1e-12)
    }
    @Test fun emptyCalibrationReturnsNoModelInsteadOfThrowing() { assertNull(GazeModel.fit(emptyList())) }
}
