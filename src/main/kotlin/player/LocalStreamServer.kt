package com.so.svg599.musique

import android.content.AppContext
import android.net.Uri
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URI
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Petit serveur HTTP local (127.0.0.1) qui reprend le rôle des DataSource Media3 de la version Android :
 *  - /http   : proxy avec requêtes Range de 4 Mio (équivalent de ChunkedRangeDataSource) pour les URL signées YouTube,
 *              avec en-tête Authorization envoyé uniquement au serveur WebDAV pCloud (comme RemotePlayback) ;
 *  - /remote : lecture à la demande (avec Range) d'un fichier SMB ou FTP (équivalent de RemoteServerDataSource).
 * mpv lit ensuite http://127.0.0.1:port/... comme n'importe quel flux.
 */
object LocalStreamServer {
    private const val CHUNK_BYTES = 4L * 1024 * 1024
    private const val UA = "Mozilla/5.0 (Windows NT 10.0; rv:128.0) Gecko/20100101 Firefox/128.0"

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .callTimeout(120, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .followRedirects(true)
        .build()

    private val server: HttpServer by lazy {
        HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
            executor = Executors.newCachedThreadPool { r -> Thread(r, "stream-proxy").apply { isDaemon = true } }
            createContext("/http") { ex -> guarded(ex) { serveHttp(it) } }
            createContext("/remote") { ex -> guarded(ex) { serveRemote(it) } }
            start()
        }
    }

    private fun base() = "http://127.0.0.1:${server.address.port}"

    fun httpUrl(url: String, chunked: Boolean): String =
        base() + "/http?chunked=${if (chunked) 1 else 0}&u=" + Uri.encode(url)

    fun remoteUrl(uri: Uri): String = base() + "/remote?u=" + Uri.encode(uri.toString())

    private fun site(host: String): String = host.lowercase().split('.').takeLast(2).joinToString(".")

    private fun guarded(ex: HttpExchange, block: (HttpExchange) -> Unit) {
        try {
            block(ex)
        } catch (e: IOException) {
            // le lecteur a fermé la connexion (changement de titre, seek)
        } catch (t: Throwable) {
            runCatching { ex.sendResponseHeaders(502, -1) }
            android.util.Log.e("LecteurAudio", "Proxy local : ${t.message}", t)
        } finally { runCatching { ex.close() } }
    }

    private fun queryParam(ex: HttpExchange, name: String): String? = Uri.parse("x://h/?" + ex.requestURI.rawQuery.orEmpty()).getQueryParameter(name)

    private fun parseRange(header: String?): Pair<Long, Long?>? {
        val m = Regex("bytes=(\\d*)-(\\d*)").matchEntire(header?.trim().orEmpty()) ?: return null
        val start = m.groupValues[1].toLongOrNull() ?: return null
        return start to m.groupValues[2].toLongOrNull()
    }

