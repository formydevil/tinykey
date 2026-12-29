package com.saturnstudio.tinykey

import android.content.ClipData
import android.content.Context
import java.util.UUID

/** One copied text item. Stays on this device. */
data class ClipItem(
    val text: String,
    val date: Long = System.currentTimeMillis(),
    val id: String = UUID.randomUUID().toString(),
)

/** Clipboard history logic and safe extraction from Android's ClipData. */
object ClipboardHistory {
    const val LIMIT = 50
    const val MAX_CHARS = 50_000

    fun add(items: List<ClipItem>, text: String, date: Long = System.currentTimeMillis()): List<ClipItem> {
        if (text.isBlank() || text.length > MAX_CHARS) return items
        val existing = items.firstOrNull { it.text == text }
        val entry = existing?.copy(date = date) ?: ClipItem(text = text, date = date)
        return (listOf(entry) + items.filterNot { it.text == text }).take(LIMIT)
    }

    fun delete(items: List<ClipItem>, id: String): List<ClipItem> = items.filterNot { it.id == id }

    /** Collapses newlines and runs of spaces for card display while keeping the stored text exact. */
    fun preview(text: String): String = text.trim().replace(WHITESPACE, " ")

    /** Extracts plain text from [clip], skipping image/binary URIs and never throwing on foreign ContentProviders. */
    fun extractText(clip: ClipData?, context: Context): String? {
        if (clip == null || clip.itemCount == 0) return null
        val item = clip.getItemAt(0)
        item.text?.toString()?.let { return it.takeIf { s -> s.isNotBlank() } }
        val desc = clip.description
        val hasTextMime = desc != null && (0 until desc.mimeTypeCount).any { desc.getMimeType(it).startsWith("text/") }
        if (item.uri != null && !hasTextMime) return null
        return runCatching { item.coerceToText(context)?.toString() }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    /** Distinguishes one copy event from another so a deleted clip does not reappear from the same system clip. */
    fun signature(clip: ClipData, text: String): String = "${clip.description?.timestamp ?: 0L}:${text.length}:${text.hashCode()}"

    private val WHITESPACE = Regex("\\s+")
}
