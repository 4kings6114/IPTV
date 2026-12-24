import java.io.File

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

fun computeSemVerCode(version: String): Int {
    val core = version.trim().removePrefix("v").removePrefix("V").substringBefore('-')
    val parts = core.split('.').map { it.toIntOrNull() ?: 0 }
    val major = parts.getOrElse(0) { 0 }.coerceIn(0, 9999)
    val minor = parts.getOrElse(1) { 0 }.coerceIn(0, 99)
    val patch = parts.getOrElse(2) { 0 }.coerceIn(0, 99)
    return (major * 10_000 + minor * 100 + patch).coerceAtLeast(1)
}

val appVersionName = (project.findProperty("appVersionName") as String?)?.takeIf { it.isNotBlank() } ?: "0.6.3"
val appVersionCode = (project.findProperty("appVersionCode") as String?)?.toIntOrNull() ?: computeSemVerCode(appVersionName)
val optionalLibVlcAar = file("libs/libvlc-all.aar")
// Official VideoLAN Maven artifact used when no local AAR is supplied, so the automatic
// Media3 -> LibVLC engine fallback works out of the box. Pin/override with -PlibVlcVersion=x.y.z
// or disable the bundled engine entirely with -PlibVlcEnabled=false.
val libVlcMavenVersion = (project.findProperty("libVlcVersion") as String?)?.takeIf { it.isNotBlank() } ?: "3.7.8"
val libVlcMavenEnabled = project.findProperty("libVlcEnabled")?.toString()?.toBoolean() ?: true

val keystorePath = System.getenv("ANDROID_KEYSTORE_PATH")?.takeIf { it.isNotBlank() }
val keystorePassword = System.getenv("ANDROID_KEYSTORE_PASSWORD")?.takeIf { it.isNotBlank() }
val keyAliasEnv = System.getenv("ANDROID_KEY_ALIAS")?.takeIf { it.isNotBlank() }
val keyPasswordEnv = System.getenv("ANDROID_KEY_PASSWORD")?.takeIf { it.isNotBlank() }
val hasReleaseSigning = keystorePath != null &&
    File(keystorePath).isFile &&
    keystorePassword != null &&
    keyAliasEnv != null &&
    keyPasswordEnv != null

android {
    namespace = "io.github.fourkings6114.iptv"
    compileSdk = 37
    compileSdkMinor = 2

    defaultConfig {
        applicationId = "io.github.fourkings6114.iptv"
        minSdk = 24
        targetSdk = 36
        versionCode = appVersionCode
        versionName = appVersionName

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables.useSupportLibrary = true

        buildConfigField("String", "PAGES_BASE_URL", "\"https://4kings6114.github.io/IPTV/\"")
        buildConfigField("String", "RAW_BASE_URL", "\"https://raw.githubusercontent.com/4kings6114/IPTV/main/\"")
        buildConfigField("String", "GITHUB_REPO", "\"4kings6114/IPTV\"")
        buildConfigField("boolean", "FFMPEG_AUDIO_ENABLED", "true")
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = File(keystorePath!!)
                storePassword = keystorePassword
                keyAlias = keyAliasEnv
                keyPassword = keyPasswordEnv
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
            isMinifyEnabled = false
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    flavorDimensions += "distribution"
    productFlavors {
        create("standard") {
            dimension = "distribution"
            isDefault = true
            buildConfigField("boolean", "IS_FOSS", "false")
            buildConfigField("String", "FLAVOR_NAME", "\"standard\"")
            proguardFile("src/standard/proguard-rules.pro")
        }
        create("foss") {
            dimension = "distribution"
            buildConfigField("boolean", "IS_FOSS", "true")
            buildConfigField("String", "FLAVOR_NAME", "\"foss\"")
        }
    }

    // Produce compact per-ABI APKs plus a single universal APK for effortless sideloading.
    splits {
        abi {
            isEnable = project.findProperty("enableAbiSplits")?.toString()?.toBoolean() ?: false
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64")
            isUniversalApk = true
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += setOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "/META-INF/DEPENDENCIES",
                "/META-INF/NOTICE*",
                "/META-INF/LICENSE*"
            )
        }
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
        checkDependencies = false
        htmlReport = true
        sarifReport = true
        textReport = true
        xmlReport = false
    }
}

val media3Version = "1.9.0"

dependencies {
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")

    // Jetpack Compose + Material 3
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.animation:animation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")

    // Media3 ExoPlayer + Jellyfin FFmpeg software audio decoder (AC3/EAC3/DTS/TrueHD/MP2/FLAC/etc.)
    implementation("androidx.media3:media3-exoplayer:$media3Version")
    implementation("androidx.media3:media3-exoplayer-hls:$media3Version")
    implementation("androidx.media3:media3-exoplayer-dash:$media3Version")
    implementation("androidx.media3:media3-exoplayer-rtsp:$media3Version")
    implementation("androidx.media3:media3-exoplayer-smoothstreaming:$media3Version")
    implementation("androidx.media3:media3-datasource-okhttp:$media3Version")
    implementation("androidx.media3:media3-ui:$media3Version")
    implementation("androidx.media3:media3-common:$media3Version")
    implementation("org.jellyfin.media3:media3-ffmpeg-decoder:1.9.0+1")

    // VideoLAN LibVLC playback engine (3.x API, reflection-driven adapter in LibVlcPlayerActivity).
    // A manually supplied local AAR at android/app/libs/libvlc-all.aar takes precedence; otherwise
    // the official Maven Central artifact is used so automatic engine fallback works by default.
    if (optionalLibVlcAar.isFile) {
        implementation(files(optionalLibVlcAar))
    } else if (libVlcMavenEnabled) {
        implementation("org.videolan.android:libvlc-all:$libVlcMavenVersion")
    }

    // Networking, image loading (PNG/JPEG/WebP + SVG + GIF channel logos), background periodic sync
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("io.coil-kt:coil-svg:2.7.0")
    implementation("io.coil-kt:coil-gif:2.7.0")
    implementation("androidx.work:work-runtime-ktx:2.12.0")

    // Google Cast / Chromecast + AndroidX MediaRouter (standard flavor only; excluded from pure GPL-3.0 foss flavor)
    "standardImplementation"("androidx.mediarouter:mediarouter:1.9.0")
    "standardImplementation"("com.google.android.gms:play-services-cast-framework:23.0.0")

    // Media3 MediaSession (lockscreen, Bluetooth headset, smartwatch & notification controls)
    implementation("androidx.media3:media3-session:$media3Version")

    // Unit tests (JVM)
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    testImplementation("net.sf.kxml:kxml2:2.3.0")

    androidTestImplementation(platform("androidx.compose:compose-bom:2026.12.00"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    debugImplementation("androidx.compose.ui:ui-tooling")
}
