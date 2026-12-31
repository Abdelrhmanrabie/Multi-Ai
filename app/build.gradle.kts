
plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

android {
    namespace = "com.multiai.browser"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.multiai.browser"
        minSdk = 28
        targetSdk = 35
        // r390: the round number is the version code, so two builds can be told apart on a phone without
        // uninstalling either one. Every round from here increments it.
        versionCode = 409
        versionName = "1.7.0 (r409)"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        create("release") {
            // r175/r390: this block reads a release key; it does not carry one. The environment wins when it is
            // set, and app/keystore/signing.properties is the fallback for a machine that has the key beside the
            // source. Neither is in this tree: a private key is not source. So assembleRelease here produces an
            // UNSIGNED apk, and a signed one needs a keystore supplied by one of those two routes. Parsed by hand
            // rather than with java.util.Properties: inside this block `java` resolves to Gradle's java extension.
            val propsFile = file("keystore/signing.properties")
            val props = if (propsFile.exists()) {
                propsFile.readLines()
                    .map { it.trim() }
                    .filter { it.isNotEmpty() && !it.startsWith("#") && it.contains("=") }
                    .associate { it.substringBefore("=").trim() to it.substringAfter("=").trim() }
            } else {
                emptyMap()
            }
            val keystorePath = System.getenv("KEYSTORE_FILE") ?: props["storeFile"]
            if (!keystorePath.isNullOrBlank() && file(keystorePath).exists()) {
                storeFile = file(keystorePath)
                storePassword = System.getenv("KEYSTORE_PASSWORD") ?: props["storePassword"]
                keyAlias = System.getenv("KEY_ALIAS") ?: props["keyAlias"]
                keyPassword = System.getenv("KEY_PASSWORD") ?: props["keyPassword"]
            }
        }
    }

    buildTypes {
        release {
            // r394: minification is off for the build he is publishing. R8 rewrites the WebView bridge - the
            // @JavascriptInterface methods the extractor calls, and the reflection Room and OkHttp do - and none of
            // that can be proven correct without a device run. A build a few MB larger that works beats a build that
            // is small and silently loses the bridge. proguard-rules.pro carries the keeps for the round that turns
            // this on and tests it.
            isMinifyEnabled = false
            isShrinkResources = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            // Only attach the signing config when a real keystore is present. Attaching an empty
            // one makes assembleRelease fail at validateSigningRelease on any machine without
            // the KEYSTORE_* env vars, which is every local build.
            signingConfigs.getByName("release")
                .takeIf { it.storeFile != null }
                ?.let { signingConfig = it }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
    }

    // r236: the debug APK was 63 MB of which 65 MB was dex, stored uncompressed, so it could not be delivered on
    // Telegram at all (50 MB limit). Compressing the dex costs a little install time and changes nothing else, which
    // is the right trade for a build whose only job is to reach his phone.
    packaging {
        dex {
            useLegacyPackaging = true
        }
    }

    testOptions {
        unitTests {
            isReturnDefaultValues = true
        }
    }

    packaging {
        resources {
            // OkHttp/Okio and the Kotlin metadata files collide when R8 is on.
            excludes += setOf(
                "META-INF/AL2.0",
                "META-INF/LGPL2.1",
                "META-INF/DEPENDENCIES",
                "META-INF/INDEX.LIST",
                "META-INF/*.kotlin_module"
            )
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material.icons.extended)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    implementation(libs.androidx.security.crypto)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.webkit)
    implementation(libs.okhttp)

    testImplementation(libs.junit)
    // The first behavioural tests: they run the real injected scripts against a real WebView.
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    testImplementation("org.json:json:20240303")
    debugImplementation(libs.androidx.ui.tooling)
}
