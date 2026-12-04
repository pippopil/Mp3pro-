package com.tohsoft.music.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Репозиторий поиска и загрузки обложек треков из интернета (iTunes Search API / Apple Music HD).
 * Не требует API-ключей, работает по безопасному HTTPS и кэширует обложки во внутреннее хранилище.
 */
class CoverArtRepository(private val context: Context) {

    val httpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()

    private val cacheDirectory: File by lazy {
        File(context.cacheDir, "covers").apply { mkdirs() }
    }

    data class OnlineCover(
        val trackId: Long,
        val title: String,
        val artist: String,
        val album: String,
        val hdCoverUrl: String,
        val previewUrl: String,
        val releaseYear: Int?
    )

    data class OnlineMusicTrack(
        val trackId: Long,
        val title: String,
        val artist: String,
        val album: String,
        val genre: String,
        val audioUrl: String,
        val coverUrl: String,
        val durationMs: Long,
        val isPreview: Boolean = false
    )

    /**
     * Живой глобальный поиск музыки: сначала полные треки (Audius Open Streaming API и Jamendo CC MP3),
     * и только если полных треков не найдено — iTunes Search (честно помеченный как превью 30 сек).
     */
    suspend fun searchOnlineMusic(query: String): List<OnlineMusicTrack> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return@withContext emptyList()
        val encodedQuery = URLEncoder.encode(trimmed, "UTF-8")
        val list = mutableListOf<OnlineMusicTrack>()

