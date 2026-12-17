# ==============================================================================
# 1. KEEP ALL APP CLASSES & METHODS (100% Release Stability)
# ==============================================================================
# Prevents R8 from stripping or renaming ANY class, bridge, ViewModel, or model
# inside your app package, ensuring Release behaves identically to Debug.
-keep class com.multiai.browser.** { *; }
-keepclassmembers class com.multiai.browser.** { *; }

# ==============================================================================
# 2. WEBVIEW, JAVASCRIPT BRIDGES & GOOGLE OAUTH POPUPS
# ==============================================================================
-keepattributes JavascriptInterface
-keepattributes *Annotation*
-keepattributes Signature
-keepattributes InnerClasses
-keepattributes EnclosingMethod

-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

-keep class * extends android.webkit.WebViewClient { *; }
-keep class * extends android.webkit.WebChromeClient { *; }
-keep class androidx.webkit.** { *; }
-dontwarn androidx.webkit.**

# ==============================================================================
# 3. ROOM DATABASE & SERIALIZATION (JSON / GSON / KOTLINX)
# ==============================================================================
-keep class * extends androidx.room.RoomDatabase { *; }
-keep @androidx.room.Entity class * { *; }
-keep @androidx.room.Dao interface * { *; }

-keep class com.google.gson.** { *; }
-keep class kotlinx.serialization.** { *; }
-keepclassmembers class * {
    @com.google.gson.annotations.SerializedName <fields>;
    @kotlinx.serialization.SerialName <fields>;
}

# ==============================================================================
# 4. NETWORKING, COROUTINES, COMPOSE & SECURITY CRYPTO
# ==============================================================================
-keep class okhttp3.** { *; }
-keep class okio.** { *; }
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

-keep class kotlinx.coroutines.** { *; }
-dontwarn kotlinx.coroutines.**

-keep class androidx.compose.** { *; }
-dontwarn androidx.compose.**

-keep class androidx.security.crypto.** { *; }
-keep class com.google.crypto.tink.** { *; }
-dontwarn com.google.errorprone.annotations.**
-dontwarn com.google.crypto.tink.**

# ==============================================================================
# 5. GENERAL ANDROID & REFLECTION SAFETY
# ==============================================================================
-keepclasseswithmembernames class * {
    native <methods>;
}
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
-keepclassmembers class * implements android.os.Parcelable {
    public static final ** CREATOR;
}
