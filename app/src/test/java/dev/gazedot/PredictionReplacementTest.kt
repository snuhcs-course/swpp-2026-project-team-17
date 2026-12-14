package dev.gazedot
import org.junit.Assert.*
import org.junit.Test
class PredictionReplacementTest {
    @Test fun initialsProduceWholeDraftReplacementWithoutAppending() {
        val input=PredictionInput(1,"ㄷㅇ")
        val items=input.candidates(emptyList(),"",listOf("도와주세요", "다음에 연락드릴게요", "감사합니다"))
        assertEquals(2,items.size)
        val snapshot=EditorSnapshot("app",1,2,"ㄷㅇ",2,2)
        assertEquals("도와주세요",snapshot.candidatePlan(items[0])!!.text)
        assertEquals(0,items[0].start)
    }
    @Test fun contextAndTypedPrefixCannotDisappear() {
        val input=PredictionInput(3,"지금 ㄷㅇ")
        val items=input.candidates(emptyList(),"",listOf("지금 도와주세요", "도와주세요", "지금 감사합니다"))
        assertEquals(1,items.size)
        assertEquals("지금 도와주세요",items[0].replacement)
        assertNull(EditorSnapshot("app",1,2,"다른 내용",5,5).candidatePlan(items[0]))
    }
    @Test fun englishAndCompleteSentencesAreReplaced() {
        val input=PredictionInput(1,"hello")
        val item=input.candidates(emptyList(),"",listOf("hello there")).single()
        assertEquals("hello there",EditorSnapshot("app",1,2,"hello",5,5).candidatePlan(item)!!.text)
    }
    @Test fun emptyDuplicateAndControlTextAreNotOffered() {
        assertEquals(1,PredictionInput(1,"ㄷ").candidates(emptyList(),"",listOf("", "ㄷ", "도와주세요", "도와주세요", "도\n와")).size)
    }
    @Test fun navigationInsetFallbackOnlyAppliesToExplicitButtons() {
        assertEquals(144,navigationBottomInset(0,144,0))
        assertEquals(24,navigationBottomInset(24,144,2))
        assertEquals(0,navigationBottomInset(0,144,2))
        assertEquals(0,navigationBottomInset(0,144,null))
        val band=BottomScrollBand.forDisplay(2400,navigationBottomInset(0,144,0),3f)
        assertFalse(band.contains(.5,.98))
        assertEquals(1,NavigationRegions(1080,2400,144,true,band).target(540.0,2352.0)!!.column)
    }
}
