package com.saturnstudio.tinykey

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Local clipboard history panel shown in place of the letter keys. */
@SuppressLint("ViewConstructor")
class ClipboardBoard(context: Context, private val palette: Palette) : LinearLayout(context) {
    var onPaste: (ClipItem) -> Unit = {}
    var onSaveMemo: (ClipItem) -> Unit = {}
    var onDelete: (ClipItem) -> Unit = {}
    var onClear: () -> Unit = {}
    var onClose: () -> Unit = {}

    private var shown: List<ClipItem>? = null
    private var shownSaved: Set<String> = emptySet()
    private var confirmClear = false
    private val timer = Handler(Looper.getMainLooper())
    private val resetClear = Runnable { setConfirm(false) }

    private val countLabel = TextView(context).apply {
        textSize = 12f
        setTextColor(palette.label.alpha(0.55))
    }

    private val clearButton = TextView(context).apply {
        textSize = 12.5f
        typeface = SEMIBOLD
        gravity = Gravity.CENTER
        setPadding(px(10), px(4), px(10), px(4))
        isClickable = true
        setOnClickListener {
            if (confirmClear) {
                setConfirm(false)
                onClear()
            } else {
                setConfirm(true)
            }
        }
    }

    private val listBox = LinearLayout(context).apply {
        orientation = VERTICAL
        setPadding(px(6), px(2), px(6), px(6))
        showDividers = SHOW_DIVIDER_MIDDLE
        dividerDrawable = GradientDrawable().apply { setSize(0, px(6)) }
    }

    private val scrollView = ScrollView(context).apply {
        isVerticalScrollBarEnabled = true
        overScrollMode = OVER_SCROLL_IF_CONTENT_SCROLLS
        addView(listBox, LayoutParams(MATCH, WRAP))
    }

    private val emptyView = LinearLayout(context).apply {
        orientation = VERTICAL
        gravity = Gravity.CENTER
        setPadding(px(24), px(12), px(24), px(12))
        addView(ImageView(context).apply {
            setImageResource(R.drawable.ic_clipboard)
            imageTintList = ColorStateList.valueOf(palette.label.alpha(0.35))
        }, LayoutParams(px(28), px(28)).apply { bottomMargin = px(8) })
        addView(TextView(context).apply {
            text = "복사한 내용이 여기에 쌓여요"
            textSize = 14f
            typeface = SEMIBOLD
            setTextColor(palette.label.alpha(0.75))
            gravity = Gravity.CENTER
        })
        addView(TextView(context).apply {
            text = "최대 ${ClipboardHistory.LIMIT}개까지 이 휴대폰에만 저장돼요"
            textSize = 12f
            setTextColor(palette.label.alpha(0.45))
            gravity = Gravity.CENTER
            setPadding(0, px(3), 0, 0)
        })
    }

    init {
        orientation = VERTICAL

        val header = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(px(10), px(2), px(6), px(2))

            addView(TextView(context).apply {
                text = "클립보드"
                textSize = 13f
                typeface = SEMIBOLD
                setTextColor(palette.label)
            })
            addView(countLabel, LayoutParams(WRAP, WRAP).apply { marginStart = px(6) })
            addView(View(context), LayoutParams(0, 1, 1f))
            addView(clearButton, LayoutParams(WRAP, px(28)).apply { marginEnd = px(4) })
            addView(ImageView(context).apply {
                setImageResource(R.drawable.ic_keyboard)
                imageTintList = ColorStateList.valueOf(palette.label.alpha(0.8))
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                setPadding(px(6), px(6), px(6), px(6))
                contentDescription = "글자 자판으로 돌아가기"
                background = roundedSelector(0x00000000, palette.special, 8f)
                setOnClickListener { onClose() }
            }, LayoutParams(px(34), px(30)))
        }

        val slot = FrameLayout(context).apply {
            addView(scrollView, FrameLayout.LayoutParams(MATCH, MATCH))
            addView(emptyView, FrameLayout.LayoutParams(MATCH, MATCH))
        }

        addView(header, LayoutParams(MATCH, px(34)))
        addView(slot, LayoutParams(MATCH, 0, 1f))
        setConfirm(false)
        show(emptyList())
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        timer.removeCallbacks(resetClear)
    }

    fun resetConfirm() = setConfirm(false)

    fun show(items: List<ClipItem>, savedTexts: Set<String> = emptySet()) {
        if (items == shown && savedTexts == shownSaved) return
        shown = items
        shownSaved = savedTexts
        countLabel.text = "${items.size}/${ClipboardHistory.LIMIT}"
        clearButton.visibility = if (items.isEmpty()) GONE else VISIBLE
        if (items.isEmpty()) setConfirm(false)
        emptyView.visibility = if (items.isEmpty()) VISIBLE else GONE
        scrollView.visibility = if (items.isEmpty()) GONE else VISIBLE

        listBox.removeAllViews()
        for (item in items) listBox.addView(card(item, item.text.trim() in savedTexts), LayoutParams(MATCH, WRAP))
    }

    private fun card(item: ClipItem, saved: Boolean): View = LinearLayout(context).apply {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = px(46)
        setPadding(px(12), px(8), px(4), px(8))
        background = roundedSelector(palette.key, palette.special, 10f)
        contentDescription = ClipboardHistory.preview(item.text)
        setOnClickListener { onPaste(item) }

        addView(TextView(context).apply {
            text = ClipboardHistory.preview(item.text)
            textSize = 14f
            setTextColor(palette.label)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }, LayoutParams(0, WRAP, 1f))

        addView(ImageView(context).apply {
            setImageResource(if (saved) R.drawable.ic_check else R.drawable.ic_memo)
            imageTintList = ColorStateList.valueOf(if (saved) Theme.MINT else palette.label.alpha(0.55))
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(px(8), px(8), px(8), px(8))
            contentDescription = if (saved) "메모에 저장됨" else "자주 쓰는 메모에 저장"
            background = roundedSelector(0x00000000, palette.board.alpha(0.5), 8f)
            setOnClickListener { if (!saved) onSaveMemo(item) }
        }, LayoutParams(px(34), px(34)).apply { marginStart = px(4) })

        addView(ImageView(context).apply {
            setImageResource(R.drawable.ic_close)
            imageTintList = ColorStateList.valueOf(palette.label.alpha(0.55))
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(px(8), px(8), px(8), px(8))
            contentDescription = "삭제"
            background = roundedSelector(0x00000000, palette.board.alpha(0.5), 8f)
            setOnClickListener { onDelete(item) }
        }, LayoutParams(px(34), px(34)))
    }

    private fun setConfirm(on: Boolean) {
        confirmClear = on
        timer.removeCallbacks(resetClear)
        if (on) {
            clearButton.text = "삭제 확인"
            clearButton.setTextColor(android.graphics.Color.WHITE)
            clearButton.background = roundedRect(Theme.LISTEN, 10f)
            timer.postDelayed(resetClear, 3000)
        } else {
            clearButton.text = "모두 지우기"
            clearButton.setTextColor(palette.label.alpha(0.7))
            clearButton.background = roundedSelector(0x00000000, palette.special, 10f)
        }
    }

    private fun roundedRect(color: Int, radiusDp: Float) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radiusDp)
    }

    private fun roundedSelector(normal: Int, pressed: Int, radiusDp: Float) = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_pressed), roundedRect(pressed, radiusDp))
        addState(intArrayOf(), roundedRect(normal, radiusDp))
    }

    private fun px(v: Int) = dp(v).toInt()

    private companion object {
        const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
        val SEMIBOLD: Typeface = Typeface.create(Typeface.DEFAULT, 600, false)
    }
}
