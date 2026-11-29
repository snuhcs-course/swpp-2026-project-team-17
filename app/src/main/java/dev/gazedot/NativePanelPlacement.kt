package dev.gazedot

internal data class NativePanelPlacement(val top: Int, val height: Int) {
    companion object {
        fun aboveEditor(keyboardTop: Int?, editorTop: Int, topInset: Int,
            desiredHeight: Int, gap: Int, minimumHeight: Int): NativePanelPlacement? {
            if (keyboardTop == null || editorTop <= topInset || desiredHeight <= 0) return null
            val bottom = minOf(keyboardTop, editorTop) - gap
            val available = bottom - topInset - gap
            if (available < minimumHeight) return null
            val height = desiredHeight.coerceAtMost(available).coerceAtLeast(0)
            return NativePanelPlacement(bottom - height, height)
        }

        /**
         * Always returns a placement while the keyboard is up. Prefers the space above the editor,
         * then the space between the editor and the keyboard, then whichever of the two is larger
         * (shrunk to fit, the content scrolls). Only when neither has any room does it fall back to
         * the top of the screen, which may overlap the editor but never the keyboard.
         */
        fun anywhere(keyboardTop: Int, editorTop: Int, editorBottom: Int, topInset: Int,
            desiredHeight: Int, gap: Int, minimumHeight: Int): NativePanelPlacement {
            val desired = desiredHeight.coerceAtLeast(1)
            aboveEditor(keyboardTop, editorTop, topInset, desired, gap, minimumHeight)?.let { return it }
            val aboveBottom = minOf(keyboardTop, editorTop) - gap
            val above = aboveBottom - (topInset + gap)
            val belowTop = maxOf(editorBottom, topInset) + gap
            val below = keyboardTop - gap - belowTop
            if (below >= minimumHeight) return NativePanelPlacement(belowTop, desired.coerceAtMost(below))
            if (above > 0 || below > 0) {
                return if (above >= below) desired.coerceAtMost(above).let { NativePanelPlacement(aboveBottom - it, it) }
                    else NativePanelPlacement(belowTop, desired.coerceAtMost(below))
            }
            val room = (keyboardTop - gap - (topInset + gap)).coerceAtLeast(1)
            return NativePanelPlacement(topInset + gap, desired.coerceAtMost(room))
        }
    }
}
