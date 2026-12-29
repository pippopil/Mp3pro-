package com.tohsoft.music.data.yandex

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * Модели данных Яндекс Музыки
 */
data class YandexTrack(
    val id: String,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val coverUri: String?,
    val year: Int?
) {
    /**
     * Получить HD обложку в разрешении 1000x1000 пикселей
     */
    val hdCoverUrl: String?
        get() = coverUri?.replace("%%", "1000x1000")?.let { "https://$it" }
}

data class YandexDownloadInfo(
    val host: String,
    val path: String,
    val ts: String,
    val s: String
)

data class YandexAccountInfo(
    val uid: String,
    val login: String,
    val displayName: String,
    val effectiveToken: String
)

enum class YandexPlaylistCategory(val label: String) {
    PERSONAL("Для вас"),
    NEW_RELEASES("Новые релизы"),
    USER("Мои плейлисты")
}

data class YandexPlaylistSummary(
    val owner: String,
    val kind: String,
    val title: String,
    val trackCount: Int,
    val coverUri: String? = null,
    val category: YandexPlaylistCategory = YandexPlaylistCategory.USER,
    val description: String? = null,
    val isAlbum: Boolean = false,
    val playlistUuid: String? = null
) {
    val hdCoverUrl: String?
        get() = coverUri?.replace("%%", "400x400")?.let { if (it.startsWith("http")) it else "https://$it" }

    val uniqueKey: String
        get() = if (isAlbum) "album:$kind" else "pl:${owner.lowercase()}:$kind"

    fun toPlaylistRef(): YandexPlaylistRef {
        val uuid = playlistUuid
        return when {
            isAlbum -> YandexPlaylistRef.Album(kind)
            !uuid.isNullOrBlank() && owner.isBlank() -> YandexPlaylistRef.Uuid(uuid)
            else -> YandexPlaylistRef.OwnerAndKind(owner, kind)
        }
    }
}

sealed class YandexPlaylistRef {
    data class OwnerAndKind(val owner: String, val kind: String) : YandexPlaylistRef()
    data class Uuid(val uuid: String) : YandexPlaylistRef()
    data class Album(val albumId: String) : YandexPlaylistRef()
}

data class YandexPlaylistDetails(
    val title: String,
    val owner: String,
    val kind: String,
    val tracks: List<YandexTrack>
)

/**
 * Репозиторий интеграции с Яндекс Музыкой (Mobile API)
 * Позволяет авторизоваться по OAuth-токену, получить сохраненные лайкнутые треки (и плейлисты)
 * и скачать их в максимальном качестве 320 kbps в Scoped Storage устройства.
 */
