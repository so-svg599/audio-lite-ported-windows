package androidx.activity.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState

/** Remplaçant de BackHandler : la touche Échap (ou le bouton Retour) appelle le dernier gestionnaire actif. */
object BackDispatcher {
    private class Entry(val enabled: () -> Boolean, val action: () -> Unit)
    private val stack = ArrayList<Entry>()
    var fallback: () -> Boolean = { false }

    internal fun register(enabled: () -> Boolean, action: () -> Unit): () -> Unit {
        val e = Entry(enabled, action)
        stack.add(e)
        return { stack.remove(e) }
    }

    /** Renvoie true si un gestionnaire a traité le retour. */
    fun dispatch(): Boolean {
        for (e in stack.asReversed()) if (e.enabled()) { e.action(); return true }
        return fallback()
    }
}

@Composable
fun BackHandler(enabled: Boolean = true, onBack: () -> Unit) {
    val currentEnabled by rememberUpdatedState(enabled)
    val currentBack by rememberUpdatedState(onBack)
    DisposableEffect(Unit) {
        val unregister = BackDispatcher.register({ currentEnabled }, { currentBack() })
        onDispose { unregister() }
    }
}
