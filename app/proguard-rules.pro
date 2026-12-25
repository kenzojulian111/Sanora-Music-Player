# SONORA release rules.
# Native audio engine: JNI symbols are bound by class/method NAME
# (Java_com_sonora_core_audio_NativeEngine_*), so renaming would break it.
-keep class com.sonora.core.audio.NativeEngine { *; }
-keepclasseswithmembernames class * {
    native <methods>;
}

# Kuromoji resolves dictionary files relative to its package at runtime.
# R8 otherwise relocates/obfuscates the classes while leaving those resources
# under com/atilika/kuromoji, causing Tokenizer() to fail on release builds.
-keep class com.atilika.kuromoji.** { *; }

# PlayerTheme is persisted by enum name in SharedPreferences.
-keepnames enum com.sonora.player.PlayerTheme { *; }

# APO filter tokens and per-route output preferences must survive app updates.
-keep enum com.sonora.core.audio.Shape { *; }
-keep enum com.sonora.core.audio.OutputBackend { *; }
-keep enum com.sonora.core.audio.ReplayGainMode { *; }

# Room generated implementations are found reflectively by the database builder.
-keep class * extends androidx.room.RoomDatabase { *; }
-keep class **$$RoomDatabase { *; }
-keep class **$$StaticDatabaseBuilder { *; }
-keep class **_Impl { *; }

# kotlinx.serialization payloads inside libraries (InnerTubeX) rely on these.
-keepattributes Signature, InnerClasses, EnclosingMethod
-keepclassmembers class * {
    @kotlinx.serialization.Serializable <fields>;
}

# Spotify app-remote references optional Jackson/base classes we never load.
-dontwarn com.fasterxml.jackson.databind.deser.std.StdDeserializer
-dontwarn com.fasterxml.jackson.databind.ser.std.StdSerializer
-dontwarn com.spotify.base.annotations.NotNull

# Gson models are only accessed reflectively in a few spots; keep our DTOs.
-keep class com.sonora.addon.** { *; }
-keep class com.sonora.ytm.** { *; }
-keep class com.sonora.data.Track { *; }
