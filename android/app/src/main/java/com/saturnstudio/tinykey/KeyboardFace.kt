package com.saturnstudio.tinykey

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/** What the keyboard asks for. */
interface KeyboardActions {
    fun press()
    fun arm(cancel: Boolean)
    fun release(cancelled: Boolean)
    fun nextLanguage()
    fun nextKeyboard()
    fun chooseKeyboard()
    fun showLetters(on: Boolean)
    fun key(key: Key, at: Pt?)
    fun deleteRepeat(word: Boolean)
    fun lockShift()
    fun moveCursor(steps: Int)
    fun togglePanel(panel: KeyboardFace.Panel)
    fun pasteText(text: String)
    fun saveClipAsMemo(item: ClipItem)
    fun deleteClip(item: ClipItem)
    fun clearClips()
    fun openMemoManager()
    fun acceptSuggestion(s: Suggestion)
    fun forgetSuggestion(s: Suggestion)
    fun dismissSuggestions()
}

/** The keyboard: the big hold-to-talk button, or the letter keys below a slim one. */
@SuppressLint("ViewConstructor")
class KeyboardFace(context: Context, private val actions: KeyboardActions) : FrameLayout(context) {
    var onScreenOff: () -> Unit = {}

    override fun onScreenStateChanged(state: Int) {
        super.onScreenStateChanged(state)
        if (state == SCREEN_STATE_OFF) onScreenOff()
    }

    enum class Panel { KEYS, CLIPBOARD, MEMO }

    data class Look(
        val talk: Talk.State = Talk.State(),
        val lang: Lang = Lang.AUTO,
        val letters: Boolean = false,
        val hangul: Boolean = true,
        val shift: Typer.Shift = Typer.Shift.OFF,
        val returnLabel: String? = null,
        val globe: Boolean = false,
        val secret: Boolean = false,
        val offsets: Map<Char, Pt> = emptyMap(),
        val panel: Panel = Panel.KEYS,
        val clips: List<ClipItem> = emptyList(),
        val memos: List<MemoItem> = emptyList(),
        val suggestions: List<Suggestion> = emptyList(),
    )

    private val palette = Palette.of(context.resources.configuration.isNight)
    private var look: Look? = null
    private var page = KeyLayout.Page.LETTERS

    /** What the navigation bar takes below the keys, on systems where the keyboard reaches behind it. */
    var bottomInset = 0
        set(v) { if (field != v) { field = v; setPadding(0, headroom, 0, v); requestLayout() } }

    /**
     * Empty space above the keys, where touches still go to the app. A keyboard hears nothing of a finger beyond its own
     * window (the system holds it at the edge), and sliding up from the button to cancel needs room.
     */
    val headroom = dp(56).toInt()

