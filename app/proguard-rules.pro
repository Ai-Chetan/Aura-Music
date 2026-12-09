# Add project specific ProGuard rules here.
# By default, the flags in this file are appended to flags specified
# in the Android SDK tools default ProGuard rules.

# Keep NewPipeExtractor and its runtime dependencies from being shrunk/obfuscated
# (device-verified under R8: cold start, stream extraction, playback.
# Downloads / playlist & backup import still to smoke-test on device.)
-keep class org.schabi.newpipe.extractor.** { *; }
-dontwarn org.schabi.newpipe.extractor.**

# Extractor runtime deps that touch reflection/class-loading by name
# (Rhino JS engine for player deciphering, jsoup parser internals).
-keep class org.mozilla.javascript.** { *; }
-dontwarn org.mozilla.javascript.**
-keep class org.jsoup.** { *; }
-dontwarn org.jsoup.**
-keep class fi.iki.elonen.** { *; }
-dontwarn fi.iki.elonen.**
-keep class com.grack.nanojson.** { *; }
-dontwarn com.grack.nanojson.**

# OkHttp
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# Media3 / ExoPlayer
-keep class androidx.media3.** { *; }
-dontwarn androidx.media3.**

# Room
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class *
-dontwarn androidx.room.paging.**

# Hilt
-keep class dagger.hilt.** { *; }
-keep class * extends dagger.hilt.android.internal.managers.ViewComponentManager$FragmentContextWrapper { *; }
-dontwarn dagger.hilt.**