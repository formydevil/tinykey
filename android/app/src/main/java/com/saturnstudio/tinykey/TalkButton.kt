package com.saturnstudio.tinykey

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.SystemClock
import android.text.TextPaint
import android.text.TextUtils
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** The big hold-to-talk button. Hold to talk, slide up to cancel. Shared by the keyboard and the app. */
class TalkButton(context: Context, private val compact: Boolean = false, private val radius: Float = if (compact) 14f else 22f) : View(context) {
    var onPress: () -> Unit = {}
    var onArm: (Boolean) -> Unit = {}
    var onRelease: (cancelled: Boolean) -> Unit = {}
    var idleTitle = "누르고 말하기"
        set(v) { if (field != v) { field = v; describe(); invalidate() } }
    var iconOnly = false
        set(v) { if (field != v) { field = v; invalidate() } }
    var state = Talk.State()
        set(v) {
            if (field == v) return
            val changed = field.phase != v.phase || field.cancelArmed != v.cancelArmed
            field = v
            if (changed) { describe(); squeeze() }
            invalidate()
        }

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create(Typeface.DEFAULT, 600, false) }
    private val box = RectF()
    private var signal: Shader? = null
    private var listen: Shader? = null
    private var shown = 0.0                       // the level as drawn: glides between updates
    private var downY = 0f
    private var active = false
    private var armed = false

    init {
        isClickable = true
        describe()
    }

    // touches

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                active = true
                armed = false
                downY = e.y
                onPress()
            }
            MotionEvent.ACTION_MOVE -> if (active) {
                val up = e.y - downY < -dp(50)
                if (up != armed) { armed = up; onArm(up) }
            }
            MotionEvent.ACTION_UP -> if (active) { active = false; onRelease(armed) }
            // The system took the touch away (e.g. the keyboard went away): a cancel.
            MotionEvent.ACTION_CANCEL -> if (active) { active = false; onRelease(true) }
        }
        return true
    }

    /** TalkBack: one double tap starts, the next one stops. */
    override fun performClick(): Boolean {
        super.performClick()
        if (state.phase == Talk.Phase.STARTING || state.phase == Talk.Phase.LISTENING) onRelease(false) else onPress()
        return true
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = Button::class.java.name
    }

    private fun describe() {
        contentDescription = when (state.phase) {
            Talk.Phase.IDLE -> idleTitle
            Talk.Phase.STARTING -> "마이크 켜는 중"
            Talk.Phase.LISTENING -> if (state.cancelArmed) "놓으면 취소" else "듣는 중"
            Talk.Phase.PROCESSING -> "받아쓰는 중"
            Talk.Phase.DONE -> "입력했어요"
        }
    }

    // drawing

    private fun squeeze() {
        val s = if (state.phase == Talk.Phase.LISTENING || state.phase == Talk.Phase.STARTING) 0.985f else 1f
        animate().scaleX(s).scaleY(s).setDuration(160).start()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        signal = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), Theme.MINT, Theme.CYAN, Shader.TileMode.CLAMP)
        listen = LinearGradient(0f, 0f, w.toFloat(), 0f, Theme.LISTEN, Theme.LISTEN_END, Shader.TileMode.CLAMP)
        box.set(0f, 0f, w.toFloat(), h.toFloat())
    }

    override fun onDraw(c: Canvas) {
        val listening = state.phase == Talk.Phase.LISTENING
        val cancel = listening && state.cancelArmed
        fill.shader = if (cancel) null else if (listening) listen else signal
        fill.color = if (cancel) 0xFF525252.toInt() else Color.WHITE
        val glow = if (cancel) 0 else if (listening) Theme.LISTEN.alpha(0.55) else Theme.MINT.alpha(0.22)
        fill.setShadowLayer(dp(if (listening) 10 + 6 * shown else 5), 0f, dp(if (listening) 0 else 2), glow)
        c.drawRoundRect(box, dp(radius), dp(radius), fill)
        when (state.phase) {
            Talk.Phase.IDLE -> if (iconOnly) iconCenter(c, R.drawable.ic_mic, Theme.INK)
                               else label(c, R.drawable.ic_mic, state.message.ifEmpty { idleTitle }.takeIf { compact } ?: idleTitle, Theme.INK)
            Talk.Phase.STARTING -> label(c, R.drawable.ic_mic, "마이크 켜는 중", Theme.INK.alpha(0.55))
            Talk.Phase.LISTENING -> if (cancel) label(c, R.drawable.ic_close, "놓으면 취소", Color.WHITE) else waveform(c)
            Talk.Phase.PROCESSING -> { shimmer(c); label(c, 0, "받아쓰는 중…", Theme.INK) }
            Talk.Phase.DONE -> label(c, R.drawable.ic_check, "입력했어요", Theme.INK)
        }
        if (listening || state.phase == Talk.Phase.PROCESSING) postInvalidateOnAnimation() else shown = 0.0
    }

    /** [icon] 0: a spinner. */
    private fun label(c: Canvas, icon: Int, title: String, color: Int) {
        val size = dp(if (compact) 20 else 24)
        val gap = dp(8)
        text.textSize = dp(if (compact) 16 else 17)
        text.color = color
        val room = width - dp(36) - size - gap
        val wide = text.measureText(title)
        if (wide > room) text.textSize = max(text.textSize * room / wide, text.textSize * 0.7f)
        val s = TextUtils.ellipsize(title, text, room, TextUtils.TruncateAt.END).toString()
        val left = (width - size - gap - text.measureText(s)) / 2
        val middle = height / 2f
        if (icon != 0) {
            context.getDrawable(icon)?.mutate()?.apply {
                setTint(color)
                setBounds(left.toInt(), (middle - size / 2).toInt(), (left + size).toInt(), (middle + size / 2).toInt())
                draw(c)
            }
        } else {
            ink.style = Paint.Style.STROKE
            ink.strokeCap = Paint.Cap.ROUND
            ink.strokeWidth = dp(2.2)
            ink.color = color
            val r = size / 2 - dp(3)
            val turn = SystemClock.uptimeMillis() % 900 / 900f * 360
            c.drawArc(left + size / 2 - r, middle - r, left + size / 2 + r, middle + r, turn, 270f, false, ink)
            ink.style = Paint.Style.FILL
        }
        c.drawText(s, left + size + gap, middle - (text.ascent() + text.descent()) / 2, text)
    }

    private fun iconCenter(c: Canvas, icon: Int, color: Int) {
        val half = dp(10).toInt()
        context.getDrawable(icon)?.mutate()?.apply {
            setTint(color)
            setBounds(width / 2 - half, height / 2 - half, width / 2 + half, height / 2 + half)
            draw(c)
        }
    }

    private fun waveform(c: Canvas) {
        shown += (state.level - shown) * 0.45
        val bars = if (compact) 24 else 26
        val bar = dp(if (compact) 3.5 else 4.5)
        val full = min(dp(if (compact) 34 else 84), height - dp(6))
        text.textSize = dp(17)
        text.color = Color.WHITE
        text.fontFeatureSettings = "tnum"
        val clock = clock(state.elapsed)
        val gap = dp(14)
        val wave = bar * (2 * bars - 1)
        var x = (width - wave - gap - text.measureText("0:00")) / 2
        val middle = height / 2f
        ink.color = Color.WHITE
        for (h in Waveform.heights(bars, shown)) {
            val half = max(bar, full * h.toFloat()) / 2
            c.drawRoundRect(x, middle - half, x + bar, middle + half, bar / 2, bar / 2, ink)
            x += 2 * bar
        }
        c.drawText(clock, x - bar + gap, middle - (text.ascent() + text.descent()) / 2, text)
        text.fontFeatureSettings = null
    }

    /** A light band sweeping across, while recognizing. */
    private fun shimmer(c: Canvas) {
        val p = SystemClock.uptimeMillis() % 1300 / 1300f
        val band = width * 0.4f
        val x = -band + p * width * 1.4f
        ink.shader = LinearGradient(x, 0f, x + band, 0f, intArrayOf(0x00FFFFFF, 0x73FFFFFF, 0x00FFFFFF), null, Shader.TileMode.CLAMP)
        c.drawRoundRect(box, dp(radius), dp(radius), ink)
        ink.shader = null
    }

    companion object {
        fun clock(seconds: Double) = seconds.toInt().let { "%d:%02d".format(it / 60, it % 60) }
    }
}

object Waveform {
    /** Bar heights (0...1) right now: following a live level, or breathing on their own (null). */
    fun heights(bars: Int, level: Double?): List<Double> {
        val t = SystemClock.uptimeMillis() / 1000.0
        val amp = if (level == null) 0.42 else 0.08 + 0.92 * level
        return List(bars) { i ->
            val arch = sin(i.toDouble() / max(1, bars - 1) * PI)
            // A live level reaches out to the last bars and moves faster than the idle breathing.
            amp * if (level == null) (0.25 + 0.75 * arch) * (0.55 + 0.45 * sin(t * 5.2 + i * 0.7) * sin(t * 2.3 + i * 0.31))
                  else (0.5 + 0.5 * arch) * (0.68 + 0.32 * sin(t * 11 + i * 1.9) * sin(t * 4.7 + i * 0.83))
        }
    }
}
