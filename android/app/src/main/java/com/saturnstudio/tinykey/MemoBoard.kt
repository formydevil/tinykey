package com.saturnstudio.tinykey

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Saved frequent-memo panel shown in place of the letter keys. */
@SuppressLint("ViewConstructor")
class MemoBoard(context: Context, private val palette: Palette) : LinearLayout(context) {
    var onInsert: (MemoItem) -> Unit = {}
    var onManage: () -> Unit = {}
    var onClose: () -> Unit = {}

    private var shown: List<MemoItem>? = null

    private val countLabel = TextView(context).apply {
        textSize = 12f
        setTextColor(palette.label.alpha(0.55))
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
        setPadding(px(24), px(8), px(24), px(8))
        addView(ImageView(context).apply {
            setImageResource(R.drawable.ic_memo)
            imageTintList = ColorStateList.valueOf(palette.label.alpha(0.35))
        }, LayoutParams(px(26), px(26)).apply { bottomMargin = px(6) })
        addView(TextView(context).apply {
            text = "자주 쓰는 문구를 등록해 두세요"
            textSize = 14f
            typeface = SEMIBOLD
            setTextColor(palette.label.alpha(0.8))
            gravity = Gravity.CENTER
        })
        addView(TextView(context).apply {
            text = "등록한 메모를 한 번 탭해 바로 입력할 수 있어요"
            textSize = 12f
            setTextColor(palette.label.alpha(0.5))
            gravity = Gravity.CENTER
            setPadding(0, px(3), 0, px(10))
        })
        addView(TextView(context).apply {
            text = "+ 메모 등록하기"
            textSize = 13f
            typeface = SEMIBOLD
            setTextColor(android.graphics.Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(px(16), px(7), px(16), px(7))
            background = roundedSelector(Theme.BLUE, Theme.BLUE.alpha(0.75), 14f)
            isClickable = true
            setOnClickListener { onManage() }
        }, LayoutParams(WRAP, WRAP))
    }

    init {
        orientation = VERTICAL

        val header = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(px(10), px(2), px(6), px(2))

            addView(TextView(context).apply {
                text = "자주 쓰는 메모"
                textSize = 13f
                typeface = SEMIBOLD
                setTextColor(palette.label)
            })
            addView(countLabel, LayoutParams(WRAP, WRAP).apply { marginStart = px(6) })
            addView(View(context), LayoutParams(0, 1, 1f))
            addView(TextView(context).apply {
                text = "+ 추가 / 편집"
                textSize = 12.5f
                typeface = SEMIBOLD
                setTextColor(palette.label)
                gravity = Gravity.CENTER
                setPadding(px(10), px(4), px(10), px(4))
                background = roundedSelector(palette.key, palette.special, 10f)
                isClickable = true
                setOnClickListener { onManage() }
            }, LayoutParams(WRAP, px(28)).apply { marginEnd = px(4) })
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
        show(emptyList())
    }

    fun show(items: List<MemoItem>) {
        if (items == shown) return
        shown = items
        countLabel.text = "${items.size}"
        emptyView.visibility = if (items.isEmpty()) VISIBLE else GONE
        scrollView.visibility = if (items.isEmpty()) GONE else VISIBLE

        listBox.removeAllViews()
        for (item in items) listBox.addView(card(item), LayoutParams(MATCH, WRAP))
    }

    private fun card(item: MemoItem): View = LinearLayout(context).apply {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = px(46)
        setPadding(px(12), px(9), px(12), px(9))
        background = roundedSelector(palette.key, palette.special, 10f)
        contentDescription = ClipboardHistory.preview(item.text)
        setOnClickListener { onInsert(item) }

        addView(TextView(context).apply {
            text = ClipboardHistory.preview(item.text)
            textSize = 14f
            setTextColor(palette.label)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }, LayoutParams(0, WRAP, 1f))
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
