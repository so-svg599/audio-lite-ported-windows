package androidx.compose.ui.platform

import android.content.AppContext
import android.content.Context
import androidx.compose.runtime.staticCompositionLocalOf

val LocalContext = staticCompositionLocalOf<Context> { AppContext }
