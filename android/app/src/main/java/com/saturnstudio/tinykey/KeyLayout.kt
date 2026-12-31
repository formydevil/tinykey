package com.saturnstudio.tinykey

import kotlin.math.abs

data class Pt(val x: Double = 0.0, val y: Double = 0.0)

/**
 * Where the thumbs really land: for each letter key, the sum of the distances from its middle (in key sizes) and how
 * many taps. No text and no order of keys. Shared by Korean and English, whose letters sit on the same keys.
 */
data class TouchFit(val spots: Map<Char, Spot> = emptyMap()) {
    data class Spot(val x: Double = 0.0, val y: Double = 0.0, val n: Double = 0.0)

    val taps get() = spots.values.sumOf { it.n }.toInt()

    /** [weight]: practice taps, whose key is certain, count more than everyday ones. */
    fun with(key: Char, d: Pt, weight: Double = 1.0): TouchFit {
        if (abs(d.x) >= 1.2 || abs(d.y) >= 1) return this                       // meant for another key
        var s = spots[key] ?: Spot()
        if (s.n >= 120) s = Spot(s.x / 2, s.y / 2, s.n / 2)                     // hands change: old taps fade
        return TouchFit(spots + (key to Spot(s.x + d.x * weight, s.y + d.y * weight, s.n + weight)))
    }

    /** How far to move each key. With few taps a key follows the hand's overall drift, and no key moves far. */
    fun offsets(): Map<Char, Pt> {
        val n = spots.values.sumOf { it.n } + 20
        val hand = Pt(spots.values.sumOf { it.x } / n, spots.values.sumOf { it.y } / n)
        return "qwertyuiopasdfghjklzxcvbnm".associateWith { key ->
            val s = spots[key] ?: Spot()
            Pt(((s.x + 4 * hand.x) / (s.n + 4)).coerceIn(-0.3, 0.3), ((s.y + 4 * hand.y) / (s.n + 4)).coerceIn(-0.24, 0.24))
        }
    }
}

sealed interface Key {
    data class Char(val c: kotlin.Char) : Key
    data class Page(val page: KeyLayout.Page) : Key
    data object Shift : Key
    data object Delete : Key
    data object Globe : Key
    data object Hangul : Key
    data object Space : Key
    data object Period : Key
    data object Enter : Key
}

/** The keys of one page for a given size, in dp. Every point belongs to a key: there are no dead gaps. */
class KeyLayout(page: Page, val width: Double, val height: Double, globe: Boolean, offsets: Map<Char, Pt> = emptyMap()) {
    enum class Page { LETTERS, NUMBERS, SYMBOLS, NUMPAD, NUMPAD_SYMBOLS }

    /** [base]: the plain, unfitted cell, gaps included; [middle]: where taps are expected. */
    class Cell(val key: Key, val left: Double, val top: Double, val right: Double, val bottom: Double, val middle: Pt) {
        /** The drawn key: top left, top right, bottom right, bottom left. */
        var corners: List<Pt> = emptyList()
            internal set
        val midX get() = (left + right) / 2
        val midY get() = (top + bottom) / 2
    }

    val unitWidth = width / 10                    // one letter cell
    val unitHeight: Double
    val rows: List<List<Cell>>
    private val rowY: DoubleArray
    private val movableEdges = if (page == Page.LETTERS) setOf(2, 3) else emptySet()

