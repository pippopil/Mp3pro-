package com.tohsoft.music.domain.usecase

/**
 * Pure domain use case for normalizing and merging track tags without Android framework dependencies.
 */
class NormalizeTrackTagsUseCase {

    fun normalize(tags: Collection<String>?): List<String> {
        if (tags.isNullOrEmpty()) return emptyList()
        return tags.asSequence()
            .map { it.trim().removePrefix("#").lowercase() }
            .filter { it.isNotBlank() }
            .distinct()
            .toList()
    }

    fun mergeScannedTags(
        existingTags: Collection<String>?,
        folder: String
    ): List<String> {
        val merged = linkedSetOf<String>()
        normalize(existingTags).forEach { merged.add(it) }
        merged.add("scanned")
        merged.add("local-music")
        if (folder.equals("YandexMusic", ignoreCase = true)) merged.add("yandex-likes")
        if (folder.equals("Downloaded", ignoreCase = true)) merged.add("downloaded")
        return merged.toList()
    }
}
