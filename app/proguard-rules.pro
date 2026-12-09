# =============================================================================
# ProGuard / R8 Rules for MP3 Player Pro (Standard & Car Head Unit Releases)
# =============================================================================

# Preserve attributes needed for Kotlin reflection, Room, Compose, JS bridge,
# generic signatures, and readable line numbers in Download/ crash logs.
-keepattributes SourceFile,LineNumberTable
-keepattributes Signature,InnerClasses,EnclosingMethod
-keepattributes RuntimeVisibleAnnotations,RuntimeVisibleParameterAnnotations,AnnotationDefault
-keepattributes JavascriptInterface

# Keep Kotlin metadata and enum serialization methods (valueOf / values)
-keep class kotlin.Metadata { *; }
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# =============================================================================
# 1. Room Database, Entities, DAOs, TypeConverters & Serialization Models
# =============================================================================
-keep class * extends androidx.room.RoomDatabase { *; }
-keep @androidx.room.Entity class * { *; }
-keep @androidx.room.Dao interface * { *; }
-keep @androidx.room.Database class * { *; }
-keep class * extends androidx.room.migration.Migration { *; }
-keepclassmembers class * {
    @androidx.room.TypeConverter <methods>;
}

# Explicit preservation for app Room schema, generated *_Impl classes, and models
-keep class com.tohsoft.music.data.db.** { *; }
-keep class com.tohsoft.music.data.model.** { *; }
-keep class com.tohsoft.music.data.backup.SettingsBackupManager$BackupPayload { *; }
-keep class com.tohsoft.music.data.update.AppUpdateInfo { *; }
-keep class com.tohsoft.music.data.streaming.StreamingProvider { *; }
-keep class com.tohsoft.music.data.streaming.StreamingAccount { *; }
-keep class com.tohsoft.music.data.yandex.YandexTrack { *; }

# =============================================================================
# 2. Jetpack Media3 (ExoPlayer, Cache, Database, Session) & Legacy MediaCompat
# =============================================================================
# Keep Media3 data/serialization models (MediaItem, MediaMetadata, Format, Cache, Session)
-keep class androidx.media3.common.MediaItem { *; }
-keep class androidx.media3.common.MediaItem$** { *; }
-keep class androidx.media3.common.MediaMetadata { *; }
-keep class androidx.media3.common.MediaMetadata$** { *; }
-keep class androidx.media3.common.Format { *; }
-keep class androidx.media3.common.Format$** { *; }
-keep class androidx.media3.common.Tracks { *; }
-keep class androidx.media3.common.Tracks$** { *; }
-keep class androidx.media3.common.PlaybackParameters { *; }
-keep class androidx.media3.common.AudioAttributes { *; }
-keep class androidx.media3.common.Rating { *; }
-keep class androidx.media3.common.HeartRating { *; }
-keep class androidx.media3.common.PercentageRating { *; }
-keep class androidx.media3.common.StarRating { *; }
-keep class androidx.media3.common.ThumbRating { *; }
-keep class androidx.media3.common.StreamKey { *; }
-keep class androidx.media3.common.Metadata { *; }
-keep class androidx.media3.common.Metadata$Entry { *; }
-keep class * implements androidx.media3.common.Metadata$Entry { *; }

# Keep Media3 Cache, DatabaseProvider, DataSource, and Session reflection points
-keep class androidx.media3.datasource.cache.** { *; }
-keep class androidx.media3.database.** { *; }
-keep class androidx.media3.session.** { *; }
-keep class * implements androidx.media3.common.audio.AudioProcessor { *; }
-keep class * extends androidx.media3.common.audio.BaseAudioProcessor { *; }
-keep class * extends androidx.media3.exoplayer.DefaultRenderersFactory { *; }
-keep class * implements androidx.media3.exoplayer.Renderer {
    public <init>(...);
}
-keep class * implements androidx.media3.extractor.Extractor {
    public <init>(...);
}
-keep class * implements androidx.media3.datasource.DataSource$Factory { *; }
-keep class com.tohsoft.music.audio.AudiophileDSPProcessor { *; }
-keep class com.tohsoft.music.audio.AudiophileDSPProcessor$** { *; }
-dontwarn androidx.media3.**

# Legacy AndroidX Media / MediaSessionCompat (used on Android 9 Car Head Units)
-keep class android.support.v4.media.** { *; }
-keep class androidx.media.** { *; }
-dontwarn android.support.v4.media.**

# =============================================================================
# 3. WorkManager Workers & Android Components Invoked via Reflection
# =============================================================================
-keep class * extends androidx.work.ListenableWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
-keep class com.tohsoft.music.service.YandexSyncWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}

# =============================================================================
# 4. WebView JavaScript Interface (OAuth Token Capture Bridge)
# =============================================================================
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

# =============================================================================
# 5. EncryptedSharedPreferences / Tink Crypto & Networking (OkHttp, Coil, Guava)
# =============================================================================
-keep class com.google.crypto.tink.** { *; }
-keep class androidx.security.crypto.** { *; }
-dontwarn com.google.crypto.tink.**
-dontwarn com.google.errorprone.annotations.**

# OkHttp / Okio optional platform providers
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# Guava / ListenableFuture optional annotations
-dontwarn com.google.common.**
-dontwarn com.google.j2objc.annotations.**
-dontwarn javax.annotation.**
-dontwarn org.codehaus.mojo.animal_sniffer.**

# Coroutines debugging internals
-dontwarn kotlinx.coroutines.debug.**
