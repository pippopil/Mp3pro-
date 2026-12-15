package com.tohsoft.music.util

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.tohsoft.music.BuildConfig
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object CrashLogger {

    private const val PREFS_NAME = "mp3_player_pro_crash_prefs"
    private const val KEY_LAST_CRASH_FILE = "last_crash_file"
    private const val KEY_LAST_CRASH_TIME = "last_crash_time"
    private const val KEY_LAST_CRASH_ERROR = "last_crash_error"

    @Volatile
    private var installed = false

    fun install(context: Context) {
        if (installed) return
        installed = true
        val appContext = context.applicationContext
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                writeCrashReport(appContext, thread, throwable)
            } catch (_: Throwable) {
            }
            previousHandler?.uncaughtException(thread, throwable)
        }
    }

    private fun buildHeader(context: Context, title: String): String {
        val now = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        val edition = if (BuildConfig.IS_CAR_EDITION) "Car Head Unit (targetSdk 28)" else "Standard (targetSdk 34)"
        val runtime = Runtime.getRuntime()
        val usedMb = (runtime.totalMemory() - runtime.freeMemory()) / (1024 * 1024)
        val maxMb = runtime.maxMemory() / (1024 * 1024)
        return buildString {
            appendLine("=== MP3 Player Pro — $title ===")
            appendLine("Time: $now")
            appendLine("App: ${BuildConfig.VERSION_NAME} (code ${BuildConfig.VERSION_CODE}) — $edition")
            appendLine("Package: ${context.packageName}")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE} / ${Build.PRODUCT})")
            appendLine("Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), ABI: ${Build.SUPPORTED_ABIS.joinToString()}")
            appendLine("RAM Heap: ${usedMb} MB / ${maxMb} MB")
            appendLine("--------------------------------------------------")
        }
    }

    private fun writeCrashReport(context: Context, thread: Thread, throwable: Throwable) {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val fileName = "MP3PlayerPro_crash_$stamp.txt"
        val sw = StringWriter()
        throwable.printStackTrace(PrintWriter(sw))
        val report = buildString {
            append(buildHeader(context, "Crash Report"))
            appendLine("Thread: ${thread.name} (id=${thread.id})")
            appendLine("Error: ${throwable.javaClass.name}: ${throwable.message ?: "no message"}")
            appendLine()
            appendLine(sw.toString())
        }
        val savedLocation = saveTextToDownload(context, fileName, report, alsoWriteLatest = true)
        try {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_LAST_CRASH_FILE, savedLocation)
                .putString(KEY_LAST_CRASH_TIME, SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault()).format(Date()))
                .putString(KEY_LAST_CRASH_ERROR, "${throwable.javaClass.simpleName}: ${throwable.message ?: ""}".take(120))
                .commit()
        } catch (_: Throwable) {
        }
    }

    private val recentNonFatalLogs = ArrayDeque<String>(40)
    private val nonFatalLock = Any()

    /**
     * Записывает нефатальную ошибку в кольцевой буфер диагностики и Logcat вместо молчаливого printStackTrace().
     */
    fun logNonFatal(tag: String, message: String, throwable: Throwable? = null) {
        val stamp = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        val errDetail = throwable?.let { " [${it.javaClass.simpleName}: ${it.message ?: ""}]" }.orEmpty()
        val line = "$stamp [$tag] $message$errDetail"
        try {
            android.util.Log.w("MP3Pro/$tag", "$message$errDetail", throwable)
        } catch (_: Throwable) {
            // Безопасно в JVM unit-тестах, где android.util.Log не замокан
        }
        synchronized(nonFatalLock) {
            if (recentNonFatalLogs.size >= 40) {
                recentNonFatalLogs.removeFirst()
            }
            recentNonFatalLogs.addLast(line)
        }
    }

    fun getRecentNonFatalLogs(): List<String> = synchronized(nonFatalLock) {
        recentNonFatalLogs.toList()
    }

    fun saveDiagnosticSnapshot(context: Context, extraInfo: String = ""): Result<String> {
        return try {
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val fileName = "MP3PlayerPro_diag_$stamp.txt"
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val lastCrashFile = prefs.getString(KEY_LAST_CRASH_FILE, null)
            val lastCrashTime = prefs.getString(KEY_LAST_CRASH_TIME, null)
            val lastCrashErr = prefs.getString(KEY_LAST_CRASH_ERROR, null)
            val nonFatal = getRecentNonFatalLogs()
            val report = buildString {
                append(buildHeader(context, "Diagnostic Report"))
                if (extraInfo.isNotBlank()) {
                    appendLine(extraInfo)
                    appendLine("--------------------------------------------------")
                }
                if (lastCrashFile != null) {
                    appendLine("Last Crash Time: ${lastCrashTime ?: "-"}")
                    appendLine("Last Crash File: $lastCrashFile")
                    appendLine("Last Crash Error: ${lastCrashErr ?: "-"}")
                } else {
                    appendLine("No uncaught crashes recorded on this device.")
                }
                if (nonFatal.isNotEmpty()) {
                    appendLine("--------------------------------------------------")
                    appendLine("Recent Non-Fatal Diagnostics (${nonFatal.size}):")
                    nonFatal.forEach { appendLine("  $it") }
                }
            }
            val savedPath = saveTextToDownload(context, fileName, report, alsoWriteLatest = false)
            Result.success(savedPath)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun getLastCrashSummary(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val time = prefs.getString(KEY_LAST_CRASH_TIME, null)
        val err = prefs.getString(KEY_LAST_CRASH_ERROR, null)
        return if (!time.isNullOrBlank()) {
            "Последний сбой ($time): ${err.orEmpty()} — отчёт сохранён в Download/"
        } else {
            "Сбоев не зафиксировано • автозапись краш-логов в Download/ активна"
        }
    }

    private fun saveTextToDownload(
        context: Context,
        fileName: String,
        content: String,
        alsoWriteLatest: Boolean
    ): String {
        // 1. Всегда сохраняем резервную копию внутри каталога приложения
        try {
            val appFallbackDir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir
            if (!appFallbackDir.exists()) appFallbackDir.mkdirs()
            File(appFallbackDir, fileName).writeText(content, Charsets.UTF_8)
            if (alsoWriteLatest) {
                File(appFallbackDir, "MP3PlayerPro_last_crash.txt").writeText(content, Charsets.UTF_8)
            }
        } catch (_: Throwable) {
        }

        // 2. Прямая запись в публичную папку Download/ (идеально для Android 5–9 / автомобильных ГУ)
        try {
            val pubDownloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            if (pubDownloads != null && (pubDownloads.exists() || pubDownloads.mkdirs()) && pubDownloads.canWrite()) {
                val outFile = File(pubDownloads, fileName)
                outFile.writeText(content, Charsets.UTF_8)
                if (alsoWriteLatest) {
                    File(pubDownloads, "MP3PlayerPro_last_crash.txt").writeText(content, Charsets.UTF_8)
                }
                return outFile.absolutePath
            }
        } catch (_: Throwable) {
        }

        // 3. Android 10+ (API 29+): сохраняем в публичную папку Download/ через MediaStore.Downloads без прав хранилища
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                val resolver = context.contentResolver
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                    put(MediaStore.Downloads.MIME_TYPE, "text/plain")
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                if (uri != null) {
                    resolver.openOutputStream(uri)?.use { out ->
                        out.write(content.toByteArray(Charsets.UTF_8))
                        out.flush()
                    }
                    values.clear()
                    values.put(MediaStore.Downloads.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                    return "Download/$fileName"
                }
            } catch (_: Throwable) {
            }
        }

        val fallback = File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir, fileName)
        return fallback.absolutePath
    }
}
