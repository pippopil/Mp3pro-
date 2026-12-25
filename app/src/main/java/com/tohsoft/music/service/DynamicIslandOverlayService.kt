package com.tohsoft.music.service

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.ActivityManager
import android.app.ActivityOptions
import android.app.AppOpsManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.tohsoft.music.MainActivity

/**
 * Плавающий визуальный островок в районе фронтальной камеры (Dynamic Camera Island).
 * Автоматически отображается поверх всех окон в районе селфи-камеры,
 * когда приложение свернуто и играет музыка.
 * Показывает анимированного танцующего лягушонка (🐸), актуальное название трека и исполнителя,
 * мгновенно обновляется при любой смене трека в свернутом режиме и замирает на паузе.
 * При клике на островок разворачивает приложение на передний план.
 */
class DynamicIslandOverlayService : Service() {

    private var windowManager: WindowManager? = null
    private var overlayLayout: View? = null
    private var frogAnimator: ObjectAnimator? = null
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var observedController: MediaController? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var isScreenInteractive: Boolean = true
    private var lastKnownIsPlaying: Boolean = false
    private var screenReceiverRegistered: Boolean = false
    private var lastOpenAttemptMs: Long = 0L
    private var pendingIntentFallbackRunnable: Runnable? = null
    private var blockedHintRunnable: Runnable? = null

