plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.parctube.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.parctube.app"
        // Fire OS 7 = Android 9 (API 28)
        minSdk = 28
        targetSdk = 34
        // CI passes -PversionCode=<run-number based>; local builds use 3.
        versionCode = (project.findProperty("versionCode") as String?)?.toInt() ?: 3
        versionName = "0.3." + versionCode
        // The upstream library modules define these flavors; we build against the stable one.
        missingDimensionStrategy("default", "ststable")
        multiDexEnabled = true
        // Fire OS 7 TVs run a 32-bit ARM userland; shipping only that ABI cuts ~120 MB of
        // native libraries (j2v8, cronet) from the APK.
        ndk { abiFilters += (project.findProperty("abi") as String? ?: "armeabi-v7a").split(",") }
    }

    // One fixed key for every build so updates install over the existing app (Android rejects
    // an update signed with another key). CI writes it from the PARCTUBE_KEYSTORE_B64 secret to
    // signing/parctube.keystore (git-ignored); locally the machine's debug key is used.
    signingConfigs {
        create("parctube") {
            val ci = rootProject.file("signing/parctube.keystore")
            storeFile = if (ci.exists()) ci else file(System.getProperty("user.home") + "/.android/debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("parctube")
        }
        debug {
            signingConfig = signingConfigs.getByName("parctube")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
        freeCompilerArgs += listOf("-opt-in=androidx.tv.material3.ExperimentalTvMaterial3Api", "-opt-in=androidx.compose.ui.ExperimentalComposeUiApi")
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources.excludes += setOf("META-INF/*.kotlin_module", "META-INF/DEPENDENCIES", "META-INF/LICENSE*", "META-INF/NOTICE*")
    }
}

dependencies {
    // SmartTube's YouTube data layer
    implementation(project(":youtubeapi"))
    implementation(project(":mediaserviceinterfaces"))
    implementation(project(":sharedutils"))
    implementation("io.reactivex.rxjava2:rxjava:2.2.21")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-rx2:1.9.0")

    // UI
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.tv:tv-material:1.0.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    // Player
    val media3 = "1.5.1"
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-exoplayer-dash:$media3")
    implementation("androidx.media3:media3-exoplayer-hls:$media3")
    implementation("androidx.media3:media3-datasource-okhttp:$media3")
    implementation("androidx.media3:media3-ui:$media3")
    debugImplementation("androidx.compose.ui:ui-tooling")
    implementation("androidx.compose.ui:ui-tooling-preview")
}
