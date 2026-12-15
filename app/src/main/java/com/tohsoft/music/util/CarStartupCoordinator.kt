package com.tohsoft.music.util

import com.tohsoft.music.BuildConfig
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Координатор поэтапного запуска для автомобильной версии (flavor 'car').
 * Гарантирует, что тяжёлые операции (EncryptedSharedPreferences/KeyStore, SimpleCache,
 * сканирование MediaStore/SQLite, PackageManager, обход кэша) не стартуют на Main Thread
 * и не нагружают систему, пока MediaSession (Activity MediaSessionCompat или MediaLibrarySession
 * службы MediaNotificationService) полностью не установлена и не активирована на ГУ.
 */
object CarStartupCoordinator {

    private val _isActivityMediaSessionReady = MutableStateFlow(false)
    val isActivityMediaSessionReady: StateFlow<Boolean> = _isActivityMediaSessionReady.asStateFlow()

    private val _isServiceMediaSessionReady = MutableStateFlow(false)
    val isServiceMediaSessionReady: StateFlow<Boolean> = _isServiceMediaSessionReady.asStateFlow()

    private val _isMediaSessionReady = MutableStateFlow(false)
    val isMediaSessionReady: StateFlow<Boolean> = _isMediaSessionReady.asStateFlow()

    private val _startupProgress = MutableStateFlow(if (BuildConfig.IS_CAR_EDITION) 0.25f else 1.0f)
    val startupProgress: StateFlow<Float> = _startupProgress.asStateFlow()

    private val _startupStageLabel = MutableStateFlow(
        if (BuildConfig.IS_CAR_EDITION) "Инициализация MediaSession ГУ..." else "Готово"
    )
    val startupStageLabel: StateFlow<String> = _startupStageLabel.asStateFlow()

    fun isModernCarHeadUnit(): Boolean {
        return BuildConfig.IS_CAR_EDITION && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q
    }

    fun updateStage(progress: Float, label: String) {
        _startupProgress.value = progress.coerceIn(0f, 1f)
        _startupStageLabel.value = label
    }

    fun markActivityMediaSessionReady() {
        _isActivityMediaSessionReady.value = true
        _isMediaSessionReady.value = true
        updateStage(0.65f, "MediaSession активна · загрузка библиотеки...")
    }

    fun markServiceMediaSessionReady() {
        _isServiceMediaSessionReady.value = true
        _isMediaSessionReady.value = true
        updateStage(0.80f, "Служба Android Auto готова")
    }

    fun markStartupComplete() {
        updateStage(1.0f, "Готово")
    }

    fun isReadyNow(): Boolean = _isMediaSessionReady.value

    /**
     * Приостанавливает запуск тяжёлой инициализации в flavor 'car' до полной готовности MediaSession
     * (с безопасным таймаутом fallback, чтобы исключить зависание в нестандартных сценариях).
     * В flavor 'standard' возвращается мгновенно.
     */
    suspend fun awaitMediaSessionReadyForCar(
        timeoutMs: Long = 2_500L,
        settleDelayMs: Long = 250L
    ) {
        if (!BuildConfig.IS_CAR_EDITION) return
        if (!_isMediaSessionReady.value) {
            withTimeoutOrNull(timeoutMs) {
                _isMediaSessionReady.first { it }
            }
        }
        if (settleDelayMs > 0L) {
            delay(settleDelayMs)
        }
    }

    /**
     * Блокирующее ожидание для фоновых daemon-потоков (например, CarStorageGuard в Application.onCreate),
     * чтобы очистка диска никогда не конкурировала с быстрым стартом службы MediaSession на ГУ.
     */
    fun waitForMediaSessionBlockingForGuard(
        maxWaitMs: Long = 15_000L,
        postReadySettleMs: Long = 3_500L
    ) {
        if (!BuildConfig.IS_CAR_EDITION) {
            try {
                Thread.sleep(5_000L)
            } catch (_: InterruptedException) {
                return
            }
            return
        }
        val deadline = System.currentTimeMillis() + maxWaitMs
        while (!_isMediaSessionReady.value && System.currentTimeMillis() < deadline) {
            try {
                Thread.sleep(250L)
            } catch (_: InterruptedException) {
                return
            }
        }
        if (postReadySettleMs > 0L) {
            try {
                Thread.sleep(postReadySettleMs)
            } catch (_: InterruptedException) {
                return
            }
        }
    }
}
