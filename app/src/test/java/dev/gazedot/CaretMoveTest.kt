package dev.gazedot

import org.junit.Assert.*
import org.junit.Test

class CaretMoveTest {
    private fun editor(text: String, start: Int, end: Int = start) = EditorSnapshot("com.kakao.talk", 7, 101, text, start, end)

    @Test fun movesOneCharacterAndStopsAtEdges() {
        assertEquals(4, editor("안녕하세요", 5).caretMoved(-1))
        assertEquals(1, editor("안녕하세요", 0).caretMoved(1))
        assertNull(editor("안녕하세요", 0).caretMoved(-1))
        assertNull(editor("안녕하세요", 5).caretMoved(1))
        assertNull(editor("", 0).caretMoved(-1))
    }
    @Test fun selectionCollapsesToItsEdgeFirst() {
        assertEquals(1, editor("안녕하세요", 4, 1).caretMoved(-1))
        assertEquals(4, editor("안녕하세요", 1, 4).caretMoved(1))
    }
    @Test fun emojiIsNeverSplit() {
        val text = "좋아요😀!"
        assertEquals(3, editor(text, 5).caretMoved(-1))
        assertEquals(5, editor(text, 3).caretMoved(1))
    }
    @Test fun editingInTheMiddleAfterMovingKeepsTheRestOfTheSentence() {
        // 약속 시간을 4시로| → move left 2 → 약속 시간을 4|시로, then type 3 with the big keys.
        var snapshot = editor("약속 시간을 4시로", 10)
        repeat(2) { val to = snapshot.caretMoved(-1)!!; snapshot = snapshot.copy(start = to, end = to) }
        assertEquals(8, snapshot.start)
        assertEquals("약속 시간을 43시로", BigKeyInput.plan(snapshot, BigKey.Literal("3"), false)!!.plan.text)
        assertEquals("약속 시간을 4 감사합니다. 시로", snapshot.plan("감사합니다.")!!.text)
    }
    @Test fun invalidSelectionCannotMove() {
        assertNull(editor("안녕", -1).caretMoved(1))
        assertNull(editor("안녕", 1).caretMoved(0))
    }
}
