package android.content

import android.net.Uri
import com.so.svg599.musique.AppPaths
import java.io.File

/** Remplaçant minimal d'android.content.Context : préférences, dossiers, ouverture de liens. */
open class Context {
    companion object { const val MODE_PRIVATE = 0 }

    val applicationContext: Context get() = AppContext
    val packageName: String get() = "com.so.svg599.musique"
    val cacheDir: File get() = AppPaths.cacheDir
    val filesDir: File get() = AppPaths.dataDir

    fun getSharedPreferences(name: String, mode: Int): SharedPreferences = PrefsRegistry.get(name, false)

    fun startActivity(intent: Intent) {
        if (intent.action == Intent.ACTION_VIEW && intent.data != null) {
            val target = intent.data.toString()
            try {
                java.awt.Desktop.getDesktop().browse(java.net.URI(target))
            } catch (e: Exception) {
                runCatching { ProcessBuilder("rundll32", "url.dll,FileProtocolHandler", target).start() }
            }
        }
    }
}

object AppContext : Context()

class Intent(val action: String?, val data: Uri? = null) {
    companion object { const val ACTION_VIEW = "android.intent.action.VIEW" }
}
