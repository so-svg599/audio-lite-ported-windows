package com.so.svg599.musique

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.URI
import java.net.URL
import java.net.http.HttpClient
import java.net.http.WebSocket
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.CompletionStage
import kotlin.coroutines.coroutineContext

class NoBrowserException : Exception("Aucun navigateur compatible (Edge, Chrome ou Brave) n'a été trouvé.")

/**
 * Connexion via le navigateur : on ouvre Edge/Chrome/Brave dans un profil temporaire avec le débogage à distance activé,
 * l'utilisateur se connecte normalement, et l'appli lit les cookies de session via le protocole DevTools.
 * Le navigateur se ferme tout seul dès que la session est détectée (ou l'utilisateur peut le fermer pour continuer).
 */
object BrowserLogin {
    fun findBrowser(): File? {
        val roots = listOfNotNull(System.getenv("ProgramFiles"), System.getenv("ProgramFiles(x86)"), System.getenv("LOCALAPPDATA"))
        val relative = listOf(
            "Microsoft\\Edge\\Application\\msedge.exe",
            "Google\\Chrome\\Application\\chrome.exe",
            "BraveSoftware\\Brave-Browser\\Application\\brave.exe",
        )
        for (rel in relative) for (root in roots) File(root, rel).takeIf { it.isFile }?.let { return it }
        return null
    }

    /** Renvoie l'en-tête Cookie (nom=valeur; ...) des domaines finissant par [domainSuffix], ou null si abandon. */
    suspend fun login(startUrl: String, domainSuffix: String, hasSession: (String) -> Boolean, onStatus: (String) -> Unit): String? =
        withContext(Dispatchers.IO) {
            val exe = findBrowser() ?: throw NoBrowserException()
            val port = ServerSocket(0).use { it.localPort }
            val profile = File(AppPaths.cacheDir, "login-profile-" + System.currentTimeMillis()).also { it.mkdirs() }
            onStatus("Ouverture du navigateur…")
            val proc = ProcessBuilder(
                exe.absolutePath, "--user-data-dir=${profile.absolutePath}", "--remote-debugging-port=$port",
                "--remote-allow-origins=*", "--no-first-run", "--no-default-browser-check", "--disable-sync", startUrl,
            ).start()
            var cdp: Cdp? = null
            var result: String? = null
            try {
                val wsUrl = waitForDebuggerUrl(port)
                    ?: throw IllegalStateException("Le navigateur n'a pas répondu (débogage à distance indisponible).")
                cdp = Cdp.connect(wsUrl)
                onStatus("Connecte-toi dans la fenêtre du navigateur. Elle se fermera automatiquement (ou ferme-la pour continuer).")
                val deadline = System.currentTimeMillis() + 10 * 60_000L
                var okSince = 0L
                var failures = 0
                while (coroutineContext.isActive && System.currentTimeMillis() < deadline) {
                    val header = runCatching { cdp.cookieHeader(domainSuffix) }.getOrNull()
                    if (header == null) {
                        if (++failures >= 3) break                 // navigateur fermé par l'utilisateur
                    } else {
                        failures = 0
                        if (hasSession(header)) {
                            result = header
                            if (okSince == 0L) { okSince = System.currentTimeMillis(); onStatus("Connexion détectée, finalisation…") }
                            else if (System.currentTimeMillis() - okSince > 3000L) break
                        }
                    }
                    delay(1000)
                }
            } finally {
                runCatching { cdp?.send("Browser.close", JSONObject()) }
                runCatching { if (!proc.waitFor(3, TimeUnit.SECONDS)) proc.destroyForcibly() }
                runCatching { Thread.sleep(500); profile.deleteRecursively() }
            }
            result
        }

    private suspend fun waitForDebuggerUrl(port: Int): String? {
        repeat(60) {
            runCatching {
                val c = URL("http://127.0.0.1:$port/json/version").openConnection() as HttpURLConnection
                c.connectTimeout = 1000; c.readTimeout = 1000
                try { return JSONObject(c.inputStream.bufferedReader().readText()).getString("webSocketDebuggerUrl") } finally { c.disconnect() }
            }
            delay(500)
        }
        return null
    }

    private class Cdp private constructor() : WebSocket.Listener {
        private lateinit var ws: WebSocket
        private val pending = ConcurrentHashMap<Int, CompletableFuture<JSONObject>>()
        private val ids = AtomicInteger()
        private val buffer = StringBuilder()
        @Volatile var closed = false

        override fun onOpen(webSocket: WebSocket) { webSocket.request(1) }

        override fun onText(webSocket: WebSocket, data: CharSequence, last: Boolean): CompletionStage<*>? {
            buffer.append(data)
            if (last) {
                val text = buffer.toString(); buffer.setLength(0)
                runCatching { JSONObject(text) }.getOrNull()?.let { msg -> pending.remove(msg.optInt("id", -1))?.complete(msg) }
            }
            webSocket.request(1)
            return null
        }

        override fun onClose(webSocket: WebSocket, statusCode: Int, reason: String): CompletionStage<*>? { closed = true; failAll(); return null }
        override fun onError(webSocket: WebSocket, error: Throwable) { closed = true; failAll() }
        private fun failAll() { pending.values.forEach { it.completeExceptionally(java.io.IOException("Navigateur fermé")) }; pending.clear() }

        fun send(method: String, params: JSONObject): JSONObject {
            if (closed) throw java.io.IOException("Navigateur fermé")
            val id = ids.incrementAndGet()
            val future = CompletableFuture<JSONObject>()
            pending[id] = future
            ws.sendText(JSONObject().put("id", id).put("method", method).put("params", params).toString(), true)
            return future.get(5, TimeUnit.SECONDS)
        }

        fun cookieHeader(domainSuffix: String): String {
            val cookies = send("Storage.getCookies", JSONObject()).getJSONObject("result").getJSONArray("cookies")
            val parts = ArrayList<String>()
            for (i in 0 until cookies.length()) {
                val c = cookies.getJSONObject(i)
                val domain = c.optString("domain").trimStart('.')
                if (domain == domainSuffix || domain.endsWith(".$domainSuffix")) parts += c.getString("name") + "=" + c.getString("value")
            }
            return parts.joinToString("; ")
        }

        companion object {
            fun connect(url: String): Cdp {
                val cdp = Cdp()
                cdp.ws = HttpClient.newHttpClient().newWebSocketBuilder().buildAsync(URI.create(url), cdp).get(10, TimeUnit.SECONDS)
                return cdp
            }
        }
    }
}
