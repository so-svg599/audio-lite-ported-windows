package com.so.svg599.musique

import android.content.Context
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

/**
 * Lecteur de bureau : remplace ExoPlayer + MediaController + PlaybackService de la version Android.
 * Le décodage est assuré par libmpv ; la file d'attente, les reprises sur erreur, le préchargement des URL,
 * le saut des passages hors-sujet (SponsorBlock) et la vitesse/hauteur reprennent la logique de PlaybackService.
 * Toutes les méthodes publiques doivent être appelées depuis le thread principal (Swing/Compose).
 */
class DesktopPlayer(private val context: Context) : Player {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val resolver = Executors.newFixedThreadPool(3) { r -> Thread(r, "player-resolver").apply { isDaemon = true } }
    private val listeners = CopyOnWriteArrayList<Player.Listener>()
    private val queue = ArrayList<MediaItem>()
    private val settings get() = context.getSharedPreferences("player_settings", Context.MODE_PRIVATE)

    private var mpv: MpvHandle? = null
    @Volatile private var closed = false
    private var loadToken = 0
    private var wantPlay = false
    private var ended = false
    @Volatile private var loaded = false
    @Volatile private var pausedFlag = true
    @Volatile private var coreIdle = true
    @Volatile private var posMs = 0L
    @Volatile private var durMs = 0L
    private var pendingSeekMs = 0L
    private var speed = 1f
    private var pitch = 1f
    private var lastPlayingNotified = false

    // Reprises sur erreur (reprise de PlaybackService)
    private var failedQueueKey: List<String> = emptyList()
    private val failedIndices = mutableSetOf<Int>()
    private val retriedItems = mutableSetOf<String>()
    private val failedLowQualityItags = ConcurrentHashMap<String, MutableSet<Int>>()
    private val activeItags = ConcurrentHashMap<String, Int>()

    var currentMediaItemIndex: Int = -1
        private set
    val currentMediaItem: MediaItem? get() = queue.getOrNull(currentMediaItemIndex)
    val mediaItemCount: Int get() = queue.size
    fun getMediaItemAt(index: Int): MediaItem = queue[index]

    val isPlaying: Boolean get() = loaded && !pausedFlag && !coreIdle && !ended
    val currentPosition: Long get() = posMs
    val duration: Long get() {
        if (durMs > 0) return durMs
        val extra = currentMediaItem?.mediaMetadata?.extras?.getLong("youtube_duration_seconds", 0L) ?: 0L
        return if (extra > 0) extra * 1000L else 0L
    }

    // ------------------------------------------------------------------ cycle de vie
    init {
        scope.launch { silenceLoop() }
    }

    private fun engine(): MpvHandle {
        mpv?.let { return it }
        val h = MpvHandle(video = false)
        mpv = h
        Thread({ eventLoop(h) }, "mpv-events").apply { isDaemon = true; start() }
        applyPlaybackParameters(h)
        return h
    }

    /** Vérifie tôt que libmpv est présent (affiche une erreur claire sinon). */
    fun ensureEngine(): Result<Unit> = runCatching { engine(); Unit }

    fun release() {
        closed = true
        runCatching { mpv?.command("quit") }
        runCatching { mpv?.destroy() }
        mpv = null
        resolver.shutdownNow()
        scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
    }

    fun addListener(l: Player.Listener) { listeners.add(l) }
    fun removeListener(l: Player.Listener) { listeners.remove(l) }
    private fun notifyEvents() { listeners.forEach { runCatching { it.onEvents(this, Player.Events()) } } }

    // ------------------------------------------------------------------ file d'attente
    fun setMediaItem(item: MediaItem) = setMediaItems(listOf(item), 0, 0L)

    fun setMediaItems(items: List<MediaItem>, startIndex: Int, startPositionMs: Long) {
        queue.clear(); queue.addAll(items)
        resetFailureState()
        ended = false
        if (queue.isEmpty()) { stopInternal(); currentMediaItemIndex = -1; notifyEvents(); return }
        startItem(startIndex.coerceIn(0, queue.size - 1), startPositionMs, Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED)
    }

    fun addMediaItems(index: Int, items: List<MediaItem>) {
        val at = index.coerceIn(0, queue.size)
        queue.addAll(at, items)
        if (currentMediaItemIndex >= at && currentMediaItemIndex >= 0) currentMediaItemIndex += items.size
        resetFailureState()
        notifyEvents()
    }

