package dev.gazedot

/** One key of the large gaze keyboard that covers the system keyboard while the texting panel is open. */
internal sealed class BigKey(val label: String) {
    class Jamo(val jamo: Char) : BigKey(jamo.toString())
    class Literal(val value: String) : BigKey(value)
    object Space : BigKey("띄어쓰기")
    object Backspace : BigKey("⌫ 지우기")
}

internal object BigKeyLayout {
    const val COLUMNS = 4
    // 가나다 order is easiest to scan; the most common keys (including ㅇ) are on the first rows.
    val pages: LinkedHashMap<String, List<BigKey>> = linkedMapOf(
        "자음" to "ㄱㄴㄷㄹㅁㅂㅅㅇㅈㅊㅋㅌㅍㅎㄲㄸㅃㅆㅉ".map { BigKey.Jamo(it) },
        "모음" to "ㅏㅓㅗㅜㅡㅣㅐㅔㅑㅕㅛㅠㅘㅝㅚㅟㅢㅒㅖㅙㅞ".map { BigKey.Jamo(it) },
        "숫자·기호" to listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0", ".", ",", "?", "!", "~", ":").map { BigKey.Literal(it) },
    )
}

internal data class BigKeyEdit(val plan: InsertionPlan, val composing: Boolean)

internal object BigKeyInput {
    /**
     * Edit at the caret of the real editor. [composing] is true only while the caret is still right after
     * text this keyboard just composed; otherwise a new syllable starts and earlier text is never merged.
     * Text after the caret is always kept as it is.
     */
    fun plan(snapshot: EditorSnapshot, key: BigKey, composing: Boolean): BigKeyEdit? {
        if (!snapshot.validSelection) return null
        val at = maxOf(snapshot.start, snapshot.end)
        val before = snapshot.text.take(at)
        val after = snapshot.text.drop(at)
        val composer = KoreanComposer()
        val (updated, keepComposing) = when (key) {
            is BigKey.Jamo -> {
                if (composing) { composer.setText(before); composer.add(key.jamo); composer.text to true }
                else { composer.add(key.jamo); before + composer.text to true }
            }
            is BigKey.Literal -> before + key.value to false
            BigKey.Space -> "$before " to false
            BigKey.Backspace -> {
                if (before.isEmpty()) return null
                if (composing) { composer.setText(before); composer.backspace(); composer.text to true }
                else before.dropLast(Character.charCount(Character.codePointBefore(before, before.length))) to false
            }
        }
        if (updated == before) return null
        return BigKeyEdit(InsertionPlan(snapshot, updated + after, updated.length), keepComposing)
    }
}
