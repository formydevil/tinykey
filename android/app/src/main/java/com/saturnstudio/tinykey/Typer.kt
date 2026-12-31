package com.saturnstudio.tinykey

import kotlin.math.abs

/** The text field, as far as typing is concerned (an InputConnection; a string in tests). */
interface TypingTarget {
    /** Text before the cursor, the open syllable included, if the app tells. */
    val before: String?
    val hasSelection: Boolean get() = false

    fun insert(text: String)

    /** Replaces the open syllable: [done] is final, [open] can still change. */
    fun compose(done: String, open: String)

    /** The open syllable stays as it is. */
    fun finishComposing()

    fun deleteBackward()

    /** Deletes the last committed character and opens [open] as composing text. */
    fun replaceLastComposing(open: String) {
        deleteBackward()
        compose("", open)
    }

    /** Deletes one whole word before the cursor. */
    fun deleteWord() {
        finishComposing()
        val n = Typer.wordDeleteCount(before ?: "")
        if (n <= 0) deleteBackward() else repeat(n) { deleteBackward() }
    }

    /** Puts [text] in the place of the last character. */
    fun replaceLast(text: String)
}

/** Turns key taps into text (Hangul composition, shift, sentence capitals) and learns from corrections. */
class Typer(private val target: TypingTarget, private val now: () -> Long = { System.nanoTime() / 1_000_000 }) {
    enum class Shift { OFF, ON, LOCK }

    var hangul = true
    var capitals = true                  // the field wants sentences to start with a capital
    var learning = true
    var shift = Shift.OFF
        private set
    var fit = TouchFit()
    private var fitChanged = false

    private var jamo = listOf<Char>()    // the syllable being composed
    private var composed = ""            // ... as it stands in the text
    private var wordChars = 0            // committed syllables in the current word (before space/break)
    private var editedAt = LONG_AGO
    private var spaceAt = LONG_AGO
    private var shiftAt = LONG_AGO
    private var autoShift = false

    private class Tap(val key: Char, val at: Pt)

    /** The last letter tap, kept until the next key shows whether it was meant. */
    private var lastTap: Tap? = null
    private var regretted: Tap? = null

    val composing get() = jamo.isNotEmpty()

    // keys

    /** [at]: where in the key the thumb landed; null when it slid there from another key. */
    fun letter(key: Char, at: Pt?) {
        learn(key, at)
        dropStaleComposition()
        if (hangul) {
            write(jamo + Hangul.jamo(key, shift != Shift.OFF))
        } else {
            finish()
            insert(if (shift == Shift.OFF) key.toString() else key.uppercase())
        }
        if (shift == Shift.ON) { shift = Shift.OFF; autoShift = false }
    }

    fun symbol(s: String) {
        settleTap()
        finish()
        insert(s)
        updateCapitals()
    }

    fun space() {
        settleTap()
        finish()
        // Two quick spaces after a word end the sentence.
        val t = if (now() - spaceAt < 350) target.before else null
        if (t != null && t.endsWith(" ") && t.dropLast(1).lastOrNull()?.isLetterOrDigit() == true) {
            target.replaceLast(". ")
            editedAt = now()
            spaceAt = LONG_AGO
        } else {
            insert(" ")
            spaceAt = now()
        }
        updateCapitals()
    }

    /** Enter in a field with an action (send, search ...), or anything else that ends the typing. */
    fun done() {
        settleTap()
        finish()
    }

    fun backspace() {
        regretted = lastTap
        lastTap = null
        dropStaleComposition()
        if (jamo.isNotEmpty()) {
            write(jamo.dropLast(1))
        } else {
            val last = if (wordChars > 0 && !target.hasSelection) target.before?.lastOrNull() else null
            val parts = if (last != null) Hangul.splitSyllable(last) else emptyList()
            if (parts.size > 1) {
                wordChars--
                val next = parts.dropLast(1)
                val open = Hangul.syllables(next).single().text.toString()
                target.replaceLastComposing(open)
                jamo = next
                composed = open
                editedAt = now()
            } else {
                wordChars = 0
                target.deleteBackward()
                editedAt = now()
            }
        }
        updateCapitals()
    }

    /** Deletes one whole character/syllable while holding backspace. */
    fun backspaceChar() {
        regretted = null
        lastTap = null
        finish()
        target.deleteBackward()
        editedAt = now()
        updateCapitals()
    }

    /** Deletes one whole word while holding backspace past the acceleration threshold. */
    fun backspaceWord() {
        regretted = null
        lastTap = null
        finish()
        target.deleteWord()
        editedAt = now()
        updateCapitals()
    }

