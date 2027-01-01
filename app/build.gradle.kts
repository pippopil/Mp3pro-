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

        // Детерминированный монотонный versionCode из versionName (1.1.4 -> 10104),
        // не зависит от счётчика запусков CI и никогда не откатывается назад при обновлении поверх
        val defaultVersionName = "1.1.4"
        val ciVersionName = System.getenv("VERSION_NAME")?.trim()?.takeIf { it.isNotBlank() } ?: defaultVersionName
        val semanticParts = ciVersionName.substringBefore("-").split(".").mapNotNull { it.toIntOrNull() }
        val deterministicCode = (semanticParts.getOrElse(0) { 1 } * 10000) +
            (semanticParts.getOrElse(1) { 0 } * 100) +
            semanticParts.getOrElse(2) { 0 }
        val overrideCode = System.getenv("VERSION_CODE_OVERRIDE")?.toIntOrNull()

        versionCode = overrideCode ?: deterministicCode
        versionName = ciVersionName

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
            buildConfigField("boolean", "ENABLE_CAR_AUDIO_INTERCEPTOR", "false")
            buildConfigField("boolean", "CAR_AUDIO_BYPASS_DEFAULT", "false")
            buildConfigField("String", "EDITION_NAME", "\"Standard\"")
        }
        create("car") {
            dimension = "edition"
            applicationIdSuffix = ".car"
            targetSdk = 28
            buildConfigField("boolean", "IS_CAR_EDITION", "true")
            buildConfigField("boolean", "ENABLE_CAR_AUDIO_INTERCEPTOR", "true")
            buildConfigField("boolean", "CAR_AUDIO_BYPASS_DEFAULT", "true")
            buildConfigField("String", "EDITION_NAME", "\"Car\"")
        }
    }

    // Убираем блок Dependency Metadata (0x504b4453) из APK Signing Block для совместимости со старым PackageParser Android 9
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    signingConfigs {
        val localDebugKeystore = file("${rootDir}/debug.keystore")
        getByName("debug") {
            if (localDebugKeystore.exists()) {
                storeFile = localDebugKeystore
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
            }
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

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            val requireReleaseSigning = System.getenv("REQUIRE_RELEASE_SIGNING") == "true"
            val releaseSigning = signingConfigs.findByName("release")
            if (requireReleaseSigning && releaseSigning == null) {
                throw org.gradle.api.GradleException(
                    "REQUIRE_RELEASE_SIGNING=true, но переменные RELEASE_KEYSTORE_PATH / KEY_ALIAS / KEY_STORE_PASSWORD / KEY_PASSWORD не заданы!"
                )
            }
            signingConfig = releaseSigning ?: signingConfigs.getByName("debug")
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
    if (name == "assembleStandardDebug" || name == "assembleDebug") {
        doLast {
            val standardDir = layout.buildDirectory.dir("outputs/apk/standard/debug").get().asFile
            val sourceApk = File(standardDir, "app-standard-debug.apk")
            if (sourceApk.exists()) {
                val defaultDebugDir = layout.buildDirectory.dir("outputs/apk/debug").get().asFile
                defaultDebugDir.mkdirs()
                val targetApk = File(defaultDebugDir, "app-debug.apk")
                sourceApk.copyTo(targetApk, overwrite = true)
                val sourceMeta = File(standardDir, "output-metadata.json")
                if (sourceMeta.exists()) {
                    val targetMeta = File(defaultDebugDir, "output-metadata.json")
                    targetMeta.writeText(
                        sourceMeta.readText()
                            .replace("app-standard-debug.apk", "app-debug.apk")
                            .replace("\"standardDebug\"", "\"debug\"")
                    )
                }
            }
        }
    }
}