    private val screenStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    isScreenInteractive = false
                    mainHandler.post { updatePlaybackAnimation(lastKnownIsPlaying) }
                }
                Intent.ACTION_SCREEN_ON -> {
                    isScreenInteractive = true
                    mainHandler.post { updatePlaybackAnimation(lastKnownIsPlaying) }
                }
            }
        }
    }

    private val playerListener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            syncFromMediaMetadata(mediaItem?.mediaMetadata)
        }

        override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) {
            syncFromMediaMetadata(mediaMetadata)
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            mainHandler.post {
                updatePlaybackAnimation(isPlaying)
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
        isScreenInteractive = pm?.isInteractive ?: true
        try {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
            }
            registerReceiver(screenStateReceiver, filter)
            screenReceiverRegistered = true
        } catch (_: Exception) {}
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        if (action == ACTION_HIDE) {
            removeOverlay()
            stopSelf()
            return START_NOT_STICKY
        }

        if (action == ACTION_UPDATE) {
            if (!isShowing || overlayLayout == null) {
                return START_NOT_STICKY
            }
            val title = intent.getStringExtra(EXTRA_TITLE)
            val artist = intent.getStringExtra(EXTRA_ARTIST)
            val isPlaying = intent.getBooleanExtra(EXTRA_IS_PLAYING, true)
            if (!title.isNullOrBlank()) {
                showOrUpdateOverlay(title, artist.orEmpty())
            }
            updatePlaybackAnimation(isPlaying)
            return START_NOT_STICKY
        }

        val title = intent?.getStringExtra(EXTRA_TITLE) ?: "MP3 Player Pro"
        val artist = intent?.getStringExtra(EXTRA_ARTIST) ?: ""
        val isPlaying = intent?.getBooleanExtra(EXTRA_IS_PLAYING, true) ?: true

        if (isPlaying) {
            showOrUpdateOverlay(title, artist)
            attachPlayerObserver()
            updatePlaybackAnimation(true)
        } else {
            removeOverlay()
        }

        return START_NOT_STICKY
    }

    private fun attachPlayerObserver() {
        if (controllerFuture != null || observedController != null) return
        try {
            val token = SessionToken(this, ComponentName(this, MediaNotificationService::class.java))
            val future = MediaController.Builder(this, token).buildAsync()
            controllerFuture = future
            future.addListener({
                if (controllerFuture !== future) {
                    MediaController.releaseFuture(future)
                    return@addListener
                }
                try {
                    val controller = future.get()
                    observedController = controller
                    controller.addListener(playerListener)
                    syncFromMediaMetadata(controller.currentMediaItem?.mediaMetadata ?: controller.mediaMetadata)
                    updatePlaybackAnimation(controller.isPlaying)
                } catch (_: Throwable) {
                    detachPlayerObserver()
                }
            }, ContextCompat.getMainExecutor(this))
        } catch (_: Throwable) {}
    }

    private fun detachPlayerObserver() {
        try {
            observedController?.removeListener(playerListener)
        } catch (_: Throwable) {}
        observedController = null
        controllerFuture?.let { future ->
            try {
                MediaController.releaseFuture(future)
            } catch (_: Throwable) {}
        }
        controllerFuture = null
    }

    private fun syncFromMediaMetadata(meta: MediaMetadata?) {
        if (meta == null) return
        val title = meta.title?.toString()?.takeIf { it.isNotBlank() } ?: return
        val artist = meta.artist?.toString().orEmpty()
        mainHandler.post {
            if (isShowing && overlayLayout != null) {
                showOrUpdateOverlay(title, artist)
            }
        }
    }

    private fun updatePlaybackAnimation(isPlaying: Boolean) {
        lastKnownIsPlaying = isPlaying
        val shouldAnimate = isPlaying && isScreenInteractive
        val titleView = overlayLayout?.findViewWithTag<TextView>("island_title")
        titleView?.isSelected = shouldAnimate
        val anim = frogAnimator ?: return
        try {
            if (shouldAnimate) {
                if (anim.isPaused) anim.resume() else if (!anim.isStarted) anim.start()
            } else {
                if (anim.isRunning && !anim.isPaused) anim.pause()
            }
        } catch (_: Exception) {}
    }

    private fun buildOpenAppIntent(): Intent {
        return Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_SINGLE_TOP or
                Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
        }
    }

    private fun buildBalOptionsBundle(): Bundle? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return null
        return try {
            val options = ActivityOptions.makeBasic()
                .setPendingIntentBackgroundActivityStartMode(
                    ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
                )
            // On Android 15 (API 35) / HyperOS 2 also opt in as PendingIntent creator via reflection
            // so the project keeps compiling cleanly against compileSdk = 34.
            try {
                val method = ActivityOptions::class.java.getMethod(
                    "setPendingIntentCreatorBackgroundActivityStartMode",
                    Int::class.javaPrimitiveType
                )
                method.invoke(options, ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
            } catch (_: Throwable) {}
            options.toBundle()
        } catch (_: Throwable) {
            null
        }
    }

    private fun moveExistingTaskToFront(): Boolean {
        return try {
            val am = getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return false
            val tasks = am.appTasks ?: return false
            val targetTask = tasks.firstOrNull { task ->
                val baseIntent = try {
                    task.taskInfo?.baseIntent
                } catch (_: Throwable) {
                    null
                }
                val comp = baseIntent?.component
                comp?.packageName == packageName ||
                    comp?.className == MainActivity::class.java.name
            } ?: tasks.firstOrNull()
            if (targetTask != null) {
                targetTask.moveToFront()
                true
            } else {
                false
            }
        } catch (_: Throwable) {
            false
        }
    }

    private fun sendOpenPendingIntent(launchIntent: Intent) {
        val piFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        try {
            val pendingIntent = PendingIntent.getActivity(this, REQUEST_CODE_OPEN_APP, launchIntent, piFlags)
            val balOptions = buildBalOptionsBundle()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && balOptions != null) {
                pendingIntent.send(this, 0, null, null, null, null, balOptions)
            } else {
                pendingIntent.send()
            }
        } catch (_: Throwable) {
            try {
                startActivity(launchIntent)
            } catch (_: Throwable) {}
        }
    }

    private fun cancelPendingOpenChecks() {
        pendingIntentFallbackRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingIntentFallbackRunnable = null
        blockedHintRunnable?.let { mainHandler.removeCallbacks(it) }
        blockedHintRunnable = null
    }

    private fun openMainApp() {
        val now = SystemClock.elapsedRealtime()
        if (now - lastOpenAttemptMs < OPEN_DEBOUNCE_MS) return
        lastOpenAttemptMs = now

        cancelPendingOpenChecks()

        val launchIntent = buildOpenAppIntent()

        // 1) Instant resume when MainActivity's task is already alive in recents
        val movedTask = moveExistingTaskToFront()

        // 2) Direct startActivity from the visible TYPE_APPLICATION_OVERLAY window (BAL-exempt on Android 10–15)
        try {
            startActivity(launchIntent)
        } catch (_: Throwable) {
            sendOpenPendingIntent(launchIntent)
        }

        // 3) Fallback via PendingIntent with API 34+/35+ BAL flags if Activity hasn't become visible yet
        val fallback = Runnable {
            pendingIntentFallbackRunnable = null
            if (!MainActivity.isActivityVisible) {
                if (!movedTask) {
                    moveExistingTaskToFront()
                }
                sendOpenPendingIntent(launchIntent)
            }
        }
        pendingIntentFallbackRunnable = fallback
        mainHandler.postDelayed(fallback, 240L)

        // 4) Silent OEM block detector (Xiaomi HyperOS / MIUI "Display pop-up windows while running in background")
        val hint = Runnable {
            blockedHintRunnable = null
            if (!MainActivity.isActivityVisible) {
                val message = if (isBackgroundPopupDenied(this)) {
                    "Разрешите «Всплывающие окна в фоне» для MP3 Player Pro в настройках Xiaomi/HyperOS"
                } else {
                    "Система заблокировала переход из островка — проверьте разрешения автозапуска и всплывающих окон"
                }
                try {
                    Toast.makeText(applicationContext, message, Toast.LENGTH_LONG).show()
                } catch (_: Throwable) {}
            }
        }
        blockedHintRunnable = hint
        mainHandler.postDelayed(hint, 650L)
    }

    private fun showOrUpdateOverlay(title: String, artist: String) {
        if (overlayLayout != null) {
            val titleView = overlayLayout?.findViewWithTag<TextView>("island_title")
            val artistView = overlayLayout?.findViewWithTag<TextView>("island_artist")
            titleView?.text = title
            titleView?.isSelected = true
            artistView?.text = if (artist.isNotBlank()) artist else "MP3 Player Pro"
            overlayLayout?.requestLayout()
            overlayLayout?.invalidate()
            return
        }

        val layoutFlag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val density = resources.displayMetrics.density
        fun dp(v: Float) = (v * density).toInt()

        val metrics = resources.displayMetrics
        val maxOffsetX = ((metrics.widthPixels / 2) - dp(40f)).coerceAtLeast(dp(60f))
        val maxOffsetY = (metrics.heightPixels - dp(64f)).coerceAtLeast(dp(120f))

        val islandPrefs = getSharedPreferences("mp3_player_pro_island_prefs", Context.MODE_PRIVATE)
        val defaultX = dp(52f) // Смещаем вправо по умолчанию, чтобы не перекрывать центральную селфи-камеру
        val defaultY = dp(8f)
        val savedX = islandPrefs.getInt("island_x", defaultX).coerceIn(-maxOffsetX, maxOffsetX)
        val savedY = islandPrefs.getInt("island_y", defaultY).coerceIn(0, maxOffsetY)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            layoutFlag,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            x = savedX
            y = savedY
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        val touchSlopPx = maxOf(ViewConfiguration.get(this).scaledTouchSlop, dp(14f))
        val quickTapSlopPx = maxOf(touchSlopPx, dp(18f))

        val pillLayout = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = false
            isFocusable = false
            setPadding(dp(10f), dp(5f), dp(10f), dp(5f))

            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(16f).toFloat()
                setColor(Color.parseColor("#F0080D1A"))
                setStroke(dp(1.2f), Color.parseColor("#10B981"))
            }
        }

        val rootLayout = FrameLayout(this).apply {
            setPadding(dp(4f), dp(3f), dp(4f), dp(3f))
            isClickable = true
            isFocusable = false
            contentDescription = "Открыть MP3 Player Pro"

            // Нажатие (включая доступность/TalkBack) разворачивает плеер поверх любого открытого приложения
            setOnClickListener {
                openMainApp()
            }

            // Единая обработка нажатия и перетаскивания по всей площади островка с визуальным откликом
            var initialX = 0
            var initialY = 0
            var initialTouchX = 0f
            var initialTouchY = 0f
            var downEventTime = 0L
            var isDragging = false

            setOnTouchListener { _, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        initialX = params.x
                        initialY = params.y
                        initialTouchX = event.rawX
                        initialTouchY = event.rawY
                        downEventTime = event.eventTime
                        isDragging = false
                        pillLayout.alpha = 0.78f
                        pillLayout.scaleX = 0.96f
                        pillLayout.scaleY = 0.96f
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = (event.rawX - initialTouchX).toInt()
                        val dy = (event.rawY - initialTouchY).toInt()
                        if (isDragging || Math.abs(dx) > touchSlopPx || Math.abs(dy) > touchSlopPx) {
                            isDragging = true
                            params.x = (initialX + dx).coerceIn(-maxOffsetX, maxOffsetX)
                            params.y = (initialY + dy).coerceIn(0, maxOffsetY)
                            try {
                                windowManager?.updateViewLayout(overlayLayout ?: this, params)
                            } catch (_: Exception) {}
                        }
                        true
                    }
                    MotionEvent.ACTION_UP -> {
                        pillLayout.alpha = 1f
                        pillLayout.scaleX = 1f
                        pillLayout.scaleY = 1f
                        val dx = event.rawX - initialTouchX
                        val dy = event.rawY - initialTouchY
                        val elapsed = event.eventTime - downEventTime
                        val distSq = (dx * dx) + (dy * dy)
                        val isTap = !isDragging || (elapsed < 180L && distSq <= quickTapSlopPx * quickTapSlopPx)
                        if (isTap) {
                            if (isDragging) {
                                params.x = initialX
                                params.y = initialY
                                try {
                                    windowManager?.updateViewLayout(overlayLayout ?: this, params)
                                } catch (_: Exception) {}
                            }
                            isDragging = false
                            openMainApp()
                        } else {
                            isDragging = false
                            islandPrefs.edit()
                                .putInt("island_x", params.x)
                                .putInt("island_y", params.y)
                                .apply()
                        }
                        true
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        pillLayout.alpha = 1f
                        pillLayout.scaleX = 1f
                        pillLayout.scaleY = 1f
                        isDragging = false
                        true
                    }
                    else -> false
                }
            }
        }

        // Крупный анимированный лягушонок
        val frogView = TextView(this).apply {
            text = "🐸"
            textSize = 17f
            tag = "island_frog"
            isClickable = false
            isFocusable = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginEnd = dp(6f)
            }
        }
        pillLayout.addView(frogView)

        frogAnimator = ObjectAnimator.ofFloat(frogView, "translationY", 0f, -dp(3f).toFloat()).apply {
            duration = 420
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            if (isScreenInteractive) start()
        }

        // Блок названия трека и исполнителя
        val textContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = false
            isFocusable = false
            layoutParams = LinearLayout.LayoutParams(dp(96f), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(6f)
            }
        }

        val titleTv = TextView(this).apply {
            text = title
            tag = "island_title"
            isClickable = false
            isFocusable = false
            setTextColor(Color.WHITE)
            textSize = 10.5f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            isSingleLine = true
            ellipsize = android.text.TextUtils.TruncateAt.MARQUEE
            marqueeRepeatLimit = -1
            isSelected = true
        }
        textContainer.addView(titleTv)

        val hintTv = TextView(this).apply {
            text = if (artist.isNotBlank()) artist else "MP3 Player Pro"
            tag = "island_artist"
            isClickable = false
            isFocusable = false
            setTextColor(Color.parseColor("#10B981"))
            textSize = 8.5f
            isSingleLine = true
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        textContainer.addView(hintTv)
        pillLayout.addView(textContainer)

        val noteTv = TextView(this).apply {
            text = "♪ ♫"
            isClickable = false
            isFocusable = false
            setTextColor(Color.parseColor("#10B981"))
            textSize = 11f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        }
        pillLayout.addView(noteTv)

        rootLayout.addView(pillLayout)
        try {
            windowManager?.addView(rootLayout, params)
            overlayLayout = rootLayout
            isShowing = true
            activeInstance = this
        } catch (ignored: Exception) {
            overlayLayout = null
            isShowing = false
            activeInstance = null
            frogAnimator?.cancel()
            frogAnimator = null
        }
    }

    private fun removeOverlay() {
        cancelPendingOpenChecks()
        isShowing = false
        activeInstance = null
        detachPlayerObserver()
        frogAnimator?.cancel()
        frogAnimator = null
        overlayLayout?.let {
            try {
                windowManager?.removeView(it)
            } catch (ignored: Exception) {}
            overlayLayout = null
        }
    }

    override fun onDestroy() {
        if (screenReceiverRegistered) {
            try {
                unregisterReceiver(screenStateReceiver)
            } catch (_: Exception) {}
            screenReceiverRegistered = false
        }
        removeOverlay()
        super.onDestroy()
    }

    companion object {
        const val ACTION_SHOW = "com.tohsoft.music.SHOW_DYNAMIC_ISLAND"
        const val ACTION_UPDATE = "com.tohsoft.music.UPDATE_DYNAMIC_ISLAND"
        const val ACTION_HIDE = "com.tohsoft.music.HIDE_DYNAMIC_ISLAND"
        const val EXTRA_TITLE = "extra_title"
        const val EXTRA_ARTIST = "extra_artist"
        const val EXTRA_IS_PLAYING = "extra_is_playing"
        private const val REQUEST_CODE_OPEN_APP = 7701
        private const val OPEN_DEBOUNCE_MS = 450L
        private const val MIUI_OP_BACKGROUND_START_ACTIVITY = 10021

        @Volatile
        var isShowing: Boolean = false
            private set

        @Volatile
        private var activeInstance: DynamicIslandOverlayService? = null

        /**
         * Отменяет отложенные проверки/подсказки запуска, как только MainActivity появилась на экране.
         */
        fun notifyAppOpened() {
            val inst = activeInstance ?: return
            inst.mainHandler.post {
                inst.cancelPendingOpenChecks()
            }
        }

        /**
         * Проверяет, работает ли приложение на прошивке Xiaomi / Redmi / POCO (MIUI / HyperOS).
         */
        private fun isXiaomiRom(): Boolean {
            val maker = Build.MANUFACTURER.orEmpty().lowercase()
            val brand = Build.BRAND.orEmpty().lowercase()
            return maker.contains("xiaomi") ||
                maker.contains("redmi") ||
                maker.contains("poco") ||
                brand.contains("xiaomi") ||
                brand.contains("redmi") ||
                brand.contains("poco")
        }

        /**
         * Проверяет, заблокирован ли на Xiaomi / HyperOS / MIUI фоновый показ окон (AppOps op 10021).
         */
        fun isBackgroundPopupDenied(context: Context): Boolean {
            if (!isXiaomiRom()) return false
            return try {
                val ops = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager ?: return false
                val method = AppOpsManager::class.java.getMethod(
                    "checkOpNoThrow",
                    Int::class.javaPrimitiveType,
                    Int::class.javaPrimitiveType,
                    String::class.java
                )
                val mode = method.invoke(ops, MIUI_OP_BACKGROUND_START_ACTIVITY, Process.myUid(), context.packageName) as? Int
                mode == AppOpsManager.MODE_IGNORED || mode == AppOpsManager.MODE_ERRORED
            } catch (_: Throwable) {
                false
            }
        }

        /**
         * Открывает экран «Другие разрешения» Xiaomi/HyperOS (или карточку приложения в настройках),
         * чтобы пользователь мог включить «Отображать всплывающие окна в фоне».
         */
        fun openBackgroundPopupSettings(context: Context): Boolean {
            val candidates = listOf(
                Intent("miui.intent.action.APP_PERM_EDITOR").apply {
                    setClassName(
                        "com.miui.securitycenter",
                        "com.miui.permcenter.permissions.PermissionsEditorActivity"
                    )
                    putExtra("extra_pkgname", context.packageName)
                },
                Intent("miui.intent.action.APP_PERM_EDITOR").apply {
                    putExtra("extra_pkgname", context.packageName)
                },
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.parse("package:${context.packageName}")
                }
            )
            for (intent in candidates) {
                try {
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(intent)
                    return true
                } catch (_: Throwable) {}
            }
            return false
        }

        /**
         * Мгновенно обновляет название и исполнителя на плавающем островке, если он сейчас показан в свернутом режиме.
         */
        fun updateIfShowing(context: Context, title: String, artist: String, isPlaying: Boolean) {
            if (!isShowing) return
            val inst = activeInstance
            if (inst != null) {
                inst.mainHandler.post {
                    if (isShowing && inst.overlayLayout != null) {
                        inst.showOrUpdateOverlay(title, artist)
                        inst.updatePlaybackAnimation(isPlaying)
                    }
                }
                return
            }
            try {
                val intent = Intent(context, DynamicIslandOverlayService::class.java).apply {
                    action = ACTION_UPDATE
                    putExtra(EXTRA_TITLE, title)
                    putExtra(EXTRA_ARTIST, artist)
                    putExtra(EXTRA_IS_PLAYING, isPlaying)
                }
                context.startService(intent)
            } catch (_: Exception) {}
        }
    }
}
