package com.saturnstudio.tinykey

/** Two-set (두벌식) Hangul on QWERTY positions: key -> jamo, jamo -> syllables, and back. */
object Hangul {
    /** One written character, and how many typed jamo it took. */
    data class Syllable(val text: Char, val count: Int)

    private val plain = "qwertyuiopasdfghjklzxcvbnm".zip("ㅂㅈㄷㄱㅅㅛㅕㅑㅐㅔㅁㄴㅇㄹㅎㅗㅓㅏㅣㅋㅌㅊㅍㅠㅜㅡ").toMap()
    private val shifted = "qwertop".zip("ㅃㅉㄸㄲㅆㅒㅖ").toMap()

    fun jamo(key: Char, shift: Boolean): Char = (if (shift) shifted[key] else null) ?: plain[key] ?: key

    private const val CHO = "ㄱㄲㄴㄷㄸㄹㅁㅂㅃㅅㅆㅇㅈㅉㅊㅋㅌㅍㅎ"
    private const val JUNG = "ㅏㅐㅑㅒㅓㅔㅕㅖㅗㅘㅙㅚㅛㅜㅝㅞㅟㅠㅡㅢㅣ"
    private const val JONG = " ㄱㄲㄳㄴㄵㄶㄷㄹㄺㄻㄼㄽㄾㄿㅀㅁㅂㅄㅅㅆㅇㅈㅊㅋㅌㅍㅎ"     // a blank: no final consonant
    private val pairs = mapOf(
        "ㅗㅏ" to 'ㅘ', "ㅗㅐ" to 'ㅙ', "ㅗㅣ" to 'ㅚ', "ㅜㅓ" to 'ㅝ', "ㅜㅔ" to 'ㅞ', "ㅜㅣ" to 'ㅟ', "ㅡㅣ" to 'ㅢ',
        "ㄱㅅ" to 'ㄳ', "ㄴㅈ" to 'ㄵ', "ㄴㅎ" to 'ㄶ', "ㄹㄱ" to 'ㄺ', "ㄹㅁ" to 'ㄻ', "ㄹㅂ" to 'ㄼ', "ㄹㅅ" to 'ㄽ', "ㄹㅌ" to 'ㄾ',
        "ㄹㅍ" to 'ㄿ', "ㄹㅎ" to 'ㅀ', "ㅂㅅ" to 'ㅄ',
    )

    private fun isVowel(c: Char) = c in JUNG

    /** Typed jamo -> what they spell. */
    fun syllables(keys: List<Char>): List<Syllable> {
        val out = mutableListOf<Syllable>()
        var i = 0
        fun vowel(j: Int): Syllable? {
            val v = keys.getOrNull(j)?.takeIf(::isVowel) ?: return null
            val both = keys.getOrNull(j + 1)?.let { pairs["$v$it"] }
            return if (both != null && isVowel(both)) Syllable(both, 2) else Syllable(v, 1)
        }
        fun vowelAt(j: Int) = keys.getOrNull(j)?.let(::isVowel) ?: false
        while (i < keys.size) {
            val start = i
            val c = CHO.indexOf(keys[i])
            val v = vowel(i + 1)
            if (c < 0 || v == null) {
                val alone = vowel(i) ?: Syllable(keys[i], 1)
                out += alone
                i += alone.count
                continue
            }
            i += 1 + v.count
            var t = 0
            // A consonant closes the syllable unless a vowel follows: then it starts the next one.
            val a = keys.getOrNull(i)
            val one = if (a != null) JONG.indexOf(a) else -1
            if (one > 0 && !vowelAt(i + 1)) {
                t = one
                i += 1
                val two = keys.getOrNull(i)?.let { pairs["$a$it"] }?.let(JONG::indexOf) ?: -1
                if (two > 0 && !vowelAt(i + 1)) {
                    t = two
                    i += 1
                }
            }
            out += Syllable((0xAC00 + (c * 21 + JUNG.indexOf(v.text)) * 28 + t).toChar(), i - start)
        }
        return out
    }

    /** The letter keys (without shift) that spell a character; none for characters other than Hangul. */
    fun keys(character: Char): List<Char> {
        var parts = listOf(character)
        if (character in '가'..'힣') {
            val n = character.code - 0xAC00
            parts = listOfNotNull(CHO[n / 588], JUNG[n % 588 / 28], JONG[n % 28].takeIf { it != ' ' })
        }
        return parts.flatMap { p -> pairs.entries.firstOrNull { it.value == p }?.key?.toList() ?: listOf(p) }
            .mapNotNull { p -> (plain.entries.firstOrNull { it.value == p } ?: shifted.entries.firstOrNull { it.value == p })?.key }
    }

    private val split = pairs.entries.associate { (k, v) -> v to k }

    /** Constituent jamo of a single Hangul syllable (splitting compound vowels and finals). */
    fun splitSyllable(c: Char): List<Char> {
        if (c !in '가'..'힣') return emptyList()
        val out = mutableListOf<Char>()
        fun add(j: Char) {
            val s = split[j]
            if (s != null) s.forEach(out::add) else out += j
        }
        val n = c.code - 0xAC00
        add(CHO[n / 588])
        add(JUNG[n % 588 / 28])
        val tail = JONG[n % 28]
        if (tail != ' ') add(tail)
        return out
    }

    /** Breaks Hangul syllables and compound jamo into a flat lowercase stream for real-time prefix matching. */
    fun decompose(text: String): String = buildString(text.length * 3) {
        fun emit(c: Char) {
            val s = split[c]
            if (s != null) append(s) else append(c)
        }
        for (c in text) {
            if (c in '가'..'힣') {
                val n = c.code - 0xAC00
                emit(CHO[n / 588])
                emit(JUNG[n % 588 / 28])
                val tail = JONG[n % 28]
                if (tail != ' ') emit(tail)
            } else if (c in split) {
                emit(c)
            } else {
                append(c.lowercaseChar())
            }
        }
    }
}
