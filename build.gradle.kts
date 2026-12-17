import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    kotlin("jvm") version "2.0.21"
    id("org.jetbrains.compose") version "1.7.1"
    id("org.jetbrains.kotlin.plugin.compose") version "2.0.21"
}

group = "com.so.svg599.musique"
version = "1.4.8"

kotlin { jvmToolchain(17) }

dependencies {
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation(compose.materialIconsExtended)
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.9.0")

    // Mêmes bibliothèques que la version Android (la logique réseau est reprise telle quelle).
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.hierynomus:smbj:0.13.0")
    implementation("commons-net:commons-net:3.11.1")
    implementation("com.github.TeamNewPipe:NewPipeExtractor:v0.27.1")
    implementation("org.json:json:20240303")
    implementation("net.sf.kxml:kxml2:2.3.0")   // XmlPullParser (intégré à Android)

    // Remplacent les API Android : lecteur (libmpv via JNA), tags audio, chiffrement DPAPI.
    implementation("net.java.dev.jna:jna:5.14.0")
    implementation("net.java.dev.jna:jna-platform:5.14.0")
    implementation("net.jthink:jaudiotagger:3.0.1")
}

compose.desktop {
    application {
        mainClass = "com.so.svg599.musique.MainKt"
        jvmArgs += listOf("-Xmx1g", "-Dfile.encoding=UTF-8", "-Djna.encoding=UTF-8")

        nativeDistributions {
            targetFormats(TargetFormat.Exe, TargetFormat.Msi)
            packageName = "LecteurAudio"
            packageVersion = "1.4.8"
            description = "Lecteur audio (YouTube Music, SoundCloud, pCloud, SMB, FTP, local)"
            vendor = "so-svg599"
            includeAllModules = true
            // libmpv-2.dll est placé dans resources/windows par le workflow GitHub Actions.
            appResourcesRootDir.set(layout.projectDirectory.dir("resources"))
            windows {
                iconFile.set(project.file("icon.ico"))
                menuGroup = "Lecteur Audio"
                shortcut = true
                dirChooser = true
                perUserInstall = true
                upgradeUuid = "8f2b3a1e-5c4d-4e7a-9b61-2d0f7a6c9e13"
            }
        }
    }
}