    // the big button
    private val language = chip { actions.nextLanguage() }
    private val hint = TextView(context).apply {
        textSize = 13f
        gravity = Gravity.CENTER
        isSingleLine = true
        accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private val toLetters = chip { actions.showLetters(true) }.apply { title = "가A"; contentDescription = "글자 자판" }
    private val bigButton = TalkButton(context).wired()
    private val globe = key(R.drawable.ic_globe, "다음 키보드") { actions.nextKeyboard() }.apply { onHold = { actions.chooseKeyboard() } }
    private val enter = key(R.drawable.ic_return, "줄바꿈") { actions.key(Key.Enter, null) }
    private val talkFace = column(8) {
        setPadding(px(6), px(6), px(6), px(4))
        add(row(8) {
            add(language, 64, 28)
            add(hint, 0, MATCH, 1f)
            add(toLetters, 64, 28)
        }, MATCH, 30)
        add(bigButton, MATCH, 0, 1f)
        add(row(6) {
            add(globe, 42)
            for (s in listOf(",", ".", "?")) add(key(0, s, letter = true) { actions.key(Key.Char(s[0]), null) }.apply { title = s; textDp = 20f }, 36)
            add(key(0, "스페이스", letter = true) { actions.key(Key.Space, null) }.apply { title = "스페이스" }, 0, MATCH, 1f)
            add(key(R.drawable.ic_backspace, "지우기") { actions.key(Key.Delete, null) }.apply { repeats = true }, 48)
            add(enter, 60)
        }, MATCH, 44)
    }

    // the letters
    private val slimButton = TalkButton(context, compact = true).wired()
    private val suggestionBar = SuggestionBar(context, palette).also { s ->
        s.visibility = GONE
        s.onAccept = { actions.acceptSuggestion(it) }
        s.onForget = { actions.forgetSuggestion(it) }
    }
    private val dismissSuggestButton = key(R.drawable.ic_close, "추천 닫기") { actions.dismissSuggestions() }.apply {
        radiusDp = 14f
        raised = false
        visibility = GONE
    }
    private val clipboardButton = key(R.drawable.ic_clipboard, "클립보드") { actions.togglePanel(Panel.CLIPBOARD) }.apply { radiusDp = 14f; raised = false }
    private val memoButton = key(R.drawable.ic_memo, "자주 쓰는 메모") { actions.togglePanel(Panel.MEMO) }.apply { radiusDp = 14f; raised = false }
    private val expandButton = key(R.drawable.ic_expand, "큰 말하기 버튼") { actions.showLetters(false) }.apply { radiusDp = 14f; raised = false }
    private val board = LetterBoard(context).also { b ->
        b.onKey = { key, at ->
            if (key is Key.Page) { page = key.page; refreshBoard() } else {
                if ((key == Key.Space || key == Key.Hangul) && (page == KeyLayout.Page.NUMBERS || page == KeyLayout.Page.SYMBOLS)) {
                    page = KeyLayout.Page.LETTERS
                    refreshBoard()
                }
                actions.key(key, at)
            }
        }
        b.onDeleteRepeat = { actions.deleteRepeat(it) }
        b.onCursor = { actions.moveCursor(it) }
        b.onHangulHeld = { actions.nextKeyboard() }
        b.onShiftHeld = { actions.lockShift() }
    }
    private val clipboardBoard = ClipboardBoard(context, palette).also { c ->
        c.visibility = GONE
        c.onPaste = { actions.pasteText(it.text) }
        c.onSaveMemo = { actions.saveClipAsMemo(it) }
        c.onDelete = { actions.deleteClip(it) }
        c.onClear = { actions.clearClips() }
        c.onClose = { actions.togglePanel(Panel.CLIPBOARD) }
    }
    private val memoBoard = MemoBoard(context, palette).also { m ->
        m.visibility = GONE
        m.onInsert = { actions.pasteText(it.text) }
        m.onManage = { actions.openMemoManager() }
        m.onClose = { actions.togglePanel(Panel.MEMO) }
    }
    private val boardSlot = FrameLayout(context).apply {
        clipChildren = false
        clipToPadding = false
        addView(board, LayoutParams(MATCH, MATCH))
        addView(clipboardBoard, LayoutParams(MATCH, MATCH))
        addView(memoBoard, LayoutParams(MATCH, MATCH))
    }
    private val lettersFace = column(4) {
        setPadding(0, px(6), 0, px(2))
        add(row(6) {
            setPadding(px(6), 0, px(6), 0)
            add(slimButton, 0, MATCH, 1f)
            add(suggestionBar, 0, MATCH, 1f)
            add(dismissSuggestButton, 36)
            add(clipboardButton, 40)
            add(memoButton, 40)
            add(expandButton, 40)
        }, MATCH, 40)
        add(boardSlot, MATCH, 0, 1f)
    }

    init {
        background = InsetDrawable(ColorDrawable(palette.board), 0, headroom, 0, 0)
        setPadding(0, headroom, 0, 0)
        clipChildren = false
        clipToPadding = false
        layoutDirection = LAYOUT_DIRECTION_LTR
        isMotionEventSplittingEnabled = true
        hint.setTextColor(palette.label.alpha(0.6))
        addView(talkFace, LayoutParams(MATCH, MATCH))
        addView(lettersFace, LayoutParams(MATCH, MATCH))
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val sideways = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val h = if (look?.letters != true) (if (sideways) 190 else 226) else if (sideways) 232 else 296
        super.onMeasure(widthSpec, MeasureSpec.makeMeasureSpec(dp(h).toInt() + headroom + bottomInset, MeasureSpec.EXACTLY))
    }

    /** The field changed: its keys start on this page. */
    fun open(page: KeyLayout.Page) { this.page = page; refreshBoard() }

    fun show(new: Look) {
        val old = look
        if (new == old) return
        look = new
        bigButton.state = new.talk
        slimButton.state = new.talk
        language.title = new.lang.short
        language.contentDescription = "언어: ${new.lang.label}"
        hint.text = hint(new.talk)
        globe.visibility = if (new.globe) VISIBLE else GONE
        enter.title = new.returnLabel
        enter.accent = new.returnLabel != null
        enter.contentDescription = new.returnLabel ?: "줄바꿈"
        if (old?.letters != new.letters) {
            talkFace.visibility = if (new.letters) INVISIBLE else VISIBLE
            lettersFace.visibility = if (new.letters) VISIBLE else INVISIBLE
            requestLayout()
        }
        clipboardButton.accent = new.panel == Panel.CLIPBOARD
        clipboardButton.contentDescription = if (new.panel == Panel.CLIPBOARD) "글자 자판으로 돌아가기" else "클립보드"
        memoButton.accent = new.panel == Panel.MEMO
        memoButton.contentDescription = if (new.panel == Panel.MEMO) "글자 자판으로 돌아가기" else "자주 쓰는 메모"
        if (old?.panel != new.panel) {
            board.visibility = if (new.panel == Panel.KEYS) VISIBLE else GONE
            clipboardBoard.visibility = if (new.panel == Panel.CLIPBOARD) VISIBLE else GONE
            memoBoard.visibility = if (new.panel == Panel.MEMO) VISIBLE else GONE
            if (new.panel != Panel.CLIPBOARD) clipboardBoard.resetConfirm()
        }
        if (new.panel == Panel.CLIPBOARD || old?.clips != new.clips || old?.memos != new.memos) {
            clipboardBoard.show(new.clips, new.memos.mapTo(HashSet()) { it.text })
        }
        if (new.panel == Panel.MEMO || old?.memos != new.memos) {
            memoBoard.show(new.memos)
        }
        val showSuggest = new.panel == Panel.KEYS && new.talk.phase == Talk.Phase.IDLE && new.suggestions.isNotEmpty()
        val wasSuggest = old != null && old.panel == Panel.KEYS && old.talk.phase == Talk.Phase.IDLE && old.suggestions.isNotEmpty()
        if (old == null || showSuggest != wasSuggest) {
            slimButton.iconOnly = showSuggest
            (slimButton.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
                lp.width = if (showSuggest) px(40) else 0
                lp.weight = if (showSuggest) 0f else 1f
                slimButton.layoutParams = lp
            }
            suggestionBar.visibility = if (showSuggest) VISIBLE else GONE
            dismissSuggestButton.visibility = if (showSuggest) VISIBLE else GONE
            clipboardButton.visibility = if (showSuggest) GONE else VISIBLE
            memoButton.visibility = if (showSuggest) GONE else VISIBLE
            expandButton.visibility = if (showSuggest) GONE else VISIBLE
        }
        if (showSuggest) suggestionBar.show(new.suggestions)
        refreshBoard()
    }

    private fun refreshBoard() {
        val l = look ?: return
        board.look = LetterBoard.Look(page, l.hangul, l.shift, l.returnLabel, l.globe, palette.dark, l.secret)
        board.fit(l.offsets)
    }

    private fun hint(t: Talk.State) = t.message.ifEmpty {
        when (t.phase) {
            Talk.Phase.LISTENING -> if (t.cancelArmed) "손을 떼면 취소돼요" else "위로 밀면 취소"
            Talk.Phase.PROCESSING -> "기기 안에서 받아쓰는 중"
            Talk.Phase.DONE -> "입력했어요"
            else -> "누른 채로 말하고, 떼면 입력"
        }
    }

    // building blocks

    private fun TalkButton.wired() = apply {
        onPress = { actions.press() }
        onArm = { actions.arm(it) }
        onRelease = { actions.release(it) }
    }

    private fun px(v: Int) = dp(v).toInt()

    private fun chip(tap: () -> Unit) = KeyButton(context, palette, tap).apply { radiusDp = 14f; raised = false; textDp = 13f; strong = true; insetDp = 8f }

    private fun key(icon: Int, spoken: String, letter: Boolean = false, tap: () -> Unit) = KeyButton(context, palette, tap).apply {
        this.icon = icon
        this.letter = letter
        contentDescription = spoken
    }

    private class Box(context: Context, gap: Int) : LinearLayout(context) {
        init {                                     // unlike a margin, a divider goes away with its key
            showDividers = SHOW_DIVIDER_MIDDLE
            dividerDrawable = GradientDrawable().apply { setSize(dp(gap).toInt(), dp(gap).toInt()) }
        }

        fun add(v: View, width: Int, height: Int = MATCH, weight: Float = 0f) {
            fun px(n: Int) = if (n < 0) n else dp(n).toInt()
            addView(v, LayoutParams(px(width), px(height), weight))
        }
    }

    private fun column(gap: Int, fill: Box.() -> Unit) = Box(context, gap).apply { orientation = LinearLayout.VERTICAL; open(); fill() }
    private fun row(gap: Int, fill: Box.() -> Unit) = Box(context, gap).apply { gravity = Gravity.CENTER_VERTICAL; open(); fill() }

    /** Glows and the enlarged letter reach over the edges. */
    private fun Box.open() { clipChildren = false; clipToPadding = false }

    companion object {
        private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        val Configuration.isNight get() = uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    }
}

/** One key with a title or an icon. Acts when the finger lifts; a repeating one at once, and again while held. */
@SuppressLint("ViewConstructor")
class KeyButton(context: Context, private val palette: Palette, private val tap: () -> Unit) : View(context) {
    var title: String? = null
        set(v) { if (field != v) { field = v; invalidate() } }
    var icon = 0
    var letter = false                 // the lighter color of keys that type something
    var accent = false
        set(v) { if (field != v) { field = v; invalidate() } }
    var raised = true
    var strong = false
    var repeats = false
    var radiusDp = 8f
    var textDp = 15f
    var insetDp = 0f                   // narrower than the area that can be touched
    var onHold: (() -> Unit)? = null

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }

