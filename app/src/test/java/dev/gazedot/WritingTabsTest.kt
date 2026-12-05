package dev.gazedot

import org.junit.Assert.*
import org.junit.Test

class WritingTabsTest {
    @Test fun emptyEditorOpensOnSavedSentencesAndTextOpensOnPredictions() {
        assertTrue(WritingTabs.opensOnPhrases(""))
        assertFalse(WritingTabs.opensOnPhrases("약속"))
    }
    @Test fun firstLetterSwitchesToPredictionsAndClearingSwitchesBack() {
        assertEquals(false, WritingTabs.follow("", "ㅇ", phrasesSelected = true))
        assertEquals(true, WritingTabs.follow("안녕", "", phrasesSelected = false))
    }
    @Test fun otherwiseTheUsersTabChoiceStays() {
        // Still typing: a manually opened 자주 쓰는 문장 tab is kept.
        assertNull(WritingTabs.follow("안", "안녕", phrasesSelected = true))
        assertNull(WritingTabs.follow("안", "안녕", phrasesSelected = false))
        // Already on the right tab.
        assertNull(WritingTabs.follow("", "ㅇ", phrasesSelected = false))
        assertNull(WritingTabs.follow("", "", phrasesSelected = true))
    }
    @Test fun thankYouNeedsNoScrolling() {
        assertEquals("감사합니다.", WritingPhrases.defaults.first())
        // Selecting it into an empty editor gives exactly the sentence, ready to send.
        assertEquals("감사합니다.", EditorSnapshot("com.kakao.talk", 1, 1, "", 0, 0).plan("감사합니다.")!!.text)
    }
}