    fun addMediaItems(items: List<MediaItem>) = addMediaItems(queue.size, items)

    fun clearMediaItems() {
        queue.clear(); currentMediaItemIndex = -1
        stopInternal(); resetFailureState(); notifyEvents()
    }

    fun prepare() { /* le chargement démarre dès setMediaItems / seekTo */ }

    // ------------------------------------------------------------------ transport
    fun play() {
        wantPlay = true
        if (ended && currentMediaItemIndex in queue.indices) {
            ended = false
            startItem(currentMediaItemIndex, 0L, Player.MEDIA_ITEM_TRANSITION_REASON_SEEK)
            return
        }
        if (loaded) mpv?.setProperty("pause", "no")
        pausedFlag = !loaded
        notifyEvents()
    }

    fun pause() {
        wantPlay = false
        if (loaded) mpv?.setProperty("pause", "yes")
        pausedFlag = true
        notifyEvents()
    }

    fun stop() { stopInternal(); notifyEvents() }

    private fun stopInternal() {
        loadToken++
        loaded = false; pausedFlag = true; posMs = 0L; durMs = 0L
        runCatching { mpv?.command("stop") }
    }

    fun seekTo(positionMs: Long) {
        val target = positionMs.coerceAtLeast(0L)
        posMs = target
        if (loaded) mpv?.command("seek", (target / 1000.0).toString(), "absolute") else pendingSeekMs = target
        notifyEvents()
    }

    fun seekTo(index: Int, positionMs: Long) {
        if (index !in queue.indices) return
        ended = false
        startItem(index, positionMs, Player.MEDIA_ITEM_TRANSITION_REASON_SEEK)
    }

    fun seekToNext() {
        if (currentMediaItemIndex + 1 in queue.indices) seekTo(currentMediaItemIndex + 1, 0L)
    }

    fun seekToPrevious() {
        if (posMs > 3000L || currentMediaItemIndex <= 0) seekTo(0L) else seekTo(currentMediaItemIndex - 1, 0L)
    }

    fun setPlaybackParameters(p: PlaybackParameters) {
        speed = p.speed.coerceIn(0.25f, 4f); pitch = p.pitch.coerceIn(0.25f, 4f)
        mpv?.let { applyPlaybackParameters(it) }
    }

    private fun applyPlaybackParameters(h: MpvHandle) {
        h.setProperty("speed", speed.toString())
        // Hauteur indépendante de la vitesse : filtre rubberband (présent dans les builds mpv Windows courants).
        h.setProperty("af", if (kotlin.math.abs(pitch - 1f) > 0.001f) "rubberband=pitch-scale=$pitch" else "")
    }

    // ------------------------------------------------------------------ chargement d'un titre
    private fun resetFailureState() {
        failedQueueKey = emptyList(); failedIndices.clear(); retriedItems.clear()
        failedLowQualityItags.clear(); activeItags.clear()
    }

    private fun startItem(index: Int, positionMs: Long, reason: Int, forced: Pair<String, String>? = null, preferHls: Boolean = false, excluded: Set<Int> = emptySet()) {
        if (index !in queue.indices) return
        val item = queue[index]
        val changed = index != currentMediaItemIndex || reason == Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED
        val token = ++loadToken
        currentMediaItemIndex = index
        loaded = false; pausedFlag = true; posMs = positionMs; durMs = 0L; pendingSeekMs = positionMs
        if (changed) onTransition(item, reason)
        notifyEvents()
        val handle = try { engine() } catch (t: Throwable) { reportFatal(t); return }
        resolver.execute {
            val mrl = try {
                forced?.takeIf { it.first == item.mediaId }?.second ?: resolveMrl(item, preferHls, excluded)
            } catch (t: Throwable) {
                scope.launch { if (token == loadToken) onFailure(index, item, t) }
                return@execute
            }
            scope.launch {
                if (token != loadToken || closed) return@launch
                handle.setProperty("pause", "yes")
                val rc = handle.command("loadfile", mrl, "replace")
                if (rc < 0) { onFailure(index, item, IOException("loadfile : " + handle.errorString(rc))); return@launch }
                currentExcludedItag = Regex("[?&]itag=(\\d+)").find(mrl)?.groupValues?.get(1)?.toIntOrNull()
                if (wantPlay) handle.setProperty("pause", "no")
            }
        }
    }

