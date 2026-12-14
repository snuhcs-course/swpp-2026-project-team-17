package dev.gazedot

internal object WritingPhrases {
    // Stable, row-major order; the most common replies come first so they need no scrolling.
    val defaults = listOf("감사합니다.", "네, 알겠습니다.", "도와주세요.", "잠시만 기다려 주세요.", "아니요, 괜찮습니다.", "다음에 연락드릴게요.")
    val categories = linkedMapOf(
        "인사·연락" to listOf("안녕하세요.", "다음에 연락드릴게요.", "지금 통화하기 어렵습니다.", "잘 지내고 있어요."),
        "도움 요청" to listOf("도와주세요.", "잠시만 기다려 주세요.", "물 좀 주세요.", "이동을 도와주세요."),
        "일상 표현" to listOf("네, 알겠습니다.", "아니요, 괜찮습니다.", "감사합니다.", "잠시 쉬고 싶어요."),
    )
}

/** Which panel tab follows the editor: saved sentences while empty, predictions once text starts. */
internal object WritingTabs {
    fun opensOnPhrases(text: String) = text.isEmpty()
    /** The tab to switch to (true = 자주 쓰는 문장), or null to keep the user's current tab. */
    fun follow(before: String, after: String, phrasesSelected: Boolean): Boolean? {
        val empty = after.isEmpty()
        return if (before.isEmpty() != empty && phrasesSelected != empty) empty else null
    }
}

internal data class EditorSnapshot(
    val packageName: String, val windowId: Int, val nodeKey: Int,
    val text: String, val start: Int, val end: Int,
) {
    val validSelection get() = start in 0..text.length && end in 0..text.length
    // Empty text has exactly one insertion position, even when the editor omits selection metadata.
    fun withEmptySelectionFallback() = if (text.isEmpty()) copy(start = 0, end = 0) else this
    fun sameTarget(other: EditorSnapshot) = packageName == other.packageName && windowId == other.windowId &&
        nodeKey == other.nodeKey
    fun unchanged(other: EditorSnapshot) = sameTarget(other) && text == other.text && start == other.start && end == other.end
    /** Insert a saved sentence after the selection, adding only the spaces needed to separate it. */
    fun plan(addition: String): InsertionPlan? {
        if (!validSelection || addition.isBlank()) return null
        val at = maxOf(start, end)
        val before = text.take(at)
        val after = text.drop(at)
        val inserted = WritingSpacing.sentence(before, addition)
        val padding = if (after.isNotEmpty() && !after.first().isWhitespace() && !inserted.last().isWhitespace()) " " else ""
        return InsertionPlan(this, before + inserted + padding + after, at + inserted.length)
    }

    /**
     * Caret position after moving one character left (-1) or right (+1). A selection collapses to its
     * edge first, and surrogate pairs (emoji) are never split. Null when the caret cannot move.
     */
    fun caretMoved(direction: Int): Int? {
        if (!validSelection || direction == 0) return null
        val low = minOf(start, end)
        val high = maxOf(start, end)
        if (low != high) return if (direction < 0) low else high
        return when {
            direction < 0 && low > 0 -> low - Character.charCount(Character.codePointBefore(text, low))
            direction > 0 && low < text.length -> low + Character.charCount(Character.codePointAt(text, low))
            else -> null
        }
    }

    fun candidatePlan(candidate: WritingCandidate): InsertionPlan? {
        if (!validSelection || start != text.length || end != text.length ||
            candidate.start !in 0..text.length || candidate.end != text.length ||
            text.substring(candidate.start, candidate.end) != candidate.expected ||
            candidate.replacement.isEmpty()) return null
        val updated = text.take(candidate.start) + candidate.replacement
        return InsertionPlan(this, updated, updated.length)
    }
}

internal data class InsertionPlan(val before: EditorSnapshot, val text: String, val caret: Int) {
    fun textConfirmed(actual: EditorSnapshot) = before.sameTarget(actual) && actual.text == text
    fun confirmed(actual: EditorSnapshot) = textConfirmed(actual) && actual.start == caret && actual.end == caret
}

internal enum class CandidateKind { WORD, CONTINUATION }
internal data class WritingCandidate(
    val version: Long, val kind: CandidateKind, val start: Int, val end: Int,
    val expected: String, val replacement: String,
)

