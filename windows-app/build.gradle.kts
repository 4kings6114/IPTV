plugins {
    kotlin("jvm") version "2.1.20"
    id("org.jetbrains.compose") version "1.8.2"
    id("org.jetbrains.kotlin.plugin.compose") version "2.1.20"
}

group = "io.github.fourkings6114"
version = "0.2.1"

kotlin {
    jvmToolchain(17)
}

tasks.test {
    useJUnit()
}

dependencies {
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation("uk.co.caprica:vlcj:4.8.3")
    testImplementation(kotlin("test-junit"))
}

compose.desktop {
    application {
        mainClass = "io.github.fourkings6114.windows.MainKt"

        nativeDistributions {
            targetFormats(org.jetbrains.compose.desktop.application.dsl.TargetFormat.Exe)
            packageName = "4Kings TV"
            packageVersion = "0.2.1"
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