    fun tapShift() {
        val t = now()
        shift = when {
            shift == Shift.ON && t - shiftAt < 350 && !autoShift -> Shift.LOCK
            shift == Shift.OFF -> Shift.ON
            else -> Shift.OFF
        }
        autoShift = false
        shiftAt = t
    }

    fun lockShift() {
        shift = Shift.LOCK
        autoShift = false
    }

    fun switchLanguage() {
        settleTap()
        finish()
        hangul = !hangul
        shift = Shift.OFF
        updateCapitals()
    }

    /** The syllable is done: something else is typed, or the cursor went elsewhere. */
    fun finish() {
        if (jamo.isNotEmpty()) target.finishComposing()
        forgetSyllable()
        wordChars = 0
    }

    /** The field changed, or the keyboard went away. */
    fun reset() {
        forgetSyllable()
        wordChars = 0
        lastTap = null
        regretted = null
        shift = Shift.OFF
        autoShift = false
        updateCapitals()
    }

    fun updateCapitals() {
        if (hangul || !capitals || shift == Shift.LOCK) return
        val t = target.before ?: ""
        val start = t.isEmpty() || t.endsWith("\n") || listOf(". ", "? ", "! ").any(t::endsWith)
        if (start) {
            if (shift == Shift.OFF) { shift = Shift.ON; autoShift = true }
        } else if (autoShift) {
            shift = Shift.OFF
            autoShift = false
        }
    }

    /** What was learned since the last call, if anything. */
    fun takeFit(): TouchFit? = if (fitChanged) fit.also { fitChanged = false } else null

    // composition

    private fun write(next: List<Char>) {
        val parts = Hangul.syllables(next)
        val done = parts.dropLast(1).joinToString("") { it.text.toString() }
        val open = parts.lastOrNull()?.text?.toString() ?: ""
        target.compose(done, open)
        wordChars += done.length
        jamo = next.takeLast(parts.lastOrNull()?.count ?: 0)
        composed = open
        editedAt = now()
    }

    private fun insert(s: String) {
        target.insert(s)
        editedAt = now()
    }

    private fun forgetSyllable() {
        jamo = emptyList()
        composed = ""
    }

    /**
     * The app may have emptied the field since (a message was sent). While typing fast its reports lag, so they only
     * count after a pause; apps that never report anything are taken at our word.
     */
    private fun dropStaleComposition() {
        if (jamo.isEmpty() || now() - editedAt <= 600) return
        val t = target.before ?: return
        if (!t.endsWith(composed)) finish()
    }

    // learning

    /**
     * A tap that was not deleted was meant. One that was deleted and replaced by a neighboring key was meant for that
     * neighbor: the keyboard was wrong, not the thumb.
     */
    private fun learn(key: Char, at: Pt?) {
        settleTap()
        val r = regretted
        val d = if (r != null && r.key != key) step(key, r.key) else null
        if (r != null && d != null && abs(d.x) <= 1.1 && abs(d.y) <= 1) add(key, Pt(r.at.x + d.x, r.at.y + d.y))
        regretted = null
        lastTap = at?.let { Tap(key, it) }
    }

    private fun settleTap() {
        lastTap?.let { add(it.key, it.at) }
        lastTap = null
    }

    private fun add(key: Char, at: Pt) {
        if (!learning) return
        fit = fit.with(key, at)
        fitChanged = true
    }

    companion object {
        private const val LONG_AGO = Long.MIN_VALUE / 2

        /** How many chars before cursor a single word-delete removes (skips trailing spaces, then removes one word; stops at newline). */
        fun wordDeleteCount(before: String): Int {
            if (before.isEmpty()) return 0
            var i = before.length
            if (before[i - 1] == '\n') return 1
            while (i > 0 && before[i - 1].isWhitespace() && before[i - 1] != '\n') i--
            if (i == 0 || before[i - 1] == '\n') return before.length - i
            while (i > 0 && !before[i - 1].isWhitespace()) i--
            return before.length - i
        }

        /** From one letter key to another, in key sizes. */
        private fun step(a: Char, b: Char): Pt? {
            fun place(c: Char): Pt? {
                listOf("qwertyuiop" to 0.0, "asdfghjkl" to 0.5, "zxcvbnm" to 1.5).forEachIndexed { y, (row, x0) ->
                    val i = row.indexOf(c)
                    if (i >= 0) return Pt(x0 + i, y.toDouble())
                }
                return null
            }
            val p = place(a) ?: return null
            val q = place(b) ?: return null
            return Pt(q.x - p.x, q.y - p.y)
        }
    }
}
