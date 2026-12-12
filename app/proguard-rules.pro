# ============================================================================
# BAI-Studio — ProGuard / R8 rules for release builds
# ============================================================================

# ── General Android ─────────────────────────────────────────────────────────

# Keep annotations used at runtime
-keepattributes *Annotation*
-keepattributes Signature
-keepattributes InnerClasses,EnclosingMethod
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Strip verbose/debug/info logcat calls from release builds (prevents BLE MAC & CLI leakage)
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}

# Keep Parcelable creators
-keepclassmembers class * implements android.os.Parcelable {
    public static final ** CREATOR;
}

# Keep enum values (used by serialization, Room, etc.)
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# ── Kotlin / Coroutines ────────────────────────────────────────────────────

-dontwarn kotlinx.coroutines.**
-keep class kotlinx.coroutines.** { *; }

# ── Kotlinx Serialization ──────────────────────────────────────────────────

-keepattributes RuntimeVisibleAnnotations

# Keep serializers and serializable classes
-keep,includedescriptorclasses class com.bai.studio.**$$serializer { *; }
-keepclassmembers class com.bai.studio.** {
    *** Companion;
}
-keepclasseswithmembers class com.bai.studio.** {
    kotlinx.serialization.KSerializer serializer(...);
}

-dontwarn kotlinx.serialization.**

# ── OkHttp ──────────────────────────────────────────────────────────────────

-dontwarn okhttp3.**
-dontwarn okio.**
-keep class okhttp3.** { *; }
-keep interface okhttp3.** { *; }

# ── Room Database ───────────────────────────────────────────────────────────

-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class *
-dontwarn androidx.room.paging.**

# ── Hilt / Dagger ───────────────────────────────────────────────────────────

-dontwarn dagger.**
-keep class dagger.** { *; }
-keep class * extends dagger.internal.Factory
-keep class * extends dagger.hilt.internal.GeneratedComponent

# ── Coil (image loading) ───────────────────────────────────────────────────

-dontwarn coil.**
-keep class coil.** { *; }

# ── USB Serial ──────────────────────────────────────────────────────────────

-keep class com.hoho.android.usbserial.** { *; }
-dontwarn com.hoho.android.usbserial.**

# ── AndroidX Security Crypto ───────────────────────────────────────────────

-dontwarn com.google.crypto.tink.**
-keep class com.google.crypto.tink.** { *; }

# ── Compose ─────────────────────────────────────────────────────────────────

# Compose is handled by R8 automatically with AGP 8+, but keep stability:
-dontwarn androidx.compose.**

# ── App-specific: keep runtime reflection / voice state models ──────────────

-keep class com.bai.studio.voice.VoiceOption { *; }
-keep class com.bai.studio.voice.TtsState { *; }
-keep class com.bai.studio.voice.TtsState$* { *; }