internal data class PredictionInput(val version: Long, val text: String) {
    val wordStart get() = text.indexOfLast { it.isWhitespace() || it in ".,!?。！？" } + 1
    fun candidates(words: List<String>, continuation: String, replacements: List<String> = emptyList()): List<WritingCandidate> {
        if (replacements.isNotEmpty()) return replacements.asSequence().map { it.trim() }.filter {
            it.isNotBlank() && it != text && it.length <= 2000 && it.none(Char::isISOControl) &&
                it.startsWith(text.take(wordStart)) && predictionPrefixMatches(text.substring(wordStart), it.substring(wordStart))
        }.distinct().take(6).map {
            WritingCandidate(version, CandidateKind.WORD, 0, text.length, text, it)
        }.toList()
        val current = text.substring(wordStart)
        val result = words.asSequence().map { it.trim() }.filter {
            it.isNotEmpty() && it.length <= 80 && it.none { c -> c.isWhitespace() || c.isISOControl() } &&
                it != current && predictionPrefixMatches(current,it)
        }.distinct().take(2).map {
            WritingCandidate(version, CandidateKind.WORD, wordStart, text.length, current,
                WritingSpacing.word(text.take(wordStart), it))
        }.toMutableList()
        // Continuations are append-only. The server never chooses an editable range.
        if (continuation.isNotBlank() && continuation.length <= 160 &&
            continuation.none { it.isISOControl() } && text.lastOrNull()?.let { it in 'ㄱ'..'ㅣ' } != true) {
            result += WritingCandidate(version, CandidateKind.CONTINUATION, text.length, text.length, "",
                WritingSpacing.continuation(text, continuation))
        }
        return result
    }
}

/**
 * Spacing for the three insertion paths (word candidate, continuation, saved sentence).
 * Each returns the exact text to insert after [before]; none touches text the user already typed.
 */
internal object WritingSpacing {
    private const val SENTENCE_END = ".,!?…~。！？"
    // Counters/units that stay attached to a number: 4시로, 3명, 10분, 2층.
    private val counters = listOf("시간", "시", "분", "초", "명", "개", "번", "일", "월", "년", "살", "세", "원", "층",
        "호", "주", "달", "째", "차", "등", "장", "권", "잔", "병", "대", "통", "km", "kg", "%")

    private fun needsSpaceBefore(before: String, next: Char): Boolean {
        val last = before.lastOrNull() ?: return false
        if (last.isWhitespace() || next.isWhitespace() || next in SENTENCE_END || next in ")]}\"'”’") return false
        // Keep numbers like 1.5 and 3,000 intact.
        if (last in ".," && next.isDigit() && before.getOrNull(before.length - 2)?.isDigit() == true) return false
        return last in SENTENCE_END
    }

    /** A completed word replaces the unfinished one and is followed by one space. */
    fun word(before: String, word: String): String =
        (if (needsSpaceBefore(before, word.first())) " " else "") + word + " "

    /**
     * The server may or may not start a continuation with a space. Keep the attached form when it
     * extends the current word or number (안녕+하세요, 4+시로), add one space after a finished
     * sentence, and never produce a double space.
     */
    fun continuation(before: String, continuation: String): String {
        val body = continuation.trimStart()
        if (body.isEmpty()) return continuation
        val last = before.lastOrNull()
        val serverSpaced = continuation.first().isWhitespace()
        return when {
            last == null || last.isWhitespace() -> body
            last.isDigit() && counters.any { body.startsWith(it) } -> body
            needsSpaceBefore(before, body.first()) -> " $body"
            serverSpaced && body.first() !in SENTENCE_END -> " $body"
            else -> body
        }
    }

    /** A saved sentence is always its own sentence: separate it from any preceding text by one space. */
    fun sentence(before: String, sentence: String): String {
        val body = sentence.trim()
        val last = before.lastOrNull()
        return if (last == null || last.isWhitespace()) body else " $body"
    }
}

internal fun predictionPrefixMatches(prefix: String, candidate: String): Boolean {
    if (prefix.isNotEmpty() && prefix.all { it in "ㄱㄲㄴㄷㄸㄹㅁㅂㅃㅅㅆㅇㅈㅉㅊㅋㅌㅍㅎ" }) {
        val initials="ㄱㄲㄴㄷㄸㄹㅁㅂㅃㅅㅆㅇㅈㅉㅊㅋㅌㅍㅎ"
        val sequence=candidate.filter { it in '\uAC00'..'\uD7A3' }.map { initials[(it.code-0xAC00)/588] }.joinToString("")
        return sequence.startsWith(prefix)
    }
    return hangulParts(candidate).startsWith(hangulParts(prefix))
}

