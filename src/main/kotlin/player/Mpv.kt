package com.so.svg599.musique

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Memory
import com.sun.jna.Pointer
import com.sun.jna.ptr.DoubleByReference
import com.sun.jna.ptr.PointerByReference
import java.io.File

/** Liaison JNA minimale vers libmpv (client.h). */
internal interface MpvLib : Library {
    fun mpv_create(): Pointer?
    fun mpv_initialize(ctx: Pointer): Int
    fun mpv_set_option_string(ctx: Pointer, name: String, value: String): Int
    fun mpv_set_property_string(ctx: Pointer, name: String, value: String): Int
    fun mpv_get_property_string(ctx: Pointer, name: String): Pointer?
    fun mpv_get_property(ctx: Pointer, name: String, format: Int, data: DoubleByReference): Int
    fun mpv_free(data: Pointer)
    fun mpv_command(ctx: Pointer, args: Array<String?>): Int
    fun mpv_wait_event(ctx: Pointer, timeout: Double): Pointer
    fun mpv_terminate_destroy(ctx: Pointer)
    fun mpv_error_string(error: Int): String
    fun mpv_render_context_create(res: PointerByReference, mpv: Pointer, params: Pointer): Int
    fun mpv_render_context_render(ctx: Pointer, params: Pointer): Int
    fun mpv_render_context_update(ctx: Pointer): Long
    fun mpv_render_context_free(ctx: Pointer)
}

class MpvUnavailableException(message: String) : Exception(message)

class MpvEvent(val id: Int, val error: Int, val endReason: Int = -1, val endError: Int = 0) {
    companion object {
        const val NONE = 0
        const val SHUTDOWN = 1
        const val END_FILE = 7
        const val FILE_LOADED = 8
        const val END_REASON_EOF = 0
        const val END_REASON_STOP = 2
        const val END_REASON_QUIT = 3
        const val END_REASON_ERROR = 4
        const val END_REASON_REDIRECT = 5
    }
}

/** Une instance libmpv (audio seul, ou vidéo dans une fenêtre native via [wid]). */
class MpvHandle(video: Boolean = false, wid: Long? = null, extraOptions: Map<String, String> = emptyMap(), softwareRender: Boolean = false) {
    private val lib: MpvLib = MpvLoader.lib()
    internal val ctx: Pointer = lib.mpv_create() ?: throw MpvUnavailableException("mpv_create a échoué")
    @Volatile private var destroyed = false

    init {
        fun opt(name: String, value: String) { lib.mpv_set_option_string(ctx, name, value) }
        opt("config", "no")              // ignore un éventuel mpv.conf de l'utilisateur
        opt("load-scripts", "no")
        opt("ytdl", "no")                // l'extraction est faite par l'appli (NewPipe / InnerTube)
        opt("terminal", "no")
        opt("input-default-bindings", "no")
        opt("input-vo-keyboard", "no")
        opt("osc", "no")
        opt("idle", "yes")
        opt("keep-open", "no")
        opt("audio-display", "no")
        opt("audio-client-name", "Lecteur Audio")
        opt("audio-pitch-correction", "yes")
        opt("msg-level", "all=warn")
        opt("user-agent", "Mozilla/5.0 (Windows NT 10.0; rv:128.0) Gecko/20100101 Firefox/128.0")
        opt("network-timeout", "20")
        opt("stream-lavf-o", "reconnect=1,reconnect_streamed=1,reconnect_delay_max=5")
        opt("cache", "yes")
        opt("cache-secs", "120")
        opt("demuxer-max-bytes", "64MiB")
        if (video && softwareRender) {
            // Rendu dans une image Compose (pas de fenêtre native) : les menus et les paroles peuvent passer au-dessus.
            opt("vo", "libmpv")
            opt("hwdec", "no")
            opt("keepaspect", "yes")
            opt("background", "color")
            opt("background-color", "#000000")
        } else if (video) {
            opt("vo", "gpu")
            opt("hwdec", "auto-safe")
            opt("keepaspect", "yes")
            if (wid != null) opt("wid", wid.toString())
        } else {
            opt("vid", "no")
        }
        extraOptions.forEach { (k, v) -> opt(k, v) }
        val rc = lib.mpv_initialize(ctx)
        if (rc < 0) throw MpvUnavailableException("mpv_initialize : " + lib.mpv_error_string(rc))
    }

    fun command(vararg args: String): Int = if (destroyed) -1 else lib.mpv_command(ctx, arrayOf(*args, null))
    fun setProperty(name: String, value: String): Int = if (destroyed) -1 else lib.mpv_set_property_string(ctx, name, value)
    fun setOption(name: String, value: String): Int = if (destroyed) -1 else lib.mpv_set_option_string(ctx, name, value)

    fun getString(name: String): String? {
        if (destroyed) return null
        val p = lib.mpv_get_property_string(ctx, name) ?: return null
        return try { p.getString(0, "UTF-8") } finally { lib.mpv_free(p) }
    }

    fun getDouble(name: String): Double? {
        if (destroyed) return null
        val ref = DoubleByReference()
        return if (lib.mpv_get_property(ctx, name, 5 /* MPV_FORMAT_DOUBLE */, ref) >= 0) ref.value else null
    }

    fun getFlag(name: String): Boolean? = getString(name)?.let { it == "yes" || it == "true" }

    fun errorString(code: Int): String = runCatching { lib.mpv_error_string(code) }.getOrDefault("erreur $code")

