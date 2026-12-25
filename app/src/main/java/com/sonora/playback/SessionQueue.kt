package com.sonora.playback

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** One immutable publication for the transport, MediaSession and Up Next. Keys identify occurrences. */
internal data class SessionQueueSnapshot<T>(
    val items: List<T> = emptyList(),
    val entryKeys: List<String> = emptyList(),
    val index: Int = 0,
    val shuffleEnabled: Boolean = false,
) {
    fun adjacent(delta: Int, wrap: Boolean): Int? {
        if (items.isEmpty()) return null
        val target = index + delta
        return if (wrap) Math.floorMod(target, items.size) else target.takeIf { it in items.indices }
    }

    fun reordered(order: List<Int>) = copy(items = order.map(items::get), entryKeys = order.map(entryKeys::get))

    fun insert(at: Int, added: List<T>, keys: List<String>) = copy(
        items = items.toMutableList().apply { addAll(at, added) },
        entryKeys = entryKeys.toMutableList().apply { addAll(at, keys) },
        index = if (items.isNotEmpty() && at <= index) index + added.size else index,
    )
}

/** All writes run under SonoraSessionPlayer.controls. No player open/seek is necessary to reorder. */
internal class SessionQueue<T>(
    scope: CoroutineScope,
    private val entryKey: (T) -> String? = { null },
    private val shuffleOrder: (List<T>, Int) -> List<Int> = { items, index ->
        SessionQueueOrder.shuffleUpcoming(items.indices.toList(), index)
    },
) {
    private val mutable = MutableStateFlow(SessionQueueSnapshot<T>())
    val state = mutable.asStateFlow()
    val shuffleEnabled = state.map { it.shuffleEnabled }.stateIn(scope, SharingStarted.Eagerly, false)
    private var original: SessionQueueSnapshot<T>? = null
    private var serial = 0L

    private fun keys(items: List<T>, existing: List<String> = emptyList()): List<String> {
        val used = existing.toHashSet()
        return items.map { item ->
            var key = entryKey(item).orEmpty()
            while (key.isBlank() || !used.add(key)) key = "session:${++serial}"
            key
        }
    }

    private fun shuffled(before: SessionQueueSnapshot<T>, keepThrough: Int = before.index): SessionQueueSnapshot<T> {
        original = before
        return before.reordered(shuffleOrder(before.items, keepThrough)).copy(shuffleEnabled = true)
    }

    fun replace(items: List<T>, index: Int, startShuffled: Boolean = false) {
        val active = if (startShuffled || items.isEmpty()) 0 else index.coerceIn(0, items.lastIndex)
        val queue = SessionQueueSnapshot(items.toList(), keys(items), active)
        mutable.value = when {
            startShuffled -> shuffled(queue, keepThrough = -1)
            state.value.shuffleEnabled -> shuffled(queue)
            else -> queue
        }
    }

    fun toggle() = setShuffle(!state.value.shuffleEnabled)

    fun setShuffle(enabled: Boolean) {
        val now = state.value
        if (enabled == now.shuffleEnabled) return
        if (enabled) {
            mutable.value = shuffled(now)
        } else {
            val before = checkNotNull(original)
            original = null
            val current = now.entryKeys.getOrNull(now.index)
            mutable.value = before.copy(index = if (current == null) 0 else before.entryKeys.indexOf(current))
        }
    }

    fun select(index: Int) {
        val now = state.value
        if (index in now.items.indices) mutable.value = now.copy(index = index)
    }

    fun insert(at: Int, added: List<T>, playNext: Boolean) {
        if (added.isEmpty()) return
        val now = state.value
        val insertion = at.coerceIn(0, now.items.size)
        val keys = keys(added, now.entryKeys)
        original = original?.let { before ->
            // A playing occurrence can be last in the shuffle but in the middle of the original.
            val originalPosition = when {
                playNext && now.items.isNotEmpty() -> before.entryKeys.indexOf(now.entryKeys[now.index]) + 1
                insertion == now.items.size -> before.items.size
                else -> before.entryKeys.indexOf(now.entryKeys[insertion])
            }
            before.insert(originalPosition, added, keys)
        }
        mutable.value = now.insert(insertion, added, keys)
    }

    /** Manual moves apply to the currently visible order; OFF restores the saved sequence. */
    fun move(from: Int, until: Int, destination: Int) {
        val now = state.value
        if (from <= now.index || destination <= now.index || until <= from || until > now.items.size ||
            destination > now.items.size - (until - from) || from == destination) return
        val order = now.items.indices.toMutableList()
        val range = order.subList(from, until)
        val moved = range.toList()
        range.clear()
        order.addAll(destination, moved)
        mutable.value = now.reordered(order)
    }
}
