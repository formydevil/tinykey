package com.saturnstudio.tinykey

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.customview.widget.ExploreByTouchHelper
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Draws all letter keys and follows every finger, so that two thumbs can overlap. A letter counts when the finger lifts
 * or the next one lands; until then it can slide to another key. Everything is measured in dp.
 */
class LetterBoard(context: Context) : View(context) {
    data class Look(
        val page: KeyLayout.Page = KeyLayout.Page.LETTERS,
        val hangul: Boolean = true,
        val shift: Typer.Shift = Typer.Shift.OFF,
        val returnLabel: String? = null,
        val globe: Boolean = false,
        val dark: Boolean = true,
        val secret: Boolean = false,             // a password: no enlarged letters
        val target: Char? = null,                // practice: the key to hit
    )

    /** The key, and for a letter where in it the finger landed (key sizes from its middle; null after sliding). */
    var onKey: (Key, Pt?) -> Unit = { _, _ -> }
    var onDeleteRepeat: (word: Boolean) -> Unit = {}
    var onCursor: (Int) -> Unit = {}
    var onHangulHeld: () -> Unit = {}
    var onShiftHeld: () -> Unit = {}
    var look = Look()
        set(v) { if (field != v) { field = v; relayout() } }

    private class Press(val finger: Int, var key: Key, val start: Pt, var x: Double, var slid: Boolean = false)

    private val presses = mutableListOf<Press>()
    private var layout = KeyLayout(KeyLayout.Page.LETTERS, 390.0, 208.0, false)
    private var faces = mapOf<Key, Path>()
    private var offsets = mapOf<Char, Pt>()
    private var goal = mapOf<Char, Pt>()
    private var animator: ValueAnimator? = null
    private val timer = Handler(Looper.getMainLooper())
    private var cursorX: Double? = null          // the space bar moves the cursor
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val medium = Typeface.create(Typeface.DEFAULT, 500, false)
    private val icons = mutableMapOf<Int, android.graphics.drawable.Drawable?>()
    private val spoken = Spoken()

