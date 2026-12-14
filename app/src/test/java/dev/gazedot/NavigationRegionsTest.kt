package dev.gazedot

import org.junit.Assert.*
import org.junit.Test

class NavigationRegionsTest {
    private val bottomScrollBand = BottomScrollBand.forDisplay(2400, 144, 3f)
    private val regions = NavigationRegions(1080, 2400, 144, true, bottomScrollBand)

    @Test fun navigationButtonsKeepTheirThreeTargetsOutsideTheScrollBand() {
        assertEquals(0, regions.target(0.0,2400.0)!!.column)
        assertEquals(0, regions.target(359.0,2300.0)!!.column)
        assertEquals(1, regions.target(360.0,2300.0)!!.column)
        assertEquals(2, regions.target(720.0,2300.0)!!.column)
        assertEquals(2, regions.target(1080.0,2400.0)!!.column)
        assertEquals(180f, regions.target(0.0,2400.0)!!.x)
        assertEquals(2328f, regions.target(0.0,2400.0)!!.y)
    }
    @Test fun gapBelowScrollBandSharesStableNavigationTargets() {
        for (x in listOf(100.0,540.0,950.0)) {
            assertEquals(regions.target(x,2300.0)!!.key,regions.target(x,2240.0)!!.key)
            assertNull(regions.target(x,bottomScrollBand.endFraction*2400))
        }
        val engine=InteractionEngine(useBars=true)
        engine.setBottomScrollBand(bottomScrollBand)
        val clicks=mutableListOf<EyeAction>()
        for (i in 0..40) {
            val y=if(i%2==0) 2240.0 else 2300.0
            clicks+=engine.update(1000L+i*50,EyeState.OPEN,.5 to y/2400,
                targetKey=regions.target(540.0,y)!!.key)
        }
        assertEquals(1, clicks.filterIsInstance<EyeAction.Click>().size)
        assertFalse(clicks.any { it is EyeAction.Scroll })
    }
    @Test fun applicationAndScrollBarAndGestureModeAreNotCaptured() {
        assertEquals(1, regions.target(540.0, 2375.0)!!.column)
        assertEquals(1, regions.target(540.0, 2376.0)!!.column)
        assertNull(regions.target(540.0, bottomScrollBand.centerPx.toDouble()))
        assertEquals(1, regions.target(540.0,2255.0)!!.column)
        assertNull(regions.target(Double.NaN,2400.0))
        assertNull(NavigationRegions(1080, 2400, 144, false, bottomScrollBand).target(540.0,2390.0))
        assertNull(NavigationRegions(1080, 2400, 0, true, bottomScrollBand).target(540.0,2390.0))
    }
    @Test fun restoredScrollBandIsAboveNavigationAndStillScrolls() {
        assertEquals(2088.0/2400,bottomScrollBand.startFraction,1e-9)
        assertEquals(2232.0/2400,bottomScrollBand.endFraction,1e-9)
        assertEquals(2160,bottomScrollBand.centerPx)
        assertTrue(bottomScrollBand.endFraction < (2400-144)/2400.0)
        val bar=EdgeScrollBar();bar.setBottomBand(bottomScrollBand)
        var result:ScrollDirection?=null
        for(i in 0..16) result=bar.update(1000L+i*50,1000L+i*50,EyeState.OPEN,.5 to .9)
        assertEquals(ScrollDirection.DOWN,result)
        bar.update(1900,1900,EyeState.OPEN,.5 to .98)
        assertFalse(bar.ownsInput)
    }
    @Test fun movementWithinCellCompletesDwellWithoutRepeatedClicks() {
        val engine=InteractionEngine(useBars=true)
        engine.setBottomScrollBand(BottomScrollBand.forDisplay(2400,144,3f))
        val actions=mutableListOf<EyeAction>()
        for(i in 0..40) {
            val x=if(i%2==0) 25.0 else 330.0
            val y=if(i%2==0) 2270.0 else 2375.0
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

    @Test fun repeatedFramesReuseConfigurationButSettingsAndDisplayChangesRefresh() {
        val cache=NavigationRegionsCache()
        var loads=0
        var threeButtons=true
        fun frame(t:Long,w:Int=1080)=cache.get(t,w,2400) {
            loads++; NavigationRegions(w, 2400, 144, threeButtons, bottomScrollBand)
        }
        for(t in 1000L..1999L step 16) assertNotNull(frame(t).target(500.0,2350.0))
        assertEquals(1,loads)
        threeButtons=false
        assertNull(frame(2000).target(500.0,2350.0))
        assertEquals(2,loads)
        frame(2001,1200)
        assertEquals(3,loads)
        cache.clear(); frame(2002,1200)
        assertEquals(4,loads)
    }

    @Test fun systemActionsFollowObservedOrderIncludingSwappedBackAndRecents() {
        val back=1; val home=2; val recents=3
        assertEquals(listOf(back,home,recents),orderedSystemNavigation(mapOf(back to 100f,home to 500f,recents to 900f)).map { it.second })
        assertEquals(listOf(recents,home,back),orderedSystemNavigation(mapOf(back to 900f,home to 500f,recents to 100f)).map { it.second })
        assertTrue(orderedSystemNavigation(mapOf(home to 500f)).isEmpty())
        assertTrue(orderedSystemNavigation(mapOf(back to 100f,home to 100f,recents to 900f)).isEmpty())
    }
}
