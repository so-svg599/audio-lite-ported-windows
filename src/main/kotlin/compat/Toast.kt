package android.widget

import android.content.Context
import androidx.compose.runtime.mutableStateOf

class Toast private constructor(private val text: String, private val duration: Int) {
    fun show() { ToastHost.post(text, duration) }

    companion object {
        const val LENGTH_SHORT = 0
        const val LENGTH_LONG = 1
        @JvmStatic fun makeText(@Suppress("UNUSED_PARAMETER") context: Context?, text: CharSequence, duration: Int): Toast = Toast(text.toString(), duration)
    }
}

data class ToastMessage(val id: Long, val text: String, val durationMs: Long)

/** Les « toasts » sont affichés par ToastOverlay() en bas de la fenêtre. */
object ToastHost {
    val current = mutableStateOf<ToastMessage?>(null)
    private var counter = 0L
    fun post(text: String, duration: Int) {
        val msg = ToastMessage(++counter, text, if (duration == Toast.LENGTH_LONG) 4500L else 2500L)
        javax.swing.SwingUtilities.invokeLater { current.value = msg }
    }
}
