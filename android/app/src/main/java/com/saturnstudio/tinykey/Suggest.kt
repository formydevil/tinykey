package com.saturnstudio.tinykey

import kotlin.math.ln

/** One learned personal word or phrase. Stays on this device. */
data class WordEntry(
    val text: String,
    val count: Int = 1,
    val lastUsed: Long = System.currentTimeMillis(),
)

/** One learned word-to-next-word transition (bigram). */
data class NextEntry(
    val prev: String,
    val next: String,
    val count: Int = 1,
    val lastUsed: Long = System.currentTimeMillis(),
)

/** One candidate shown in the top suggestion strip. */
data class Suggestion(
    val text: String,
    val replaceLength: Int,
    val fromMemo: Boolean = false,
    val prependSpace: Boolean = false,
)

/**
 * Pure personal autocomplete & next-word prediction engine.
 * Learns words/bigrams typed by the user, supports bulk seeding and Saved Memo matching,
 * and matches Korean in real time by decomposed Jamo prefixes.
 */
object WordMemory {
    const val WORD_LIMIT = 2000
    const val NEXT_LIMIT = 1500
    const val MAX_WORD_LEN = 40
    const val MAX_PHRASE_LEN = 60
    private const val MAX_SUGGESTIONS = 5
    private const val DAY_MS = 86_400_000.0

    data class Snapshot(
        val words: List<WordEntry> = emptyList(),
        val nexts: List<NextEntry> = emptyList(),
    )

    /** Learns the word (and bigram with the word before it) from text immediately before the cursor. */
    fun learnBefore(state: Snapshot, before: String, now: Long = System.currentTimeMillis()): Snapshot {
        val tokens = tokenize(before)
        val word = tokens.lastOrNull() ?: return state
        val prev = tokens.getOrNull(tokens.size - 2)
        return recordWord(state, word, prev = prev, boost = 1, now = now)
    }

    /** Reinforces an accepted suggestion (and its bigram if preceded by a word). */
    fun learnAccepted(state: Snapshot, prevWord: String?, text: String, now: Long = System.currentTimeMillis()): Snapshot {
        val clean = cleanToken(text)
        if (clean.isEmpty()) return state
        var cur = if (' ' in clean) addPhrase(state, clean, boost = 1, now = now)
                  else recordWord(state, clean, prev = prevWord?.let(::cleanToken)?.takeIf { it.isNotEmpty() }, boost = 1, now = now)
        if (' ' in clean && !prevWord.isNullOrBlank()) {
            val first = clean.substringBefore(' ')
            cur = recordNext(cur, cleanToken(prevWord), first, boost = 1, now = now)
        }
        return cur
    }

    /** Imports multiple lines (words or phrases) with an initial boost so they appear immediately. */
    fun bulkAdd(state: Snapshot, raw: String, now: Long = System.currentTimeMillis()): Pair<Snapshot, Int> {
        var cur = state
        var added = 0
        for (line in raw.lineSequence()) {
            val text = line.trim().replace(MULTI_SPACE, " ")
            if (text.isEmpty() || text.length > MAX_PHRASE_LEN || !text.any { it.isLetterOrDigit() }) continue
            cur = addPhrase(cur, text, boost = 3, now = now)
            added++
        }
        return cur to added
    }

    /** Deletes a learned word and any next-word predictions referencing it. */
    fun forget(state: Snapshot, text: String): Snapshot {
        val target = text.trim()
        if (target.isEmpty()) return state
        return Snapshot(
            words = state.words.filterNot { it.text == target },
            nexts = state.nexts.filterNot { it.next == target || it.prev == target },
        )
    }

