package com.sonora.ui.nowplaying

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.sonora.data.LyricLine

internal const val MAX_LYRIC_SELECTION = 6

/** Instrumental markers, empty timestamps and punctuation-only gaps have no words to share. */
internal fun selectableLyric(text: String) = text.any { it.isLetterOrDigit() }

internal enum class LyricToggle { Selected, Removed, Limit, Ignored }

/** Keep indices, so repeated choruses remain distinct and the preview follows song order. */
@Stable
internal class LyricSelectionState {
    private var indices by mutableStateOf(emptySet<Int>())
    val count: Int get() = indices.size
    var selecting by mutableStateOf(false)
        private set
    private var previewVisible by mutableStateOf(false)
    var preview: Boolean
        get() = previewVisible
        set(value) { previewVisible = value && selecting && count > 0 }

    operator fun contains(index: Int) = index in indices

    fun toggle(index: Int, lines: List<LyricLine>): LyricToggle {
        if (preview || index !in lines.indices || !selectableLyric(lines[index].text)) return LyricToggle.Ignored
        if (index in indices) {
            indices = indices - index
            return LyricToggle.Removed
        }
        if (count >= MAX_LYRIC_SELECTION) return LyricToggle.Limit
        indices = indices + index
        selecting = true
        return LyricToggle.Selected
    }

    fun selectedText(lines: List<LyricLine>): List<String> = indices.sorted().mapNotNull { index ->
        lines.getOrNull(index)?.text?.takeIf(::selectableLyric)
    }

    fun cancel() {
        indices = emptySet()
        selecting = false
        preview = false
    }
}
