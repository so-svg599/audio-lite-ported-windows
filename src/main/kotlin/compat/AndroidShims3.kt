package android.util

import com.so.svg599.musique.AppPaths
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date

object Base64 {
    const val DEFAULT = 0
    const val NO_PADDING = 1
    const val NO_WRAP = 2
    const val URL_SAFE = 8

    @JvmStatic fun encodeToString(input: ByteArray, flags: Int): String {
        var enc = if (flags and URL_SAFE != 0) java.util.Base64.getUrlEncoder() else java.util.Base64.getEncoder()
        if (flags and NO_PADDING != 0) enc = enc.withoutPadding()
        return enc.encodeToString(input)
    }
    @JvmStatic fun decode(input: String, flags: Int): ByteArray =
        (if (flags and URL_SAFE != 0) java.util.Base64.getUrlDecoder() else java.util.Base64.getMimeDecoder()).decode(input)
}

object Log {
    private val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss")
    private fun write(level: String, tag: String, msg: String, tr: Throwable?) {
        val line = "${fmt.format(Date())} $level/$tag: $msg" + (tr?.let { "\n" + it.stackTraceToString() } ?: "")
        System.err.println(line)
        runCatching {
            val f: File = AppPaths.logFile
            if (f.length() > 2_000_000) f.writeText("")
            f.appendText(line + "\n")
        }
    }
    @JvmStatic fun e(tag: String, msg: String): Int { write("E", tag, msg, null); return 0 }
    @JvmStatic fun e(tag: String, msg: String, tr: Throwable?): Int { write("E", tag, msg, tr); return 0 }
    @JvmStatic fun w(tag: String, msg: String): Int { write("W", tag, msg, null); return 0 }
    @JvmStatic fun d(tag: String, msg: String): Int { write("D", tag, msg, null); return 0 }
    @JvmStatic fun i(tag: String, msg: String): Int { write("I", tag, msg, null); return 0 }
}
