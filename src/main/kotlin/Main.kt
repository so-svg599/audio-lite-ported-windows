package com.so.svg599.musique

import android.widget.ToastHost
import androidx.activity.compose.BackDispatcher
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Tray
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import kotlinx.coroutines.delay
import javax.swing.JFileChooser
import javax.swing.SwingUtilities
import javax.swing.UIManager

/** Passerelle entre l'interface (Ui.kt) et le contrôleur pour les fonctions propres au bureau. */
object DesktopBridge {
    var pickMusicFolder: () -> Unit = {}
    var pickEqualizer: () -> Unit = {}
    var clearEqualizer: () -> Unit = {}
    var quit: () -> Unit = {}
    val equalizerExe = mutableStateOf<String?>(null)
    val musicFolders = mutableStateOf<List<String>>(emptyList())
}

object DesktopDialogs {
    fun pickExecutable(initial: String?): String? {
        var result: String? = null
        val task = Runnable {
            val chooser = JFileChooser(initial?.let { java.io.File(it).parentFile }).apply {
                fileSelectionMode = JFileChooser.FILES_ONLY
                dialogTitle = "Choisir l'égaliseur (.exe)"
                fileFilter = javax.swing.filechooser.FileNameExtensionFilter("Programmes (*.exe)", "exe")
            }
            if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) result = chooser.selectedFile.absolutePath
        }
        if (SwingUtilities.isEventDispatchThread()) task.run() else SwingUtilities.invokeAndWait(task)
        return result
    }

    fun pickFolder(initial: String?): String? {
        var result: String? = null
        val task = Runnable {
            val chooser = JFileChooser(initial).apply {
                fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
                dialogTitle = "Choisir le dossier de musique"
            }
            if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) result = chooser.selectedFile.absolutePath
        }
        if (SwingUtilities.isEventDispatchThread()) task.run() else SwingUtilities.invokeAndWait(task)
        return result
    }
}

fun main() {
    System.setProperty("jna.encoding", "UTF-8")
    runCatching { UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName()) }
    application {
        val app = remember { AppController().also { it.start() } }
        LaunchedEffect(Unit) {
            // Signale tout de suite si libmpv-2.dll est introuvable.
            app.controller?.ensureEngine()?.onFailure { EngineStatus.error.value = it.message }
        }
        var windowVisible by remember { mutableStateOf(true) }
        val quit = { app.shutdown(); exitApplication() }
        DesktopBridge.quit = quit
        val windowState = rememberWindowState(width = 520.dp, height = 900.dp)
        // Réduit + icône de notification activée : la fenêtre disparaît de la barre des tâches.
        LaunchedEffect(windowState.isMinimized, app.trayEnabled) {
            if (windowState.isMinimized && app.trayEnabled) { windowVisible = false; windowState.isMinimized = false }
        }
        if (app.trayEnabled) {
            Tray(
                icon = painterResource("icon.png"),
                tooltip = app.trayTooltip,
                onAction = { windowState.isMinimized = false; windowVisible = true },
                menu = {
                    Item("Ouvrir le lecteur", onClick = { windowState.isMinimized = false; windowVisible = true })
                    Item(if (app.trayIsPlaying) "Pause" else "Lecture", onClick = { app.controller?.run { if (isPlaying) pause() else play() } })
                    Item("Suivant", onClick = { app.controller?.seekToNext() })
                    Item("Précédent", onClick = { app.controller?.seekToPrevious() })
                    Separator()
                    Item("Quitter", onClick = { quit() })
                },
            )
        }
        Window(
            visible = windowVisible,
            // La croix réduit la fenêtre (zone de notification si activée, sinon barre des tâches). Quitter : Ctrl+Q, menu de l'icône ou Paramètres.
            onCloseRequest = { if (app.trayEnabled) windowVisible = false else windowState.isMinimized = true },
            title = "Lecteur Audio",
            icon = painterResource("icon.png"),
            state = windowState,
            onKeyEvent = { e ->
                if (e.type != KeyEventType.KeyDown) return@Window false
                val player = app.controller
                when (e.key) {
                    Key.Q -> if (e.isCtrlPressed) { quit(); true } else false
                    Key.Escape -> BackDispatcher.dispatch()
                    Key.Spacebar, Key.MediaPlayPause -> { player?.run { if (isPlaying) pause() else play() }; true }
                    Key.MediaNext -> { player?.seekToNext(); true }
                    Key.MediaPrevious -> { player?.seekToPrevious(); true }
                    Key.DirectionRight -> if (e.isCtrlPressed) { player?.run { seekTo(currentPosition + 10_000L) }; true } else false
                    Key.DirectionLeft -> if (e.isCtrlPressed) { player?.run { seekTo(currentPosition - 10_000L) }; true } else false
                    else -> false
                }
            },
        ) {
            Box(Modifier.fillMaxSize().background(Color(0xFF121212)), contentAlignment = Alignment.TopStart) {
                // L'interface occupe toute la fenêtre (fenêtré comme plein écran).
                Box(Modifier.fillMaxSize()) { app.Content() }
                ToastOverlay()
                EngineBanner()
            }
        }
    }
}

@Composable
private fun BoxScope.ToastOverlay() {
    val msg = ToastHost.current.value
    LaunchedEffect(msg?.id) {
        if (msg != null) { delay(msg.durationMs); if (ToastHost.current.value?.id == msg.id) ToastHost.current.value = null }
    }
    if (msg != null) Surface(
        color = Color(0xFF333333), shape = RoundedCornerShape(24.dp),
        modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 96.dp, start = 16.dp, end = 16.dp),
    ) { Text(msg.text, color = Color.White, fontSize = 14.sp, modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp)) }
}

@Composable
private fun BoxScope.EngineBanner() {
    val err = EngineStatus.error.value ?: return
    Surface(color = Color(0xFF7A1F1F), modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth()) {
        Text("Moteur audio indisponible : $err", color = Color.White, fontSize = 12.sp, modifier = Modifier.padding(10.dp))
    }
}
