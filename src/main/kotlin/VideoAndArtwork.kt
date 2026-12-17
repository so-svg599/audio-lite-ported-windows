package com.so.svg599.musique

import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Vidéo YouTube muette synchronisée avec l'audio : seconde instance mpv qui dessine dans une image Compose
 * (rendu logiciel). Pas de fenêtre native : les menus, les paroles et les boutons restent au-dessus de la vidéo.
 */
@Composable
internal fun YoutubeVideoArtwork(pageUrl: String, positionMs: Long, isPlaying: Boolean, aspect: String, quality: Int) {
    var candidates by remember(pageUrl, quality) { mutableStateOf<List<StreamSources.ResolvedVideo>>(emptyList()) }
    var candidateIndex by remember(pageUrl, quality) { mutableIntStateOf(0) }
    var videoError by remember(pageUrl, quality) { mutableStateOf<String?>(null) }
    var frame by remember { mutableStateOf<ImageBitmap?>(null) }
    var boxSize by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
    var handle by remember { mutableStateOf<MpvHandle?>(null) }
    var renderer by remember { mutableStateOf<MpvSoftwareRenderer?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            renderer?.close(); renderer = null
            handle?.destroy(); handle = null
        }
    }

    LaunchedEffect(pageUrl, quality) {
        videoError = null; candidates = emptyList(); candidateIndex = 0
        try {
            candidates = withContext(Dispatchers.IO) { StreamSources.resolveVideoCandidates(pageUrl, quality) }
        } catch (e: Exception) {
            val reason = (e.message ?: e.javaClass.simpleName).take(140)
            android.util.Log.e("LecteurAudioVideo", "Résolution vidéo YouTube impossible page=$pageUrl : $reason", e)
            videoError = reason
        }
    }
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            runCatching {
                val h = MpvHandle(video = true, softwareRender = true, extraOptions = mapOf("aid" to "no", "mute" to "yes"))
                val r = MpvSoftwareRenderer(h)
                h to r
            }.onSuccess { (h, r) -> handle = h; renderer = r }
                .onFailure { videoError = it.message?.take(140); android.util.Log.e("LecteurAudioVideo", "Moteur vidéo : ${it.message}", it) }
        }
    }
    LaunchedEffect(handle, candidates, candidateIndex) {
        val h = handle ?: return@LaunchedEffect
        val c = candidates.getOrNull(candidateIndex) ?: return@LaunchedEffect
        val host = runCatching { java.net.URI(c.videoUrl).host.orEmpty() }.getOrDefault("")
        val url = if (host.endsWith("googlevideo.com") && !c.hls && !c.dash) LocalStreamServer.httpUrl(c.videoUrl, chunked = true) else c.videoUrl
        h.command("loadfile", url, "replace")
        var waited = 0
        while (waited < 12000 && h.getDouble("time-pos") == null) { delay(250); waited += 250 }
        if (h.getDouble("time-pos") == null) {
            if (candidateIndex + 1 < candidates.size) candidateIndex += 1 else videoError = "Aucun flux vidéo lisible"
        }
    }
    LaunchedEffect(handle, aspect) { handle?.setProperty("panscan", if (aspect == "fill") "1.0" else "0.0") }
    LaunchedEffect(handle, pageUrl, positionMs, isPlaying, candidateIndex) {
        val h = handle ?: return@LaunchedEffect
        val cur = h.getDouble("time-pos") ?: return@LaunchedEffect
        if (kotlin.math.abs(cur * 1000 - positionMs) > 900L) h.command("seek", (positionMs.coerceAtLeast(0L) / 1000.0).toString(), "absolute")
        h.setProperty("pause", if (isPlaying) "no" else "yes")
    }
    // Boucle de rendu : ~30 images/s, largeur limitée à 960 px pour ménager le processeur.
    LaunchedEffect(renderer, boxSize) {
        val r = renderer ?: return@LaunchedEffect
        if (boxSize.width < 2 || boxSize.height < 2) return@LaunchedEffect
        val scale = minOf(1f, 960f / boxSize.width)
        val w = (boxSize.width * scale).toInt().coerceAtLeast(2) and 1.inv()
        val h = (boxSize.height * scale).toInt().coerceAtLeast(2) and 1.inv()
        var first = true
        while (true) {
            val bytes = withContext(Dispatchers.Default) { if (first || r.hasNewFrame()) r.render(w, h) else null }
            if (bytes != null) {
                first = false
                frame = withContext(Dispatchers.Default) {
                    runCatching {
                        val info = org.jetbrains.skia.ImageInfo(w, h, org.jetbrains.skia.ColorType.BGRA_8888, org.jetbrains.skia.ColorAlphaType.OPAQUE)
                        org.jetbrains.skia.Image.makeRaster(info, bytes, w * 4).toComposeImageBitmap()
                    }.getOrNull()
                } ?: frame
            }
            delay(33)
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black).onSizeChanged { boxSize = it }, contentAlignment = Alignment.Center) {
        val img = frame
        if (videoError != null) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(12.dp)) {
                Text("Vidéo YouTube indisponible", color = Color.White, fontSize = 13.sp)
                Text(videoError.orEmpty(), color = Color(0xFFFF8A80), fontSize = 11.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
        } else if (img != null) {
            Image(img, contentDescription = "Vidéo", modifier = Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
        }
    }
}