    private var currentExcludedItag: Int? = null

    /** Transforme l'élément en adresse lisible par mpv (même rôle que StreamResolver / RemotePlayback). */
    private fun resolveMrl(item: MediaItem, preferHls: Boolean, excluded: Set<Int>): String {
        val uri = item.localConfiguration?.uri ?: throw IOException("Aucune source pour ce titre")
        val scheme = uri.scheme?.lowercase()
        return when {
            StreamSources.isStreamPage(uri) -> wrapNetworkUrl(StreamSources.resolveAudioUrl(uri.toString(), preferHls, excluded))
            scheme == "file" -> File(java.net.URI(uri.toString())).absolutePath
            scheme == "smbstream" || scheme == "ftpstream" -> LocalStreamServer.remoteUrl(uri)
            scheme == "http" || scheme == "https" -> {
                val davHost = runCatching { java.net.URI(WebDavAuth.baseUrl).host }.getOrNull()
                val host = uri.host.orEmpty()
                if (WebDavAuth.isConfigured() && davHost != null && host.isNotEmpty() && site(host) == site(davHost))
                    LocalStreamServer.httpUrl(uri.toString(), chunked = false)
                else wrapNetworkUrl(uri.toString())
            }
            else -> uri.toString()
        }
    }

    private fun site(host: String): String = host.lowercase().split('.').takeLast(2).joinToString(".")

    private fun wrapNetworkUrl(url: String): String {
        val host = runCatching { java.net.URI(url).host.orEmpty().lowercase() }.getOrDefault("")
        return if (host.endsWith("googlevideo.com") && !url.contains(".m3u8", true)) LocalStreamServer.httpUrl(url, chunked = true) else url
    }

    private fun onTransition(item: MediaItem, reason: Int) {
        val currentPage = item.mediaId.takeIf { it.startsWith(StreamSources.ID_PREFIX) }?.removePrefix(StreamSources.ID_PREFIX)
        StreamSources.cancelPendingResolutionsExcept(currentPage)
        failedLowQualityItags.clear(); activeItags.clear()
        if (item.mediaId.startsWith(StreamSources.ID_PREFIX) && item.mediaId.contains("soundcloud.com", true))
            resolver.execute { runCatching { SoundCloudClient.recordPlayed(item) } }
        // Prépare les quatre prochains liens (résolution d'URL seulement) pendant que le titre courant joue.
        StreamSources.preResolveAudioUrls(
            (currentMediaItemIndex + 1 until minOf(queue.size, currentMediaItemIndex + StreamSources.PREFETCH_TRACK_COUNT + 1))
                .mapNotNull { queue[it].mediaId.takeIf { id -> id.startsWith(StreamSources.ID_PREFIX) }?.removePrefix(StreamSources.ID_PREFIX) }
        )
        listeners.forEach { runCatching { it.onMediaItemTransition(item, reason) } }
        silenceSegmentsSkipped.clear()
    }

    // ------------------------------------------------------------------ événements mpv
    private fun eventLoop(h: MpvHandle) {
        var lastPoll = 0L
        while (!closed) {
            val ev = h.waitEvent(0.2)
            when (ev.id) {
                MpvEvent.SHUTDOWN -> return
                MpvEvent.FILE_LOADED -> scope.launch { onFileLoaded(h) }
                MpvEvent.END_FILE -> {
                    val reason = ev.endReason
                    val err = ev.endError
                    scope.launch { onEndFile(h, reason, err) }
                }
            }
            val now = System.currentTimeMillis()
            if (now - lastPoll >= 250L) { lastPoll = now; poll(h) }
        }
    }

    private fun poll(h: MpvHandle) {
        if (!loaded) return
        h.getDouble("time-pos")?.let { posMs = (it * 1000).toLong().coerceAtLeast(0L) }
        var durationChanged = false
        h.getDouble("duration")?.let { if (it > 0) { val d = (it * 1000).toLong(); if (kotlin.math.abs(d - durMs) > 500) { durMs = d; durationChanged = true } } }
        if (durationChanged) scope.launch { notifyEvents() }
        val p = h.getFlag("pause") ?: pausedFlag
        val idle = h.getFlag("core-idle") ?: coreIdle
        if (p != pausedFlag || idle != coreIdle) { pausedFlag = p; coreIdle = idle }
        val playing = isPlaying
        if (playing != lastPlayingNotified) {
            lastPlayingNotified = playing
            scope.launch { listeners.forEach { l -> runCatching { l.onIsPlayingChanged(playing) } }; notifyEvents() }
        }
    }

