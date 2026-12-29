package com.tohsoft.music.data.db

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RoomTrackDatabaseSmokeTest {

    private lateinit var database: RoomTrackDatabase
    private lateinit var dao: TrackDao

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        database = Room.inMemoryDatabaseBuilder(context, RoomTrackDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        dao = database.trackDao()
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun upsertAndIncrementPlayCount_persistsTagsAndCount() {
        val entity = TrackEntity(
            trackId = 42L,
            title = "Midnight Highway",
            artist = "Karl Casey",
            album = "Synthwave",
            genre = "Electronic",
            tags = listOf("synth", "night")
        )
        dao.insertOrReplaceSync(entity)
        dao.incrementPlayCountSync(42L, 1_700_000_000_000L)

        val loaded = dao.getTrackByIdSync(42L)
        assertNotNull(loaded)
        assertEquals(1, loaded?.playCount)
        assertEquals(listOf("synth", "night"), loaded?.tags)
        assertEquals(1, dao.countTracksSync())
    }
}
