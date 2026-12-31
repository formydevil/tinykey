package com.saturnstudio.tinykey

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A text field that behaves like an InputConnection: a commit replaces the composing text. */
private class Field : TypingTarget {
    var text = StringBuilder()
    var open = ""
    override val before get() = text.toString() + open
    override fun insert(text: String) { check(open.isEmpty()) { "insert would replace '$open'" }; this.text.append(text) }
    override fun compose(done: String, open: String) { text.append(done); this.open = open }
    override fun finishComposing() { text.append(open); open = "" }
    override fun deleteBackward() { finishComposing(); if (text.isNotEmpty()) text.deleteAt(text.length - 1) }
    override fun replaceLast(text: String) { deleteBackward(); insert(text) }
}

class TypingTest {
    private var time = 0L
    private val field = Field()
    private val typer = Typer(field) { time }

    private fun type(keys: String) = keys.forEach { c ->
        time += 100
        when {
            c == ' ' -> { time += 500; typer.space() }
            c == '<' -> typer.backspace()
            c == '^' -> typer.tapShift()
            else -> typer.letter(c, Pt())
        }
    }

    private fun typed(keys: String): String { type(keys); return field.before }

    @Test fun composes() = assertEquals("안녕하세요", typed("dkssudgktpdy"))
    @Test fun finalMovesToTheNextSyllable() = assertEquals("가나", typed("rksk"))
    @Test fun pairOfFinalsSplits() = assertEquals("갑시", typed("rkqtl"))
    @Test fun pairOfFinals() = assertEquals("값 닭", typed("rkqt ekfr"))
    @Test fun doubledVowels() = assertEquals("원의 왜", typed("dnjsdml dho"))
    @Test fun shiftedConsonants() = assertEquals("쓰까", typed("^tm^rk"))
    @Test fun looseJamo() = assertEquals("ㅋㅋ큐ㅠ ㅋㅋㅋ", typed("zzzbb zzz"))
    @Test fun backspaceTakesOneJamo() = assertEquals("가", typed("rksk<<"))
    @Test fun backspaceTakesApartTheOpenSyllable() = assertEquals("", typed("rkq<<<"))
    @Test fun backspaceDecomposesBeforeSpaceAndDeletesWholeSyllableAfterSpace() {
        // Inside current word (no space yet): decomposes syllable by syllable into jamo
        assertEquals("한그", typed("gksrmf<"))
        assertEquals("한ㄱ", typed("<"))
        assertEquals("한", typed("<"))
        assertEquals("하", typed("<"))
        assertEquals("ㅎ", typed("<"))
        assertEquals("", typed("<"))

        // After a space: the word before the space deletes whole syllables at once
        assertEquals("한", typed("gksrmf <<"))
        assertEquals("", typed("<"))
    }

    @Test fun backspaceResumesComposingWithinCurrentWord() {
        assertEquals("안념", typed("dkssud<a"))
        assertEquals("악", typed("<<<<r"))
    }

    @Test fun everyHangulSyllableSplitsSafelyOnBackspace() {
        for (c in '가'..'힣') {
            val parts = Hangul.splitSyllable(c)
            assertTrue(parts.size >= 2)
            assertEquals(1, Hangul.syllables(parts.dropLast(1)).size)
        }
    }

    @Test fun acceleratedWordDeleteRemovesWordByWord() {
        field.text.append("서울시 강남구 자곡로11길 11")
        typer.backspaceWord()
        assertEquals("서울시 강남구 자곡로11길 ", field.before)
        typer.backspaceWord()
        assertEquals("서울시 강남구 ", field.before)
        typer.backspaceWord()
        assertEquals("서울시 ", field.before)
        typer.backspaceWord()
        assertEquals("", field.before)
    }

    @Test fun wordDeleteStopsAtNewline() {
        field.text.append("첫째 줄\n둘째")
        typer.backspaceWord()
        assertEquals("첫째 줄\n", field.before)
        typer.backspaceWord()
        assertEquals("첫째 줄", field.before)
    }

    @Test fun typesOnAfterEmptying() = assertEquals("나", typed("rk<<sk"))

    @Test fun everySyllableRoundTrips() {
        for (c in '가'..'힣' step 7) {
            val jamo = Hangul.keys(c)
            if (Hangul.syllables(jamo.map { Hangul.jamo(it, false) }).size == 1 && c !in "까빠") {
                val spelled = Hangul.syllables(jamo.map { Hangul.jamo(it, false) }).single()
                assertEquals(jamo.size, spelled.count)
            }
        }
        assertEquals("ekfr".toList(), Hangul.keys('닭'))
        assertEquals("dho".toList(), Hangul.keys('왜'))
    }