    private fun onFileLoaded(h: MpvHandle) {
        loaded = true
        coreIdle = false
        pausedFlag = !wantPlay
        applyPlaybackParameters(h)
        if (pendingSeekMs > 1000L) h.command("seek", (pendingSeekMs / 1000.0).toString(), "absolute")
        pendingSeekMs = 0L
        notifyEvents()
    }

    private fun onEndFile(h: MpvHandle, reason: Int, error: Int) {
        when (reason) {
            MpvEvent.END_REASON_EOF -> {
                loaded = false
                val next = currentMediaItemIndex + 1
                if (next in queue.indices) startItem(next, 0L, Player.MEDIA_ITEM_TRANSITION_REASON_AUTO)
                else { ended = true; pausedFlag = true; posMs = 0L; notifyEvents() }
            }
            MpvEvent.END_REASON_ERROR -> {
                loaded = false
                val index = currentMediaItemIndex
                val item = currentMediaItem ?: return
                onFailure(index, item, IOException("Lecture impossible : " + h.errorString(error)))
            }
            else -> Unit // STOP / QUIT / REDIRECT : changement de titre voulu par l'appli
        }
    }

    // ------------------------------------------------------------------ erreurs (reprise de PlaybackService.onPlayerError)
    private fun onFailure(index: Int, item: MediaItem, error: Throwable) {
        val detail = generateSequence(error) { it.cause }.take(5).joinToString(" ← ") { "${it.javaClass.simpleName}: ${it.message}" }
        runCatching { settings.edit().putString("last_error", detail.take(500)).apply() }
        android.util.Log.e("LecteurAudio", "Erreur de lecture : $detail", error)
        listeners.forEach { runCatching { it.onPlayerError(PlaybackException(error.message, error)) } }
        val pageUrl = item.mediaId.takeIf { it.startsWith(StreamSources.ID_PREFIX) }?.removePrefix(StreamSources.ID_PREFIX)
        val host = pageUrl?.let { Uri.parse(it).host?.lowercase() }
        val isSoundCloud = host?.endsWith("soundcloud.com") == true
        val isYouTube = host != null && (host == "youtu.be" || host.endsWith("youtube.com"))
        val retryKey = "$index:${item.mediaId}"
        val retryPos = posMs
        // YouTube en qualité basse : on exclut l'itag fautif et on en essaie jusqu'à trois autres.
        val failedItag = StreamSources.cachedAudioItag(pageUrl.orEmpty()) ?: currentExcludedItag
        if (isYouTube && pageUrl != null && StreamSources.audioQualityBitrate() <= 50 && failedItag != null) {
            val attempted = failedLowQualityItags.computeIfAbsent(retryKey) { ConcurrentHashMap.newKeySet<Int>() }
            attempted.add(failedItag)
            if (attempted.size <= 3) {
                StreamSources.invalidate(pageUrl)
                startItem(index, retryPos, Player.MEDIA_ITEM_TRANSITION_REASON_SEEK, excluded = attempted.toSet())
                return
            }
            failedLowQualityItags.remove(retryKey)
            advanceAfterError(index)
            return
        }
        if (pageUrl != null && (isSoundCloud || isYouTube) && retriedItems.add(retryKey)) {
            StreamSources.invalidate(pageUrl)
            startItem(index, retryPos, Player.MEDIA_ITEM_TRANSITION_REASON_SEEK, preferHls = isSoundCloud)
            return
        }
        advanceAfterError(index)
    }

