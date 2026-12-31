# Multi-AI Browser - R8 rules.
#
# r394: minification is OFF in app/build.gradle.kts, and this file exists so the round that turns it on has a
# starting point rather than an empty file. Every rule below is a thing R8 removes by default and the app needs at
# runtime. None of it has been exercised by a minified build yet.

# The WebView bridge. The extractor and the capture scripts call these by name from JavaScript, which R8 cannot see.
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-keep class com.multiai.browser.webview.** { *; }
-keep class com.multiai.browser.scraper.** { *; }

# Room generates implementations by name and reads entity classes reflectively.
-keep class * extends androidx.room.RoomDatabase { *; }
-keep @androidx.room.Entity class * { *; }
-dontwarn androidx.room.paging.**

# OkHttp/Okio ship optional platform hooks that are absent on Android.
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# Kotlin metadata and coroutines.
-keepclassmembers class kotlin.Metadata { *; }
-dontwarn kotlinx.coroutines.**

# Keep the enums the menu and the catalogue switch over by name.
-keepclassmembers enum * { *; }