        // 1. Audius Open Streaming API (полные треки без ограничения 30 секунд)
        try {
            val audiusUrl = "https://discoveryprovider.audius.co/v1/tracks/search?query=" + encodedQuery + "&limit=15&app_name=MP3PlayerPro"
            val audiusReq = Request.Builder()
                .url(audiusUrl)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36")
                .build()
            httpClient.newCall(audiusReq).execute().use { response ->
                if (response.isSuccessful) {
                    val jsonString = response.body?.string() ?: ""
                    if (jsonString.isNotBlank()) {
                        val json = JSONObject(jsonString)
                        val items = json.optJSONArray("data")
                        if (items != null) {
                            for (i in 0 until items.length()) {
                                val item = items.optJSONObject(i) ?: continue
                                val trackIdStr = item.optString("id")
                                if (trackIdStr.isBlank()) continue
                                val durSec = item.optLong("duration", 180L)
                                if (durSec < 45L) continue
                                val userObj = item.optJSONObject("user")
                                val artworkObj = item.optJSONObject("artwork")
                                val cover = artworkObj?.optString("1000x1000")
                                    ?.takeIf { it.isNotBlank() }
                                    ?: artworkObj?.optString("480x480")?.takeIf { it.isNotBlank() }
                                    ?: "https://images.unsplash.com/photo-1511671782779-c97d3d27a1d4?w=500&q=80"

                                list.add(
                                    OnlineMusicTrack(
                                        trackId = trackIdStr.hashCode().toLong(),
                                        title = item.optString("title", "Без названия"),
                                        artist = userObj?.optString("name", "Исполнитель") ?: "Исполнитель",
                                        album = "Полный трек (Audius)",
                                        genre = item.optString("genre", "Music"),
                                        audioUrl = "https://discoveryprovider.audius.co/v1/tracks/" + trackIdStr + "/stream?app_name=MP3PlayerPro",
                                        coverUrl = cover,
                                        durationMs = durSec * 1000L,
                                        isPreview = false
                                    )
                                )
                            }
                        }
                    }
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }

        // 2. Jamendo Full CC MP3 Catalog (полные бесплатные MP3 треки без обрезки)
        if (list.size < 8) {
            try {
                val jamendoUrl = "https://api.jamendo.com/v3.0/tracks/?client_id=56d30c95&format=json&limit=15&namesearch=" + encodedQuery + "&include=musicinfo"
                val jamendoReq = Request.Builder()
                    .url(jamendoUrl)
                    .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36")
                    .build()
                httpClient.newCall(jamendoReq).execute().use { response ->
                    if (response.isSuccessful) {
                        val jsonString = response.body?.string() ?: ""
                        if (jsonString.isNotBlank()) {
                            val json = JSONObject(jsonString)
                            val results = json.optJSONArray("results")
                            if (results != null) {
                                for (i in 0 until results.length()) {
                                    val item = results.getJSONObject(i)
                                    val audioStream = item.optString("audio")
                                    if (audioStream.isNullOrBlank()) continue
                                    val artUrl = item.optString("album_image", item.optString("image"))
                                    val trackTitle = item.optString("name", "Трек")
                                    val artistName = item.optString("artist_name", "Исполнитель")
                                    val albumName = item.optString("album_name", "Jamendo Full Track")
                                    val durationSec = item.optLong("duration", 180L)

                                    list.add(
                                        OnlineMusicTrack(
                                            trackId = item.optLong("id", System.currentTimeMillis()),
                                            title = trackTitle,
                                            artist = artistName,
                                            album = albumName,
                                            genre = "Jamendo Full MP3",
                                            audioUrl = audioStream,
                                            coverUrl = if (artUrl.isNotBlank()) artUrl else "https://images.unsplash.com/photo-1511671782779-c97d3d27a1d4?w=500&q=80",
                                            durationMs = durationSec * 1000L,
                                            isPreview = false
                                        )
                                    )
                                }
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }

        // 3. Резервный iTunes Search только если полных треков < 4 (честно помечаем длительность 30000ms и isPreview=true)
        if (list.size < 4) {
            try {
                val itunesUrl = "https://itunes.apple.com/search?term=" + encodedQuery + "&media=music&entity=song&limit=12"
                val request = Request.Builder()
                    .url(itunesUrl)
                    .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36")
                    .build()
                httpClient.newCall(request).execute().use { response ->
                    if (response.isSuccessful) {
                        val jsonString = response.body?.string() ?: ""
                        if (jsonString.isNotBlank()) {
                            val json = JSONObject(jsonString)
                            val results = json.optJSONArray("results")
                            if (results != null) {
                                for (i in 0 until results.length()) {
                                    val item = results.getJSONObject(i)
                                    val previewUrl = item.optString("previewUrl")
                                    if (previewUrl.isNullOrBlank()) continue

                                    val rawArtUrl = item.optString("artworkUrl100")
                                    val hdArtUrl = rawArtUrl.replace("100x100bb.jpg", "600x600bb.jpg")

                                    list.add(
                                        OnlineMusicTrack(
                                            trackId = item.optLong("trackId"),
                                            title = item.optString("trackName", "Без названия"),
                                            artist = item.optString("artistName", "Неизвестный исполнитель"),
                                            album = item.optString("collectionName", "Сингл") + " (Превью 30с)",
                                            genre = item.optString("primaryGenreName", "Музыка"),
                                            audioUrl = previewUrl,
                                            coverUrl = hdArtUrl,
                                            durationMs = 30000L,
                                            isPreview = true
                                        )
                                    )
                                }
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }

        list
    }

    /**
     * Поиск обложек онлайн по артисту и названию трека с каскадным fallback.
     */
    suspend fun searchCoverArt(artist: String, title: String): List<OnlineCover> = withContext(Dispatchers.IO) {
        val q1 = cleanQuery(artist + " " + title)
        var results = executeQuery(q1)
        if (results.isEmpty()) {
            val q2 = cleanQuery(title)
            if (q2.isNotBlank() && q2 != q1) {
                results = executeQuery(q2)
            }
        }
        if (results.isEmpty() && artist.isNotBlank() && !artist.contains("unknown", ignoreCase = true)) {
            val q3 = cleanQuery(artist)
            results = executeQuery(q3)
        }
        results
    }

    private fun executeQuery(query: String): List<OnlineCover> {
        if (query.isBlank()) return emptyList()
        try {
            val encodedQuery = URLEncoder.encode(query, "UTF-8")
            val url = "https://itunes.apple.com/search?term=" + encodedQuery + "&entity=song&limit=10"
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", "MP3PlayerPro-Android/6.8")
                .build()

            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return emptyList()
                val jsonString = response.body?.string() ?: return emptyList()
                val json = JSONObject(jsonString)
                val results = json.optJSONArray("results") ?: return emptyList()

                val list = mutableListOf<OnlineCover>()
                for (i in 0 until results.length()) {
                    val item = results.getJSONObject(i)
                    val rawArtUrl = item.optString("artworkUrl100")
                    val hdArtUrl = rawArtUrl.replace("100x100bb.jpg", "1000x1000bb.jpg")
                    val releaseDate = item.optString("releaseDate")
                    val year = releaseDate.take(4).toIntOrNull()

                    list.add(
                        OnlineCover(
                            trackId = item.optLong("trackId"),
                            title = item.optString("trackName"),
                            artist = item.optString("artistName"),
                            album = item.optString("collectionName"),
                            hdCoverUrl = hdArtUrl,
                            previewUrl = rawArtUrl,
                            releaseYear = year
                        )
                    )
                }
                return list
            }
        } catch (e: Exception) {
            e.printStackTrace()
            return emptyList()
        }
    }

    /**
     * Создает авторскую процедурную обложку для трека,
     * если в сети или метаданных ID3 обложка не найдена.
     * Ни один трек в плеере никогда не остаётся без обложки!
     */
    fun generateProceduralCover(songId: Long, title: String, artist: String): Uri {
        val file = File(cacheDirectory, "gen_art_" + Math.abs(songId) + ".jpg")
        if (file.exists() && file.length() > 500) {
            return Uri.fromFile(file)
        }

        try {
            val isCar = com.tohsoft.music.BuildConfig.IS_CAR_EDITION
            val size = if (isCar) 256 else 512
            val scale = size / 512f
            val bitmap = Bitmap.createBitmap(
                size,
                size,
                if (isCar) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888
            )
            val canvas = android.graphics.Canvas(bitmap)

            val palettes = listOf(
                intArrayOf(0xFF0A0F1D.toInt(), 0xFF0D9488.toInt(), 0xFF06B6D4.toInt()),
                intArrayOf(0xFF0F172A.toInt(), 0xFF6366F1.toInt(), 0xFFA855F7.toInt()),
                intArrayOf(0xFF070B19.toInt(), 0xFF059669.toInt(), 0xFF10B981.toInt()),
                intArrayOf(0xFF180828.toInt(), 0xFFE11D48.toInt(), 0xFFFB7185.toInt()),
                intArrayOf(0xFF090D1E.toInt(), 0xFF2563EB.toInt(), 0xFF38BDF8.toInt()),
                intArrayOf(0xFF1E1B4B.toInt(), 0xFFD97706.toInt(), 0xFFFBBF24.toInt())
            )
            val hash = Math.abs((title + artist).hashCode())
            val colors = palettes[hash % palettes.size]

            val bgPaint = android.graphics.Paint().apply {
                shader = android.graphics.LinearGradient(
                    0f, 0f, size.toFloat(), size.toFloat(),
                    colors[0], colors[1],
                    android.graphics.Shader.TileMode.CLAMP
                )
            }
            canvas.drawRect(0f, 0f, size.toFloat(), size.toFloat(), bgPaint)

            val circlePaint = android.graphics.Paint().apply {
                isAntiAlias = true
                style = android.graphics.Paint.Style.STROKE
                strokeWidth = 3f * scale
                color = colors[2]
                alpha = 80
            }
            canvas.drawCircle(size / 2f, size / 2f, 180f * scale, circlePaint)
            canvas.drawCircle(size / 2f, size / 2f, 130f * scale, circlePaint)
            canvas.drawCircle(size / 2f, size / 2f, 80f * scale, circlePaint)

            val centerPaint = android.graphics.Paint().apply {
                isAntiAlias = true
                style = android.graphics.Paint.Style.FILL
                color = colors[2]
                alpha = 200
            }
            canvas.drawCircle(size / 2f, size / 2f, 55f * scale, centerPaint)

            val textPaint = android.graphics.Paint().apply {
                isAntiAlias = true
                color = android.graphics.Color.WHITE
                textSize = 44f * scale
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                textAlign = android.graphics.Paint.Align.CENTER
                setShadowLayer(8f * scale, 0f, 4f * scale, 0xFF000000.toInt())
            }
            val initials = ((artist.firstOrNull()?.toString() ?: "M") +
                            (title.firstOrNull()?.toString() ?: "P")).uppercase()
            canvas.drawText(initials, size / 2f, (size / 2f) + 16f * scale, textPaint)

            val subPaint = android.graphics.Paint().apply {
                isAntiAlias = true
                color = android.graphics.Color.WHITE
                textSize = 22f * scale
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                textAlign = android.graphics.Paint.Align.CENTER
                alpha = 230
            }
            val cleanTitle = if (title.length > 22) title.take(20) + "..." else title
            canvas.drawText(cleanTitle, size / 2f, size - 45f * scale, subPaint)

            FileOutputStream(file).use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, if (isCar) 74 else 88, out)
            }
            bitmap.recycle()
            val maxCoversBytes = if (isCar) {
                com.tohsoft.music.audio.StreamCacheManager.CAR_COVERS_CACHE_MAX_BYTES
            } else {
                com.tohsoft.music.audio.StreamCacheManager.STANDARD_COVERS_CACHE_MAX_BYTES
            }
            com.tohsoft.music.audio.StreamCacheManager.trimDirectoryLru(cacheDirectory, maxCoversBytes)
            return Uri.fromFile(file)
        } catch (e: Exception) {
            e.printStackTrace()
            return Uri.EMPTY
        }
    }

    /**
     * Скачивает обложку в высоком разрешении и сохраняет во внутреннее защищённое хранилище приложения.
     */
    suspend fun downloadAndCacheCover(songId: Long, imageUrl: String): Uri? = withContext(Dispatchers.IO) {
        val file = File(cacheDirectory, "cover_song_" + songId + ".jpg")
        val request = Request.Builder().url(imageUrl).build()

        try {
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@withContext null
                val bytes = response.body?.bytes() ?: return@withContext null
                FileOutputStream(file).use { it.write(bytes) }
                val maxCoversBytes = if (com.tohsoft.music.BuildConfig.IS_CAR_EDITION) {
                    com.tohsoft.music.audio.StreamCacheManager.CAR_COVERS_CACHE_MAX_BYTES
                } else {
                    com.tohsoft.music.audio.StreamCacheManager.STANDARD_COVERS_CACHE_MAX_BYTES
                }
                com.tohsoft.music.audio.StreamCacheManager.trimDirectoryLru(cacheDirectory, maxCoversBytes)
                Uri.fromFile(file)
            }
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    private fun cleanQuery(text: String): String {
        return text
            .replace(Regex("\\.(mp3|flac|wav|m4a|ogg)$", RegexOption.IGNORE_CASE), "")
            .replace(Regex("^\\d+[\\s.-]+"), "")
            .replace(Regex("\\(.*?\\)"), "")
            .replace(Regex("\\[.*?\\]"), "")
            .trim()
    }
}
