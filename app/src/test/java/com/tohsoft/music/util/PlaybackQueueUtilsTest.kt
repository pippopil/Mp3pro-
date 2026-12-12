package com.tohsoft.music.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlaybackQueueUtilsTest {

    private data class FakeTrack(val id: Long, val title: String)

    @Test
    fun moveItem_reordersItemsAndGuardsOutOfBounds() {
        val items = listOf("A", "B", "C", "D")
        assertEquals(listOf("B", "C", "A", "D"), PlaybackQueueUtils.moveItem(items, 0, 2))
        assertEquals(listOf("A", "D", "B", "C"), PlaybackQueueUtils.moveItem(items, 3, 1))
        assertEquals(items, PlaybackQueueUtils.moveItem(items, 1, 1))
        assertEquals(items, PlaybackQueueUtils.moveItem(items, -1, 2))
        assertEquals(items, PlaybackQueueUtils.moveItem(items, 0, 99))
    }

    @Test
    fun removeAt_removesOnlyValidIndex() {
        val items = listOf(10, 20, 30)
        assertEquals(listOf(10, 30), PlaybackQueueUtils.removeAt(items, 1))
        assertEquals(items, PlaybackQueueUtils.removeAt(items, -1))
        assertEquals(items, PlaybackQueueUtils.removeAt(items, 5))
    }

    @Test
    fun clearExceptId_keepsOnlyCurrentTrack() {
        val tracks = listOf(
            FakeTrack(1L, "First"),
            FakeTrack(2L, "Second"),
            FakeTrack(3L, "Third")
        )
        assertEquals(
            listOf(FakeTrack(2L, "Second")),
            PlaybackQueueUtils.clearExceptId(tracks, 2L) { it.id }
        )
        assertEquals(
            emptyList<FakeTrack>(),
            PlaybackQueueUtils.clearExceptId(tracks, null) { it.id }
        )
        assertEquals(
            emptyList<FakeTrack>(),
            PlaybackQueueUtils.clearExceptId(tracks, 99L) { it.id }
        )
    }

    @Test
    fun nextAfterRemoval_selectsNextOrPreviousWhenActiveTrackRemoved() {
        val tracks = listOf(
            FakeTrack(1L, "First"),
            FakeTrack(2L, "Second"),
            FakeTrack(3L, "Third")
        )
        // Removing non-active track returns null (keep playing current)
        assertNull(PlaybackQueueUtils.nextAfterRemoval(tracks, 0, activeId = 2L) { it.id })
        // Removing active middle track picks next track that slides into same index
        assertEquals(
            FakeTrack(3L, "Third"),
            PlaybackQueueUtils.nextAfterRemoval(tracks, 1, activeId = 2L) { it.id }
        )
        // Removing active last track picks the new last track
        assertEquals(
            FakeTrack(2L, "Second"),
            PlaybackQueueUtils.nextAfterRemoval(tracks, 2, activeId = 3L) { it.id }
        )
        // Removing sole track returns null
        assertNull(
            PlaybackQueueUtils.nextAfterRemoval(listOf(FakeTrack(1L, "Only")), 0, activeId = 1L) { it.id }
        )
    }

    @Test
    fun formatQueueSummary_andSuggestPlaylistName() {
        assertEquals("Очередь пуста", PlaybackQueueUtils.formatQueueSummary(0, 0L))
        assertEquals("1 трек • 3 мин", PlaybackQueueUtils.formatQueueSummary(1, 3 * 60_000L))
        assertEquals("3 трека • 12 мин", PlaybackQueueUtils.formatQueueSummary(3, 12 * 60_000L))
        assertEquals("12 треков • 1 ч 5 мин", PlaybackQueueUtils.formatQueueSummary(12, 65 * 60_000L))

        assertEquals("Моя очередь", PlaybackQueueUtils.suggestPlaylistName("Все треки"))
        assertEquals("Моя очередь", PlaybackQueueUtils.suggestPlaylistName("   "))
        assertEquals("Очередь: Rock", PlaybackQueueUtils.suggestPlaylistName("Rock"))
        assertEquals("Очередь: Roadtrip", PlaybackQueueUtils.suggestPlaylistName("Очередь: Roadtrip"))
    }
}