private val ArtBg = Color(0xFF534AB7)

@Composable
internal fun ArtworkImage(uri: Uri?, modifier: Modifier = Modifier, fallbackSize: androidx.compose.ui.unit.Dp = 24.dp, showArtwork: Boolean = true, fallbackUri: Uri? = null) {
    val bitmap by produceState<ImageBitmap?>(initialValue = null, uri, showArtwork, fallbackUri) {
        value = null
        if (showArtwork && (uri != null || fallbackUri != null)) {
            value = withContext(Dispatchers.IO) { ArtworkCache.load(uri, fallbackUri) }
        }
    }
    val bmp = bitmap
    if (showArtwork && bmp != null) {
        Image(bmp, contentDescription = "Pochette", modifier = modifier, contentScale = ContentScale.Crop)
    } else {
        Box(modifier.background(ArtBg), contentAlignment = Alignment.Center) {
            Icon(Icons.Default.MusicNote, null, tint = Color(0xFFCECBF6), modifier = Modifier.size(fallbackSize))
        }
    }
}

internal object ArtworkCache {
    private val cache = object : LinkedHashMap<String, ImageBitmap>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap>?) = size > 120
    }

    private fun decode(bytes: ByteArray?): ImageBitmap? {
        if (bytes == null || bytes.isEmpty() || bytes.size > 8 * 1024 * 1024) return null
        return runCatching { org.jetbrains.skia.Image.makeFromEncoded(bytes).toComposeImageBitmap() }.getOrNull()
    }

    fun load(uri: Uri?, fallback: Uri?): ImageBitmap? {
        val key = (uri?.toString() ?: "") + "|" + (fallback?.toString() ?: "")
        synchronized(cache) { cache[key]?.let { return it } }
        val fromUri = uri?.let { u -> runCatching {
            when (u.scheme?.lowercase()) {
                "http", "https" -> {
                    val c = (URL(u.toString()).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 6000; readTimeout = 6000; instanceFollowRedirects = true
                        setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64)")
                    }
                    try { c.connect(); decode(c.inputStream.use { it.readBytes() }) } finally { c.disconnect() }
                }
                "file" -> decode(File(java.net.URI(u.toString())).readBytes())
                else -> null
            }
        }.getOrNull() }
        val result = fromUri ?: fallback?.takeIf { it.scheme == "file" }?.let { f ->
            runCatching { decode(LocalLibrary.embeddedArtwork(File(java.net.URI(f.toString())))) }.getOrNull()
        }
        if (result != null) synchronized(cache) { cache[key] = result }
        return result
    }
}

/** Largeur utile de l'interface (fenêtre limitée à la colonne centrée de 640 dp). */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
internal fun contentWidthDp(): androidx.compose.ui.unit.Dp {
    val density = androidx.compose.ui.platform.LocalDensity.current
    val px = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.width
    val dp = with(density) { px.toDp() }
    return if (dp > 520.dp) 520.dp else dp
}
