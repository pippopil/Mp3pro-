plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("kotlin-kapt")
}

android {
    namespace = "com.tohsoft.music"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.tohsoft.music.mp3.mp3playerpro"
        minSdk = 21
        targetSdk = 34

        // Автоматическое версионирование: при сборке на GitHub Actions подставляются переменные среды
        val ciRunNumber = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull()
        val ciVersionName = System.getenv("VERSION_NAME")

        versionCode = ciRunNumber ?: 111
        versionName = ciVersionName ?: "1.1.1"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        multiDexEnabled = true
        vectorDrawables {
            useSupportLibrary = true
        }
    }

    flavorDimensions += "edition"
    productFlavors {
        create("standard") {
            dimension = "edition"
            targetSdk = 34
            buildConfigField("boolean", "IS_CAR_EDITION", "false")
            buildConfigField("String", "EDITION_NAME", "\"Standard\"")
        }
        create("car") {
            dimension = "edition"
            targetSdk = 28
            buildConfigField("boolean", "IS_CAR_EDITION", "true")
            buildConfigField("String", "EDITION_NAME", "\"Car\"")
        }
    }

    // Убираем блок Dependency Metadata (0x504b4453) из APK Signing Block для совместимости со старым PackageParser Android 9
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    signingConfigs {
        getByName("debug") {
            enableV1Signing = true
            enableV2Signing = true
            enableV3Signing = false
            enableV4Signing = false
        }
        val ksPath = System.getenv("RELEASE_KEYSTORE_PATH")
        val ksPass = System.getenv("KEY_STORE_PASSWORD")
        val ksAlias = System.getenv("KEY_ALIAS")
        val kPass = System.getenv("KEY_PASSWORD")
        if (!ksPath.isNullOrBlank() && !ksPass.isNullOrBlank() && !ksAlias.isNullOrBlank() && !kPass.isNullOrBlank()) {
            create("release") {
                storeFile = file(ksPath)
                storePassword = ksPass
                keyAlias = ksAlias
                keyPassword = kPass
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = false
                enableV4Signing = false
            }
        }
    }

    /**
     * Выборочное скачивание одного выбранного трека из Яндекс Музыки «Мне нравится» в локальный MP3 320 kbps.
     * Сразу переводит этот трек в офлайн-режим в списке, активном аккаунте и кэше,
     * чтобы он воспроизводился без интернета и не пропускался на трассе.
     */
    fun downloadSingleYandexTrack(song: Song) {
        if (song.id in _uiState.value.downloadingSongIds) return
        val scheme = song.contentUri.scheme?.lowercase()
        if (scheme != "yandex") {
            _uiState.update {
                it.copy(statusToastMessage = "Трек «${song.title}» уже сохранён офлайн")
            }
            return
        }

        val yandexTrackId = song.contentUri.lastPathSegment
            ?.takeIf { it.isNotBlank() }
            ?: song.contentUri.toString().substringAfter("yandex://track/", "").trim()

        if (yandexTrackId.isBlank()) {
            _uiState.update { it.copy(statusToastMessage = "Не удалось определить ID трека Яндекс Музыки") }
            return
        }

        if (!isNetworkAvailable()) {
            _uiState.update { it.copy(statusToastMessage = "Нет подключения к сети для скачивания трека") }
            return
        }

        _uiState.update { state ->
            state.copy(
                downloadingSongIds = state.downloadingSongIds + song.id,
                downloadProgressBySongId = state.downloadProgressBySongId + (song.id to 5),
                statusToastMessage = "Скачивание MP3: ${song.artist} — ${song.title}..."
            )
        }

        viewModelScope.launch(Dispatchers.IO) {
            try {
                val token = resolveActiveYandexToken()
                if (token.isBlank()) {
                    _uiState.update { state ->
                        state.copy(
                            downloadingSongIds = state.downloadingSongIds - song.id,
                            downloadProgressBySongId = state.downloadProgressBySongId - song.id,
                            statusToastMessage = "Нужна авторизация Яндекс ID для скачивания"
                        )
                    }
                    return@launch
                }

                val urlResult = yandexRepository.getDownloadUrl(token, yandexTrackId)
                val directUrl = urlResult.getOrNull()
                if (directUrl.isNullOrBlank()) {
                    val reason = urlResult.exceptionOrNull()?.message ?: "ссылка недоступна"
                    _uiState.update { state ->
                        state.copy(
                            downloadingSongIds = state.downloadingSongIds - song.id,
                            downloadProgressBySongId = state.downloadProgressBySongId - song.id,
                            statusToastMessage = "Ошибка скачивания «${song.title}»: $reason"
                        )
                    }
                    return@launch
                }

                val yt = com.tohsoft.music.data.yandex.YandexTrack(
                    id = yandexTrackId,
                    title = song.title,
                    artist = song.artist,
                    album = song.album.removePrefix("Мне нравится • ").ifBlank { "Мне нравится" },
                    durationMs = song.durationMs,
                    coverUri = null,
                    year = song.year
                )

                val appCtx = getApplication<Application>()
                val saveResult = yandexRepository.downloadTrackToLocalStorage(appCtx, yt, directUrl) { pct ->
                    _uiState.update { state ->
                        state.copy(downloadProgressBySongId = state.downloadProgressBySongId + (song.id to pct.coerceIn(5, 99)))
                    }
                }

                val savedUri = saveResult.getOrNull()
                if (savedUri == null) {
                    val reason = saveResult.exceptionOrNull()?.message ?: "ошибка записи файла"
                    _uiState.update { state ->
                        state.copy(
                            downloadingSongIds = state.downloadingSongIds - song.id,
                            downloadProgressBySongId = state.downloadProgressBySongId - song.id,
                            statusToastMessage = "Не удалось сохранить «${song.title}»: $reason"
                        )
                    }
                    return@launch
                }

                val downloadedSong = song.copy(
                    contentUri = savedUri,
                    bitrate = "320 kbps MP3",
                    folder = "YandexMusic"
                )

                // Обновляем трек внутри сохранённого аккаунта Яндекс, чтобы после перезапуска ГУ он оставался офлайн
                val savedAccounts = streamingAccountRepo.loadSavedAccounts()
                val updatedAccounts = savedAccounts.map { acc ->
                    if (acc.providerId == "yandex" && acc.tracks.any { it.id == song.id }) {
                        val updatedAcc = acc.copy(
                            tracks = acc.tracks.map { t -> if (t.id == song.id) downloadedSong else t }
                        )
                        streamingAccountRepo.saveOrUpdateAccount(updatedAcc)
                        updatedAcc
                    } else {
                        acc
                    }
                }

                // Обновляем также резервный список Яндекс-треков
                val legacyList = loadYandexStreamCache()
                if (legacyList.any { it.id == song.id }) {
                    saveYandexStreamCache(legacyList.map { t -> if (t.id == song.id) downloadedSong else t })
                }

                _uiState.update { state ->
                    val updatedSongs = state.songs.map { if (it.id == song.id) downloadedSong else it }
                    val updatedFiltered = state.filteredSongs.map { if (it.id == song.id) downloadedSong else it }
                    val updatedCurrent = if (state.currentSong?.id == song.id) downloadedSong else state.currentSong
                    state.copy(
                        songs = updatedSongs,
                        filteredSongs = updatedFiltered,
                        currentSong = updatedCurrent,
                        streamingAccounts = updatedAccounts,
                        downloadingSongIds = state.downloadingSongIds - song.id,
                        downloadProgressBySongId = state.downloadProgressBySongId - song.id,
                        statusToastMessage = "✅ Скачан офлайн: ${song.artist} — ${song.title}"
                    )
                }
            } catch (e: Exception) {
                _uiState.update { state ->
                    state.copy(
                        downloadingSongIds = state.downloadingSongIds - song.id,
                        downloadProgressBySongId = state.downloadProgressBySongId - song.id,
                        statusToastMessage = "Ошибка скачивания «${song.title}»: ${e.message ?: "сбой сети"}"
                    )
                }
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
        freeCompilerArgs += listOf(
            "-opt-in=androidx.compose.material3.ExperimentalMaterial3Api",
            "-opt-in=androidx.media3.common.util.UnstableApi"
        )
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.14"
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}

dependencies {
    // Core AndroidX & Lifecycle
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.6")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.6")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.6")
    implementation("androidx.activity:activity-compose:1.9.2")

    // Jetpack Compose & Material 3 (Без тяжелого пакета extended-icons на 10 000 иконок)
    implementation(platform("androidx.compose:compose-bom:2024.09.02"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3:1.3.0")

    // Modern Jetpack Media3 (ExoPlayer + Cache + MediaSessionService) & Legacy Media Compat
    implementation("androidx.media3:media3-exoplayer:1.4.1")
    implementation("androidx.media3:media3-datasource:1.4.1")
    implementation("androidx.media3:media3-database:1.4.1")
    implementation("androidx.media3:media3-session:1.4.1")
    implementation("androidx.media3:media3-ui:1.4.1")
    implementation("androidx.media3:media3-common:1.4.1")
    implementation("androidx.media:media:1.7.0")
    implementation("com.google.guava:guava:32.1.3-android")

    // Room Database (Структурированная SQLite БД: TrackDao, метаданные, счётчики прослушиваний и #теги)
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    kapt("androidx.room:room-compiler:2.6.1")

    // EncryptedSharedPreferences для безопасного хранения OAuth-токенов (minSdk 21+)
    implementation("androidx.security:security-crypto:1.1.0-alpha06")

    // Coil для загрузки обложек
    implementation("io.coil-kt:coil-compose:2.7.0")

    // Сетевой клиент OkHttp для поиска обложек и Яндекс Музыки
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    // Coroutines
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    // WorkManager для надежной фоновой загрузки треков
    implementation("androidx.work:work-runtime-ktx:2.9.0")

    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
}

kapt {
    arguments {
        arg("room.schemaLocation", "$projectDir/schemas")
    }
}

// Отключение строгой проверки версии SDK для зависимостей AAR
tasks.configureEach {
    if (name.contains("AarMetadata")) {
        enabled = false
    }
}
