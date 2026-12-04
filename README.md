# 🎵 MP3 Player Pro (v1.1.1)

[![Android 9-15](https://img.shields.io/badge/Android-9%20--%2015-00C996?style=for-the-badge&logo=android)](https://github.com/pippopil/Mp3pro-)
[![Version](https://img.shields.io/badge/Release-v1.1.1-0284C7?style=for-the-badge&logo=github)](https://github.com/pippopil/Mp3pro-/releases)
[![Jetpack Media3](https://img.shields.io/badge/Audio%20Engine-Media3%20ExoPlayer%201.4.1-38BDF8?style=for-the-badge)](https://developer.android.com/media/media3)
[![Android Auto](https://img.shields.io/badge/Android%20Auto-MediaLibraryService-10B981?style=for-the-badge)](https://github.com/pippopil/Mp3pro-)
[![Car Head Unit](https://img.shields.io/badge/Car%20HU-Android%209%20v1%2Bv2-F59E0B?style=for-the-badge)](https://github.com/pippopil/Mp3pro-/releases)

**MP3 Player Pro** — современный аудиоплеер на **Kotlin + Jetpack Compose + Jetpack Media3 (ExoPlayer)**, оптимизированный одновременно для двух сценариев:
1. **Смартфоны и планшеты (Android 9–15)** — сборка `standard` (`MP3PlayerPro.apk` / `.aab`, `targetSdk = 35`).
2. **Автомобильные головные устройства (ГУ) на Android 9** (в частности **Changan UNI-S**) — сборка `car` (`MP3PlayerPro-Car.apk`, `targetSdk = 28`, чистая подпись v1+v2 без v3/v4 и без `dependenciesInfo`).

Репозиторий: **https://github.com/pippopil/Mp3pro-**  
Последняя версия: **`v1.1.1`** (`versionCode = 111`, `versionName = "1.1.1"`), двойной релиз **`v1.1.1`** (Standard) + **`v1.1.1-car`** (Car HU).

---

## 📋 Содержание

1. [Актуальный функционал (v1.1.1)](#-актуальный-функционал-v111)
2. [Архитектура проекта и карта файлов](#-архитектура-проекта-и-карта-файлов)
3. [Критически важные инженерные правила и ограничения](#-критически-важные-инженерные-правила-и-ограничения)
4. [Постоянная подпись Keystore и CI/CD (двойной релиз)](#-постоянная-подпись-keystore-и-cicd-двойной-релиз)
5. [Подключение Яндекс Музыки и мультиаккаунты на ГУ](#-подключение-яндекс-музыки-и-мультиаккаунты-на-гу)
6. [Как продолжить разработку в новом чате без потери контекста](#-как-продолжить-разработку-в-новом-чате-без-потери-контекста)

---

## 🚀 Актуальный функционал (v1.1.1)

### 1. 🚗 Android Auto — полноценная навигация по медиатеке на экране ГУ
* В `AndroidManifest.xml` прописаны дескриптор `com.google.android.gms.car.application` (`@xml/automotive_app_desc`), флаг `android.media.browse.SEARCH_SUPPORTED = true` и сервис `MediaNotificationService` с intent-filter `androidx.media3.session.MediaLibraryService`.
* `MediaNotificationService` переведён на `MediaLibraryService` + `MediaLibrarySession` с 4 корневыми разделами на экране автомобиля:
  * **Плейлисты** (пользовательские плейлисты + «Яндекс: Мне нравится»)
  * **Все треки**
  * **Папки** (реальные каталоги устройства / USB)
  * **Аккаунты** («Локальные / USB» + все подключённые стриминг-аккаунты)
* Поддерживается голосовой поиск (`onSearch` / `onGetSearchResult`), пагинация (`ImmutableList`) и прямой запуск треков (включая потоковые `yandex://`) через `ForwardingPlayer` → `MediaCallbacks.onPlaySongFromAuto(...)` → `MusicPlayerViewModel.playFromAndroidAuto(...)`.

### 2. 🐸 Плавающий островок (Dynamic Island) с живым обновлением трека
* `DynamicIslandOverlayService` отображается поверх других окон при сворачивании приложения.
* Подписан напрямую на `MediaNotificationService.sharedExoPlayer` через `Player.Listener` (`onMediaItemTransition`, `onMediaMetadataChanged`, `onIsPlayingChanged`) и дополнительно получает прямые синхронные обновления из `MusicPlayerViewModel` через `DynamicIslandOverlayService.updateIfShowing(...)`.
* При смене трека в свёрнутом состоянии мгновенно обновляет **название трека** (с бегущей строкой marquee) и **исполнителя**.
* При постановке на паузу островок не исчезает, а анимация лягушонка аккуратно замирает и возобновляется при возврате к воспроизведению.

### 3. 🟡 Яндекс Музыка: точечное скачивание, авто-пропуск без сети и мультиаккаунты
* **Точечное скачивание выбранного трека из «Мне нравится»:**
  * На каждом онлайн-треке `yandex://` в списке есть золотая кнопка **`⬇`** (во время загрузки показывает спиннер и живой прогресс в `%`), а в контекстном меню `⋮` — пункт **«Скачать этот трек в MP3 (офлайн)»**.
  * Трек сохраняется в качестве **320 kbps MP3** в `/Music/YandexMusic/Мне нравится`, на карточке появляется зелёный бейдж **`MP3 ✓`**, и локальный URI сохраняется между перезапусками и повторной синхронизацией.
* **Автоматический пропуск онлайн-треков при потере сети:**
  * Если интернет пропал на трассе (или ExoPlayer вернул сетевую ошибку `2000..2999` / не удалось резолвить поток), плеер не стопорится с ошибкой, а автоматически проскакивает онлайн-треки (`yandex://`, `vk://`, `soundcloud://`, `streamquery://`, незакэшированный `http/https`) и переходит к следующему доступному локальному, скачанному или полностью закэшированному треку.
  * Есть защита от бесконечного цикла (`consecutiveStreamSkipCount` сбрасывается при `Player.STATE_READY`) — если офлайн-треков в списке нет вообще, воспроизведение мягко останавливается с понятным уведомлением.
* **Мультиаккаунты для ГУ автомобиля:**
  * Можно добавить несколько аккаунтов (Яндекс Музыка, VK, SoundCloud) и быстро переключаться между ними и локальными файлами / USB.
  * При переключении аккаунта (`selectActiveAccount`) плеер сначала **полностью очищает текущий список треков и останавливает старую очередь**, и только затем загружает треки нового аккаунта.
* **Исправление Яндекс OAuth на ГУ:**
  * Встроенный WebView с кнопкой **«Войти под другим аккаунтом (сброс cookies)»** (очищает `CookieManager` и `WebStorage`, чтобы ГУ не цепляло старый системный аккаунт).
  * При ручном вводе токена `YandexMusicRepository.sanitizeToken` очищает пробелы/кавычки и автоматически тестирует варианты с одинарным (`y0_`) и двойным (`y0__`) подчёркиванием через `api.music.yandex.net` + fallback `login.yandex.ru/info`.

### 4. 💾 Умный дисковый кэш стриминга (1–2 ГБ)
* `StreamCacheManager` (Media3 `SimpleCache` + `LeastRecentlyUsedCacheEvictor`) буферизирует потоковые треки Яндекс Музыки / VK / HTTP прямо на диск в `cacheDir/stream_audio_cache`.
* В Настройках доступен выбор лимита кэша (**512 МБ / 1 ГБ / 1.5 ГБ / 2 ГБ**), просмотр занятого объёма и кнопка очистки.
* Реализована фоновая предзагрузка следующего потокового трека (`prefetchNextStreamingTrack`), чтобы музыка не обрывалась в тоннелях и на трассе.

### 5. 🧭 Настройка Audio Focus для навигатора
* В Настройках выбирается поведение при голосовых подсказках навигатора (Яндекс Навигатор, 2ГИС и др.):
  * **Приглушать музыку (`duck`)** — громкость плавно снижается до ~22% на время подсказки и возвращается к 100%.
  * **Ставить на паузу (`pause`)** — музыка ставится на паузу и автоматически возобновляется после завершения подсказки.

### 6. 🔄 In-App Update и 🧾 Автосохранение краш-логов в `Download/`
* **In-App Update (`AppUpdateManager`):** кнопка «Проверить обновления» в Настройках опрашивает GitHub Releases API (с учётом flavor — обычная или `-car` ветка), скачивает APK с прогрессом и запускает системный установщик через `FileProvider` прямо на ГУ без флешки.
* **Краш-логи (`CrashLogger`):** глобальный `UncaughtExceptionHandler` при любом падении автоматически пишет компактный отчёт (`MP3PlayerPro_crash_YYYY-MM-DD_HH-mm-ss.txt`) в публичную папку `Download/` (через MediaStore на Android 10+ и напрямую на Android 9), плюс есть кнопка ручного сохранения диагностического отчёта в Настройках.

### 7. 🎛️ Студийный 2-режимный Эквалайзер и DSP
* 10-полосный графический EQ + параметрический PRO EQ (регулировка усиления, частоты и добротности Q), преамп `-12..+12 дБ`, живой сплайн АЧХ, Bass/Treble, 36 пресетов, Авто-EQ по жанру/тегам.
* Работает и как системный эквалайзер для сторонних приложений (`AudioSessionReceiver` + `DISPLAY_AUDIO_EFFECT_CONTROL_PANEL` + глобальный микшер Session 0).

---

## 🗂️ Архитектура проекта и карта файлов

### ⚠️ Важнейшая особенность исходного workspace (Single Source of Truth)
В среде разработки Google AI Studio Build весь Android-проект хранится в едином TypeScript-манифесте:
* **Источник истины:** `src/data/modernKotlinProject.ts` (содержит массив всех файлов Android-проекта).
* **Экспорт в реальный Gradle-проект:** команда `npx tsx scripts/export_project.ts` выгружает все файлы в `/tmp/modern_android_project`, откуда делается `git commit` и `git push` в `https://github.com/pippopil/Mp3pro-`.
* **Зеркальные файлы в корне workspace:** `README.md` и `app/src/main/AndroidManifest.xml` (при изменениях поддерживаются в синхронизации с `src/data/modernKotlinProject.ts`).

### Карта ключевых модулей Android-проекта

| Файл | Назначение |
| :--- | :--- |
| `app/build.gradle.kts` | Версия (`111` / `"1.1.1"`), flavours `standard` (targetSdk 35) и `car` (targetSdk 28), signingConfigs (v1+v2), `dependenciesInfo { includeInApk = false }`. |
| `gradle/libs.versions.toml` | Версии зависимостей: Media3 `1.4.1`, Compose BOM, Guava `32.1.3-android`, OkHttp, Coil, Security Crypto. |
| `app/src/main/AndroidManifest.xml` | Разрешения, `FileProvider`, `automotive_app_desc`, `MediaNotificationService` (`MediaLibraryService` + `SEARCH_SUPPORTED`), `DynamicIslandOverlayService`, `AudioSessionReceiver`. |
| `app/src/main/java/com/tohsoft/music/MainActivity.kt` | Точка входа, инициализация `CrashLogger`, привязка `MediaCallbacks` (вкл. `onPlaySongFromAuto`), запуск/скрытие `DynamicIslandOverlayService` в `onStop`/`onStart`, навигация Compose. |
| `app/src/main/java/com/tohsoft/music/viewmodel/MusicPlayerViewModel.kt` | Центральная бизнес-логика: `ExoPlayer` + `StreamCacheManager`, Audio Focus навигатора, офлайн авто-пропуск, точечная и массовая загрузка Яндекс Музыки, мультиаккаунты, синхронизация каталога Android Auto и Dynamic Island, In-App Update. |
| `app/src/main/java/com/tohsoft/music/ui/screens/MainPlayerScreen.kt` | Главный UI Compose: вкладки Песни/Папки/Плейлисты/Настройки, кнопка `⬇` и бейдж `MP3 ✓` на карточках треков, контекстное меню `⋮`, модалки Яндекс Музыки, мультиаккаунтов, обновлений, эквалайзера. |
| `app/src/main/java/com/tohsoft/music/ui/screens/EqualizerScreen.kt` | 2-режимный эквалайзер (10-полосный + параметрический), сплайн АЧХ, 36 пресетов, Auto-EQ. |
| `app/src/main/java/com/tohsoft/music/service/MediaNotificationService.kt` | `MediaLibraryService` + `MediaLibrarySession`: дерево каталога Android Auto (Плейлисты / Все треки / Папки / Аккаунты), голосовой поиск, перехват `setMediaItem(s)` в `ForwardingPlayer`, синхронный Foreground start. |
| `app/src/main/java/com/tohsoft/music/service/DynamicIslandOverlayService.kt` | Плавающий островок поверх приложений: `Player.Listener` + `updateIfShowing()`, marquee-заголовок, живое имя артиста, заморозка анимации на паузе. |
| `app/src/main/java/com/tohsoft/music/audio/StreamCacheManager.kt` | LRU дисковый кэш `SimpleCache` (512 МБ – 2 ГБ), проверка полного кэширования трека (`isUrlFullyCached`), предзагрузка следующего трека. |
| `app/src/main/java/com/tohsoft/music/data/yandex/YandexMusicRepository.kt` | Клиент API Яндекс Музыки: санитизация и авто-подбор `y0_`/`y0__`, получение UID (Music API + Passport fallback), список «Мне нравится» и плейлистов, MD5-подпись прямых ссылок 320 kbps, сохранение MP3 (Scoped Storage Android 10+ и прямой File + MediaScanner на Android 9). |
| `app/src/main/java/com/tohsoft/music/data/streaming/StreamingAccountRepository.kt` | Хранилище мультиаккаунтов (AES-256), активный аккаунт, резолвинг потоковых ссылок. |
| `app/src/main/java/com/tohsoft/music/data/security/SecureTokenStorage.kt` | Обёртка над `EncryptedSharedPreferences` с защитой от падений KeyStore на китайских ГУ Android 9. |
| `app/src/main/java/com/tohsoft/music/data/update/AppUpdateManager.kt` | Проверка релизов GitHub API, скачивание APK и установка через `FileProvider`. |
| `app/src/main/java/com/tohsoft/music/util/CrashLogger.kt` | Перехватчик необработанных исключений и сохранение отчётов в `Download/`. |
| `.github/workflows/android-release.yml` | Автоматический CI/CD: unit-тесты, сборка `standard` и `car`, переподпись `apksigner` v1+v2 постоянным ключом, публикация двух GitHub Releases. |

---

## ⚠️ Критически важные инженерные правила и ограничения

Если проект продолжает другой разработчик или новый чат, **обязательно соблюдать следующие инварианты**:

1. **Правила совместимости с ГУ на Android 9 (Changan UNI-S):**
   * Flavor `car` обязан иметь `targetSdk = 28`, `enableV1Signing = true`, `enableV2Signing = true`, `enableV3Signing = false`, `enableV4Signing = false`.
   * В `android { ... }` обязательно сохранять `dependenciesInfo { includeInApk = false; includeInBundle = false }` (блок метаданных Google Play ломает установку на некоторых Android 9 ГУ).
   * В CI-скрипте `zipalign` + `apksigner sign --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled false --v4-signing-enabled false` гарантирует «чистую» подпись.
2. **Экранирование внутри `src/data/modernKotlinProject.ts`:**
   * Весь Kotlin-код находится внутри JS template literals (`\`...\``).
   * Kotlin-интерполяция с фигурными скобками должна писаться как `\\${expr}` (никогда не голым `${expr}`, иначе TS/JS интерпретирует её при экспорте).
   * В регулярных выражениях внутри Kotlin обратные слэши удваиваются (`\\\\s+`), а двойные кавычки лучше писать как `\\\\u0022`.
   * После каждого запуска `npx tsx scripts/export_project.ts` обязательно проверять экспортированные `.kt` файлы на отсутствие литеральных `\\$` и валидность XML.
3. **Android Auto + ленивые стриминг-URI:**
   * В `MediaNotificationService.kt` класс `ForwardingPlayer` **обязан** перехватывать `setMediaItem` и оба перегруженных `setMediaItems` для `mediaId` с префиксом `song:` и передавать управление в `mediaCallbacks?.onPlaySongFromAuto(...)`. Иначе Android Auto передаст сырой `yandex://track/...` прямо в `ExoPlayer`, что вызовет ошибку.
4. **Foreground Service на Android 8–15:**
   * `MediaNotificationService.onStartCommand` обязан синхронно вызывать `promoteToForegroundImmediately()`, иначе Android 12–15 выбросит `ForegroundServiceDidNotStartInTimeException`.

---

## 🔐 Постоянная подпись Keystore и CI/CD (двойной релиз)

Постоянный релизный ключ (PKCS12 / JKS) уже создан и сохранён в **GitHub Actions Secrets** репозитория `pippopil/Mp3pro-`:
* `SIGNING_KEY` (Base64-кодированный keystore)
* `KEY_ALIAS`
* `KEY_STORE_PASSWORD`
* `KEY_PASSWORD`

Благодаря постоянной подписи новые версии APK **устанавливаются поверх предыдущих без удаления приложения** (сохраняются настройки, аккаунты, плейлисты и кэш), а `MP3PlayerPro.aab` готов к публикации в Google Play / RuStore.

### Как выпустить новый двойной релиз
1. Поднимите `versionCode` и `versionName` в `app/build.gradle.kts` (внутри `src/data/modernKotlinProject.ts`).
2. Экспортируйте проект: `npx tsx scripts/export_project.ts` → `/tmp/modern_android_project`.
3. Закоммитьте изменения в `main` и поставьте тег (например `v1.1.2`):
```bash
git tag -a v1.1.2 -m "Release v1.1.2"
git push origin main
git push origin v1.1.2
```
4. GitHub Actions автоматически:
   * прогонит unit-тесты (`testStandardDebugUnitTest`);
   * соберёт и подпишет постоянным ключом **`MP3PlayerPro.apk`** + **`MP3PlayerPro.aab`** → опубликует релиз **`v1.1.2`**;
   * соберёт и подпишет чистой v1+v2 подписью **`MP3PlayerPro-Car.apk`** → опубликует релиз **`v1.1.2-car`**.

---

## 🔌 Подключение Яндекс Музыки и мультиаккаунты на ГУ

1. Откройте раздел **«Яндекс Музыка»** (жёлтая кнопка `🟡` в верхней панели или в Настройках).
2. Выберите режим:
   * **«⚡ Потоково (сеть)»** (рекомендуется) — за пару секунд загружает весь список «Мне нравится», проигрывает в 320 kbps через умный дисковый кэш, позволяет точечно скачивать любые треки кнопкой **`⬇`** и автоматически проскакивает онлайн-треки при пропадании сети.
   * **«💾 Скачать MP3»** — массовое скачивание всех треков из «Мне нравится» в `/Music/YandexMusic/Мне нравится`.
3. Нажмите **«🟡 Войти через Яндекс ID (авто-токен)»** (или **«🔄 Войти под другим аккаунтом (сброс cookies)»**, если нужно добавить второй аккаунт на ГУ) либо вставьте OAuth-токен вручную (`y0__...`).
4. Переключайтесь между аккаунтами и локальной памятью / USB одним тапом в панели аккаунтов (`👤`) — при переключении старый список треков автоматически очищается перед загрузкой нового.

---

## 🔄 Как продолжить разработку в новом чате без потери контекста

Чтобы в новом чате агент сразу вошёл в курс дела и не потерял архитектуру, достаточно отправить такое стартовое сообщение:

> Продолжаем разработку Android-приложения **MP3 Player Pro** (репозиторий `https://github.com/pippopil/Mp3pro-`, текущая версия `v1.1.1`).  
> Прочитай `README.md` в корне проекта — там описана полная архитектура, источник истины (`src/data/modernKotlinProject.ts` + экспорт через `npx tsx scripts/export_project.ts`), требования для ГУ на Android 9 (flavor `car`, `targetSdk 28`, чистая v1+v2 подпись) и схема двойных релизов в GitHub Actions.  
> Следующая задача: _<опишите новую фичу или исправление>_.

### Текущий статус проекта (чекпоинт `v1.1.1`)
- ✅ Постоянный release-keystore в GitHub Secrets и двойной CI/CD (`standard` + `car`).
- ✅ Настройка Audio Focus для навигатора (`duck` / `pause`).
- ✅ Умный дисковый кэш 1–2 ГБ + предзагрузка следующего трека.
- ✅ In-App Update из GitHub Releases + автосохранение краш-логов в `Download/`.
- ✅ Мультиаккаунты с очисткой списка при переключении + фикс Яндекс OAuth (`y0__` и сброс cookies).
- ✅ Авто-пропуск онлайн-треков при пропадании сети + точечное скачивание выбранного трека из «Мне нравится» в MP3.
- ✅ Полноценный Android Auto (`MediaLibraryService` с 4 разделами: Плейлисты, Все треки, Папки, Аккаунты + поиск).
- ✅ Динамическое обновление трека и исполнителя на плавающем островке (Dynamic Island) в свёрнутом виде + замирание анимации на паузе.