    init { isClickable = true }

    private val again = object : Runnable {
        override fun run() { if (isPressed) { tap(); postDelayed(this, 60) } }
    }
    private val held = Runnable { if (isPressed) { isPressed = false; onHold?.invoke() } }

    @SuppressLint("ClickableViewAccessibility")          // performClick below
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                isPressed = true
                if (repeats) { tap(); postDelayed(again, 400) } else if (onHold != null) postDelayed(held, 500)
            }
            MotionEvent.ACTION_UP -> {
                if (isPressed && !repeats && e.x in -dp(8)..width + dp(8) && e.y in -dp(8)..height + dp(8)) tap()
                isPressed = false
            }
            MotionEvent.ACTION_CANCEL -> isPressed = false
        }
        if (!isPressed) { removeCallbacks(again); removeCallbacks(held) }
        invalidate()
        return true
    }

    override fun performClick(): Boolean { super.performClick(); tap(); return true }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = Button::class.java.name
    }

    override fun onDraw(c: Canvas) {
        val down = isPressed
        val fill = if (accent) (if (down) Theme.BLUE.alpha(0.7) else Theme.BLUE) else if (letter != down) palette.key else palette.special
        val ink = if (accent) android.graphics.Color.WHITE else palette.label
        val r = dp(radiusDp)
        val i = dp(insetDp)
        if (raised) {
            paint.color = palette.shadow
            c.drawRoundRect(i, dp(1), width - i, height + dp(1), r, r, paint)
        }
        paint.color = fill
        c.drawRoundRect(i, 0f, width - i, height.toFloat(), r, r, paint)
        val s = title
        if (s != null) {
            text.textSize = dp(textDp)
            text.color = ink
            text.typeface = if (strong || accent) SEMIBOLD else Typeface.DEFAULT
            c.drawText(s, width / 2f, height / 2f - (text.ascent() + text.descent()) / 2, text)
        } else if (icon != 0) {
            val half = dp(11).toInt()
            context.getDrawable(icon)?.mutate()?.apply {
                setTint(ink)
                setBounds(width / 2 - half, height / 2 - half, width / 2 + half, height / 2 + half)
                draw(c)
            }
        }
    }

    private companion object { val SEMIBOLD: Typeface = Typeface.create(Typeface.DEFAULT, 600, false) }
}
