package com.tohsoft.music.util

import com.tohsoft.music.data.model.Song

/**
 * Pure playback queue manipulation and formatting helpers.
 * Free of Android framework dependencies so all queue edge cases are JVM unit-tested.
 */
object PlaybackQueueUtils {

    /**
     * Moves an element from [fromIndex] to [toIndex], returning a new list.
     * Returns [list] unchanged if either index is out of bounds or equal.
     */
    fun <T> moveItem(list: List<T>, fromIndex: Int, toIndex: Int): List<T> {
        if (list.isEmpty()) return list
        if (fromIndex !in list.indices || toIndex !in list.indices) return list
        if (fromIndex == toIndex) return list
        val mutable = list.toMutableList()
        val item = mutable.removeAt(fromIndex)
        mutable.add(toIndex, item)
        return mutable
    }

    /**
     * Removes the element at [index], returning a new list.
     * Returns [list] unchanged if [index] is out of bounds.
     */
    fun <T> removeAt(list: List<T>, index: Int): List<T> {
        if (index !in list.indices) return list
        val mutable = list.toMutableList()
        mutable.removeAt(index)
        return mutable
    }

    /**
     * Batch-removes all elements whose indices appear in [indicesToRemove], returning a new list.
     */
    fun <T> removeIndices(list: List<T>, indicesToRemove: Set<Int>): List<T> {
        if (list.isEmpty() || indicesToRemove.isEmpty()) return list
        return list.filterIndexed { index, _ -> index !in indicesToRemove }
    }

    /**
     * Filters indexed queue entries by case-insensitive search query on title/artist.
     */
    fun <T> filterIndexedByQuery(
        items: List<T>,
        query: String,
        titleSelector: (T) -> String,
        artistSelector: (T) -> String
    ): List<IndexedValue<T>> {
        val q = query.trim()
        if (q.isEmpty()) return items.withIndex().toList()
        return items.withIndex().filter { (_, item) ->
            titleSelector(item).contains(q, ignoreCase = true) ||
                artistSelector(item).contains(q, ignoreCase = true)
        }
    }

    /**
     * Clears every item in [items] except the first item whose ID matches [keepId].
     */
    fun <T> clearExceptId(items: List<T>, keepId: Long?, idSelector: (T) -> Long): List<T> {
        if (keepId == null) return emptyList()
        val current = items.firstOrNull { idSelector(it) == keepId } ?: return emptyList()
        return listOf(current)
    }

    /**
     * Clears every track in [queue] except the track matching [currentSongId] (if present).
     */
    fun clearExceptCurrent(queue: List<Song>, currentSongId: Long?): List<Song> =
        clearExceptId(queue, currentSongId) { it.id }

    /**
     * Determines the replacement item when the item at [removedIndex] is removed from [itemsBefore].
     * Returns null when the removed item did not match [activeId] or when no items remain.
     */
    fun <T> nextAfterRemoval(
        itemsBefore: List<T>,
        removedIndex: Int,
        activeId: Long?,
        idSelector: (T) -> Long
    ): T? {
        if (removedIndex !in itemsBefore.indices) return null
        val removed = itemsBefore[removedIndex]
        if (idSelector(removed) != activeId) return null
        val remaining = removeAt(itemsBefore, removedIndex)
        if (remaining.isEmpty()) return null
        val targetIndex = removedIndex.coerceAtMost(remaining.lastIndex)
        return remaining[targetIndex]
    }

    /**
     * Determines the next track to select when the item at [removedIndex] is removed from [queueBefore].
     * Returns null when the removed track was not the active track or when no tracks remain.
     */
    fun nextSongAfterRemoval(
        queueBefore: List<Song>,
        removedIndex: Int,
        currentSongId: Long?
    ): Song? = nextAfterRemoval(queueBefore, removedIndex, currentSongId) { it.id }

    /**
     * Produces a concise Russian summary of queue length and total duration.
     */
    fun formatQueueSummary(trackCount: Int, totalDurationMs: Long): String {
        if (trackCount <= 0) return "Очередь пуста"
        val word = russianTrackPlural(trackCount)
        val totalSeconds = (totalDurationMs.coerceAtLeast(0L) / 1000L).toInt()
        if (totalSeconds <= 0) return "$trackCount $word"
        val hours = totalSeconds / 3600
        val minutes = (totalSeconds % 3600) / 60
        val seconds = totalSeconds % 60
        val durationPart = when {
            hours > 0 -> "${hours} ч ${minutes} мин"
            minutes > 0 -> "${minutes} мин"
            else -> "${seconds} сек"
        }
        return "$trackCount $word • $durationPart"
    }

    /**
     * Suggests a clean default playlist name when saving the active queue.
     */
    fun suggestPlaylistName(queueTitle: String): String {
        val cleaned = queueTitle.trim()
        if (cleaned.isBlank() || cleaned.equals("Все треки", ignoreCase = true)) {
            return "Моя очередь"
        }
        return if (cleaned.startsWith("Очередь:", ignoreCase = true)) {
            cleaned
        } else {
            "Очередь: $cleaned"
        }
    }

    private fun russianTrackPlural(count: Int): String {
        val mod100 = count % 100
        val mod10 = count % 10
        return when {
            mod100 in 11..14 -> "треков"
            mod10 == 1 -> "трек"
            mod10 in 2..4 -> "трека"
            else -> "треков"
        }
    }
}
