package com.tohsoft.music.audio

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat

data class BluetoothAudioDeviceInfo(
    val name: String,
    val address: String,
    val isConnected: Boolean,
    val isYandexStation: Boolean,
    val deviceTypeLabel: String
)

data class ActiveAudioOutput(
    val label: String,
    val isBluetooth: Boolean,
    val isYandexStation: Boolean
)

/**
 * Управление выводом звука на Bluetooth-колонки и Яндекс Станцию (режим Bluetooth A2DP).
 * Яндекс Станция подключается как стандартная Bluetooth-колонка после команды «Алиса, включи Bluetooth»,
 * при этом весь звук из MP3 Player Pro (включая 10-полосный EQ, бас-полку и DSP) передаётся на колонку.
 */
object BluetoothAudioManager {

    private val yandexStationKeywords = listOf(
        "yandex", "яндекс", "yndx", "station", "станц", "alisa", "алиса", "alice"
    )

    private val audioDeviceKeywords = listOf(
        "speaker", "audio", "sound", "jbl", "sony", "marshall", "harman", "bose",
        "beats", "airpods", "buds", "pods", "headphone", "headset", "earbud",
        "car", "auto", "changan", "bt", "boom", "flip", "charge", "xtreme", "partybox",
        "колонк", "наушн", "гарнитур", "магнитол", "авто"
    )

    fun hasBluetoothConnectPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.BLUETOOTH_CONNECT
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun getBluetoothAdapter(context: Context): BluetoothAdapter? {
        return try {
            val manager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            @Suppress("DEPRECATION")
            manager?.adapter ?: BluetoothAdapter.getDefaultAdapter()
        } catch (_: Exception) {
            null
        }
    }

    fun isBluetoothEnabled(context: Context): Boolean {
        return try {
            getBluetoothAdapter(context)?.isEnabled == true
        } catch (_: Exception) {
            false
        }
    }

    fun isLikelyYandexStation(name: String?): Boolean {
        if (name.isNullOrBlank()) return false
        val lower = name.lowercase()
        return yandexStationKeywords.any { lower.contains(it) }
    }

    fun getActiveOutputSummary(context: Context): ActiveAudioOutput {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return ActiveAudioOutput("Динамик устройства", isBluetooth = false, isYandexStation = false)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val devices = try {
                audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            } catch (_: Exception) {
                emptyArray()
            }
            val btDevice = devices.firstOrNull { dev ->
                dev.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                    (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                        (dev.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                            dev.type == AudioDeviceInfo.TYPE_BLE_SPEAKER))
            }
            if (btDevice != null) {
                val productName = btDevice.productName?.toString()?.trim().orEmpty()
                val displayName = if (productName.isNotBlank() && productName != Build.MODEL) {
                    productName
                } else {
                    "Bluetooth-колонка"
                }
                val isYandex = isLikelyYandexStation(displayName)
                return ActiveAudioOutput(
                    label = displayName,
                    isBluetooth = true,
                    isYandexStation = isYandex
                )
            }
            val wired = devices.firstOrNull { dev ->
                dev.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                    dev.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                    dev.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                    dev.type == AudioDeviceInfo.TYPE_USB_DEVICE
            }
            if (wired != null) {
                val label = when (wired.type) {
                    AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE -> "USB-аудио / ЦАП"
                    else -> "Проводные наушники"
                }
                return ActiveAudioOutput(label, isBluetooth = false, isYandexStation = false)
            }
        } else {
            @Suppress("DEPRECATION")
            if (audioManager.isBluetoothA2dpOn) {
                return ActiveAudioOutput("Bluetooth-колонка", isBluetooth = true, isYandexStation = false)
            }
            @Suppress("DEPRECATION")
            if (audioManager.isWiredHeadsetOn) {
                return ActiveAudioOutput("Проводные наушники", isBluetooth = false, isYandexStation = false)
            }
        }