    init {
        fun chars(s: String, w: Double = 1.0) = s.map { Key.Char(it) to w }
        val letters = page == Page.LETTERS
        val left = listOf(Key.Page(if (letters) Page.NUMBERS else Page.LETTERS) to 1.4, Key.Hangul to 1.3)
        val plan: List<List<Pair<Key, Double>>> = when (page) {               // widths in letter cells
            Page.NUMPAD -> listOf(
                chars("123", 2.5) + (Key.Delete to 2.5),
                chars("456", 2.5) + (Key.Space to 2.5),
                chars("789", 2.5) + (Key.Page(Page.NUMPAD_SYMBOLS) to 2.5),
                chars("*0#", 2.5) + (Key.Enter to 2.5),
            )
            Page.NUMPAD_SYMBOLS -> listOf(
                chars("+-.", 2.5) + (Key.Delete to 2.5),
                chars(",/:", 2.5) + (Key.Space to 2.5),
                chars("()~", 2.5) + (Key.Page(Page.NUMPAD) to 2.5),
                listOf(Key.Page(Page.LETTERS) to 2.5, Key.Char('0') to 2.5, Key.Char('=') to 2.5, Key.Enter to 2.5),
            )
            Page.LETTERS -> listOf(chars("1234567890"), chars("qwertyuiop"), chars("asdfghjkl"),
                                   listOf(Key.Shift to 1.5) + chars("zxcvbnm") + (Key.Delete to 1.5)) +
                            listOf(left + (Key.Space to 10 - 2.8 - left.sumOf { it.second }) + (Key.Period to 1.0) + (Key.Enter to 1.8))
            Page.NUMBERS -> listOf(chars("1234567890"), chars("%₩=&·*-+<>"), chars("@#:;^♡_/()"),
                                   listOf(Key.Page(Page.SYMBOLS) to 1.5) + chars("'\"~.,!?") + (Key.Delete to 1.5)) +
                            listOf(left + (Key.Space to 10 - 2.8 - left.sumOf { it.second }) + (Key.Period to 1.0) + (Key.Enter to 1.8))
            Page.SYMBOLS -> listOf(chars("1234567890"), chars("[]{}\$€£¥\\|"), chars("`¡¿§°•☆★※…"),
                                   listOf(Key.Page(Page.NUMBERS) to 1.5) + chars("'\"~.,!?") + (Key.Delete to 1.5)) +
                            listOf(left + (Key.Space to 10 - 2.8 - left.sumOf { it.second }) + (Key.Period to 1.0) + (Key.Enter to 1.8))
        }
        val rowWeights = when (page) {
            Page.LETTERS, Page.NUMBERS, Page.SYMBOLS -> listOf(0.76, 1.0, 1.0, 1.0, 1.0)
            else -> List(plan.size) { 1.0 }
        }
        unitHeight = height / rowWeights.sum()
        rowY = DoubleArray(plan.size + 1)
        for (r in plan.indices) rowY[r + 1] = rowY[r] + rowWeights[r] * unitHeight

        rows = plan.mapIndexed { r, row ->
            var x = (10 - row.sumOf { it.second }) / 2 * unitWidth
            val top = rowY[r]
            val bottom = rowY[r + 1]
            val h = bottom - top
            row.map { (key, w) ->
                val from = x
                x += w * unitWidth
                val o = (key as? Key.Char)?.takeIf { letters && it.c in 'a'..'z' }?.let { offsets[it.c] } ?: Pt()
                Cell(key, from, top, x, bottom,
                     Pt((from + x) / 2 + o.x * unitWidth, (top + bottom) / 2 + o.y * h))
            }
        }
        for (r in rows.indices) {
            val gy = if (rowWeights[r] < 0.9) GAP_Y_SLIM else GAP_Y
            for (i in rows[r].indices) {
                rows[r][i].corners = listOf(corner(r, i, top = true, right = false, GAP_X, gy), corner(r, i, top = true, right = true, -GAP_X, gy),
                                            corner(r, i, top = false, right = true, -GAP_X, -gy), corner(r, i, top = false, right = false, GAP_X, -gy))
            }
        }
    }

    fun cell(at: Pt): Cell {
        val r = (rows.lastIndex downTo 1).firstOrNull { at.y >= edge(it, at.x) } ?: 0
        return rows[r][(0 until rows[r].size - 1).count { at.x > side(r, it, at.y) }]
    }

    fun cell(key: Key): Cell? = rows.firstNotNullOfOrNull { row -> row.firstOrNull { it.key == key } }

    /** Distance of a tap from the plain middle of a key, in key sizes. */
    fun distance(p: Pt, from: Cell) = Pt((p.x - from.midX) / unitWidth, (p.y - from.midY) / unitHeight)

    // borders

    /** The border above row r at x: halfway between the expected taps of the rows on both sides. */
    private fun edge(r: Int, x: Double): Double {
        val y = rowY[r]
        if (r !in movableEdges) return y          // outer edges, number row, and bottom row stay put
        return y + (shift(r - 1, x) + shift(r, x)) / 2
    }

    /** How far row r has moved up or down at x. */
    private fun shift(r: Int, x: Double): Double {
        val row = rows[r]
        fun d(c: Cell) = c.middle.y - c.midY
        val i = row.indexOfLast { it.midX <= x }
        if (i < 0) return d(row[0])
        if (i + 1 >= row.size) return d(row[i])
        val t = (x - row[i].midX) / (row[i + 1].midX - row[i].midX)
        return d(row[i]) * (1 - t) + d(row[i + 1]) * t
    }

    /** The border between keys i and i + 1 of row r at height y: halfway between, at a right angle to the line joining them. */
    private fun side(r: Int, i: Int, y: Double): Double {
        val a = rows[r][i]
        val b = rows[r][i + 1]
        val moved = (a.middle.x - a.midX + b.middle.x - b.midX) / 2
        val slope = ((b.middle.y - a.middle.y) / maxOf(1.0, b.middle.x - a.middle.x)).coerceIn(-0.18, 0.18)   // stay key-shaped
        return a.right + moved - (y - (a.middle.y + b.middle.y) / 2) * slope
    }

    private fun corner(r: Int, i: Int, top: Boolean, right: Boolean, dx: Double, dy: Double): Pt {
        val row = rows[r]
        val border = if (top) r else r + 1
        fun x(y: Double) = if (right) (if (i + 1 < row.size) side(r, i, y) else row[i].right)
                           else (if (i > 0) side(r, i - 1, y) else row[i].left)
        var y = edge(border, if (right) row[i].right else row[i].left)
        y = edge(border, x(y))
        return Pt(x(y) + dx, y + dy)
    }

    private companion object {
        const val GAP_X = 3.0
        const val GAP_Y = 4.5
        const val GAP_Y_SLIM = 3.0
    }
}