    /** Saute une piste en erreur sans boucler ni revenir au début de la file. */
    private fun advanceAfterError(failedIndex: Int) {
        val count = queue.size
        if (count <= 0 || failedIndex !in 0 until count) { stopInternal(); notifyEvents(); return }
        val key = queue.map { it.mediaId }
        if (key != failedQueueKey) { failedQueueKey = key; failedIndices.clear() }
        failedIndices.add(failedIndex)
        val next = (failedIndex + 1 until count).firstOrNull { it !in failedIndices }
        if (next == null || failedIndices.size >= count) {
            stopInternal()
            val detail = settings.getString("last_error", null)
            val msg = if (detail.isNullOrBlank()) "Lecture impossible : flux inaccessible ou format non pris en charge." else "Lecture impossible : ${detail.take(120)}"
            android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_LONG).show()
            notifyEvents()
            return
        }
        android.widget.Toast.makeText(context, "Titre indisponible, passage au suivant", android.widget.Toast.LENGTH_SHORT).show()
        startItem(next, 0L, Player.MEDIA_ITEM_TRANSITION_REASON_AUTO)
    }

    private fun reportFatal(t: Throwable) {
        val msg = t.message ?: t.javaClass.simpleName
        android.util.Log.e("LecteurAudio", "Moteur audio indisponible : $msg", t)
        android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_LONG).show()
        EngineStatus.error.value = msg
    }

    // ------------------------------------------------------------------ « Ignorer les moments de silence » (SponsorBlock music_offtopic)
    private val silenceSegments = ConcurrentHashMap<String, List<Pair<Long, Long>>>()
    private val silenceSegmentsSkipped = mutableSetOf<String>()
    private val silenceRequested = mutableSetOf<String>()

    private suspend fun silenceLoop() {
        while (true) {
            delay(350)
            try {
                if (!settings.getBoolean("skip_silence", false) || !isPlaying) continue
                val item = currentMediaItem ?: continue
                val page = item.mediaId.takeIf { it.startsWith(StreamSources.ID_PREFIX) }?.removePrefix(StreamSources.ID_PREFIX) ?: continue
                val uri = Uri.parse(page)
                val host = uri.host?.lowercase().orEmpty()
                if (!(host == "youtu.be" || host == "youtube.com" || host.endsWith(".youtube.com"))) continue
                val videoId = youtubeVideoId(uri) ?: continue
                val segments = silenceSegments[videoId]
                if (segments == null) {
                    if (silenceRequested.add(videoId)) resolver.execute { silenceSegments[videoId] = fetchMusicOfftopicSegments(videoId) }
                    continue
                }
                val position = posMs
                val seg = segments.firstOrNull { (s, e) -> position >= s && position < e && "$videoId:$s:$e" !in silenceSegmentsSkipped } ?: continue
                silenceSegmentsSkipped += "$videoId:${seg.first}:${seg.second}"
                seekTo(seg.second)
            } catch (_: Throwable) { }
        }
    }

    private fun youtubeVideoId(uri: Uri): String? {
        val id = if (uri.host.equals("youtu.be", true)) uri.pathSegments.lastOrNull()
        else uri.getQueryParameter("v") ?: uri.pathSegments.lastOrNull()?.takeIf { uri.path?.startsWith("/shorts/") == true || uri.path?.startsWith("/live/") == true }
        return id?.takeIf { it.matches(Regex("[A-Za-z0-9_-]{6,20}")) }
    }

    private fun fetchMusicOfftopicSegments(videoId: String): List<Pair<Long, Long>> = runCatching {
        val url = URL("https://sponsor.ajay.app/api/skipSegments?videoID=$videoId&categories=%5B%22music_offtopic%22%5D")
        val c = (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = 5000; readTimeout = 5000; setRequestProperty("User-Agent", "LecteurAudio/1.4")
        }
        try {
            if (c.responseCode !in 200..299) return@runCatching emptyList()
            val body = c.inputStream.bufferedReader().use { it.readText() }
            if (body.isBlank()) return@runCatching emptyList()
            val out = mutableListOf<Pair<Long, Long>>()
            val entries = JSONArray(body)
            for (i in 0 until entries.length()) {
                val entry = entries.optJSONObject(i) ?: continue
                if (entry.optString("category") != "music_offtopic") continue
                val range = entry.optJSONArray("segment") ?: continue
                if (range.length() < 2) continue
                val s = (range.optDouble(0, -1.0) * 1000).toLong(); val e = (range.optDouble(1, -1.0) * 1000).toLong()
                if (s >= 0 && e > s) out += s to e
            }
            out.sortedBy { it.first }
        } finally { c.disconnect() }
    }.getOrDefault(emptyList())
}

/** Message d'erreur global si libmpv est introuvable (affiché par l'interface). */
object EngineStatus {
    val error = androidx.compose.runtime.mutableStateOf<String?>(null)
}