        return ActiveAudioOutput("Динамик устройства", isBluetooth = false, isYandexStation = false)
    }

    @SuppressLint("MissingPermission")
    fun loadPairedAudioDevices(
        context: Context,
        onLoaded: (List<BluetoothAudioDeviceInfo>) -> Unit
    ) {
        if (!hasBluetoothConnectPermission(context)) {
            onLoaded(emptyList())
            return
        }
        val adapter = getBluetoothAdapter(context)
        if (adapter == null || !adapter.isEnabled) {
            onLoaded(emptyList())
            return
        }

        val bonded = try {
            adapter.bondedDevices?.toList().orEmpty()
        } catch (_: Exception) {
            emptyList()
        }

        if (bonded.isEmpty()) {
            onLoaded(emptyList())
            return
        }

        val buildList = { connectedAddresses: Set<String> ->
            val audioOnly = bonded.filter { device ->
                val major = try { device.bluetoothClass?.majorDeviceClass } catch (_: Exception) { null }
                val nameLower = try { device.name.orEmpty().lowercase() } catch (_: Exception) { "" }
                major == BluetoothClass.Device.Major.AUDIO_VIDEO ||
                    major == BluetoothClass.Device.Major.UNCATEGORIZED ||
                    isLikelyYandexStation(nameLower) ||
                    audioDeviceKeywords.any { nameLower.contains(it) } ||
                    connectedAddresses.contains(device.address)
            }
            val source = if (audioOnly.isNotEmpty()) audioOnly else bonded
            val result = source.map { device ->
                val rawName = try { device.name?.trim() } catch (_: Exception) { null }
                val displayName = if (!rawName.isNullOrBlank()) rawName else device.address
                val isYandex = isLikelyYandexStation(displayName)
                val isConnected = connectedAddresses.contains(device.address)
                val typeLabel = when {
                    isYandex -> "Яндекс Станция"
                    else -> {
                        val devClass = try { device.bluetoothClass?.deviceClass } catch (_: Exception) { -1 }
                        when (devClass) {
                            BluetoothClass.Device.AUDIO_VIDEO_LOUDSPEAKER,
                            BluetoothClass.Device.AUDIO_VIDEO_HIFI_AUDIO,
                            BluetoothClass.Device.AUDIO_VIDEO_PORTABLE_AUDIO -> "Bluetooth-колонка"
                            BluetoothClass.Device.AUDIO_VIDEO_CAR_AUDIO -> "Автомагнитола"
                            BluetoothClass.Device.AUDIO_VIDEO_HEADPHONES,
                            BluetoothClass.Device.AUDIO_VIDEO_WEARABLE_HEADSET -> "Bluetooth-наушники"
                            else -> "Аудиоустройство BT"
                        }
                    }
                }
                BluetoothAudioDeviceInfo(
                    name = displayName,
                    address = device.address,
                    isConnected = isConnected,
                    isYandexStation = isYandex,
                    deviceTypeLabel = typeLabel
                )
            }.sortedWith(
                compareByDescending<BluetoothAudioDeviceInfo> { it.isConnected }
                    .thenByDescending { it.isYandexStation }
                    .thenBy { it.name.lowercase() }
            )
            onLoaded(result)
        }

        // Получаем список реально подключённых A2DP-устройств и сразу закрываем proxy
        try {
            val ok = adapter.getProfileProxy(
                context.applicationContext,
                object : BluetoothProfile.ServiceListener {
                    override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                        val connected = try {
                            proxy.connectedDevices.map { it.address }.toSet()
                        } catch (_: Exception) {
                            emptySet()
                        } finally {
                            try {
                                adapter.closeProfileProxy(profile, proxy)
                            } catch (_: Exception) {}
                        }
                        buildList(connected)
                    }

                    override fun onServiceDisconnected(profile: Int) {}
                },
                BluetoothProfile.A2DP
            )
            if (!ok) {
                buildList(emptySet())
            }
        } catch (_: Exception) {
            buildList(emptySet())
        }
    }

    /**
     * Пытается подключить сопряжённую Bluetooth-колонку (включая Яндекс Станцию) по профилю A2DP.
     * На Android 13+, где OEM может ограничивать скрытый A2DP.connect(), автоматически открывает
     * системный выбор вывода медиа / настройки Bluetooth.
     */
    @SuppressLint("MissingPermission")
    fun connectToBluetoothSpeaker(
        context: Context,
        deviceInfo: BluetoothAudioDeviceInfo,
        onResult: (success: Boolean, message: String) -> Unit
    ) {
        if (!hasBluetoothConnectPermission(context)) {
            onResult(false, "Выдайте разрешение Bluetooth для подключения колонки")
            return
        }
        val adapter = getBluetoothAdapter(context)
        if (adapter == null || !adapter.isEnabled) {
            openBluetoothSettings(context)
            onResult(false, "Включите Bluetooth в настройках устройства")
            return
        }

        val targetDevice = try {
            adapter.getRemoteDevice(deviceInfo.address)
        } catch (_: Exception) {
            null
        }
        if (targetDevice == null) {
            openSystemOutputSwitcher(context)
            onResult(false, "Устройство не найдено — откройте настройки Bluetooth")
            return
        }

        try {
            val ok = adapter.getProfileProxy(
                context.applicationContext,
                object : BluetoothProfile.ServiceListener {
                    override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                        var invoked = false
                        try {
                            val method = proxy.javaClass.getMethod("connect", BluetoothDevice::class.java)
                            method.isAccessible = true
                            val result = method.invoke(proxy, targetDevice) as? Boolean ?: true
                            invoked = result
                        } catch (_: Exception) {
                            invoked = false
                        } finally {
                            try {
                                adapter.closeProfileProxy(profile, proxy)
                            } catch (_: Exception) {}
                        }

                        if (invoked) {
                            onResult(true, "Подключаемся к «${deviceInfo.name}»…")
                        } else {
                            openSystemOutputSwitcher(context)
                            onResult(
                                false,
                                "Выберите «${deviceInfo.name}» в открывшемся системном окне вывода звука"
                            )
                        }
                    }

                    override fun onServiceDisconnected(profile: Int) {}
                },
                BluetoothProfile.A2DP
            )
            if (!ok) {
                openSystemOutputSwitcher(context)
                onResult(false, "Выберите «${deviceInfo.name}» в системных настройках Bluetooth")
            }
        } catch (_: Exception) {
            openSystemOutputSwitcher(context)
            onResult(false, "Выберите «${deviceInfo.name}» в системных настройках Bluetooth")
        }
    }

    /**
     * Открывает системный переключатель вывода звука Android (Media Output Dialog),
     * а на старых версиях / ГУ — экран настроек Bluetooth.
     */
    fun openSystemOutputSwitcher(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val mediaOutputIntent = Intent("com.android.systemui.action.LAUNCH_MEDIA_OUTPUT_DIALOG").apply {
                    setPackage("com.android.systemui")
                    putExtra("package_name", context.packageName)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(mediaOutputIntent)
                return true
            } catch (_: Exception) {
                // Фоллбэк на системные настройки Bluetooth ниже
            }
        }
        return openBluetoothSettings(context)
    }

    fun openBluetoothSettings(context: Context): Boolean {
        return try {
            val intent = Intent(Settings.ACTION_BLUETOOTH_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }

    // --- Авто-профили эквалайзера по Bluetooth-устройству / автомагнитоле ---
    private const val BT_EQ_PROFILES_PREFS = "mp3_pro_bt_eq_profiles"

    fun normalizeDeviceProfileKey(deviceLabel: String?): String {
        return deviceLabel
            ?.trim()
            ?.lowercase()
            ?.replace(Regex("[^a-zа-я0-9._-]+"), "_")
            ?.trim('_')
            .orEmpty()
    }

    fun saveEqPresetForDevice(context: Context, deviceLabel: String, presetName: String) {
        val key = normalizeDeviceProfileKey(deviceLabel)
        if (key.isBlank() || presetName.isBlank()) return
        context.applicationContext
            .getSharedPreferences(BT_EQ_PROFILES_PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString("preset_$key", presetName.trim())
            .apply()
    }

    fun getSavedEqPresetForDevice(context: Context, deviceLabel: String?): String? {
        val key = normalizeDeviceProfileKey(deviceLabel)
        if (key.isBlank()) return null
        return context.applicationContext
            .getSharedPreferences(BT_EQ_PROFILES_PREFS, Context.MODE_PRIVATE)
            .getString("preset_$key", null)
            ?.takeIf { it.isNotBlank() }
    }

    fun removeEqPresetForDevice(context: Context, deviceLabel: String) {
        val key = normalizeDeviceProfileKey(deviceLabel)
        if (key.isBlank()) return
        context.applicationContext
            .getSharedPreferences(BT_EQ_PROFILES_PREFS, Context.MODE_PRIVATE)
            .edit()
            .remove("preset_$key")
            .apply()
    }
}
