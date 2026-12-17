package com.so.svg599.musique

import java.io.File

/** Dossiers de l'application sous Windows (%APPDATA%\LecteurAudio, %LOCALAPPDATA%\LecteurAudio\cache). */
object AppPaths {
    val dataDir: File by lazy {
        val base = System.getenv("APPDATA")?.takeIf { it.isNotBlank() } ?: (System.getProperty("user.home") + File.separator + ".config")
        File(base, "LecteurAudio").also { it.mkdirs() }
    }
    val cacheDir: File by lazy {
        val base = System.getenv("LOCALAPPDATA")?.takeIf { it.isNotBlank() } ?: (System.getProperty("user.home") + File.separator + ".cache")
        File(base, "LecteurAudio/cache").also { it.mkdirs() }
    }
    val prefsDir: File by lazy { File(dataDir, "prefs").also { it.mkdirs() } }
    val logFile: File get() = File(dataDir, "lecteur.log")
    val musicDir: File get() {
        val home = System.getProperty("user.home")
        val candidates = listOf(File(home, "Music"), File(home, "Musique"), File(home))
        return candidates.firstOrNull { it.isDirectory } ?: File(home)
    }
    val downloadsDir: File get() = File(musicDir, "Downloads").also { it.mkdirs() }
}