    /** Computes up to 5 ranked suggestions for the current cursor context. */
    fun suggest(
        state: Snapshot,
        before: String,
        memos: List<MemoItem> = emptyList(),
        now: Long = System.currentTimeMillis(),
    ): List<Suggestion> {
        if (before.isEmpty()) return emptyList()

        // Trailing whitespace -> next-word prediction
        if (before.last().isWhitespace()) {
            val prev = tokenize(before).lastOrNull() ?: return emptyList()
            return nextWordSuggestions(state, prev, memos, now)
        }

        // Mid-word completion (supports single token and multi-word phrase prefixes)
        val token = before.substringAfterLast(' ').substringAfterLast('\n').substringAfterLast('\t')
        val tokenKey = Hangul.decompose(token)
        val prevWord = before.dropLast(token.length).let { tokenize(it).lastOrNull() }
        val phraseTail = if (prevWord != null) "$prevWord $token" else null
        val phraseKey = phraseTail?.let(Hangul::decompose)

        val candidates = LinkedHashMap<String, Scored>()
        fun offer(text: String, replaceLength: Int, score: Double, fromMemo: Boolean) {
            val cur = candidates[text]
            if (cur == null || score > cur.score) candidates[text] = Scored(Suggestion(text, replaceLength, fromMemo), score)
        }

        // 1. Contextual bigram + current prefix (works even on 1 character like "자곡로11길 1" -> "11")
        if (prevWord != null && tokenKey.isNotEmpty()) {
            for (n in state.nexts) {
                if (!n.prev.equals(prevWord, ignoreCase = true)) continue
                if (n.next == token) continue
                val key = Hangul.decompose(n.next)
                if (key.startsWith(tokenKey)) {
                    val exact = if (n.next.startsWith(token, ignoreCase = true)) 1.5 else 0.0
                    offer(n.next, token.length, rank(n.count, n.lastUsed, now) + 4.0 + exact, fromMemo = false)
                }
            }
        }

        // 2. Learned words / phrases matching current token (or prevWord + token)
        if (tokenKey.length >= 2 || (phraseKey != null && phraseKey.length >= 3)) {
            for (w in state.words) {
                if (w.text == token) continue
                val wKey = Hangul.decompose(w.text)
                if (phraseTail != null && phraseKey != null && ' ' in w.text && w.text != phraseTail && wKey.startsWith(phraseKey)) {
                    val exact = if (w.text.startsWith(phraseTail, ignoreCase = true)) 1.5 else 0.0
                    offer(w.text, phraseTail.length, rank(w.count, w.lastUsed, now) + 3.0 + exact, fromMemo = false)
                } else if (tokenKey.length >= 2 && wKey.startsWith(tokenKey)) {
                    val exact = if (w.text.startsWith(token, ignoreCase = true)) 1.5 else 0.0
                    offer(w.text, token.length, rank(w.count, w.lastUsed, now) + exact, fromMemo = false)
                }
            }

            // 3. Saved Memos matching current prefix
            for (m in memos) {
                val text = m.text.trim()
                if (text.isEmpty() || text.length > MAX_PHRASE_LEN || '\n' in text || text == token) continue
                val mKey = Hangul.decompose(text)
                if (phraseTail != null && phraseKey != null && ' ' in text && text != phraseTail && mKey.startsWith(phraseKey)) {
                    offer(text, phraseTail.length, 6.0, fromMemo = true)
                } else if (tokenKey.length >= 2 && mKey.startsWith(tokenKey)) {
                    val exact = if (text.startsWith(token, ignoreCase = true)) 1.5 else 0.0
                    offer(text, token.length, 4.5 + exact, fromMemo = true)
                }
            }
        }

        return candidates.values
            .sortedByDescending { it.score }
            .take(MAX_SUGGESTIONS)
            .map { it.suggestion }
    }

    /** Extracts the last completed word before trailing whitespace, if any. */
    fun previousWord(before: String): String? = tokenize(before).lastOrNull()

    /** Next-word candidates immediately after accepting a suggestion (inserts a space when tapped). */
    fun suggestNextAfterAccepted(
        state: Snapshot,
        accepted: String,
        memos: List<MemoItem> = emptyList(),
        now: Long = System.currentTimeMillis(),
    ): List<Suggestion> {
        val last = tokenize(accepted).lastOrNull() ?: return emptyList()
        return nextWordSuggestions(state, last, memos, now, prependSpace = true, fullPrefix = accepted.trim())
    }

    private fun nextWordSuggestions(
        state: Snapshot,
        prev: String,
        memos: List<MemoItem>,
        now: Long,
        prependSpace: Boolean = false,
        fullPrefix: String = prev,
    ): List<Suggestion> {
        val candidates = LinkedHashMap<String, Scored>()
        fun offer(text: String, score: Double, fromMemo: Boolean) {
            val cur = candidates[text]
            if (cur == null || score > cur.score) candidates[text] = Scored(Suggestion(text, 0, fromMemo, prependSpace), score)
        }

        for (n in state.nexts) {
            if (n.prev.equals(prev, ignoreCase = true)) {
                offer(n.next, rank(n.count, n.lastUsed, now) + 1.0, fromMemo = false)
            }
        }

        val prefixes = listOf("$fullPrefix ", "$prev ").distinct()
        for (prefix in prefixes) {
            for (w in state.words) {
                if (w.text.startsWith(prefix, ignoreCase = true)) {
                    val rest = w.text.substring(prefix.length).trim()
                    if (rest.isNotEmpty()) offer(rest, rank(w.count, w.lastUsed, now), fromMemo = false)
                }
            }
            for (m in memos) {
                val text = m.text.trim()
                if (text.length <= MAX_PHRASE_LEN && '\n' !in text && text.startsWith(prefix, ignoreCase = true)) {
                    val rest = text.substring(prefix.length).trim()
                    if (rest.isNotEmpty()) offer(rest, 4.0, fromMemo = true)
                }
            }
        }

        return candidates.values
            .sortedByDescending { it.score }
            .take(MAX_SUGGESTIONS)
            .map { it.suggestion }
    }