    @Test fun aSentMessageDoesNotComeBack() {
        type("gk")
        field.open = ""; field.text.clear()             // the app sent it and emptied the field
        time += 1000
        type("s")
        assertEquals("ㄴ", field.before)
    }

    @Test fun lateReportsDoNotBreakFastTyping() {
        type("gk")
        val shown = field.open
        field.open = ""                                  // the app has not caught up yet
        time -= 50
        field.open = shown
        type("s")
        assertEquals("한", field.before)
    }

    @Test fun movingTheCursorEndsTheSyllable() {
        type("gk")
        typer.finish()
        type("s")
        assertEquals("하ㄴ", field.before)
        assertEquals("ㄴ", field.open)
    }

    @Test fun twoSpacesEndTheSentence() {
        typer.switchLanguage()
        type("^hi")
        time += 1000; typer.space(); time += 100; typer.space()
        assertEquals("hi. ", field.before.lowercase())
        assertEquals(Typer.Shift.ON, typer.shift)       // a new sentence
    }

    @Test fun capitals() {
        typer.switchLanguage()
        assertEquals(Typer.Shift.ON, typer.shift)
        assertEquals("Hello you", typed("hello you"))
    }

    @Test fun lowercaseWhenAutoCapitalsDisabled() {
        typer.capitals = false
        typer.switchLanguage()
        assertEquals(Typer.Shift.OFF, typer.shift)
        type("hello")
        typer.symbol(".")
        time += 500; typer.space()
        assertEquals(Typer.Shift.OFF, typer.shift)
        assertEquals("hello. world Hi", typed("world ^hi"))
    }

    @Test fun capsLock() {
        typer.capitals = false
        typer.switchLanguage()
        time += 1000; typer.tapShift(); time += 100; typer.tapShift()
        assertEquals("OK", typed("ok"))
        typer.tapShift()
        assertEquals("OKa", typed("a"))
    }

    @Test fun holdShiftLocksCapitals() {
        typer.capitals = false
        typer.switchLanguage()
        typer.tapShift()
        typer.lockShift()
        assertEquals(Typer.Shift.LOCK, typer.shift)
        assertEquals("ABC", typed("abc"))
        typer.tapShift()
        assertEquals(Typer.Shift.OFF, typer.shift)
        assertEquals("ABCd", typed("d"))
    }

    @Test fun learnsFromCorrections() {
        typer.letter('w', Pt(-0.4, 0.1))
        typer.backspace()
        typer.letter('q', Pt(0.0, 0.0))                 // it was meant for q: 0.6 to the right of its middle
        val fit = typer.takeFit()!!
        assertEquals(0.6, fit.spots.getValue('q').x, 1e-9)
        assertNull(fit.spots['w'])
        assertNull(typer.takeFit())
    }

    @Test fun learnsNothingInPasswords() {
        typer.learning = false
        type("rkskek")
        assertNull(typer.takeFit())
    }
}

class KeyLayoutTest {
    private val thumb = "qwertyuiopasdfghjklzxcvbnm".foldIndexed(TouchFit()) { i, fit, key ->
        (0 until 40).fold(fit) { f, _ -> f.with(key, Pt(0.3 - 0.02 * i, 0.3 * kotlin.math.sin(i * 0.9))) }
    }

    @Test fun everyPointBelongsToAKeyAndEveryMiddleToItsOwn() {
        for (page in KeyLayout.Page.entries) for (offsets in listOf(emptyMap(), thumb.offsets())) {
            val layout = KeyLayout(page, 390.0, 244.0, globe = true, offsets)
            for (cell in layout.rows.flatten()) assertEquals(cell.key, layout.cell(cell.middle).key)
            for (x in -5..395 step 5) for (y in -5..250 step 5) layout.cell(Pt(x.toDouble(), y.toDouble()))
        }
    }

    @Test fun lettersPageIncludesTopNumberRow() {
        val layout = KeyLayout(KeyLayout.Page.LETTERS, 390.0, 244.0, globe = true, thumb.offsets())
        assertEquals(5, layout.rows.size)
        assertEquals("1234567890".map { Key.Char(it) }, layout.rows[0].map { it.key })
        assertEquals("qwertyuiop".map { Key.Char(it) }, layout.rows[1].map { it.key })
    }

