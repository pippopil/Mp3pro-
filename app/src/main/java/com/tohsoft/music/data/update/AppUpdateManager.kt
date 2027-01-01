package com.tohsoft.music.data.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.core.content.FileProvider
import com.tohsoft.music.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

data class AppUpdateInfo(
    val versionName: String,
    val tagName: String,
    val releaseTitle: String,
    val changelog: String,
    val apkDownloadUrl: String,
    val apkFileName: String,
    val apkSizeBytes: Long,
    val isCarEditionAsset: Boolean
)

class AppUpdateManager(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()
) {
    companion object {
        private const val RELEASES_API_URL = "https://api.github.com/repos/pippopil/Mp3pro-/releases?per_page=15"
    }

    /**
     * Сравнивает версии в формате semver (например "1.1.0" vs "1.0.1").
     * Возвращает > 0 если remote новее current.
     */
    fun compareVersions(remote: String, current: String): Int {
        val rParts = remote.substringBefore("-").split(".").map { it.filter { ch -> ch.isDigit() }.toIntOrNull() ?: 0 }
        val cParts = current.substringBefore("-").split(".").map { it.filter { ch -> ch.isDigit() }.toIntOrNull() ?: 0 }
        val maxLen = maxOf(rParts.size, cParts.size)
        for (i in 0 until maxLen) {
            val rv = rParts.getOrElse(i) { 0 }
            val cv = cParts.getOrElse(i) { 0 }
            if (rv != cv) return rv - cv
        }
        return 0
    }

    suspend fun checkForUpdate(currentVersion: String = BuildConfig.VERSION_NAME): Result<AppUpdateInfo?> =
        withContext(Dispatchers.IO) {
            try {
                val request = Request.Builder()
                    .url(RELEASES_API_URL)
                    .header("Accept", "application/vnd.github+json")
                    .header("User-Agent", "MP3PlayerPro-Android/${BuildConfig.VERSION_NAME}")
                    .build()

                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        return@withContext Result.failure(Exception("GitHub API HTTP ${response.code}"))
                    }
                    val body = response.body?.string().orEmpty()
                    val releases = JSONArray(body)
                    val wantCar = BuildConfig.IS_CAR_EDITION

                    var bestUpdate: AppUpdateInfo? = null

                    for (i in 0 until releases.length()) {
                        val rel = releases.optJSONObject(i) ?: continue
                        if (rel.optBoolean("draft", false)) continue
                        val tag = rel.optString("tag_name", "").trim()
                        val cleanVersion = tag.removePrefix("v").removePrefix("V").removeSuffix("-car").trim()
                        if (cleanVersion.isBlank()) continue

                        val assets = rel.optJSONArray("assets") ?: continue
                        var matchedUrl = ""
                        var matchedName = ""
                        var matchedSize = 0L

                        for (j in 0 until assets.length()) {
                            val asset = assets.optJSONObject(j) ?: continue
                            val name = asset.optString("name", "")
                            val url = asset.optString("browser_download_url", "")
                            if (!name.endsWith(".apk", ignoreCase = true) || url.isBlank()) continue
                            val isCarApk = name.contains("car", ignoreCase = true)
                            if (wantCar == isCarApk) {
                                matchedUrl = url
                                matchedName = name
                                matchedSize = asset.optLong("size", 0L)
                                break
                            }
                        }

                        if (matchedUrl.isBlank()) continue

                        if (compareVersions(cleanVersion, currentVersion) > 0) {
                            val candidate = AppUpdateInfo(
                                versionName = cleanVersion,
                                tagName = tag,
                                releaseTitle = rel.optString("name", "MP3 Player Pro v$cleanVersion").ifBlank { "MP3 Player Pro v$cleanVersion" },
                                changelog = rel.optString("body", "").take(700).trim(),
                                apkDownloadUrl = matchedUrl,
                                apkFileName = matchedName,
                                apkSizeBytes = matchedSize,
                                isCarEditionAsset = wantCar
                            )
                            if (bestUpdate == null || compareVersions(candidate.versionName, bestUpdate.versionName) > 0) {
                                bestUpdate = candidate
                            }
                        }
                    }

                    Result.success(bestUpdate)
                }
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    suspend fun downloadApk(
        context: Context,
        update: AppUpdateInfo,
        onProgress: (Int) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        try {
            val updatesDir = File(context.cacheDir, "updates").apply { if (!exists()) mkdirs() }
            val targetFile = File(updatesDir, update.apkFileName.ifBlank { "MP3PlayerPro_update.apk" })
            if (targetFile.exists()) targetFile.delete()

            val request = Request.Builder()
                .url(update.apkDownloadUrl)
                .header("User-Agent", "MP3PlayerPro-Android/${BuildConfig.VERSION_NAME}")
                .build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext Result.failure(Exception("Ошибка загрузки APK: HTTP ${response.code}"))
                }
                val body = response.body ?: return@withContext Result.failure(Exception("Пустой ответ при загрузке APK"))
                val total = if (body.contentLength() > 0) body.contentLength() else update.apkSizeBytes

                FileOutputStream(targetFile).use { output ->
                    body.byteStream().use { input ->
                        val buffer = ByteArray(16 * 1024)
                        var read: Int
                        var downloaded = 0L
                        var lastPct = -1
                        while (input.read(buffer).also { read = it } != -1) {
                            output.write(buffer, 0, read)
                            downloaded += read
                            if (total > 0L) {
                                val pct = ((downloaded * 100L) / total).toInt().coerceIn(0, 100)
                                if (pct != lastPct) {
                                    lastPct = pct
                                    onProgress(pct)
                                }
                            }
                        }
                        output.flush()
                    }
                }
            }

            // На автомобильных ГУ дополнительно копируем APK в Download/, чтобы при необходимости можно было установить вручную
            if (BuildConfig.IS_CAR_EDITION) {
                try {
                    val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                    if (downloads != null && downloads.exists() && downloads.canWrite()) {
                        targetFile.copyTo(File(downloads, targetFile.name), overwrite = true)
                    }
                } catch (_: Exception) {
                }
            }

            onProgress(100)
            Result.success(targetFile)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Запускает системный установщик APK через FileProvider.
     * Возвращает Pair(launched, message) — если на Android 8+ нет права на установку из неизвестных источников,
     * открывает системный экран разрешения и возвращает пояснение.
     */
    fun launchApkInstaller(context: Context, apkFile: File): Pair<Boolean, String> {
        return try {
            // Защита от установки чужой редакции (Standard <-> Car) даже при ручной подмене файла
            val archiveInfo = context.packageManager.getPackageArchiveInfo(apkFile.absolutePath, 0)
            if (archiveInfo != null && archiveInfo.packageName != context.packageName) {
                return Pair(
                    false,
                    "Файл не подходит для этой версии (${archiveInfo.packageName}). Требуется ${context.packageName}"
                )
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
                val permIntent = Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${context.packageName}")
                ).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(permIntent)
                return Pair(false, "Разрешите установку обновлений для MP3 Player Pro и нажмите «Установить» ещё раз")
            }

            val apkUri: Uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apkFile)
            } else {
                Uri.fromFile(apkFile)
            }

            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(apkUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(installIntent)
            Pair(true, "Запуск установщика обновления...")
        } catch (e: Exception) {
            Pair(false, "Не удалось запустить установщик: ${e.message ?: "проверьте файл в Download/"}")
        }
    }
}