    private fun addPhrase(state: Snapshot, phrase: String, boost: Int, now: Long): Snapshot {
        var cur = upsertWord(state, phrase, boost, now, maxLen = MAX_PHRASE_LEN)
        val parts = phrase.split(' ').map(::cleanToken).filter { it.isNotEmpty() }
        if (parts.size >= 2) {
            for (i in parts.indices) {
                if (parts[i].length >= 2 && cur.words.none { it.text == parts[i] }) {
                    cur = upsertWord(cur, parts[i], boost = 1, now = now)
                }
                if (i > 0 && parts[i - 1].length >= 2) cur = recordNext(cur, parts[i - 1], parts[i], boost = boost, now = now)
            }
        }
        return cur
    }

    private fun recordWord(state: Snapshot, rawWord: String, prev: String?, boost: Int, now: Long): Snapshot {
        val word = cleanToken(rawWord)
        if (word.isEmpty() || word.length > MAX_WORD_LEN || !word.any { it.isLetterOrDigit() }) return state
        var cur = state
        if (word.length >= 2 && !isPureLooseJamo(word)) {
            cur = upsertWord(cur, word, boost, now)
        }
        val cleanPrev = prev?.let(::cleanToken)
        if (!cleanPrev.isNullOrEmpty() && cleanPrev.length >= 2 && !isPureLooseJamo(cleanPrev) && !isPureLooseJamo(word)) {
            cur = recordNext(cur, cleanPrev, word, boost, now)
        }
        return cur
    }

    private fun upsertWord(state: Snapshot, word: String, boost: Int, now: Long, maxLen: Int = MAX_WORD_LEN): Snapshot {
        if (word.isEmpty() || word.length > maxLen) return state
        val existing = state.words.firstOrNull { it.text == word }
        val updated = existing?.copy(count = existing.count + boost, lastUsed = now)
            ?: WordEntry(text = word, count = boost, lastUsed = now)
        val nextList = (listOf(updated) + state.words.filterNot { it.text == word })
            .let { list -> if (list.size > WORD_LIMIT) list.sortedByDescending { rank(it.count, it.lastUsed, now) }.take(WORD_LIMIT) else list }
        return state.copy(words = nextList)
    }

    private fun recordNext(state: Snapshot, prev: String, next: String, boost: Int, now: Long): Snapshot {
        if (prev.length > MAX_WORD_LEN || next.length > MAX_WORD_LEN) return state
        val existing = state.nexts.firstOrNull { it.prev.equals(prev, ignoreCase = true) && it.next == next }
        val updated = existing?.copy(count = existing.count + boost, lastUsed = now)
            ?: NextEntry(prev = prev, next = next, count = boost, lastUsed = now)
        val nextList = (listOf(updated) + state.nexts.filterNot { it.prev.equals(prev, ignoreCase = true) && it.next == next })
            .let { list -> if (list.size > NEXT_LIMIT) list.sortedByDescending { rank(it.count, it.lastUsed, now) }.take(NEXT_LIMIT) else list }
        return state.copy(nexts = nextList)
    }

    private fun rank(count: Int, lastUsed: Long, now: Long): Double {
        val days = ((now - lastUsed).coerceAtLeast(0L)) / DAY_MS
        val recency = 1.5 / (1.0 + days / 7.0)
        return ln(count.toDouble() + 1.0) * 2.2 + recency
    }

    private fun tokenize(text: String): List<String> =
        text.trim().split(WHITESPACE).map(::cleanToken).filter { it.isNotEmpty() }

    private fun cleanToken(raw: String): String =
        raw.trim { it in TRIM_PUNCT }

    private fun isPureLooseJamo(s: String): Boolean =
        s.all { it in '\u3131'..'\u3163' }

    private class Scored(val suggestion: Suggestion, val score: Double)

    private val WHITESPACE = Regex("\\s+")
    private val MULTI_SPACE = Regex("[ \\t]+")
    private const val TRIM_PUNCT = ".,!?;:'\"()[]{}<>~`“”‘’·…"
}
