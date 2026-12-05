package dev.gazedot

import org.junit.Assert.*
import org.junit.Test

/** The three insertion paths (word candidate, continuation, saved sentence) reproduced separately. */
class WritingSpacingTest {
    private fun editor(text: String, at: Int = text.length) = EditorSnapshot("com.kakao.talk", 7, 101, text, at, at)
    private fun continuationResult(text: String, continuation: String) =
        editor(text).candidatePlan(PredictionInput(1, text).candidates(emptyList(), continuation).single())!!.text
    private fun wordResult(text: String, word: String) =
        editor(text).candidatePlan(PredictionInput(1, text).candidates(listOf(word), "").single())!!.text

    // 단어 후보
    @Test fun wordCandidateKeepsOneTrailingSpaceAndNoDoubleSpace() {
        assertEquals("오늘 안녕 ", wordResult("오늘 안ㄴ", "안녕"))
        assertEquals("오늘 안녕 ", wordResult("오늘 ", "안녕"))
    }
    @Test fun wordCandidateAfterFinishedSentenceStartsWithSpace() {
        assertEquals("안녕하세요. 오늘 ", wordResult("안녕하세요.", "오늘"))
        assertEquals("안녕하세요. 감사합니다 ", wordResult("안녕하세요.ㄱ", "감사합니다"))
    }
    @Test fun wordCandidateAttachesToNumber() {
        assertEquals("약속 시간을 4시로 ", wordResult("약속 시간을 4", "4시로"))
    }

    // 이어쓰기
    @Test fun continuationExtendingCurrentWordOrNumberStaysAttached() {
        assertEquals("안녕하세요", continuationResult("안녕", "하세요"))
        assertEquals("약속 시간을 4시로 바꿔도 될까요?", continuationResult("약속 시간을 4", "시로 바꿔도 될까요?"))
        // Even if the server adds a space, a counter after a number is not split.
        assertEquals("약속 시간을 4시로 바꿔도 될까요?", continuationResult("약속 시간을 4", " 시로 바꿔도 될까요?"))
    }
    @Test fun continuationAfterSentenceKeepsNeededSpace() {
        assertEquals("안녕하세요. 오늘 만날 수 있을까요?", continuationResult("안녕하세요.", "오늘 만날 수 있을까요?"))
        assertEquals("안녕하세요 오늘 만날 수 있을까요?", continuationResult("안녕하세요", " 오늘 만날 수 있을까요?"))
        assertEquals("안녕하세요!", continuationResult("안녕하세요", "!"))
    }
    @Test fun continuationNeverDoublesSpaces() {
        assertEquals("안녕하세요 오늘", continuationResult("안녕하세요 ", " 오늘"))
        assertEquals("안녕하세요 오늘", continuationResult("안녕하세요 ", "오늘"))
        assertEquals("안녕하세요. 오늘", continuationResult("안녕하세요.", "  오늘"))
    }
    @Test fun numbersWithPunctuationAreNotSplit() {
        assertEquals("1.5시간", continuationResult("1.", "5시간"))
        assertEquals("3,000원", continuationResult("3,", "000원"))
    }

    // 저장 문장
    @Test fun savedSentenceIsSeparatedFromPreviousSentence() {
        assertEquals("안녕하세요. 감사합니다.", editor("안녕하세요.").plan("감사합니다.")!!.text)
        assertEquals("안녕하세요 감사합니다.", editor("안녕하세요").plan("감사합니다.")!!.text)
        assertEquals("안녕하세요 감사합니다.", editor("안녕하세요 ").plan("감사합니다.")!!.text)
        assertEquals("감사합니다.", editor("").plan("감사합니다.")!!.text)
    }
    @Test fun savedSentenceInMiddleKeepsExistingTextAndCaretAfterSentence() {
        val plan = editor("안녕하세요.내일 봬요.", 6).plan("감사합니다.")!!
        assertEquals("안녕하세요. 감사합니다. 내일 봬요.", plan.text)
        assertEquals("안녕하세요. 감사합니다.".length, plan.caret)
        assertNull(editor("안녕").plan("  "))
    }
    @Test fun consecutiveSavedSentencesKeepSingleSpaces() {
        var snapshot = editor("")
        listOf("안녕하세요.", "감사합니다.").forEach { phrase ->
            val plan = snapshot.plan(phrase)!!
            snapshot = snapshot.copy(text = plan.text, start = plan.caret, end = plan.caret)
        }
        assertEquals("안녕하세요. 감사합니다.", snapshot.text)
    }
}