    @Test fun keysFollowTheHandButNotFar() {
        val offsets = thumb.offsets()
        assertTrue(offsets.values.all { it.x in -0.3..0.3 && it.y in -0.24..0.24 })
        assertTrue(offsets.getValue('q').x > 0.2)
        assertTrue(TouchFit().offsets().values.all { it == Pt(0.0, 0.0) })
    }

    @Test fun wildTapsAreIgnored() = assertEquals(0, TouchFit().with('a', Pt(1.5, 0.0)).taps)

    @Test fun naverSymbolLayoutPlacesQuestionMarkNextToDelete() {
        val layout = KeyLayout(KeyLayout.Page.NUMBERS, 390.0, 208.0, globe = true)
        assertEquals(5, layout.rows.size)
        assertEquals("1234567890".map { Key.Char(it) }, layout.rows[0].map { it.key })
        assertEquals("%₩=&·*-+<>".map { Key.Char(it) }, layout.rows[1].map { it.key })
        assertEquals("@#:;^♡_/()".map { Key.Char(it) }, layout.rows[2].map { it.key })
        assertEquals(
            listOf(Key.Page(KeyLayout.Page.SYMBOLS)) + "'\"~.,!?".map { Key.Char(it) } + Key.Delete,
            layout.rows[3].map { it.key },
        )
    }

    @Test fun bottomRowMergesGlobeIntoHangulAndPlacesPeriodLeftOfEnter() {
        for (page in listOf(KeyLayout.Page.LETTERS, KeyLayout.Page.NUMBERS, KeyLayout.Page.SYMBOLS)) {
            val bottom = KeyLayout(page, 390.0, 208.0, globe = true).rows.last().map { it.key }
            assertFalse(Key.Globe in bottom)
            assertEquals(listOf(Key.Hangul, Key.Space, Key.Period, Key.Enter), bottom.drop(1))
        }
    }

    @Test fun numpadMatchesFourByFourNaverKeypad() {
        val layout = KeyLayout(KeyLayout.Page.NUMPAD, 390.0, 208.0, globe = true)
        assertEquals(4, layout.rows.size)
        assertEquals(listOf(Key.Char('1'), Key.Char('2'), Key.Char('3'), Key.Delete), layout.rows[0].map { it.key })
        assertEquals(listOf(Key.Char('4'), Key.Char('5'), Key.Char('6'), Key.Space), layout.rows[1].map { it.key })
        assertEquals(listOf(Key.Char('7'), Key.Char('8'), Key.Char('9'), Key.Page(KeyLayout.Page.NUMPAD_SYMBOLS)), layout.rows[2].map { it.key })
        assertEquals(listOf(Key.Char('*'), Key.Char('0'), Key.Char('#'), Key.Enter), layout.rows[3].map { it.key })
    }
}

class MemoStoreTest {
    @Test fun addsUpdatesReordersAndDeletesMemos() {
        var list = emptyList<MemoItem>()
        list = MemoStore.add(list, "  first memo  ", date = 1)
        list = MemoStore.add(list, "second memo", date = 2)
        list = MemoStore.add(list, "first memo", date = 3)          // duplicate ignored
        assertEquals(listOf("second memo", "first memo"), list.map { it.text })

        val firstId = list.last().id
        list = MemoStore.move(list, firstId, -1)
        assertEquals(listOf("first memo", "second memo"), list.map { it.text })

        list = MemoStore.update(list, firstId, "edited memo")
        assertEquals("edited memo", list.first().text)

        list = MemoStore.delete(list, firstId)
        assertEquals(listOf("second memo"), list.map { it.text })
    }
}

class WordMemoryTest {
    @Test fun decomposesKoreanSyllablesAndCompoundJamo() {
        assertEquals("ㅈㅏㄱㅗㄱㄹㅗ11ㄱㅣㄹ", Hangul.decompose("자곡로11길"))
        assertEquals("ㅈㅏㄱ", Hangul.decompose("작"))
        assertEquals("ㅈㅏㄱㅗㄱㄹ", Hangul.decompose("자곡ㄹ"))
        assertEquals("ㅇㅜㅓㄴ", Hangul.decompose("원"))
        assertEquals("ㄷㅏㄹㄱ", Hangul.decompose("닭"))
        assertEquals("github", Hangul.decompose("GitHub"))
    }