    fun waitEvent(timeoutSeconds: Double): MpvEvent {
        if (destroyed) return MpvEvent(MpvEvent.SHUTDOWN, 0)
        val ev = lib.mpv_wait_event(ctx, timeoutSeconds)
        // struct mpv_event { int event_id; int error; uint64_t reply_userdata; void *data; }
        val id = ev.getInt(0)
        val error = ev.getInt(4)
        if (id == MpvEvent.END_FILE) {
            val data = ev.getPointer(16)
            // struct mpv_event_end_file { int reason; int error; ... }
            if (data != null) return MpvEvent(id, error, data.getInt(0), data.getInt(4))
        }
        return MpvEvent(id, error)
    }

    internal val library: MpvLib get() = lib

    fun destroy() {
        if (destroyed) return
        destroyed = true
        runCatching { lib.mpv_terminate_destroy(ctx) }
    }
}

/** Recherche de libmpv-2.dll : dossier de ressources de l'appli, dossier de l'exécutable, variable d'environnement, PATH. */
internal object MpvLoader {
    @Volatile private var cached: MpvLib? = null

    @Synchronized
    fun lib(): MpvLib {
        cached?.let { return it }
        System.setProperty("jna.encoding", "UTF-8")
        val names = listOf("libmpv-2.dll", "mpv-2.dll", "libmpv.dll", "mpv-1.dll")
        val dirs = buildList {
            System.getProperty("compose.application.resources.dir")?.let { add(File(it)) }
            System.getenv("LECTEUR_MPV_DIR")?.let { add(File(it)) }
            runCatching { ProcessHandle.current().info().command().orElse(null) }.getOrNull()?.let { exe ->
                val parent = File(exe).parentFile
                add(parent); add(File(parent, "app")); add(File(parent, "app/resources")); add(File(parent, "mpv"))
            }
            add(File(System.getProperty("user.dir")))
            add(File(System.getProperty("user.dir"), "resources/windows"))
        }
        val errors = mutableListOf<String>()
        for (dir in dirs) for (name in names) {
            val f = File(dir, name)
            if (f.isFile) {
                try {
                    System.setProperty("jna.library.path", f.parentFile.absolutePath + File.pathSeparator + (System.getProperty("jna.library.path") ?: ""))
                    return Native.load(f.absolutePath, MpvLib::class.java).also { cached = it }
                } catch (t: Throwable) { errors += "${f.absolutePath} : ${t.message}" }
            }
        }
        // Dernier recours : le PATH Windows.
        for (n in listOf("libmpv-2", "mpv-2", "libmpv")) {
            try { return Native.load(n, MpvLib::class.java).also { cached = it } } catch (t: Throwable) { errors += "$n : ${t.message}" }
        }
        throw MpvUnavailableException(
            "libmpv-2.dll introuvable. Place libmpv-2.dll à côté de LecteurAudio.exe (ou dans son sous-dossier « app »), " +
                "ou définis la variable LECTEUR_MPV_DIR.\n" + errors.joinToString("\n")
        )
    }
}

/** Rendu logiciel (MPV_RENDER_API_TYPE_SW) : mpv dessine chaque image dans un tampon mémoire BGRA. */
class MpvSoftwareRenderer(private val handle: MpvHandle) {
    private val lib = handle.library
    private var rctx: Pointer? = null
    private var buffer: Memory? = null
    private var bufW = 0
    private var bufH = 0

    init {
        val apiType = Memory(8).apply { setString(0, "sw") }
        val params = Memory(32).apply {
            setInt(0, 1 /* MPV_RENDER_PARAM_API_TYPE */); setPointer(8, apiType)
            setInt(16, 0); setPointer(24, null)
        }
        val ref = PointerByReference()
        val rc = lib.mpv_render_context_create(ref, handle.ctx, params)
        if (rc < 0) throw MpvUnavailableException("mpv_render_context_create : " + lib.mpv_error_string(rc))
        rctx = ref.value
    }

    /** true si une nouvelle image est disponible. */
    fun hasNewFrame(): Boolean = rctx?.let { (lib.mpv_render_context_update(it) and 1L) != 0L } ?: false

    /** Dessine l'image courante à la taille demandée et renvoie les pixels BGRA (width*height*4 octets). */
    fun render(width: Int, height: Int): ByteArray? {
        val ctx = rctx ?: return null
        if (width < 2 || height < 2) return null
        if (buffer == null || bufW != width || bufH != height) {
            buffer = Memory(width.toLong() * height * 4); bufW = width; bufH = height
        }
        val buf = buffer!!
        val size = Memory(8).apply { setInt(0, width); setInt(4, height) }
        val format = Memory(8).apply { setString(0, "bgr0") }
        val stride = Memory(8).apply { setLong(0, width.toLong() * 4) }
        val params = Memory(16L * 5).apply {
            setInt(0, 17 /* SW_SIZE */); setPointer(8, size)
            setInt(16, 18 /* SW_FORMAT */); setPointer(24, format)
            setInt(32, 19 /* SW_STRIDE */); setPointer(40, stride)
            setInt(48, 20 /* SW_POINTER */); setPointer(56, buf)
            setInt(64, 0); setPointer(72, null)
        }
        if (lib.mpv_render_context_render(ctx, params) < 0) return null
        return buf.getByteArray(0, width * height * 4)
    }

    fun close() {
        rctx?.let { runCatching { lib.mpv_render_context_free(it) } }
        rctx = null
    }
}
