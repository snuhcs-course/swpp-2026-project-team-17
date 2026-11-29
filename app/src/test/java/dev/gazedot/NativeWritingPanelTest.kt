package dev.gazedot

import org.junit.Assert.*
import org.junit.Test

class NativeWritingPanelTest {
    @Test fun panelNeverCoversEditorKeyboardOrSystemTopInset() {
        for (desired in listOf(180, 400, 900)) {
            val panel = NativePanelPlacement.aboveEditor(520, 460, 28, desired, 8, 96)!!
            assertTrue(panel.top >= 36)
            assertEquals(452, panel.top + panel.height)
            assertTrue(panel.height <= desired)
        }
    }
    @Test fun hiddenKeyboardOrInsufficientSpaceDoesNotProduceOverlappingPanel() {
        assertNull(NativePanelPlacement.aboveEditor(null, 460, 28, 240, 8, 96))
        assertNull(NativePanelPlacement.aboveEditor(140, 100, 28, 240, 8, 96))
    }
    @Test fun floatingKeyboardStillKeepsPanelAboveKeyboardButUnknownEditorBoundsHideIt() {
        val panel = NativePanelPlacement.aboveEditor(350, 500, 28, 200, 8, 96)!!
        assertEquals(342, panel.top + panel.height)
        assertNull(NativePanelPlacement.aboveEditor(350, 0, 28, 200, 8, 96))
    }
    @Test fun growingComposerMovesPanelUpWithoutCoveringItsFirstLine() {
        val singleLine = NativePanelPlacement.aboveEditor(900, 820, 28, 300, 12, 120)!!
        val multiline = NativePanelPlacement.aboveEditor(900, 600, 28, 300, 12, 120)!!
        assertEquals(220, singleLine.top - multiline.top)
        assertEquals(588, multiline.top + multiline.height)
        assertNull(NativePanelPlacement.aboveEditor(900, 140, 28, 300, 12, 120))
    }
    @Test fun panelAlwaysOpensWhenSpaceAboveEditorIsTight() {
        // Plenty of room above: same as aboveEditor.
        assertEquals(NativePanelPlacement.aboveEditor(900, 820, 28, 300, 12, 120),
            NativePanelPlacement.anywhere(900, 820, 870, 28, 300, 12, 120))
        // Editor near the top (e.g. a recipient field): use the space between editor and keyboard.
        val below = NativePanelPlacement.anywhere(900, 100, 140, 28, 300, 12, 120)
        assertEquals(152, below.top); assertEquals(300, below.height)
        // Both gaps small: shrink into the larger one without covering editor or keyboard.
        val shrunk = NativePanelPlacement.anywhere(400, 120, 320, 28, 300, 12, 120)
        assertEquals(68, shrunk.height); assertEquals(108, shrunk.top + shrunk.height)
        // No gap at all: still opens below the status bar and above the keyboard.
        val forced = NativePanelPlacement.anywhere(400, 40, 395, 28, 300, 12, 120)
        assertEquals(40, forced.top); assertTrue(forced.top + forced.height <= 388)
    }
    @Test fun wordCandidateReplacesOnlyTheUnfinishedLastWord() {
        val editor = EditorSnapshot("com.samsung.android.messaging", 1, 99, "오늘 안ㄴ", 5, 5)
        val candidate = PredictionInput(8, editor.text).candidates(listOf("안녕"), "").single()
        val plan = editor.candidatePlan(candidate)!!
        assertEquals("오늘 안녕 ", plan.text)
        assertEquals(plan.text.length, plan.caret)
        assertNull(editor.copy(text = "오늘 다른", start = 5, end = 5).candidatePlan(candidate))
        assertNull(editor.copy(start = 1, end = 1).candidatePlan(candidate))
    }
    @Test fun continuationAppendsWithoutReplacingPreviousText() {
        val editor = EditorSnapshot("com.samsung.android.messaging", 1, 99, "안녕", 2, 2)
        val candidate = PredictionInput(9, editor.text).candidates(emptyList(), "하세요").single()
        assertEquals("안녕하세요", editor.candidatePlan(candidate)!!.text)
        assertNull(editor.copy(start = 0, end = 2).candidatePlan(candidate))
    }
}