    @Test fun matchesKoreanJamoPrefixInRealTimeAndPredictsNextWord() {
        var state = WordMemory.Snapshot()
        state = WordMemory.learnBefore(state, "자곡로11길", now = 1000)
        state = WordMemory.learnBefore(state, "자곡로11길 11", now = 2000)

        for (prefix in listOf("자", "작", "자고", "자곡", "자곡ㄹ", "자곡로")) {
            val s = WordMemory.suggest(state, prefix, now = 3000)
            assertEquals("Failed on $prefix", "자곡로11길", s.firstOrNull()?.text)
            assertEquals(prefix.length, s.first().replaceLength)
        }

        // Next-word prediction after space
        val next = WordMemory.suggest(state, "자곡로11길 ", now = 3000)
        assertEquals("11", next.firstOrNull()?.text)
        assertEquals(0, next.first().replaceLength)
        assertFalse(next.first().prependSpace)

        // Immediate chained next-word prediction right after accepting "자곡로11길" (auto-prepends space!)
        val chained = WordMemory.suggestNextAfterAccepted(state, "자곡로11길", now = 3000)
        assertEquals("11", chained.firstOrNull()?.text)
        assertEquals(0, chained.first().replaceLength)
        assertTrue(chained.first().prependSpace)

        // Contextual 1-char completion after prev word
        val ctx = WordMemory.suggest(state, "자곡로11길 1", now = 3000)
        assertEquals("11", ctx.firstOrNull()?.text)
        assertEquals(1, ctx.first().replaceLength)
    }

    @Test fun bulkImportSavedMemosAndForgetWorkTogether() {
        val (imported, count) = WordMemory.bulkAdd(WordMemory.Snapshot(), "자곡로11길 11\n강남역\n  \n", now = 1000)
        assertEquals(2, count)
        val memos = listOf(MemoItem("자곡로3길21"))

        val hits = WordMemory.suggest(imported, "자곡로", memos = memos, now = 2000).map { it.text }
        assertTrue("자곡로11길 11" in hits)
        assertTrue("자곡로11길" in hits)
        assertTrue("자곡로3길21" in hits)

        val forgotten = WordMemory.forget(imported, "자곡로11길")
        assertFalse(forgotten.words.any { it.text == "자곡로11길" })
        assertFalse(forgotten.nexts.any { it.prev == "자곡로11길" || it.next == "자곡로11길" })
    }
}

class ClipboardTest {
    @Test fun addsNewestFirstAndDeduplicates() {
        var list = emptyList<ClipItem>()
        list = ClipboardHistory.add(list, "first", date = 1)
        list = ClipboardHistory.add(list, "second", date = 2)
        list = ClipboardHistory.add(list, "first", date = 3)
        assertEquals(listOf("first", "second"), list.map { it.text })
        assertEquals(3L, list.first().date)
    }

    @Test fun ignoresBlankAndOversizedText() {
        val base = ClipboardHistory.add(emptyList(), "ok", date = 1)
        assertEquals(base, ClipboardHistory.add(base, "   \n\t  ", date = 2))
        assertEquals(base, ClipboardHistory.add(base, "a".repeat(ClipboardHistory.MAX_CHARS + 1), date = 3))
    }

    @Test fun capsHistoryAtFiftyItems() {
        var list = emptyList<ClipItem>()
        for (i in 1..60) list = ClipboardHistory.add(list, "item-$i", date = i.toLong())
        assertEquals(ClipboardHistory.LIMIT, list.size)
        assertEquals("item-60", list.first().text)
        assertEquals("item-11", list.last().text)
    }

    @Test fun deletesByIdAndBuildsCleanPreview() {
        var list = ClipboardHistory.add(emptyList(), "hello\n   world\t!", date = 1)
        assertEquals("hello world !", ClipboardHistory.preview(list.single().text))
        list = ClipboardHistory.delete(list, list.single().id)
        assertTrue(list.isEmpty())
    }
}

class LoudnessTest {
    private fun tone(db: Double) = FloatArray(320) { (Math.pow(10.0, db / 20) * if (it % 2 == 0) 1 else -1).toFloat() }

    @Test fun ordinarySpeechFillsTheWaveform() {
        val quiet = Loudness().apply { repeat(5) { hear(tone(-38.0)) } }
        val loud = Loudness().apply { repeat(5) { hear(tone(-15.0)) } }
        assertTrue("${quiet.level}", quiet.level > 0.8)
        assertTrue("${loud.level}", loud.level > 0.95)
    }

    @Test fun aPauseFallsFlat() {
        val l = Loudness().apply { repeat(5) { hear(tone(-25.0)) }; repeat(15) { hear(tone(-65.0)) } }
        assertTrue("${l.level}", l.level < 0.05)
        assertFalse(l.level < 0)
    }
}
