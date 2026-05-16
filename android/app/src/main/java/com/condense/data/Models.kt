package com.condense.data

import androidx.compose.ui.graphics.Color
import com.google.firebase.Timestamp

data class Entry(
    val id: String = "",
    val urlHash: String = "",
    val url: String = "",
    val title: String = "",
    val favicon: String = "",
    val domain: String = "",
    val nuke: String = "",
    val tldr: String = "",
    val brief: String = "",
    val tags: List<String> = emptyList(),
    val pinned: Boolean = false,
    val originalChars: Int = 0,
    val originalWords: Int = 0,
    val condenseMs: Int = 0,
    val createdAt: Timestamp? = null,
)

data class CondenseResult(
    val urlHash: String,
    val url: String,
    val title: String,
    val favicon: String,
    val nuke: String,
    val tldr: String,
    val brief: String,
    val tags: List<String>,
    val originalChars: Int,
    val originalWords: Int,
    val condenseMs: Int,
    val cached: Boolean,
)

enum class SummaryMode(val label: String) {
    NUKE("Nuke"), TLDR("TL;DR"), BRIEF("Brief");
    fun text(e: Entry): String = when (this) {
        NUKE -> e.nuke.ifBlank { e.tldr }
        TLDR -> e.tldr
        BRIEF -> e.brief
    }
    fun next(): SummaryMode = values()[(ordinal + 1) % values().size]
}

object Tags {
    val ALL = listOf("ai", "tech", "gaming", "finance", "healthcare", "science", "business", "politics", "entertainment", "sports", "lifestyle", "education", "other")
    private val COLORS = mapOf(
        "ai" to Color(0xFF8B5CF6),           // purple
        "tech" to Color(0xFF0B5FFF),          // blue
        "gaming" to Color(0xFFEF4444),        // red
        "finance" to Color(0xFF10B981),       // green
        "healthcare" to Color(0xFF14B8A6),    // teal
        "science" to Color(0xFF6366F1),       // indigo
        "business" to Color(0xFFF59E0B),      // amber
        "politics" to Color(0xFFF97316),      // orange
        "entertainment" to Color(0xFFEC4899), // pink
        "sports" to Color(0xFF06B6D4),        // cyan
        "lifestyle" to Color(0xFFE11D48),     // rose
        "education" to Color(0xFF059669),     // emerald
        "other" to Color(0xFF6B7280),         // gray
    )
    fun color(tag: String): Color = COLORS[tag.lowercase()] ?: Color(0xFF6B7280)
    fun label(tag: String): String = tag.replaceFirstChar { it.uppercase() }
}
