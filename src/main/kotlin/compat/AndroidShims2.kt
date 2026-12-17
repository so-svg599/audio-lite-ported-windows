package androidx.security.crypto

import android.content.Context
import android.content.PrefsRegistry
import android.content.SharedPreferences

/** Sous Windows, les préférences « chiffrées » sont protégées par DPAPI (voir Prefs.kt). */
class MasterKey private constructor() {
    enum class KeyScheme { AES256_GCM }
    class Builder(@Suppress("UNUSED_PARAMETER") context: Context) {
        fun setKeyScheme(scheme: KeyScheme): Builder = this
        fun build(): MasterKey = MasterKey()
    }
}

object EncryptedSharedPreferences {
    enum class PrefKeyEncryptionScheme { AES256_SIV }
    enum class PrefValueEncryptionScheme { AES256_GCM }

    @Suppress("UNUSED_PARAMETER")
    fun create(
        context: Context, fileName: String, masterKey: MasterKey,
        keyScheme: PrefKeyEncryptionScheme, valueScheme: PrefValueEncryptionScheme,
    ): SharedPreferences = PrefsRegistry.get(fileName, true)
}