    // ------------------------------------------------------------------ /http
    private fun serveHttp(ex: HttpExchange) {
        val target = queryParam(ex, "u")
        if (target == null) { ex.sendResponseHeaders(400, -1); return }
        val chunked = queryParam(ex, "chunked") == "1"
        val range = parseRange(ex.requestHeaders.getFirst("Range"))
        val start = range?.first ?: 0L
        val requestedEnd = range?.second
        val isHead = ex.requestMethod.equals("HEAD", true)
        val httpUrl = URI(target)

        fun open(fromPos: Long, toPos: Long?): okhttp3.Response {
            val b = Request.Builder().url(target).header("User-Agent", UA)
            val auth = WebDavAuth.authorizationHeader()
            val davHost = runCatching { URI(WebDavAuth.baseUrl).host }.getOrNull()
            // Les identifiants pCloud ne partent que vers pCloud, jamais vers YouTube ou SoundCloud.
            if (auth != null && davHost != null && httpUrl.host != null && site(httpUrl.host) == site(davHost)) b.header("Authorization", auth)
            if (fromPos > 0 || toPos != null || chunked) b.header("Range", "bytes=" + fromPos + "-" + (toPos?.toString() ?: ""))
            return client.newCall(b.build()).execute()
        }

        if (!chunked) {
            // Simple relais (WebDAV, MP3 SoundCloud...) : on transmet la plage demandée telle quelle.
            open(start, requestedEnd).use { resp ->
                if (!resp.isSuccessful && resp.code != 206) { ex.sendResponseHeaders(resp.code, -1); return }
                val len = resp.body?.contentLength() ?: -1L
                resp.header("Content-Type")?.let { ex.responseHeaders.add("Content-Type", it) }
                ex.responseHeaders.add("Accept-Ranges", "bytes")
                resp.header("Content-Range")?.let { ex.responseHeaders.add("Content-Range", it) }
                val code = if (resp.code == 206) 206 else 200
                if (isHead) { ex.responseHeaders.add("Content-Length", len.toString()); ex.sendResponseHeaders(code, -1); return }
                ex.sendResponseHeaders(code, if (len >= 0) len else 0)
                resp.body?.byteStream()?.use { input -> input.copyTo(ex.responseBody, 64 * 1024) }
            }
            return
        }

        // Mode « par morceaux de 4 Mio » : première requête pour connaître la taille totale.
        val firstEnd = (if (requestedEnd != null) minOf(requestedEnd, start + CHUNK_BYTES - 1) else start + CHUNK_BYTES - 1)
        var resp = open(start, firstEnd)
        try {
            if (resp.code == 416) { ex.sendResponseHeaders(416, -1); return }
            if (!resp.isSuccessful && resp.code != 206) { ex.sendResponseHeaders(resp.code, -1); return }
            val contentRange = resp.header("Content-Range")
            val total = contentRange?.substringAfter('/')?.toLongOrNull()
            resp.header("Content-Type")?.let { ex.responseHeaders.add("Content-Type", it) }
            ex.responseHeaders.add("Accept-Ranges", "bytes")
            if (resp.code == 200 || total == null) {
                // Le serveur ignore les plages : relais direct.
                val len = resp.body?.contentLength() ?: -1L
                if (isHead) { ex.sendResponseHeaders(200, -1); return }
                ex.sendResponseHeaders(200, if (len >= 0) len else 0)
                resp.body?.byteStream()?.use { it.copyTo(ex.responseBody, 64 * 1024) }
                return
            }
            val end = minOf(requestedEnd ?: (total - 1), total - 1)
            val length = end - start + 1
            ex.responseHeaders.add("Content-Range", "bytes $start-$end/$total")
            if (isHead) { ex.responseHeaders.add("Content-Length", length.toString()); ex.sendResponseHeaders(206, -1); return }
            ex.sendResponseHeaders(206, length)
            var position = start
            val out = ex.responseBody
            val buffer = ByteArray(64 * 1024)
            while (position <= end) {
                val input = resp.body?.byteStream() ?: throw IOException("Réponse vide")
                var chunkRead = 0L
                while (true) {
                    val n = input.read(buffer, 0, minOf(buffer.size.toLong(), end - position + 1).toInt().coerceAtLeast(1))
                    if (n < 0) break
                    out.write(buffer, 0, n)
                    position += n; chunkRead += n
                    if (position > end) break
                }
                resp.close()
                if (position > end) break
                if (chunkRead == 0L) throw IOException("Flux interrompu à $position/$total")
                resp = open(position, minOf(end, position + CHUNK_BYTES - 1))
                if (!resp.isSuccessful && resp.code != 206) throw IOException("HTTP ${resp.code} pendant la lecture")
            }
        } finally { runCatching { resp.close() } }
    }

    // ---------------------------------------------------------------- /remote
    private fun serveRemote(ex: HttpExchange) {
        val raw = queryParam(ex, "u")
        if (raw == null) { ex.sendResponseHeaders(400, -1); return }
        val uri = Uri.parse(raw)
        val range = parseRange(ex.requestHeaders.getFirst("Range"))
        val start = range?.first ?: 0L
        val isHead = ex.requestMethod.equals("HEAD", true)
        val reader = RemoteRangeReader(AppContext)
        try {
            val total = reader.open(uri, start)          // taille totale du fichier (-1 si inconnue)
            val end = if (total > 0) minOf(range?.second ?: (total - 1), total - 1) else -1L
            val length = if (total > 0) end - start + 1 else -1L
            ex.responseHeaders.add("Content-Type", mimeFor(uri.lastPathSegment.orEmpty()))
            ex.responseHeaders.add("Accept-Ranges", "bytes")
            val partial = range != null && total > 0
            if (partial) ex.responseHeaders.add("Content-Range", "bytes $start-$end/$total")
            if (isHead) {
                if (length >= 0) ex.responseHeaders.add("Content-Length", length.toString())
                ex.sendResponseHeaders(if (partial) 206 else 200, -1); return
            }
            ex.sendResponseHeaders(if (partial) 206 else 200, if (length >= 0) length else 0)
            val out = ex.responseBody
            val buf = ByteArray(128 * 1024)
            var remaining = length
            while (remaining != 0L) {
                val want = if (remaining < 0) buf.size else minOf(buf.size.toLong(), remaining).toInt()
                val n = reader.read(buf, 0, want)
                if (n < 0) break
                out.write(buf, 0, n)
                if (remaining > 0) remaining -= n
            }
        } finally { reader.close() }
    }

    private fun mimeFor(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "mp3" -> "audio/mpeg"; "m4a", "mp4", "alac" -> "audio/mp4"; "aac" -> "audio/aac"; "flac" -> "audio/flac"
        "ogg", "opus" -> "audio/ogg"; "wav" -> "audio/wav"; "wma" -> "audio/x-ms-wma"; else -> "application/octet-stream"
    }
}
