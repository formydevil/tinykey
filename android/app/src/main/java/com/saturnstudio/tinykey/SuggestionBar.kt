package com.saturnstudio.tinykey

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Naver-style horizontal suggestion strip shown in the top bar while typing.
 * Each candidate keeps its natural width (no cramped 1/3 truncation) and scrolls smoothly horizontally.
 * Tap to accept; long-press a learned suggestion to forget it.
 */
@SuppressLint("ViewConstructor")
class SuggestionBar(context: Context, private val palette: Palette) : HorizontalScrollView(context) {
    var onAccept: (Suggestion) -> Unit = {}
    var onForget: (Suggestion) -> Unit = {}

    private var shown: List<Suggestion> = emptyList()

    private val row = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE
        dividerDrawable = GradientDrawable().apply {
            setColor(palette.label.alpha(0.18))
            setSize(px(1), px(18))
        }
        dividerPadding = px(8)
    }

    init {
        isHorizontalScrollBarEnabled = false
        isHorizontalFadingEdgeEnabled = true
        setFadingEdgeLength(px(18))
        isFillViewport = true
        clipChildren = true
        clipToPadding = true
        clipToOutline = true
        overScrollMode = OVER_SCROLL_IF_CONTENT_SCROLLS
        background = GradientDrawable().apply {
            setColor(palette.special)
            cornerRadius = dp(14f)
        }
        addView(row, LayoutParams(WRAP, MATCH))
    }

    fun show(items: List<Suggestion>) {
        if (items == shown) return
        shown = items
        row.removeAllViews()
        scrollTo(0, 0)
        val single = items.size == 1
        items.forEachIndexed { index, item ->
            val chip = TextView(context).apply {
                text = item.text
                textSize = 14f
                typeface = if (index == 0) SEMIBOLD else Typeface.DEFAULT
                setTextColor(palette.label)
                gravity = Gravity.CENTER
                isSingleLine = true
                ellipsize = TextUtils.TruncateAt.END
                if (!single) maxWidth = px(220)
                setPadding(px(13), 0, px(13), 0)
                background = chipBackground()
                isClickable = true
                isLongClickable = !item.fromMemo
                contentDescription = if (item.fromMemo) "${item.text} (메모)" else "${item.text}, 길게 누르면 학습 삭제"
                setOnClickListener { onAccept(item) }
                setOnLongClickListener {
                    if (item.fromMemo) false else { onForget(item); true }
                }
            }
            val lp = if (single) {
                LinearLayout.LayoutParams(0, MATCH, 1f)
            } else {
                LinearLayout.LayoutParams(WRAP, MATCH).apply { minimumWidth = px(64) }
            }
            row.addView(chip, lp)
        }
    }

    private fun chipBackground() = StateListDrawable().apply {
        addState(
            intArrayOf(android.R.attr.state_pressed),
            GradientDrawable().apply {
                setColor(palette.key)
                cornerRadius = dp(10f)
            },
        )
        addState(intArrayOf(), GradientDrawable().apply { setColor(0x00000000) })
    }

    private fun px(v: Int) = dp(v).toInt()

    private companion object {
        const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
        val SEMIBOLD: Typeface = Typeface.create(Typeface.DEFAULT, 600, false)
    }
}
