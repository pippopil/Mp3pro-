package com.tohsoft.music.data.scanner

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.tohsoft.music.data.model.Song
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class StorageScanOutput(
    val songs: List<Song>,
    val scannedPaths: List<String>,
    val syncedDbCount: Int,
    val permissionMode: String,
    val skippedCorruptedCount: Int = 0
)

class StorageScanner(private val context: Context) {

    private val trackDbPrefs = context.getSharedPreferences("mp3pro_track_database", Context.MODE_PRIVATE)

    companion object {
        // Поддержка стандартных и Hi-Res / Lossless форматов (FLAC, ALAC, WAV, AIFF, DSD, WavPack, APE, Opus)
        val AUDIO_EXTS = setOf(
            "mp3", "m4a", "flac", "wav", "ogg", "aac", "opus",
            "alac", "aiff", "aif", "dsf", "dff", "wv", "ape"
        )

        fun isSupportedAudioExtension(ext: String): Boolean = ext.lowercase() in AUDIO_EXTS

        fun hasManageExternalStorage(): Boolean {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Environment.isExternalStorageManager()
            } else {
                true
            }
        }

        fun hasAudioScanPermission(context: Context): Boolean {
            if (hasManageExternalStorage()) return true
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.READ_MEDIA_AUDIO
                ) == PackageManager.PERMISSION_GRANTED
            } else {
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.READ_EXTERNAL_STORAGE
                ) == PackageManager.PERMISSION_GRANTED
            }
        }

        fun buildManageAllFilesIntent(context: Context): Intent? {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
            if (Environment.isExternalStorageManager()) return null
            return Intent(
                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                Uri.parse("package:" + context.packageName)
            )
        }
    }

    fun collectPublicMusicRoots(): List<File> {
        val roots = linkedSetOf<File>()
        val extRoot = Environment.getExternalStorageDirectory()
        val publicMusic = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC)
        val publicDownloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)

        roots.add(File(publicMusic, "Downloaded"))
        roots.add(File(publicMusic, "YandexMusic/Мне нравится"))
        roots.add(File(publicMusic, "YandexMusic"))
        roots.add(publicMusic)
        context.getExternalFilesDir(Environment.DIRECTORY_MUSIC)?.let { roots.add(it) }
        roots.add(publicDownloads)
        roots.add(File(publicDownloads, "YandexMusic"))
        roots.add(File(extRoot, "YandexMusic"))
        listOf("/storage/usbotg/Music", "/mnt/usb/Music", "/mnt/usb_storage").forEach { usb ->
            val dir = File(usb)
            if (dir.exists() && dir.isDirectory && dir.canRead()) roots.add(dir)
        }
        return roots.filter { it.exists() && it.isDirectory && it.canRead() }
    }

    fun scanPublicMusicDirectories(alreadyIndexedPaths: Set<String> = emptySet()): StorageScanOutput {
        val discovered = mutableListOf<Song>()
        val scannedPaths = mutableListOf<String>()
        var skippedCorruptedCount = 0
        val permissionMode = when {
            hasManageExternalStorage() -> "MANAGE_EXTERNAL_STORAGE"
            hasAudioScanPermission(context) -> "READ_MEDIA_AUDIO"
            else -> "NONE"
        }

        if (permissionMode == "NONE") {
            return StorageScanOutput(discovered, scannedPaths, 0, permissionMode, 0)
        }

        collectPublicMusicRoots().forEach { rootDir ->
            try {
                rootDir.walkTopDown().maxDepth(6).forEach { file ->
                    if (!file.isFile || !file.canRead() || file.length() < 8192L) return@forEach
                    val ext = file.extension.lowercase()
                    if (ext !in AUDIO_EXTS) return@forEach

                    val absPath = file.absolutePath
                    if (absPath.lowercase() in alreadyIndexedPaths) return@forEach

                    var title = file.nameWithoutExtension
                    var artist = "Неизвестный исполнитель"
                    var album = file.parentFile?.name ?: "Music"
                    var durationMs = 180_000L
                    var isCorrupted = false

                    if (title.contains(" - ")) {
                        val parts = title.split(" - ", limit = 2)
                        artist = parts[0].trim().ifBlank { artist }
                        title = parts[1].trim().ifBlank { title }
                    }

                    val retriever = MediaMetadataRetriever()
                    try {
                        retriever.setDataSource(absPath)
                        val hasAudio = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO)
                        if (hasAudio != null && hasAudio.equals("no", ignoreCase = true)) {
                            isCorrupted = true
                        } else {
                            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                                ?.takeIf { it.isNotBlank() }?.let { title = it }
                            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                                ?.takeIf { it.isNotBlank() }?.let { artist = it }
                            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)
                                ?.takeIf { it.isNotBlank() }?.let { album = it }
                            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                                ?.toLongOrNull()?.let { dur -> if (dur >= 5000L) durationMs = dur }
                        }
                    } catch (e: Exception) {
                        // Нестандартные lossless-форматы (dsf/dff/wv/ape) могут не парситься MediaMetadataRetriever,
                        // но стандартные mp3/m4a/flac/wav/ogg с ошибкой чтения считаем повреждёнными и пропускаем.
                        if (ext in setOf("mp3", "m4a", "flac", "wav", "ogg", "aac", "opus")) {
                            isCorrupted = true
                            com.tohsoft.music.util.CrashLogger.logNonFatal(
                                "StorageScanner",
                                "Пропущен повреждённый аудиофайл: ${file.name}",
                                e
                            )
                        }
                    } finally {
                        try { retriever.release() } catch (_: Exception) {}
                    }

                    if (isCorrupted) {
                        skippedCorruptedCount++
                        return@forEach
                    }

                    val isYandex = absPath.contains("Yandex", ignoreCase = true) ||
                        absPath.contains("Мне нравится", ignoreCase = true)
                    val isUsb = absPath.contains("usbotg", ignoreCase = true) ||
                        absPath.contains("/mnt/usb", ignoreCase = true)
                    val folderLabel = when {
                        isYandex -> "YandexMusic"
                        isUsb -> "ChanganUSB"
                        else -> file.parentFile?.name ?: "Music"
                    }
                    val formatLabel = when (ext) {
                        "flac" -> "FLAC Lossless"
                        "alac" -> "ALAC Lossless"
                        "wav", "aiff", "aif" -> "PCM Lossless"
                        "dsf", "dff" -> "DSD Hi-Res"
                        "wv", "ape" -> "${ext.uppercase()} Lossless"
                        "opus" -> "Opus HQ"
                        else -> "320 kbps ${ext.uppercase()}"
                    }

                    discovered.add(
                        Song(
                            id = -Math.abs(absPath.hashCode().toLong()) - 1000L,
                            title = title,
                            artist = artist,
                            album = album,
                            durationMs = durationMs,
                            contentUri = Uri.fromFile(file),
                            dataPath = absPath,
                            genre = if (isYandex) "Яндекс Музыка" else "Music",
                            bitrate = formatLabel,
                            folder = folderLabel,
                            isBuiltIn = false
                        )
                    )
                    scannedPaths.add(absPath)
                }
            } catch (e: Exception) {
                com.tohsoft.music.util.CrashLogger.logNonFatal(
                    "StorageScanner",
                    "Ошибка обхода директории ${rootDir.absolutePath}",
                    e
                )
            }
        }

        val synced = syncSongsToTrackDatabase(discovered)
        return StorageScanOutput(discovered, scannedPaths, synced, permissionMode, skippedCorruptedCount)
    }

    private fun syncSongsToTrackDatabase(songs: List<Song>): Int {
        if (songs.isEmpty()) return 0
        return com.tohsoft.music.data.db.TrackDatabase(context).syncScannedSongs(songs)
    }
}
