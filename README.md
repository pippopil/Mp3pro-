# 🎵 MP3 Player Pro (v1.1.4)

[![Android 5.1-15](https://img.shields.io/badge/Android-5.1%20--%2015-00C996?style=for-the-badge&logo=android)](https://github.com/pippopil/Mp3pro-)
[![Version](https://img.shields.io/badge/Release-v1.1.4-0284C7?style=for-the-badge&logo=github)](https://github.com/pippopil/Mp3pro-/releases)
[![Jetpack Media3](https://img.shields.io/badge/Audio%20Engine-Media3%20ExoPlayer%201.4.1-38BDF8?style=for-the-badge)](https://developer.android.com/media/media3)
[![Android Auto](https://img.shields.io/badge/Android%20Auto-MediaLibraryService-10B981?style=for-the-badge)](https://github.com/pippopil/Mp3pro-)
[![Car Head Unit](https://img.shields.io/badge/Car%20HU-Android%205.1--9%20v1%2Bv2-F59E0B?style=for-the-badge)](https://github.com/pippopil/Mp3pro-/releases)

**MP3 Player Pro** — нативный аудиоплеер на **Kotlin + Jetpack Compose + Jetpack Media3 (ExoPlayer 1.4.1)**, оптимизированный одновременно для двух сценариев:
1. **Смартфоны и планшеты (Android 9–15)** — flavor `standard` (`MP3PlayerPro.apk` / `.aab`, `compileSdk = 34`, `targetSdk = 34`).
2. **Автомобильные головные устройства (ГУ) на Android 5.1–9.0** (в частности **Changan UNI-S**) — flavor `car` (`MP3PlayerPro-Car.apk`, `targetSdk = 28`, чистая подпись v1+v2 без v3/v4 и без `dependenciesInfo`, встроенный перехватчик аудиосессий против конфликтов сторонних эквалайзеров).

Репозиторий: **https://github.com/pippopil/Mp3pro-**  
Актуальная версия: **`v1.1.4`** (`versionCode = 10104` детерминированный, `versionName = "1.1.4"`), двойной релиз **`v1.1.4`** (Standard + Car) и **`v1.1.4-car`** (Car HU).

---

## 📋 Содержание

1. [Актуальный функционал (v1.1.4)](#-актуальный-функционал-v114)
2. [Архитектура проекта и карта файлов](#-архитектура-проекта-и-карта-файлов)
3. [Критически важные инженерные правила и ограничения](#-критически-важные-инженерные-правила-и-ограничения)
4. [Тестирование и CI/CD (двойной релиз)](#-тестирование-и-cicd-двойной-релиз)
5. [Подключение Яндекс Музыки и мультиаккаунты на ГУ](#-подключение-яндекс-музыки-и-мультиаккаунты-на-гу)

---

## 🚀 Актуальный функционал (v1.1.4)

### 1. 🚗 Режим автомобильного ГУ (Car Edition) и Android Auto
* **Car Audio Session Interceptor & Bypass Switch (`GlobalAudioSessionInterceptor`):** предотвращает краши `AudioEffect` и конфликты со сторонними автозапускающимися эквалайзерами (Poweramp Equalizer, Viper4Android, Wavelet, штатный DSP) на Android 5.1–9.0 ГУ. В сборке `car` обход включён по умолчанию и всегда доступен для переключения в Настройках и на экране Эквалайзера.
* **Поэтапный запуск ГУ (`CarStartupCoordinator`):** отложенная инициализация тяжёлой БД, кэша, KeyStore и сканирования до готовности `MediaSessionCompat`, с трекингом стадий запуска и режимом совместимости для Android 10+ ГУ.
* **Android Auto (`MediaLibraryService`):** 6 корневых разделов (**Плейлисты**, **Все треки**, **Альбомы**, **Жанры**, **Папки**, **Аккаунты**), голосовой поиск (включая жанры и альбомы), пагинация (`ImmutableList`) и безопасный перехват потоковых `yandex://` URI в `ForwardingPlayer`.
* **Виджет рабочего стола 4×1 / 4×2 (`PlayerWidgetProvider`):** адаптивный виджет с автоматическим переключением компактной (4×1) и расширенной (4×2 с прогресс-баром и временем) раскладки при изменении размера, обложкой и управлением воспроизведением.
* **Профили EQ по Bluetooth-устройству (`BluetoothAudioManager`):** автоматическое применение сохранённого пресета эквалайзера при подключении к конкретной автомагнитоле, колонке или наушникам.

### 2. 🎛️ Воспроизведение, очередь, умные плейлисты, таймер сна, лирика и визуализатор
* **Постоянный мини-плеер внизу экрана:** обложка, прогресс-бар, название/исполнитель, свайпы влево/вправо для переключения треков, бейдж таймера сна и быстрое открытие очереди.
* **Полноценная шторка очереди воспроизведения (`PlaybackQueueDrawer`):** поиск по очереди, групповое удаление треков (режим выбора), drag-and-drop, кнопки ▲/▼, очистка и сохранение очереди как плейлиста.
* **Умные офлайн-плейлисты (`SmartPlaylistEngine`):** «Топ любимых», «Недавно слушали», «Забытые треки» и «Hi-Res / Lossless» на базе локальной Room БД без облака.
* **Скорость воспроизведения (`0.5x–2.5x`) и пропуск тишины** для подкастов и аудиокниг.
* **Таймер сна (`SleepTimerUtils`):** пресеты 5–90 минут, ручной слайдер 1–120 минут, режим **«По окончании текущего трека»**, плавное затухание звука за последние 5 секунд и кнопка быстрого продления `+5 мин`.
* **Синхронизированная лирика (`SyncedLyricsView` + `LyricsParser` + `LyricsRepository`):** автопоиск локальных `.lrc`-файлов, встроенных тегов и кэширование текстов, автопрокрутка к активной строке и перемотка трека по тапу на строку текста.
* **Визуализатор аудиоволны в реальном времени (`AudioWaveformVisualizer` + `AudioWaveformCapture`):** снимает PCM-сэмплы напрямую из конвейера `AudiophileDSPProcessor` без требования системного `RECORD_AUDIO` и рисует плавный 36-полосный анализатор спектра на экране полного плеера.

### 3. 🎚️ Студийный 2-режимный Эквалайзер, DSP и Безопасность
* 10-полосный графический EQ + параметрический PRO EQ (gain, частота, добротность Q), преамп `-12..+12 дБ`, живой сплайн АЧХ, Bass/Treble, полоса быстрого выбора пресетов в 1 касание, 36 пресетов и Авто-EQ по жанру/тегам.
* Поддержка Hi-Res / Lossless форматов (`FLAC`, `ALAC`, `WAV`, `AIFF`, `DSD`, `WavPack`, `APE`, `Opus`) и защита сканера от повреждённых файлов.
* Безопасность и стабильность: `networkSecurityConfig` (HTTPS по умолчанию с точечным исключением для LAN/ГУ), Room БД строго без `allowMainThreadQueries()`, валидация входящих Broadcast-событий в `AudioSessionReceiver` и `PlayerWidgetProvider`, отмена `snapshotIoScope` в `onCleared()`.
* Работает и как системный эквалайзер для сторонних приложений (`AudioSessionReceiver` + `DISPLAY_AUDIO_EFFECT_CONTROL_PANEL` + `GlobalEqualizerService`).

### 4. 🟡 Яндекс Музыка, мультиаккаунты и надёжная сеть
* **Устойчивый сетевой слой (`YandexMusicRepository`):** полные таймауты (`connect 15s`, `read 25s`, `write 15s`, `call 35s`; для скачивания MP3 — отдельный клиент до `180s`), `retryOnConnectionFailure(true)` и экспоненциальные повторы при временных сбоях сети / HTTP 408, 429, 5xx (без лишних повторов на 401/403/404).
* **Точечное и массовое скачивание 320 kbps MP3** из «Мне нравится» и **произвольных плейлистов Яндекс Музыки целиком** (свои плейлисты аккаунта или любая ссылка вида `music.yandex.ru/users/.../playlists/...` / `/playlists/lk....`) в `/Music/YandexMusic/<Название плейлиста>` с автосозданием локального плейлиста.
* **Автоматический пропуск онлайн-треков при потере сети** с защитой от бесконечного цикла (`consecutiveStreamSkipCount`).
* **Мультиаккаунты:** переключение между Яндекс Музыкой, VK, SoundCloud и локальными/USB файлами с очисткой очереди; санитизация токенов (`y0_` / `y0__`) и сброс cookies в WebView.

### 5. 💾 Умный дисковый кэш, Audio Focus, Dynamic Island, In-App Update и Краш-логи
* **`StreamCacheManager`:** LRU-кэш `SimpleCache` (**32 / 64 / 128 МБ** с защитой eMMC anti-brick в `car`, **64 МБ – 2 ГБ** в `standard`), обход SQLite/SimpleCache для локальных файлов, фоновая предзагрузка следующего трека (в `standard`).
* **Audio Focus для навигатора:** выбор `duck` (приглушение ~22%) или `pause` с автовозобновлением.
* **Dynamic Island (`DynamicIslandOverlayService`):** плавающий островок при сворачивании (в `standard`) с живым обновлением трека и заморозкой анимации на паузе.
* **In-App Update (`AppUpdateManager`) и Краш-логи (`CrashLogger`):** автообновление из GitHub Releases (с учётом flavor `standard` / `car`) и сохранение отчётов о падениях в `Download/`.

---

## 🗂️ Архитектура проекта и карта файлов

Репозиторий является **прямым нативным Gradle/Kotlin-проектом** (единый источник истины — исходники в `app/src/`; прежняя схема генерации из `modernKotlinProject.ts` полностью упразднена).

| Файл / Пакет | Назначение |
| :--- | :--- |
| `app/build.gradle.kts` | Детерминированный `versionCode` из `versionName` (`1.1.4` → `10104`), `compileSdk = 34`, flavours `standard` (`targetSdk = 34`) и `car` (`targetSdk = 28`), R8 minification, fail-fast release signing (v1+v2), `dependenciesInfo = false`. |
| `gradle/libs.versions.toml` | Версии зависимостей: Media3 `1.4.1`, Compose BOM, Guava, OkHttp, Coil, Security Crypto, JUnit. |
| `app/src/main/AndroidManifest.xml` | Разрешения, `FileProvider`, `automotive_app_desc`, `MediaNotificationService`, `DynamicIslandOverlayService`, `AudioSessionReceiver`, `GlobalEqualizerService`, `PlayerWidgetProvider`. |
| `app/src/main/java/com/tohsoft/music/MainActivity.kt` | Точка входа, `MediaSessionCompat` для ГУ/руля/AVRCP (из AndroidX `androidx.media:media`), привязка `MediaNotificationService.MediaCallbacks`, акселерометр Shake-to-Skip (отключается в `onPause`/`onDestroy` и на Car Edition), навигация Compose. |
| `app/src/main/java/com/tohsoft/music/viewmodel/MusicPlayerViewModel.kt` | UI-контроллер и состояние плеера: стандартный клиент `MediaController` + `SessionToken` к `MediaNotificationService`, синхронизация DSP/skip-silence через `SessionCommand`, Audio Focus, очередь, таймер сна, синхронизированная лирика, мультиаккаунты, Android Auto, In-App Update; освобождает только `MediaController` в `onCleared()` без прерывания фона. |
| `app/src/main/java/com/tohsoft/music/audio/` | `AudiophileDSPProcessor`, `GlobalAudioSessionInterceptor`, `AudioWaveformCapture`, `StreamCacheManager`, `EqualizerManager`. |
| `app/src/main/java/com/tohsoft/music/service/` | `MediaNotificationService` (`MediaLibraryService` — единственный владелец `ExoPlayer`, `AudiophileDSPProcessor` и `StreamCacheManager`), `MediaSessionContract`, `DynamicIslandOverlayService` (`MediaController`), `GlobalEqualizerService`. |
| `app/src/main/java/com/tohsoft/music/ui/` | `MainPlayerScreen` (включая постоянный мини-плеер и полный плеер), `EqualizerScreen`, `PlaybackQueueDrawer`, `SyncedLyricsView`, `AudioWaveformVisualizer`. |
| `app/src/main/java/com/tohsoft/music/data/` | `YandexMusicRepository` (таймауты + retry-backoff), `LyricsRepository`, `StreamingAccountRepository`, `SecureTokenStorage`, `AppUpdateManager`, `StorageScanner`. |
| `app/src/main/java/com/tohsoft/music/util/` | `SleepTimerUtils`, `PlaybackQueueUtils`, `LyricsParser`, `CarStartupCoordinator`, `CrashLogger`, `SmartPlaylistEngine`, `PlaybackSpeedPolicy`. |
| `app/src/test/java/com/tohsoft/music/` | JVM unit-тесты: `AudiophileDspBiquadTest`, `GlobalAudioSessionInterceptorTest`, `AudioWaveformAnalyzerTest`, `SleepTimerUtilsTest`, `PlaybackQueueUtilsTest`, `LyricsParserTest`, `YandexMusicRepositoryTest`, `AuditFixesUnitTest`, `Media3ArchitectureTest`. |
| `.github/workflows/android-release.yml` | CI/CD: на `push`/`PR` в `main` — unit-тесты и проверка debug-сборок; публикация подписанных релизов (`v*` и `v*-car`) — **строго по тегам `v*`** (или вручную через `workflow_dispatch`). |

---

## ⚠️ Критически важные инженерные правила и ограничения

1. **Совместимость с ГУ на Android 5.1–9.0 (Changan UNI-S):**
   * Flavor `car` обязан сохранять `targetSdk = 28`, `enableV1Signing = true`, `enableV2Signing = true`, `enableV3Signing = false`, `enableV4Signing = false`.
   * В `android { ... }` обязательно сохранять `dependenciesInfo { includeInApk = false; includeInBundle = false }`.
   * `carMediaSession` (`MediaSessionCompat` из `androidx.media:media:1.7.0`, пакет `android.support.v4.media.*` сохранён в AndroidX намеренно ради бинарной совместимости) обеспечивает работу кнопок на руле, AVRCP и обложек 256px на штатных ГУ Android 5.1–9.0 — не удалять.
2. **Android Auto + ленивые стриминг-URI:**
   * `ForwardingPlayer` в `MediaNotificationService.kt` обязан перехватывать `setMediaItem` / `setMediaItems` для `mediaId` с префиксом `song:` и делегировать запуск в `mediaCallbacks?.onPlaySongFromAuto(...)`.
3. **Foreground Service на Android 8–15:**
   * `MediaNotificationService.onStartCommand` обязан синхронно вызывать `promoteToForegroundImmediately()`.
4. **Стандартный жизненный цикл Media3 (`MediaLibraryService` + `MediaController`):**
   * Единственным владельцем `ExoPlayer` и `AudiophileDSPProcessor` является `MediaNotificationService` (`MediaLibraryService`), освобождающий их в `onDestroy()`.
   * `MusicPlayerViewModel` и `DynamicIslandOverlayService` подключаются через `MediaController` + `SessionToken` и освобождают только `ListenableFuture<MediaController>` в `onCleared()` / `onDestroy()`, благодаря чему фоновое воспроизведение надёжно продолжается после смахивания приложения из Recents, а статические ссылки на плеер отсутствуют.

---

## 🧪 Тестирование и CI/CD (релиз строго по тегам `v*`)

### Локальный запуск проверок
```bash
# Unit-тесты для обеих сборок (Standard и Car)
./gradlew testStandardDebugUnitTest testCarDebugUnitTest

# Сборка релизных артефактов
./gradlew assembleStandardRelease bundleStandardRelease assembleCarRelease
```

### Постоянная подпись Keystore и выпуск релиза
Постоянный релизный ключ сохранён в **GitHub Actions Secrets** (`SIGNING_KEY`, `KEY_ALIAS`, `KEY_STORE_PASSWORD`, `KEY_PASSWORD`), поэтому обновления ставятся поверх без потери данных.

* **Каждый `pull_request` в `main`** запускает только job **`ci`**: unit-тесты (`standard` + `car`) и сборку debug APK без публикации релиза.
* **Каждый `push` в `main`** после успешного `ci` автоматически вычисляет следующую patch-версию (выше последнего тега `vX.Y.Z` и `defaultVersionName` в `app/build.gradle.kts`), собирает подписанные APK/AAB и публикует свежие GitHub Releases **`vX.Y.Z`** и **`vX.Y.Z-car`**.
* **Ручной запуск / пуш тега `v*`** также поддерживается (через `workflow_dispatch` или `git push origin vX.Y.Z`).

```bash
git tag -a v1.1.4 -m "Release v1.1.4"
git push origin v1.1.4
```

---

## 🔌 Подключение Яндекс Музыки и мультиаккаунты на ГУ

1. Откройте раздел **«Яндекс Музыка»** (жёлтая кнопка `🟡` в верхней панели или в Настройках).
2. Выберите режим:
   * **«⚡ Потоково (сеть)»** (рекомендуется) — загрузка списка «Мне нравится», воспроизведение 320 kbps через дисковый кэш, точечное скачивание кнопкой **`⬇`** и авто-пропуск онлайн-треков без сети.
   * **«💾 Скачать MP3»** — массовое сохранение треков в `/Music/YandexMusic/Мне нравится`.
3. Нажмите **«🟡 Войти через Яндекс ID (авто-токен)»** (или **«🔄 Войти под другим аккаунтом (сброс cookies)»** для добавления второго аккаунта) либо вставьте OAuth-токен вручную (`y0__...`).
4. Переключайтесь между аккаунтами и локальной памятью / USB одним тапом в панели аккаунтов (`👤`).
