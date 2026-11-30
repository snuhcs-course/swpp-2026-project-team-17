package dev.gazedot

import org.junit.Assert.*
import org.junit.Test

class NavigationRegionsTest {
    private val regions = NavigationRegions(1080,2400,144,true)
    @Test fun bottomIncludingLastPixelIsDividedIntoThreeNonOverlappingTargets() {
        assertEquals(0, regions.target(0.0,2400.0)!!.column)
        assertEquals(0, regions.target(359.0,2300.0)!!.column)
        assertEquals(1, regions.target(360.0,2300.0)!!.column)
        assertEquals(2, regions.target(720.0,2300.0)!!.column)
        assertEquals(2, regions.target(1080.0,2400.0)!!.column)
        assertEquals(180f, regions.target(0.0,2400.0)!!.x)
        assertEquals(2328f, regions.target(0.0,2400.0)!!.y)
    }
    @Test fun applicationAndScrollBarAndGestureModeAreNotCaptured() {
        val bar = BottomScrollBand.forDisplay(2400,144,3f)
        assertNull(regions.target(540.0,bar.centerPx.toDouble()))
        assertNull(regions.target(540.0,2255.0))
        assertNull(regions.target(Double.NaN,2400.0))
        assertNull(NavigationRegions(1080,2400,144,false).target(540.0,2390.0))
        assertNull(NavigationRegions(1080,2400,0,true).target(540.0,2390.0))
    }
    @Test fun movementWithinCellCompletesDwellWithoutRepeatedClicks() {
        val engine=InteractionEngine(useBars=true)
        engine.setBottomScrollBand(BottomScrollBand.forDisplay(2400,144,3f))
        val actions=mutableListOf<EyeAction>()
        for(i in 0..40) {
            val x=if(i%2==0) 25.0 else 330.0
            val y=if(i%2==0) 2270.0 else 2400.0
            val target=regions.target(x,y)!!
            actions+=engine.update(1000L+i*50,EyeState.OPEN,x/1080 to y/2400,targetKey=target.key)
        }
        assertEquals(1,actions.filterIsInstance<EyeAction.Click>().size)
        assertFalse(actions.any { it is EyeAction.Scroll })
    }
    @Test fun crossingIntoAnotherCellRequiresFullNewDwell() {
        val engine=InteractionEngine(useBars=true)
        engine.setBottomScrollBand(BottomScrollBand.forDisplay(2400,144,3f))
        fun frame(t:Long,x:Double)=engine.update(t,EyeState.OPEN,x/1080 to .98,
            targetKey=regions.target(x,2352.0)!!.key)
        for(i in 0..15) assertFalse(frame(1000L+i*50,100.0).any { it is EyeAction.Click })
        assertEquals(0f,engine.update(1800,EyeState.OPEN,.5 to .98,targetKey="system-navigation:1").let { engine.progress })
        for(i in 1..19) assertFalse(frame(1800L+i*50,540.0).any { it is EyeAction.Click })
        assertTrue(frame(2800,540.0).any { it is EyeAction.Click })
    }
}
