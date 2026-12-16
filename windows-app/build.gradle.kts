plugins {
    kotlin("jvm") version "2.1.20"
    id("org.jetbrains.compose") version "1.8.2"
    id("org.jetbrains.kotlin.plugin.compose") version "2.1.20"
}

group = "io.github.fourkings6114"
version = "0.2.7"

kotlin {
    jvmToolchain(17)
}

tasks.test {
    useJUnit()
}

dependencies {
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation("org.bytedeco:javacv:1.5.11")
    implementation("org.bytedeco:ffmpeg:7.1-1.5.11")
    runtimeOnly("org.bytedeco:ffmpeg:7.1-1.5.11:windows-x86_64")
    runtimeOnly("org.bytedeco:javacpp:1.5.11:windows-x86_64")
    testImplementation(kotlin("test-junit"))
}

compose.desktop {
    application {
        mainClass = "io.github.fourkings6114.windows.MainKt"

        // Keep the complete JVM dependency graph intact. JavaCV/FFmpeg relies on
        // runtime-loaded native bindings that ProGuard cannot resolve statically.
        buildTypes.release.proguard {
            isEnabled.set(false)
        }

        nativeDistributions {
            targetFormats(org.jetbrains.compose.desktop.application.dsl.TargetFormat.Exe)
            packageName = "4Kings TV"
            packageVersion = "0.2.7"
            description = "4Kings TV IPTV player for Windows"
            vendor = "4Kings"
            windows {
                menuGroup = "4Kings TV"
                upgradeUuid = "7d840217-88f3-4aad-8a5b-b29ff4ed0521"
                dirChooser = true
                perUserInstall = true
            }
        }
    }
}
