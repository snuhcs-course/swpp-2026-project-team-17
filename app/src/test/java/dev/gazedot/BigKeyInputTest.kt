package dev.gazedot

import org.junit.Assert.*
import org.junit.Test

class BigKeyInputTest {
    private fun editor(text: String, at: Int = text.length) = EditorSnapshot("com.kakao.talk", 7, 101, text, at, at)

    /** Presses keys the way the panel does: composition continues only after this keyboard's own edits. */
    private fun type(start: EditorSnapshot, vararg keys: BigKey): EditorSnapshot {
        var snapshot = start
        var composing = false
        keys.forEach { key ->
            val edit = BigKeyInput.plan(snapshot, key, composing)!!
            snapshot = snapshot.copy(text = edit.plan.text, start = edit.plan.caret, end = edit.plan.caret)
            composing = edit.composing
        }
        return snapshot
    }
    private fun jamo(s: String) = s.map { BigKey.Jamo(it) }.toTypedArray()

    @Test fun hangulIsComposedIntoSyllables() {
        assertEquals("안녕하세요", type(editor(""), *jamo("ㅇㅏㄴㄴㅕㅇㅎㅏㅅㅔㅇㅛ")).text)
        assertEquals("감사합니다", type(editor(""), *jamo("ㄱㅏㅁㅅㅏㅎㅏㅂㄴㅣㄷㅏ")).text)
    }
    @Test fun numberSpaceAndCounterWorkTogether() {
        val result = type(editor("약속 시간을"), BigKey.Space, BigKey.Literal("4"), *jamo("ㅅㅣ"))
        assertEquals("약속 시간을 4시", result.text)
    }
    @Test fun doesNotMergeIntoTextTypedBefore() {
        // "감사" was already there (typed on the system keyboard or inserted); ㄱ starts a new syllable.
        assertEquals("감사ㄱ", type(editor("감사"), BigKey.Jamo('ㄱ')).text)
        // Backspace on existing text deletes a whole character, like the system keyboard.
        assertEquals("감", type(editor("감사"), BigKey.Backspace).text)
    }
    @Test fun backspaceWhileComposingRemovesOneJamo() {
        assertEquals("가", type(editor(""), *jamo("ㄱㅏㄴ"), BigKey.Backspace).text)
        assertEquals("간", type(editor(""), *jamo("ㄱㅏㄴ"), BigKey.Backspace, BigKey.Jamo('ㄴ')).text)
    }
    @Test fun typingInTheMiddleKeepsTextAfterCaret() {
        val result = type(editor("안녕 반가워요", 3), *jamo("ㅈㅣㄴ"), BigKey.Space)
        assertEquals("안녕 진 반가워요", result.text)
        assertEquals(5, result.start)
    }
    @Test fun nothingToDeleteOrInvalidSelectionIsRejected() {
        assertNull(BigKeyInput.plan(editor(""), BigKey.Backspace, false))
        assertNull(BigKeyInput.plan(editor("가", 5), BigKey.Jamo('ㄱ'), false))
    }
    @Test fun emojiIsDeletedWhole() {
        assertEquals("좋아요", type(editor("좋아요😀"), BigKey.Backspace).text)
    }
    @Test fun everyPageHasLargeKeysAndContainsIeung() {
        assertTrue(BigKeyLayout.pages.getValue("자음").any { (it as BigKey.Jamo).jamo == 'ㅇ' })
        assertEquals(19, BigKeyLayout.pages.getValue("자음").size)
        assertEquals(21, BigKeyLayout.pages.getValue("모음").size)
        assertTrue(BigKeyLayout.COLUMNS <= 4)
    }
}