    init { ViewCompat.setAccessibilityDelegate(this, spoken) }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = relayout()

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        forget()
        animator?.cancel()
    }

    /** Moves the keys to where the hand expects them, visibly when they are already on screen. */
    fun fit(to: Map<Char, Pt>) {
        if (to == goal) return
        goal = to
        animator?.cancel()
        if (!isShown || width == 0) { offsets = to; relayout(); return }
        val from = offsets
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 600
            interpolator = DecelerateInterpolator(1.5f)
            addUpdateListener { a ->
                val t = (a.animatedValue as Float).toDouble()
                offsets = (from.keys + to.keys).associateWith { key ->
                    val p = from[key] ?: Pt()
                    val q = to[key] ?: Pt()
                    Pt(p.x + (q.x - p.x) * t, p.y + (q.y - p.y) * t)
                }
                relayout()
            }
            start()
        }
    }

    private fun relayout() {
        if (width == 0 || height == 0) return
        layout = KeyLayout(look.page, width / density.toDouble(), height / density.toDouble(), look.globe, if (fitting) offsets else emptyMap())
        faces = layout.rows.flatten().associate { it.key to rounded(it.corners, 8.5) }
        spoken.invalidateRoot()
        invalidate()
    }

    /** Sideways the hands hold the phone differently: plain keys, and nothing to learn. */
    private val fitting get() = width / density < 500

    // touches

    @SuppressLint("ClickableViewAccessibility")          // TalkBack goes through Spoken
    override fun onTouchEvent(e: MotionEvent): Boolean {
        fun at(i: Int) = Pt(e.getX(i) / density.toDouble(), e.getY(i) / density.toDouble())
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> down(e.getPointerId(e.actionIndex), at(e.actionIndex))
            MotionEvent.ACTION_MOVE -> for (i in 0 until e.pointerCount) moved(e.getPointerId(i), at(i))
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> up(e.getPointerId(e.actionIndex), at(e.actionIndex))
            MotionEvent.ACTION_CANCEL -> forget()
        }
        invalidate()
        return true
    }

    private fun down(finger: Int, p: Pt) {
        val cell = layout.cell(p)
        val goal = look.target?.let { layout.cell(Key.Char(it)) }
        if (goal != null) {
            val d = layout.distance(p, goal)
            if (abs(d.x) < 1.2 && abs(d.y) < 0.9) onKey(goal.key, d) else onKey(cell.key, null)
            return
        }
        settle()                                         // the next finger is down: earlier letters are final
        if (cell.key is Key.Char && presses.removeAll { it.key == Key.Shift }) timer.removeCallbacksAndMessages(null)
        val press = Press(finger, cell.key, p, p.x)
        presses += press
        when (cell.key) {
            is Key.Delete -> { onKey(cell.key, null); repeatDelete(400, 0) }
            is Key.Space -> after(350) { if (press in presses) { cursorX = press.x; invalidate() } }
            is Key.Hangul -> after(450) { if (presses.remove(press)) { onHangulHeld(); invalidate() } }
            is Key.Globe -> after(500) { if (presses.remove(press)) { onHangulHeld(); invalidate() } }
            is Key.Shift -> {
                val canLock = look.shift != Typer.Shift.LOCK
                onKey(cell.key, null)
                if (canLock) after(400) { if (presses.remove(press)) { onShiftHeld(); invalidate() } }
            }
            is Key.Page -> onKey(cell.key, null)
            is Key.Char, is Key.Enter, is Key.Period -> {}              // when the finger lifts
        }
    }

    private fun moved(finger: Int, p: Pt) {
        val press = presses.firstOrNull { it.finger == finger } ?: return
        press.x = p.x
        val x = cursorX
        if (x != null && press.key == Key.Space) {
            val steps = ((p.x - x) / 9).toInt()
            if (steps != 0) { cursorX = x + steps * 9; onCursor(steps) }
        } else if (press.key is Key.Char && hypot(p.x - press.start.x, p.y - press.start.y) > layout.unitWidth * 0.45) {
            val key = layout.cell(p).key
            if (key is Key.Char && key != press.key) { press.key = key; press.slid = true }
        }
    }

    private fun up(finger: Int, p: Pt) {
        val press = presses.firstOrNull { it.finger == finger } ?: return
        presses -= press
        when (press.key) {
            is Key.Char -> send(press)
            is Key.Space -> { if (cursorX == null) onKey(Key.Space, null); cursorX = null; timer.removeCallbacksAndMessages(null) }
            is Key.Delete, is Key.Shift -> timer.removeCallbacksAndMessages(null)
            is Key.Globe, is Key.Hangul, is Key.Enter, is Key.Period -> {
                timer.removeCallbacksAndMessages(null)
                if (layout.cell(p).key == press.key) onKey(press.key, null)
            }
            else -> {}
        }
    }

    private fun settle() {
        val ready = presses.filter { it.key is Key.Char || it.key == Key.Hangul }
        if (ready.isEmpty()) return
        presses -= ready.toSet()
        if (ready.any { it.key == Key.Hangul }) timer.removeCallbacksAndMessages(null)
        ready.forEach { if (it.key is Key.Char) send(it) else onKey(it.key, null) }
    }

    private fun send(press: Press) {
        val cell = layout.cell(press.key) ?: return
        onKey(press.key, if (press.slid || !fitting) null else layout.distance(press.start, cell))
    }

    private fun repeatDelete(delay: Long, step: Int): Unit = after(delay) {
        if (presses.any { it.key == Key.Delete }) {
            val word = step >= 7
            onDeleteRepeat(word)
            val nextDelay = when {
                step < 2 -> 75L
                step < 4 -> 60L
                step < 7 -> 50L
                step < 9 -> 115L
                else -> 85L
            }
            repeatDelete(nextDelay, step + 1)
        }
    }

    private fun after(ms: Long, then: () -> Unit) {
        timer.removeCallbacksAndMessages(null)
        timer.postDelayed(then, ms)
    }

    private fun forget() {
        presses.clear()
        timer.removeCallbacksAndMessages(null)
        cursorX = null
    }

    // drawing

    private fun title(key: Key): String? = when (key) {
        is Key.Char -> when {
            look.page != KeyLayout.Page.LETTERS -> key.c.toString()
            look.hangul -> Hangul.jamo(key.c, look.shift != Typer.Shift.OFF).toString()
            else -> if (look.shift == Typer.Shift.OFF) key.c.toString() else key.c.uppercase()
        }
        is Key.Page -> when (key.page) {
            KeyLayout.Page.LETTERS -> if (look.hangul) "가나다" else "ABC"
            KeyLayout.Page.NUMBERS, KeyLayout.Page.NUMPAD -> "123"
            KeyLayout.Page.SYMBOLS -> "#+="
            KeyLayout.Page.NUMPAD_SYMBOLS -> "+.-"
        }
        is Key.Hangul -> "한/영"
        is Key.Space -> if (look.hangul) "스페이스" else "space"
        is Key.Period -> "."
        is Key.Enter -> look.returnLabel
        else -> null
    }

    private fun icon(key: Key) = when (key) {
        is Key.Shift -> when (look.shift) {
            Typer.Shift.OFF -> R.drawable.ic_shift
            Typer.Shift.ON -> R.drawable.ic_shift_on
            Typer.Shift.LOCK -> R.drawable.ic_shift_lock
        }
        is Key.Delete -> R.drawable.ic_backspace
        is Key.Globe -> R.drawable.ic_globe
        else -> R.drawable.ic_return
    }

    override fun onDraw(c: Canvas) {
        val palette = Palette.of(look.dark)
        c.save()
        c.scale(density, density)
        val numpad = look.page == KeyLayout.Page.NUMPAD || look.page == KeyLayout.Page.NUMPAD_SYMBOLS
        for (cell in layout.rows.flatten()) {
            val key = cell.key
            val down = presses.any { it.key == key }
            val numberRow = !numpad && key is Key.Char && key.c in '0'..'9'
            var fill = palette.special
            var ink = palette.label
            when {
                numberRow -> fill = if (down) palette.key else palette.special
                key is Key.Char -> {
                    fill = if (numpad && down) palette.special else palette.key
                    if (key.c == look.target && look.target != null) { fill = Theme.MINT; ink = Theme.INK }
                }
                key is Key.Space || key is Key.Period -> fill = if (down) palette.special else palette.key
                key is Key.Shift && look.shift != Typer.Shift.OFF -> { fill = if (look.dark) Color.WHITE else palette.key; ink = Color.BLACK }
                key is Key.Enter && look.returnLabel != null -> { fill = if (down) Theme.BLUE.alpha(0.7) else Theme.BLUE; ink = Color.WHITE }
                down -> fill = palette.key
            }
            val face = faces[key] ?: continue
            c.translate(0f, 1f)
            paint.color = palette.shadow
            c.drawPath(face, paint)
            c.translate(0f, -1f)
            paint.color = fill
            c.drawPath(face, paint)
            if (cursorX != null) continue                // a blank board while it moves the cursor
            val x = (cell.corners.sumOf { it.x } / 4).toFloat()
            val y = (cell.corners.sumOf { it.y } / 4).toFloat()
            val s = title(key)
            if (s != null) {
                val size = when {
                    numpad && key is Key.Char -> 26f
                    numberRow -> 18f
                    look.page != KeyLayout.Page.LETTERS && key is Key.Char -> 20f
                    key is Key.Char || key is Key.Period -> 23f
                    else -> 15f
                }
                write(c, s, x, y, size, ink, key is Key.Enter)
                if (key == Key.Hangul && look.globe) {
                    paint.color = ink.alpha(0.45)
                    val rx = cell.corners[1].x.toFloat() - 6f
                    val ry = cell.corners[1].y.toFloat() + 6f
                    for (i in 0..2) c.drawCircle(rx - i * 3.5f, ry, 1.1f, paint)
                }
            } else {
                val id = icon(key)
                val half = 11.5f
                icons.getOrPut(id) { context.getDrawable(id)?.mutate() }?.apply {
                    setTint(ink)
                    setBounds((x - half).toInt(), (y - half).toInt(), (x + half).toInt(), (y + half).toInt())
                    draw(c)
                }
            }
        }
        (presses.lastOrNull()?.key as? Key.Char)?.let { bubble(c, it) }
        c.restore()
    }

    private fun write(c: Canvas, s: String, x: Float, y: Float, size: Float, color: Int, strong: Boolean = false) {
        text.textSize = size
        text.color = color
        text.typeface = if (strong) medium else Typeface.DEFAULT
        c.drawText(s, x, y - (text.ascent() + text.descent()) / 2, text)
    }

    /** The enlarged letter above the finger. It reaches over what is above the board. */
    private fun bubble(c: Canvas, key: Key.Char) {
        if (look.secret || look.page == KeyLayout.Page.NUMPAD || look.page == KeyLayout.Page.NUMPAD_SYMBOLS) return
        val cell = layout.cell(key) ?: return
        val left = (cell.middle.x - 25).coerceIn(2.0, layout.width - 52).toFloat()
        val top = maxOf(-ABOVE, cell.corners[0].y.toFloat() - 56)
        paint.color = if (look.dark) 0xFF808080.toInt() else Color.WHITE
        paint.setShadowLayer(4f, 0f, 1f, 0x40000000)
        c.drawRoundRect(left, top, left + 50, top + 54, 12f, 12f, paint)
        paint.clearShadowLayer()
        write(c, title(key) ?: "", left + 25, top + 27, 32f, if (look.dark) Color.WHITE else Color.BLACK)
    }

    private fun rounded(c: List<Pt>, radius: Double): Path {
        val path = Path()
        for (i in c.indices) {
            val a = c[(i + 3) % 4]
            val b = c[i]
            val d = c[(i + 1) % 4]
            fun toward(p: Pt): Pt {
                val far = hypot(p.x - b.x, p.y - b.y)
                val t = minOf(radius, far / 2) / maxOf(far, 1e-6)
                return Pt(b.x + (p.x - b.x) * t, b.y + (p.y - b.y) * t)
            }
            val p = toward(a)
            val q = toward(d)
            if (i == 0) path.moveTo(p.x.toFloat(), p.y.toFloat()) else path.lineTo(p.x.toFloat(), p.y.toFloat())
            path.quadTo(b.x.toFloat(), b.y.toFloat(), q.x.toFloat(), q.y.toFloat())
        }
        path.close()
        return path
    }

    // TalkBack

    override fun dispatchHoverEvent(e: MotionEvent) = spoken.dispatchHoverEvent(e) || super.dispatchHoverEvent(e)

    private inner class Spoken : ExploreByTouchHelper(this) {
        private val cells get() = layout.rows.flatten()

        override fun getVirtualViewAt(x: Float, y: Float) = cells.indexOfFirst { it.key == layout.cell(Pt(x / density.toDouble(), y / density.toDouble())).key }

        override fun getVisibleVirtualViews(ids: MutableList<Int>) { ids += cells.indices }

        override fun onPopulateNodeForVirtualView(id: Int, node: AccessibilityNodeInfoCompat) {
            val cell = cells.getOrNull(id)
            node.contentDescription = when (val key = cell?.key) {
                null -> ""
                is Key.Shift -> "시프트"
                is Key.Delete -> "지우기"
                is Key.Globe -> "다음 키보드"
                is Key.Hangul -> if (look.globe) "한영 전환, 길게 누르면 다음 키보드" else "한영 전환"
                is Key.Period -> "마침표"
                is Key.Enter -> look.returnLabel ?: "줄바꿈"
                else -> title(key)
            }
            node.isTextEntryKey = true
            node.addAction(AccessibilityNodeInfoCompat.ACTION_CLICK)
            @Suppress("DEPRECATION")
            node.setBoundsInParent(if (cell == null) Rect(0, 0, 1, 1)
                else Rect(dp(cell.left).toInt(), dp(cell.top).toInt(), dp(cell.right).toInt(), dp(cell.bottom).toInt()))
        }

        override fun onPerformActionForVirtualView(id: Int, action: Int, arguments: Bundle?): Boolean {
            if (action != AccessibilityNodeInfoCompat.ACTION_CLICK) return false
            onKey(cells.getOrNull(id)?.key ?: return false, null)
            return true
        }
    }

    companion object {
        /** How far above the board (dp) there is room for the enlarged letter of the top row. */
        const val ABOVE = 50f
    }
}
