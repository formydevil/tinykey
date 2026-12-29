package com.saturnstudio.tinykey

import java.util.UUID

/** One user-registered snippet for quick insertion. Stays on this device. */
data class MemoItem(
    val text: String,
    val date: Long = System.currentTimeMillis(),
    val id: String = UUID.randomUUID().toString(),
)

/** Pure operations on the saved memo list. */
object MemoStore {
    const val LIMIT = 100
    const val MAX_CHARS = 10_000

    fun add(items: List<MemoItem>, raw: String, date: Long = System.currentTimeMillis()): List<MemoItem> {
        val text = raw.trim()
        if (text.isEmpty() || text.length > MAX_CHARS) return items
        if (items.any { it.text == text }) return items
        return (listOf(MemoItem(text = text, date = date)) + items).take(LIMIT)
    }

    fun update(items: List<MemoItem>, id: String, raw: String): List<MemoItem> {
        val text = raw.trim()
        if (text.isEmpty() || text.length > MAX_CHARS) return items
        return items.map { if (it.id == id) it.copy(text = text) else it }
    }

    fun delete(items: List<MemoItem>, id: String): List<MemoItem> = items.filterNot { it.id == id }

    fun move(items: List<MemoItem>, id: String, delta: Int): List<MemoItem> {
        val i = items.indexOfFirst { it.id == id }
        val j = i + delta
        if (i < 0 || j !in items.indices) return items
        val next = items.toMutableList()
        val item = next.removeAt(i)
        next.add(j, item)
        return next
    }
}