class YandexMusicRepository(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .callTimeout(35, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()
) {
    private val downloadClient: OkHttpClient by lazy {
        client.newBuilder()
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .callTimeout(180, TimeUnit.SECONDS)
            .build()
    }

    companion object {
        private const val BASE_API_URL = "https://api.music.yandex.net"
        private const val LOGIN_INFO_URL = "https://login.yandex.ru/info?format=json"
        private const val YANDEX_CLIENT_HEADER = "YandexMusicAndroid/24023621"
        private const val YANDEX_USER_AGENT = "Yandex-Music-API"
        // Секретная соль Яндекса для генерации проверочного MD5 хеша прямой MP3-ссылки
        private const val SIGN_SALT = "XGRlBW9FXlekgb0rphzgbt"
        const val DEFAULT_MAX_RETRIES = 3

        fun shouldRetryHttpCode(code: Int): Boolean {
            return code == 408 || code == 429 || code in 500..599
        }

        fun retryBackoffMs(attemptIndex: Int): Long {
            val clamped = attemptIndex.coerceIn(0, 4)
            return (400L * (1L shl clamped)).coerceAtMost(4000L)
        }

        fun isTokenExpiredHttpCode(code: Int): Boolean {
            return code == 401 || code == 403
        }

        fun describeHttpError(code: Int): String = when {
            code == 401 -> "Срок действия OAuth-токена Яндекс Музыки истёк (HTTP 401) — выполните повторный вход через Яндекс ID"
            code == 403 -> "Доступ запрещён (HTTP 403) — проверьте активную подписку Яндекс Плюс или обновите токен"
            code == 404 -> "Плейлист или трек не найден (HTTP 404) — возможно, доступ ограничен владельцем"
            code == 429 -> "Превышен лимит запросов к Яндекс Музыке (HTTP 429) — повторите через пару минут"
            code in 500..599 -> "Сервер Яндекс Музыки временно недоступен (HTTP $code)"
            else -> "Ошибка API Яндекс Музыки (HTTP $code)"
        }

        private val OWNER_KIND_URL_REGEX = Regex(
            "(?:https?://)?(?:music\\.yandex\\.[a-z.]+/)?(?:iframe/#)?users/([^/?#\\s]+)/playlists/(\\d+)",
            RegexOption.IGNORE_CASE
        )
        private val IFRAME_OWNER_KIND_REGEX = Regex(
            "(?:https?://)?music\\.yandex\\.[a-z.]+/iframe/#playlist/([^/?#\\s]+)/(\\d+)",
            RegexOption.IGNORE_CASE
        )
        private val UUID_PLAYLIST_URL_REGEX = Regex(
            "(?:https?://)?music\\.yandex\\.[a-z.]+/playlists?/([a-zA-Z0-9._-]{6,})",
            RegexOption.IGNORE_CASE
        )
        private val SHORTHAND_OWNER_KIND_REGEX = Regex("^([a-zA-Z0-9._-]+)[:/](\\d+)$")

        /**
         * Разбирает ссылку на произвольный плейлист Яндекс Музыки:
         * - https://music.yandex.ru/users/{owner}/playlists/{kind}
         * - https://music.yandex.ru/playlists/{uuid} (современные ссылки вида lk.xxxx-...)
         * - https://music.yandex.ru/iframe/#playlist/{owner}/{kind}
         * - сокращённый формат owner:kind или owner/kind
         */
        fun parsePlaylistReference(rawInput: String): YandexPlaylistRef? {
            val trimmed = rawInput.trim()
            if (trimmed.isBlank()) return null

            OWNER_KIND_URL_REGEX.find(trimmed)?.let { m ->
                val owner = m.groupValues[1].trim()
                val kind = m.groupValues[2].trim()
                if (owner.isNotBlank() && kind.isNotBlank()) {
                    return YandexPlaylistRef.OwnerAndKind(owner, kind)
                }
            }
            IFRAME_OWNER_KIND_REGEX.find(trimmed)?.let { m ->
                val owner = m.groupValues[1].trim()
                val kind = m.groupValues[2].trim()
                if (owner.isNotBlank() && kind.isNotBlank()) {
                    return YandexPlaylistRef.OwnerAndKind(owner, kind)
                }
            }
            UUID_PLAYLIST_URL_REGEX.find(trimmed)?.let { m ->
                val uuid = m.groupValues[1].trim()
                if (uuid.isNotBlank() && !uuid.equals("list", ignoreCase = true)) {
                    return YandexPlaylistRef.Uuid(uuid)
                }
            }
            SHORTHAND_OWNER_KIND_REGEX.find(trimmed)?.let { m ->
                val owner = m.groupValues[1].trim()
                val kind = m.groupValues[2].trim()
                if (owner.isNotBlank() && kind.isNotBlank()) {
                    return YandexPlaylistRef.OwnerAndKind(owner, kind)
                }
            }
            return null
        }

        fun sanitizeFolderSegment(rawName: String): String {
            val cleaned = rawName
                .trim()
                .replace(Regex("[^a-zA-Z0-9а-яА-ЯёЁ ._ -]"), "_")
                .replace(Regex("\\s+"), " ")
                .trim('.', ' ')
                .take(60)
            return cleaned.ifBlank { "Плейлист" }
        }

        private fun extractCoverUri(obj: JSONObject?): String? {
            if (obj == null) return null
            val og = obj.optString("ogImage", "").takeIf { it.isNotBlank() && it != "null" }
            if (og != null) return og
            val coverObj = obj.optJSONObject("cover")
            val direct = coverObj?.optString("uri", "")?.takeIf { it.isNotBlank() && it != "null" }
            if (direct != null) return direct
            val itemsUri = coverObj?.optJSONArray("itemsUri")
            if (itemsUri != null && itemsUri.length() > 0) {
                return itemsUri.optString(0, "").takeIf { it.isNotBlank() && it != "null" }
            }
            return obj.optString("coverUri", "").takeIf { it.isNotBlank() && it != "null" }
        }

        private fun defaultTitleForGeneratedType(type: String): String = when (type) {
            "playlistOfTheDay" -> "Плейлист дня"
            "neverHeard" -> "Дежавю"
            "recentTracks" -> "Премьера"
            "origin", "missedLikes" -> "Тайник"
            "kinopoisk" -> "Кинопоиск"
            else -> ""
        }

        private fun parsePlaylistSummaryObj(
            obj: JSONObject?,
            fallbackOwner: String,
            category: YandexPlaylistCategory,
            generatedType: String = ""
        ): YandexPlaylistSummary? {
            if (obj == null) return null
            val kindStr = obj.optString("kind", "").trim().takeIf { it.isNotBlank() && it != "null" }
                ?: obj.optInt("kind", -1).takeIf { it > 0 }?.toString()
                ?: return null
            val title = obj.optString("title", "").trim()
                .ifBlank { defaultTitleForGeneratedType(generatedType) }
            if (title.isBlank()) return null

            val embeddedCount = obj.optJSONArray("tracks")?.length() ?: 0
            val count = obj.optInt("trackCount", 0).takeIf { it > 0 } ?: embeddedCount
            if (count <= 0 && generatedType.isBlank() && category == YandexPlaylistCategory.USER) return null

            val ownerObj = obj.optJSONObject("owner")
            val owner = ownerObj?.optString("login", "")?.takeIf { it.isNotBlank() && it != "null" }
                ?: ownerObj?.optLong("uid", 0L)?.takeIf { it > 0L }?.toString()
                ?: obj.optLong("uid", 0L).takeIf { it > 0L }?.toString()
                ?: fallbackOwner
            if (owner.isBlank()) return null

            val desc = obj.optString("description", "").trim().takeIf { it.isNotBlank() && it != "null" }
            val uuid = obj.optString("playlistUuid", "").trim().takeIf { it.isNotBlank() && it != "null" }
            return YandexPlaylistSummary(
                owner = owner,
                kind = kindStr,
                title = title,
                trackCount = count,
                coverUri = extractCoverUri(obj),
                category = category,
                description = desc,
                isAlbum = false,
                playlistUuid = uuid
            )
        }

        internal fun parseUserPlaylistsJson(bodyStr: String, resolvedUid: String): List<YandexPlaylistSummary> {
            val arr = JSONObject(bodyStr).optJSONArray("result") ?: return emptyList()
            val list = mutableListOf<YandexPlaylistSummary>()
            for (i in 0 until arr.length()) {
                parsePlaylistSummaryObj(arr.optJSONObject(i), resolvedUid, YandexPlaylistCategory.USER)
                    ?.let { list.add(it) }
            }
            return list
        }

        internal fun parseFeedPlaylistsJson(bodyStr: String, resolvedUid: String): List<YandexPlaylistSummary> {
            val resultObj = JSONObject(bodyStr).optJSONObject("result") ?: return emptyList()
            val generatedArr = resultObj.optJSONArray("generatedPlaylists") ?: return emptyList()
            val list = mutableListOf<YandexPlaylistSummary>()
            for (i in 0 until generatedArr.length()) {
                val item = generatedArr.optJSONObject(i) ?: continue
                val type = item.optString("type", "").trim()
                val dataObj = item.optJSONObject("data") ?: continue
                parsePlaylistSummaryObj(
                    obj = dataObj,
                    fallbackOwner = resolvedUid,
                    category = YandexPlaylistCategory.PERSONAL,
                    generatedType = type
                )?.let { list.add(it) }
            }
            return list
        }

        internal fun parseLandingPlaylistsJson(
            bodyStr: String,
            resolvedUid: String,
            maxNewReleaseAlbums: Int = 6
        ): List<YandexPlaylistSummary> {
            val resultObj = JSONObject(bodyStr).optJSONObject("result") ?: return emptyList()
            val blocksArr = resultObj.optJSONArray("blocks") ?: return emptyList()
            val list = mutableListOf<YandexPlaylistSummary>()
            var albumsAdded = 0
            for (b in 0 until blocksArr.length()) {
                val block = blocksArr.optJSONObject(b) ?: continue
                val blockType = block.optString("type", "").trim()
                val entities = block.optJSONArray("entities") ?: continue
                when (blockType) {
                    "personalplaylists" -> {
                        for (i in 0 until entities.length()) {
                            val outerData = entities.optJSONObject(i)?.optJSONObject("data") ?: continue
                            val plObj = outerData.optJSONObject("data") ?: outerData
                            val genType = outerData.optString("type", "").trim()
                            parsePlaylistSummaryObj(
                                obj = plObj,
                                fallbackOwner = resolvedUid,
                                category = YandexPlaylistCategory.PERSONAL,
                                generatedType = genType
                            )?.let { list.add(it) }
                        }
                    }
                    "new-playlists" -> {
                        for (i in 0 until entities.length()) {
                            val plObj = entities.optJSONObject(i)?.optJSONObject("data") ?: continue
                            parsePlaylistSummaryObj(
                                obj = plObj,
                                fallbackOwner = resolvedUid,
                                category = YandexPlaylistCategory.NEW_RELEASES
                            )?.let { list.add(it) }
                        }
                    }
                    "new-releases" -> {
                        for (i in 0 until entities.length()) {
                            if (albumsAdded >= maxNewReleaseAlbums) break
                            val albObj = entities.optJSONObject(i)?.optJSONObject("data") ?: continue
                            val albumId = albObj.optLong("id", -1L)
                            val title = albObj.optString("title", "").trim()
                            if (albumId <= 0L || title.isBlank()) continue
                            val artistsArr = albObj.optJSONArray("artists")
                            val artistName = buildString {
                                if (artistsArr != null) {
                                    for (a in 0 until artistsArr.length()) {
                                        val name = artistsArr.optJSONObject(a)?.optString("name", "").orEmpty().trim()
                                        if (name.isNotBlank()) {
                                            if (isNotEmpty()) append(", ")
                                            append(name)
                                        }
                                    }
                                }
                            }.ifBlank { null }
                            val trackCount = albObj.optInt("trackCount", 0)
                            list.add(
                                YandexPlaylistSummary(
                                    owner = "album",
                                    kind = albumId.toString(),
                                    title = title,
                                    trackCount = trackCount,
                                    coverUri = extractCoverUri(albObj),
                                    category = YandexPlaylistCategory.NEW_RELEASES,
                                    description = artistName,
                                    isAlbum = true
                                )
                            )
                            albumsAdded++
                        }
                    }
                }
            }
            return list
        }

        internal fun mergeAccountPlaylists(
            personal: List<YandexPlaylistSummary>,
            landing: List<YandexPlaylistSummary>,
            user: List<YandexPlaylistSummary>
        ): List<YandexPlaylistSummary> {
            val priorityRank = mapOf(
                "плейлист дня" to 0,
                "премьера" to 1,
                "дежавю" to 2,
                "тайник" to 3
            )
            val seen = LinkedHashSet<String>()
            val combined = mutableListOf<YandexPlaylistSummary>()
            fun addUnique(item: YandexPlaylistSummary) {
                if (seen.add(item.uniqueKey)) {
                    combined.add(item)
                }
            }
            val orderedPersonal = (personal + landing.filter { it.category == YandexPlaylistCategory.PERSONAL })
                .sortedBy { priorityRank[it.title.lowercase()] ?: 100 }
            orderedPersonal.forEach(::addUnique)
            landing.filter { it.category == YandexPlaylistCategory.NEW_RELEASES }.forEach(::addUnique)
            user.forEach(::addUnique)
            return combined
        }
    }

    internal fun executeWithRetry(
        request: Request,
        maxAttempts: Int = DEFAULT_MAX_RETRIES,
        sleepMs: (Long) -> Unit = { Thread.sleep(it) }
    ): Response {
        val attempts = maxAttempts.coerceAtLeast(1)
        var lastException: IOException? = null
        for (attempt in 0 until attempts) {
            try {
                val response = client.newCall(request).execute()
                if (response.isSuccessful || !shouldRetryHttpCode(response.code) || attempt == attempts - 1) {
                    return response
                }
                response.close()
            } catch (e: IOException) {
                lastException = e
                if (attempt == attempts - 1) throw e
            }
            try {
                sleepMs(retryBackoffMs(attempt))
            } catch (ie: InterruptedException) {
                Thread.currentThread().interrupt()
                throw IOException("Запрос прерван во время ожидания повтора", ie)
            }
        }
        throw lastException ?: IOException("Не удалось выполнить сетевой запрос")
    }

    fun sanitizeToken(rawToken: String): String {
        val trimmed = rawToken.trim()
        val extracted = if (trimmed.contains("access_token=")) {
            trimmed.substringAfter("access_token=").substringBefore("&").substringBefore("#")
        } else {
            trimmed
        }
        return extracted
            .replace(Regex("^(?i)(OAuth|Bearer)\\s+"), "")
            .replace(Regex("[\\s\\u200B\\uFEFF\\u0022'<>]"), "")
            .trim()
    }

    private fun authedRequestBuilder(url: String, token: String): Request.Builder {
        val clean = sanitizeToken(token)
        return Request.Builder()
            .url(url)
            .header("Authorization", "OAuth $clean")
            .header("X-Yandex-Music-Client", YANDEX_CLIENT_HEADER)
            .header("User-Agent", YANDEX_USER_AGENT)
            .header("Accept", "application/json")
            .header("Accept-Language", "ru")
    }

    private fun queryAccountInfoOnce(clean: String): Result<YandexAccountInfo> {
        var lastError = "Неизвестная ошибка"

        // 1. Основной способ: api.music.yandex.net/account/status
        try {
            val req = authedRequestBuilder("$BASE_API_URL/account/status", clean).build()
            executeWithRetry(req).use { response ->
                val body = response.body?.string().orEmpty()
                if (response.isSuccessful && body.isNotBlank()) {
                    val accountObj = JSONObject(body)
                        .optJSONObject("result")
                        ?.optJSONObject("account")
                    val uidNum = accountObj?.optLong("uid", 0L) ?: 0L
                    val uidStr = if (uidNum > 0L) uidNum.toString() else accountObj?.optString("uid", "").orEmpty()
                    val login = accountObj?.optString("login", "").orEmpty().trim()
                    val fullName = accountObj?.optString("fullName", "").orEmpty().trim()
                        .ifBlank { accountObj?.optString("displayName", "").orEmpty().trim() }
                    if (uidStr.isNotBlank() && uidStr != "null" && uidStr != "0") {
                        return Result.success(
                            YandexAccountInfo(
                                uid = uidStr,
                                login = login,
                                displayName = fullName.ifBlank { login.ifBlank { "ID #$uidStr" } },
                                effectiveToken = clean
                            )
                        )
                    }
                    lastError = "Ответ /account/status не содержит uid"
                } else {
                    lastError = "Music API HTTP ${response.code}"
                }
            }
        } catch (e: Exception) {
            lastError = e.message ?: "Сетевая ошибка /account/status"
        }

        // 2. Резервный способ: login.yandex.ru/info?format=json
        try {
            val loginReq = Request.Builder()
                .url(LOGIN_INFO_URL)
                .header("Authorization", "OAuth $clean")
                .header("Accept", "application/json")
                .build()
            executeWithRetry(loginReq).use { response ->
                val body = response.body?.string().orEmpty()
                if (response.isSuccessful && body.isNotBlank()) {
                    val obj = JSONObject(body)
                    val uidStr = obj.optString("id", "").trim()
                    val login = obj.optString("login", "").trim()
                    val displayName = obj.optString("display_name", "").trim()
                        .ifBlank { obj.optString("real_name", "").trim() }
                    if (uidStr.isNotBlank() && uidStr != "null" && uidStr != "0") {
                        return Result.success(
                            YandexAccountInfo(
                                uid = uidStr,
                                login = login,
                                displayName = displayName.ifBlank { login.ifBlank { "ID #$uidStr" } },
                                effectiveToken = clean
                            )
                        )
                    }
                } else {
                    lastError = "$lastError; Passport HTTP ${response.code}"
                }
            }
        } catch (e: Exception) {
            lastError = "$lastError; ${e.message ?: "сеть"}"
        }

        return Result.failure(Exception(lastError))
    }

    /**
     * Получить профиль (UID, login, displayName) и эффективный токен.
     * Если пользователь вручную ввёл современный токен с одним подчёркиванием (y0_wg... вместо y0__wg...)
     * и сервер вернул 401 — автоматически пробуем исправленный вариант с y0__.
     */
    suspend fun fetchAccountInfoResult(token: String): Result<YandexAccountInfo> = withContext(Dispatchers.IO) {
        val clean = sanitizeToken(token)
        if (clean.isBlank()) return@withContext Result.failure(Exception("Пустой OAuth-токен"))

        val firstAttempt = queryAccountInfoOnce(clean)
        if (firstAttempt.isSuccess) return@withContext firstAttempt

        val errMsg = firstAttempt.exceptionOrNull()?.message.orEmpty()
        if (errMsg.contains("401") && clean.startsWith("y0_") && !clean.startsWith("y0__") && !clean.startsWith("y0_Ag")) {
            val doubleUnderscoreCandidate = "y0__" + clean.removePrefix("y0_")
            val retry = queryAccountInfoOnce(doubleUnderscoreCandidate)
            if (retry.isSuccess) return@withContext retry
        }

        val friendlyErr = when {
            errMsg.contains("401") -> describeHttpError(401)
            errMsg.contains("403") -> describeHttpError(403)
            errMsg.contains("429") -> describeHttpError(429)
            else -> errMsg
        }
        Result.failure(Exception(friendlyErr))
    }

    /**
     * Получить числовой UID авторизованного пользователя Яндекс Музыки
     */
    suspend fun fetchAccountUidResult(token: String): Result<String> {
        return fetchAccountInfoResult(token).map { it.uid }
    }

    /**
     * Получить UID авторизованного пользователя Яндекс Музыки (совместимость со старым вызовом)
     */
    suspend fun fetchAccountUid(token: String): String {
        return fetchAccountUidResult(token).getOrDefault("me")
    }

    /**
     * Получить список идентификаторов всех сохраненных (лайкнутых) треков пользователя
     */
    suspend fun getLikedTrackIds(token: String, userId: String = ""): Result<List<String>> = withContext(Dispatchers.IO) {
        try {
            val clean = sanitizeToken(token)
            val resolvedUid = if (userId.isBlank() || userId == "me") {
                fetchAccountUidResult(clean).getOrElse { return@withContext Result.failure(it) }
            } else {
                userId
            }

            val request = authedRequestBuilder("$BASE_API_URL/users/$resolvedUid/likes/tracks", clean).build()

            executeWithRetry(request).use { response ->
                if (!response.isSuccessful) {
                    return@withContext Result.failure(Exception("HTTP ${response.code}: Ошибка доступа к библиотеке (UID=$resolvedUid)"))
                }
                val bodyStr = response.body?.string() ?: return@withContext Result.failure(Exception("Пустой ответ от сервера"))
                val json = JSONObject(bodyStr)
                val tracksArray = json.optJSONObject("result")
                    ?.optJSONObject("library")
                    ?.optJSONArray("tracks")
                    ?: return@withContext Result.success(emptyList())

                val trackIds = mutableListOf<String>()
                for (i in 0 until tracksArray.length()) {
                    val item = tracksArray.optJSONObject(i) ?: continue
                    val id = item.optString("id", "").trim()
                    if (id.isNotBlank()) trackIds.add(id)
                }
                Result.success(trackIds)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Резервная загрузка треков из пользовательских плейлистов, если раздел «Мне нравится» пуст.
     */
    suspend fun getPlaylistFallbackTrackIds(token: String, userId: String): Result<List<String>> = withContext(Dispatchers.IO) {
        try {
            val clean = sanitizeToken(token)
            val listReq = authedRequestBuilder("$BASE_API_URL/users/$userId/playlists/list", clean).build()
            val kinds = executeWithRetry(listReq).use { resp ->
                if (!resp.isSuccessful) return@withContext Result.success(emptyList())
                val arr = JSONObject(resp.body?.string().orEmpty()).optJSONArray("result")
                    ?: return@withContext Result.success(emptyList())
                val found = mutableListOf<Int>()
                for (i in 0 until arr.length()) {
                    val pl = arr.optJSONObject(i) ?: continue
                    val count = pl.optInt("trackCount", 0)
                    val kind = pl.optInt("kind", -1)
                    if (kind > 0 && count > 0) found.add(kind)
                }
                found
            }
            if (kinds.isEmpty()) return@withContext Result.success(emptyList())

            val collected = linkedSetOf<String>()
            for (kind in kinds.take(5)) {
                if (collected.size >= 300) break
                val plReq = authedRequestBuilder("$BASE_API_URL/users/$userId/playlists/$kind", clean).build()
                executeWithRetry(plReq).use { resp ->
                    if (!resp.isSuccessful) return@use
                    val tracksArr = JSONObject(resp.body?.string().orEmpty())
                        .optJSONObject("result")
                        ?.optJSONArray("tracks")
                        ?: return@use
                    for (i in 0 until tracksArr.length()) {
                        val item = tracksArr.optJSONObject(i) ?: continue
                        val id = item.optString("id", "").ifBlank {
                            item.optJSONObject("track")?.optString("id", "").orEmpty()
                        }.trim()
                        if (id.isNotBlank()) collected.add(id)
                        if (collected.size >= 300) break
                    }
                }
            }
            Result.success(collected.toList())
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Загрузить метаданные пачки треков (название, артисты, альбом, обложка)
     */
    suspend fun getTracksMetadata(token: String, trackIds: List<String>): Result<List<YandexTrack>> = withContext(Dispatchers.IO) {
        try {
            if (trackIds.isEmpty()) return@withContext Result.success(emptyList())
            val formBody = okhttp3.FormBody.Builder()
                .add("track-ids", trackIds.joinToString(","))
                .build()

            val request = authedRequestBuilder("$BASE_API_URL/tracks", token)
                .post(formBody)
                .build()

            executeWithRetry(request).use { response ->
                if (!response.isSuccessful) return@withContext Result.failure(Exception("Метаданные HTTP ${response.code}"))
                val bodyStr = response.body?.string() ?: ""
                val json = JSONObject(bodyStr)
                val resultArray = json.optJSONArray("result") ?: return@withContext Result.success(emptyList())

                val resultList = mutableListOf<YandexTrack>()
                for (i in 0 until resultArray.length()) {
                    val trackObj = resultArray.optJSONObject(i) ?: continue
                    parseTrackJson(trackObj)?.let { resultList.add(it) }
                }
                Result.success(resultList)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun parseTrackJson(trackObj: JSONObject): YandexTrack? {
        val id = trackObj.optString("id", "").trim()
        val title = trackObj.optString("title", "").trim()
        if (id.isBlank() || title.isBlank()) return null

        val artistsArray = trackObj.optJSONArray("artists")
        val artistName = if (artistsArray != null && artistsArray.length() > 0) {
            artistsArray.optJSONObject(0)?.optString("name").orEmpty().ifBlank { "Неизвестный исполнитель" }
        } else "Неизвестный исполнитель"

        val albumsArray = trackObj.optJSONArray("albums")
        val albumObj = if (albumsArray != null && albumsArray.length() > 0) albumsArray.optJSONObject(0) else null
        val albumTitle = albumObj?.optString("title").orEmpty().ifBlank { "Сингл" }
        val year = albumObj?.optInt("year", 0)?.takeIf { it > 0 }
        val durationMs = trackObj.optLong("durationMs", 0L)
        val coverUri = trackObj.optString("coverUri", "").takeIf { it.isNotBlank() && it != "null" }

        return YandexTrack(
            id = id,
            title = title,
            artist = artistName,
            album = albumTitle,
            durationMs = durationMs,
            coverUri = coverUri,
            year = year
        )
    }

    /**
     * Загрузить список пользовательских плейлистов аккаунта Яндекс Музыки.
     */
    suspend fun getUserPlaylists(token: String, userId: String = ""): Result<List<YandexPlaylistSummary>> = withContext(Dispatchers.IO) {
        try {
            val clean = sanitizeToken(token)
            if (clean.isBlank()) return@withContext Result.failure(Exception("Пустой OAuth-токен"))
            val resolvedUid = if (userId.isBlank() || userId == "me") {
                fetchAccountUidResult(clean).getOrElse { return@withContext Result.failure(it) }
            } else {
                userId
            }

            val req = authedRequestBuilder("$BASE_API_URL/users/$resolvedUid/playlists/list", clean).build()
            executeWithRetry(req).use { resp ->
                if (!resp.isSuccessful) {
                    return@withContext Result.failure(Exception("Плейлисты HTTP ${resp.code}"))
                }
                val bodyStr = resp.body?.string().orEmpty()
                Result.success(parseUserPlaylistsJson(bodyStr, resolvedUid))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Загрузить персональные авто-плейлисты («Плейлист дня», «Премьера», «Дежавю», «Тайник»),
     * «Новые релизы» / редакционные подборки и личные плейлисты аккаунта Яндекс Музыки.
     * Каждый источник запрашивается независимо — ошибка одного не скрывает остальные.
     */
    suspend fun getAllAvailablePlaylists(token: String, userId: String = ""): Result<List<YandexPlaylistSummary>> = withContext(Dispatchers.IO) {
        try {
            val clean = sanitizeToken(token)
            if (clean.isBlank()) return@withContext Result.failure(Exception("Пустой OAuth-токен"))
            val resolvedUid = if (userId.isBlank() || userId == "me") {
                fetchAccountUidResult(clean).getOrElse { return@withContext Result.failure(it) }
            } else {
                userId
            }

            var anySuccess = false
            var lastError: Throwable? = null

            val feedList = try {
                val req = authedRequestBuilder("$BASE_API_URL/feed", clean).build()
                executeWithRetry(req).use { resp ->
                    if (resp.isSuccessful) {
                        anySuccess = true
                        parseFeedPlaylistsJson(resp.body?.string().orEmpty(), resolvedUid)
                    } else {
                        lastError = Exception("Feed HTTP ${resp.code}")
                        emptyList()
                    }
                }
            } catch (e: Exception) {
                lastError = e
                emptyList()
            }

            val landingList = try {
                val req = authedRequestBuilder(
                    "$BASE_API_URL/landing3?blocks=personalplaylists,new-playlists,new-releases",
                    clean
                ).build()
                executeWithRetry(req).use { resp ->
                    if (resp.isSuccessful) {
                        anySuccess = true
                        parseLandingPlaylistsJson(resp.body?.string().orEmpty(), resolvedUid)
                    } else {
                        lastError = Exception("Landing HTTP ${resp.code}")
                        emptyList()
                    }
                }
            } catch (e: Exception) {
                lastError = e
                emptyList()
            }

            val userList = try {
                val req = authedRequestBuilder("$BASE_API_URL/users/$resolvedUid/playlists/list", clean).build()
                executeWithRetry(req).use { resp ->
                    if (resp.isSuccessful) {
                        anySuccess = true
                        parseUserPlaylistsJson(resp.body?.string().orEmpty(), resolvedUid)
                    } else {
                        lastError = Exception("Плейлисты HTTP ${resp.code}")
                        emptyList()
                    }
                }
            } catch (e: Exception) {
                lastError = e
                emptyList()
            }

            if (!anySuccess) {
                return@withContext Result.failure(lastError ?: Exception("Не удалось загрузить плейлисты"))
            }
            Result.success(mergeAccountPlaylists(feedList, landingList, userList))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Загрузить метаданные и полный список треков произвольного плейлиста или альбома Яндекс Музыки
     * (по owner + kind, по публичному UUID-идентификатору из ссылки или по ID альбома из «Новых релизов»).
     */
    suspend fun fetchPlaylistDetails(token: String, ref: YandexPlaylistRef): Result<YandexPlaylistDetails> = withContext(Dispatchers.IO) {
        try {
            val clean = sanitizeToken(token)
            val url = when (ref) {
                is YandexPlaylistRef.OwnerAndKind -> "$BASE_API_URL/users/${Uri.encode(ref.owner)}/playlists/${Uri.encode(ref.kind)}"
                is YandexPlaylistRef.Uuid -> "$BASE_API_URL/playlist/${Uri.encode(ref.uuid)}"
                is YandexPlaylistRef.Album -> "$BASE_API_URL/albums/${Uri.encode(ref.albumId)}/with-tracks"
            }
            val builder = if (clean.isNotBlank()) {
                authedRequestBuilder(url, clean)
            } else {
                Request.Builder()
                    .url(url)
                    .header("X-Yandex-Music-Client", YANDEX_CLIENT_HEADER)
                    .header("User-Agent", YANDEX_USER_AGENT)
                    .header("Accept", "application/json")
                    .header("Accept-Language", "ru")
            }

            executeWithRetry(builder.build()).use { resp ->
                if (!resp.isSuccessful) {
                    return@withContext Result.failure(Exception("Плейлист недоступен (HTTP ${resp.code})"))
                }
                val bodyStr = resp.body?.string().orEmpty()
                val resultObj = JSONObject(bodyStr).optJSONObject("result")
                    ?: return@withContext Result.failure(Exception("Плейлист не найден в ответе API"))

                if (ref is YandexPlaylistRef.Album) {
                    val albumTitle = resultObj.optString("title", "").trim().ifBlank { "Новый релиз" }
                    val volumesArr = resultObj.optJSONArray("volumes") ?: JSONArray()
                    val albumTracks = mutableListOf<YandexTrack>()
                    for (v in 0 until volumesArr.length()) {
                        val disc = volumesArr.optJSONArray(v) ?: continue
                        for (t in 0 until disc.length()) {
                            parseTrackJson(disc.optJSONObject(t) ?: continue)?.let { albumTracks.add(it) }
                        }
                    }
                    return@withContext Result.success(
                        YandexPlaylistDetails(
                            title = albumTitle,
                            owner = "album",
                            kind = ref.albumId,
                            tracks = albumTracks.distinctBy { it.id }
                        )
                    )
                }

                val title = resultObj.optString("title", "").trim().ifBlank { "Плейлист Яндекс" }
                val ownerObj = resultObj.optJSONObject("owner")
                val owner = ownerObj?.optString("login", "")?.takeIf { it.isNotBlank() }
                    ?: ownerObj?.optLong("uid", 0L)?.takeIf { it > 0L }?.toString()
                    ?: when (ref) {
                        is YandexPlaylistRef.OwnerAndKind -> ref.owner
                        is YandexPlaylistRef.Uuid -> "public"
                        is YandexPlaylistRef.Album -> "album"
                    }
                val kind = resultObj.optInt("kind", -1).takeIf { it > 0 }?.toString()
                    ?: when (ref) {
                        is YandexPlaylistRef.OwnerAndKind -> ref.kind
                        is YandexPlaylistRef.Uuid -> ref.uuid
                        is YandexPlaylistRef.Album -> ref.albumId
                    }

                val tracksArr = resultObj.optJSONArray("tracks") ?: JSONArray()
                val directTracks = mutableListOf<YandexTrack>()
                val unresolvedIds = mutableListOf<String>()

                for (i in 0 until tracksArr.length()) {
                    val entry = tracksArr.optJSONObject(i) ?: continue
                    val embeddedTrack = entry.optJSONObject("track")
                    val parsed = embeddedTrack?.let { parseTrackJson(it) }
                    if (parsed != null) {
                        directTracks.add(parsed)
                    } else {
                        val fallbackId = entry.optString("id", "").ifBlank {
                            embeddedTrack?.optString("id", "").orEmpty()
                        }.trim()
                        if (fallbackId.isNotBlank()) unresolvedIds.add(fallbackId)
                    }
                }

                if (unresolvedIds.isNotEmpty() && clean.isNotBlank()) {
                    unresolvedIds.chunked(100).forEach { chunk ->
                        val fetched = getTracksMetadata(clean, chunk).getOrNull().orEmpty()
                        directTracks.addAll(fetched)
                    }
                }

                val deduped = directTracks.distinctBy { it.id }
                Result.success(
                    YandexPlaylistDetails(
                        title = title,
                        owner = owner,
                        kind = kind,
                        tracks = deduped
                    )
                )
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Получить прямую ссылку на скачивание аудиофайла 320 kbps MP3
     */
    suspend fun getDownloadUrl(token: String, trackId: String): Result<String> = withContext(Dispatchers.IO) {
        try {
            // 1. Запрос параметров хранилища
            val requestInfo = authedRequestBuilder("$BASE_API_URL/tracks/$trackId/download-info", token).build()

            val infoUrl = executeWithRetry(requestInfo).use { resp ->
                if (!resp.isSuccessful) return@withContext Result.failure(Exception("download-info HTTP ${resp.code}"))
                val body = resp.body?.string() ?: ""
                val json = JSONObject(body)
                val results = json.optJSONArray("result") ?: return@withContext Result.failure(Exception("Нет данных download-info"))
                // Ищем наивысший битрейт MP3 (320 или 192 kbps), fallback на любой формат
                var bestMp3Url = ""
                var maxMp3Bitrate = 0
                var fallbackUrl = ""
                var maxAnyBitrate = 0
                for (i in 0 until results.length()) {
                    val item = results.optJSONObject(i) ?: continue
                    val codec = item.optString("codec", "").lowercase()
                    val bitrate = item.optInt("bitrateInKbps", 0)
                    val url = item.optString("downloadInfoUrl", "")
                    if (url.isBlank()) continue
                    if (codec == "mp3" && bitrate >= maxMp3Bitrate) {
                        maxMp3Bitrate = bitrate
                        bestMp3Url = url
                    }
                    if (bitrate >= maxAnyBitrate) {
                        maxAnyBitrate = bitrate
                        fallbackUrl = url
                    }
                }
                bestMp3Url.ifBlank { fallbackUrl }
            }

            if (infoUrl.isEmpty()) return@withContext Result.failure(Exception("Параметры скачивания не найдены"))

            // 2. Получение XML данных хранилища
            val requestXml = authedRequestBuilder(infoUrl, token).build()
            executeWithRetry(requestXml).use { resp ->
                if (!resp.isSuccessful) return@withContext Result.failure(Exception("XML download-info HTTP ${resp.code}"))
                val xml = resp.body?.string() ?: ""
                val host = extractXmlTag(xml, "host")
                val path = extractXmlTag(xml, "path")
                val ts = extractXmlTag(xml, "ts")
                val s = extractXmlTag(xml, "s")
                if (host.isBlank() || path.length < 2 || ts.isBlank() || s.isBlank()) {
                    return@withContext Result.failure(Exception("Неполные параметры хранилища MP3"))
                }

                // 3. Вычисление подписи MD5: md5("XGRlBW9FXlekgb0rphzgbt" + path.substring(1) + s)
                val dataToSign = SIGN_SALT + path.substring(1) + s
                val md5Sign = md5(dataToSign)

                // 4. Итоговая прямая ссылка на MP3 файл
                val directUrl = "https://$host/get-mp3/$md5Sign/$ts$path"
                Result.success(directUrl)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Скачивание файла в /Music/YandexMusic/Мне нравится
     * На Android 10+ — через MediaStore Scoped Storage;
     * на Android 5–9 (включая ГУ Changan UNI-S) — прямой записью на диск + MediaScannerConnection.scanFile,
     * чтобы папка гарантированно находилась при сканировании папок.
     */
    suspend fun downloadTrackToLocalStorage(
        context: Context,
        track: YandexTrack,
        directUrl: String,
        subFolderName: String = "Мне нравится",
        onProgress: (Int) -> Unit = {}
    ): Result<Uri> = withContext(Dispatchers.IO) {
        try {
            val rawName = "${track.artist} - ${track.title}"
            val safeName = rawName.replace(Regex("[^a-zA-Z0-9а-яА-ЯёЁ ._ -]"), "_")
            val safeFolder = sanitizeFolderSegment(subFolderName)
            val fileName = "$safeName.mp3"
            val resolver = context.contentResolver

            val request = Request.Builder().url(directUrl).build()

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val contentValues = ContentValues().apply {
                    put(MediaStore.Audio.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Audio.Media.MIME_TYPE, "audio/mpeg")
                    put(MediaStore.Audio.Media.TITLE, track.title)
                    put(MediaStore.Audio.Media.ARTIST, track.artist)
                    put(MediaStore.Audio.Media.ALBUM, "$safeFolder • ${track.album}")
                    put(MediaStore.Audio.Media.IS_MUSIC, 1)
                    put(MediaStore.Audio.Media.RELATIVE_PATH, "Music/YandexMusic/$safeFolder")
                    put(MediaStore.Audio.Media.IS_PENDING, 1)
                }

                val uri = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, contentValues)
                    ?: return@withContext Result.failure(Exception("Не удалось создать запись в MediaStore"))

                try {
                    downloadClient.newCall(request).execute().use { response ->
                        if (!response.isSuccessful) {
                            resolver.delete(uri, null, null)
                            return@withContext Result.failure(Exception("Ошибка сети при скачивании MP3 (HTTP ${response.code})"))
                        }

                        val body = response.body ?: throw Exception("Тело ответа пустое")
                        val totalLength = body.contentLength()

                        val outStream = resolver.openOutputStream(uri)
                            ?: throw Exception("Не удалось открыть поток записи MediaStore")
                        outStream.use { output ->
                            body.byteStream().use { input ->
                                val buffer = ByteArray(8192)
                                var bytesRead: Int
                                var downloaded = 0L

                                while (input.read(buffer).also { bytesRead = it } != -1) {
                                    output.write(buffer, 0, bytesRead)
                                    downloaded += bytesRead
                                    if (totalLength > 0) {
                                        onProgress(((downloaded * 100) / totalLength).toInt())
                                    }
                                }
                                output.flush()
                            }
                        }
                    }

                    contentValues.clear()
                    contentValues.put(MediaStore.Audio.Media.IS_PENDING, 0 as Int)
                    resolver.update(uri, contentValues, null, null)
                    return@withContext Result.success(uri)
                } catch (e: Exception) {
                    try {
                        resolver.delete(uri, null, null)
                    } catch (_: Exception) {}
                    throw e
                }
            } else {
                // Android 5.0–9.0 (API 21–28, включая автомобильные ГУ Changan):
                // пишем сначала в .part, при успехе атомарно переименовываем в .mp3 и индексируем MediaScannerConnection
                val musicRoot = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC)
                val targetDir = File(musicRoot, "YandexMusic/$safeFolder")
                if (!targetDir.exists()) targetDir.mkdirs()

                val targetFile = File(targetDir, fileName)
                val partFile = File(targetDir, "$fileName.part")
                try {
                    downloadClient.newCall(request).execute().use { response ->
                        if (!response.isSuccessful) {
                            partFile.delete()
                            return@withContext Result.failure(Exception("Ошибка сети при скачивании MP3 (HTTP ${response.code})"))
                        }
                        val body = response.body ?: throw Exception("Тело ответа пустое")
                        val totalLength = body.contentLength()

                        FileOutputStream(partFile).use { output ->
                            body.byteStream().use { input ->
                                val buffer = ByteArray(8192)
                                var bytesRead: Int
                                var downloaded = 0L

                                while (input.read(buffer).also { bytesRead = it } != -1) {
                                    output.write(buffer, 0, bytesRead)
                                    downloaded += bytesRead
                                    if (totalLength > 0) {
                                        onProgress(((downloaded * 100) / totalLength).toInt())
                                    }
                                }
                                output.flush()
                            }
                        }
                    }
                    if (targetFile.exists()) targetFile.delete()
                    if (!partFile.renameTo(targetFile)) {
                        partFile.copyTo(targetFile, overwrite = true)
                        partFile.delete()
                    }
                } catch (e: Exception) {
                    partFile.delete()
                    throw e
                }

                val legacyValues = ContentValues().apply {
                    put(MediaStore.Audio.Media.DATA, targetFile.absolutePath)
                    put(MediaStore.Audio.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Audio.Media.MIME_TYPE, "audio/mpeg")
                    put(MediaStore.Audio.Media.TITLE, track.title)
                    put(MediaStore.Audio.Media.ARTIST, track.artist)
                    put(MediaStore.Audio.Media.ALBUM, "$safeFolder • ${track.album}")
                    put(MediaStore.Audio.Media.IS_MUSIC, 1)
                }
                val uri = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, legacyValues)
                    ?: Uri.fromFile(targetFile)

                MediaScannerConnection.scanFile(
                    context,
                    arrayOf(targetFile.absolutePath),
                    arrayOf("audio/mpeg"),
                    null
                )
                return@withContext Result.success(uri)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun md5(input: String): String {
        val md = MessageDigest.getInstance("MD5")
        val bytes = md.digest(input.toByteArray())
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private fun extractXmlTag(xml: String, tag: String): String {
        val regex = "<$tag>(.*?)</$tag>".toRegex()
        return regex.find(xml)?.groupValues?.get(1) ?: ""
    }
}
