package com.tohsoft.music.domain.usecase

import org.junit.Assert.assertEquals
import org.junit.Test

class NormalizeTrackTagsUseCaseTest {

    private val useCase = NormalizeTrackTagsUseCase()

    @Test
    fun normalize_trimsLowercasesStripsHashAndDeduplicates() {
        val result = useCase.normalize(listOf("  #Bass ", "BASS", "", "   ", "#Drive", "drive"))
        assertEquals(listOf("bass", "drive"), result)
    }

    @Test
    fun mergeScannedTags_addsFolderSpecificTagsWithoutDuplicates() {
        val yandexTags = useCase.mergeScannedTags(listOf("#Rock", "scanned"), "YandexMusic")
        assertEquals(listOf("rock", "scanned", "local-music", "yandex-likes"), yandexTags)

        val downloadedTags = useCase.mergeScannedTags(null, "downloaded")
        assertEquals(listOf("scanned", "local-music", "downloaded"), downloadedTags)
    }
}
