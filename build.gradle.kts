import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    kotlin("jvm") version "2.3.0"
    kotlin("plugin.compose") version "2.3.0"
    kotlin("plugin.serialization") version "2.3.0"
    id("org.jetbrains.compose") version "1.7.3"
}

group = "com.soratoon"
version = "1.0.10"

kotlin {
    jvmToolchain(21)
}

dependencies {
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation(compose.materialIconsExtended)

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")

    // Networking, HTML parsing & JSON
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.squareup.okhttp3:okhttp-dnsoverhttps:4.12.0")
    implementation("org.jsoup:jsoup:1.18.3")
    implementation("com.google.code.gson:gson:2.11.0")
    implementation("com.fasterxml.jackson.module:jackson-module-kotlin:2.18.2")

    // CloudStream core library (exclude Android-only deps)
    implementation("com.github.recloudstream.cloudstream:library:4.7.0") {
        exclude(group = "androidx.appcompat")
        exclude(group = "androidx.core")
        exclude(group = "androidx.preference")
        exclude(group = "com.google.android.material")
        exclude(group = "com.github.recloudstream")
    }
    implementation("com.github.Blatzar:NiceHttp:0.4.13")

    // Embedded VLC player for Windows (MP4, MKV, HLS, DASH, subtitles, 2x speed)
    implementation("uk.co.caprica:vlcj:4.8.3")

    // Local dex2jar libraries for runtime .cs3 -> .jar conversion
    implementation(fileTree("libs") { include("*.jar") })
}

compose.desktop {
    application {
        mainClass = "com.soratoon.desktop.MainKt"

        nativeDistributions {
            targetFormats(TargetFormat.Exe, TargetFormat.Msi)
            packageName = "SORATOON"
            packageVersion = "1.0.10"
            description = "SORATOON Desktop - Anime, Movies & Series Player"
            vendor = "Shashank"
            includeAllModules = true

            windows {
                iconFile.set(project.file("src/main/resources/soratoon.ico"))
                menuGroup = "SORATOON"
                shortcut = true
                dirChooser = true
                perUserInstall = true
                upgradeUuid = "e2f8a1c4-7c90-4a99-9d3e-1234567890ab"
            }
        }
    }
}