internal fun hangulParts(text: String): String = buildString {
    val initials = "ㄱㄲㄴㄷㄸㄹㅁㅂㅃㅅㅆㅇㅈㅉㅊㅋㅌㅍㅎ"
    val vowels = "ㅏㅐㅑㅒㅓㅔㅕㅖㅗㅘㅙㅚㅛㅜㅝㅞㅟㅠㅡㅢㅣ"
    val finals = listOf("", "ㄱ", "ㄲ", "ㄳ", "ㄴ", "ㄵ", "ㄶ", "ㄷ", "ㄹ", "ㄺ", "ㄻ", "ㄼ", "ㄽ", "ㄾ", "ㄿ", "ㅀ", "ㅁ", "ㅂ", "ㅄ", "ㅅ", "ㅆ", "ㅇ", "ㅈ", "ㅊ", "ㅋ", "ㅌ", "ㅍ", "ㅎ")
    val compounds = mapOf('ㅐ' to "ㅏㅣ", 'ㅒ' to "ㅑㅣ", 'ㅔ' to "ㅓㅣ", 'ㅖ' to "ㅕㅣ",
        'ㅘ' to "ㅗㅏ", 'ㅙ' to "ㅗㅏㅣ", 'ㅚ' to "ㅗㅣ", 'ㅝ' to "ㅜㅓ", 'ㅞ' to "ㅜㅓㅣ", 'ㅟ' to "ㅜㅣ", 'ㅢ' to "ㅡㅣ",
        'ㄳ' to "ㄱㅅ", 'ㄵ' to "ㄴㅈ", 'ㄶ' to "ㄴㅎ", 'ㄺ' to "ㄹㄱ", 'ㄻ' to "ㄹㅁ", 'ㄼ' to "ㄹㅂ", 'ㄽ' to "ㄹㅅ", 'ㄾ' to "ㄹㅌ", 'ㄿ' to "ㄹㅍ", 'ㅀ' to "ㄹㅎ", 'ㅄ' to "ㅂㅅ")
    fun part(c: Char) { append(compounds[c] ?: c.toString()) }
    text.forEach { c ->
        if (c in '\uAC00'..'\uD7A3') {
            val code = c.code - 0xAC00
            part(initials[code / 588]); part(vowels[code % 588 / 28]); finals[code % 28].forEach(::part)
        } else part(c)
    }
}

internal class WritingDraft(initial: String = "") {
    private val composer = KoreanComposer().apply { setText(initial) }
    private val history = ArrayDeque<KoreanComposer.State>()
    var version = 0L; private set
    val text get() = composer.text
    val canUndo get() = history.isNotEmpty()
    private fun change(action: () -> Unit) {
        val before = composer.snapshot()
        action()
        if (composer.snapshot() == before) return
        history.addLast(before)
        while (history.size > 100) history.removeFirst()
        version++
    }
    fun jamo(c: Char) = change { composer.add(c) }
    fun literal(s: String) = change { composer.literal(s) }
    fun backspace() = change { composer.backspace() }
    fun space() = change { composer.literal(" ") }
    fun undo() {
        if (history.isNotEmpty()) { composer.restore(history.removeLast()); version++ }
    }
    fun replace(s: String) = change { composer.setText(s) }
    fun accepted() { composer.setText(""); history.clear(); version++ }
    fun accepts(c: WritingCandidate) = c.version == version && c.start in 0..text.length &&
        c.end in c.start..text.length && text.substring(c.start, c.end) == c.expected &&
        (if (c.kind == CandidateKind.WORD) c.start == PredictionInput(version, text).wordStart && c.end == text.length
        else c.start == text.length && c.end == text.length)
    fun apply(c: WritingCandidate): Boolean {
        if (!accepts(c)) return false
        change { composer.setText(text.take(c.start) + c.replacement + text.drop(c.end)) }
        return true
    }
}

/** UI control identities survive text refreshes. A new screen must first be left by valid gaze. */
internal class WritingDwell {
    private val dwell = TutorialDwell()
    private var target: String? = null
    private var selected: String? = null
    private var waitingForExit = true
    val progress get() = dwell.progress
    fun screenChanged() { reset(); selected = null; waitingForExit = true }
    fun selected(key: String) { selected = key; reset() }
    fun reset() { dwell.reset(); target = null }
    fun expire(now: Long) = dwell.expire(now)
    fun update(key: String?, valid: Boolean, sampleAt: Long, now: Long): Boolean {
        if (!valid) { reset(); return false }
        if (waitingForExit) {
            if (key == null) waitingForExit = false
            reset(); return false
        }
        if (key != selected) selected = null
        if (key != target) { dwell.reset(); target = key }
        if (dwell.update(key != null && key != selected, sampleAt, now)) {
            selected = key; reset(); return true
        }
        return false
    }
}

internal class PredictionGate {
    var version = -1L; private set
    var held = false; private set
    var displayed = emptyList<WritingCandidate>(); private set
    private var pending: List<WritingCandidate>? = null
    fun input(version: Long) {
        this.version = version; pending = null
        if (!held) displayed = emptyList()
    }
    fun offer(version: Long, candidates: List<WritingCandidate>): Boolean {
        if (version != this.version || candidates.any { it.version != version }) return false
        if (held) pending = candidates else displayed = candidates
        return true
    }
    fun hold(value: Boolean) {
        held = value
        if (!value) {
            displayed = pending ?: displayed.filter { it.version == version }
            pending = null
        }
    }
    fun clear() { held = false; displayed = emptyList(); pending = null; version = -1 }
}
