package android.content

import com.so.svg599.musique.AppPaths
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** Équivalent JVM de SharedPreferences : un fichier JSON par nom, dans %APPDATA%\LecteurAudio\prefs. */
interface SharedPreferences {
    fun getString(key: String, defValue: String?): String?
    fun getBoolean(key: String, defValue: Boolean): Boolean
    fun getInt(key: String, defValue: Int): Int
    fun getLong(key: String, defValue: Long): Long
    fun getFloat(key: String, defValue: Float): Float
    fun getStringSet(key: String, defValues: Set<String>?): MutableSet<String>?
    fun contains(key: String): Boolean
    fun getAll(): Map<String, Any?>
    fun edit(): Editor

    interface Editor {
        fun putString(key: String, value: String?): Editor
        fun putBoolean(key: String, value: Boolean): Editor
        fun putInt(key: String, value: Int): Editor
        fun putLong(key: String, value: Long): Editor
        fun putFloat(key: String, value: Float): Editor
        fun putStringSet(key: String, values: Set<String>?): Editor
        fun remove(key: String): Editor
        fun clear(): Editor
        fun apply()
        fun commit(): Boolean
    }
}

internal object PrefsRegistry {
    private val cache = ConcurrentHashMap<String, FilePrefs>()
    fun get(name: String, encrypted: Boolean): SharedPreferences =
        cache.computeIfAbsent("$name|$encrypted") { FilePrefs(File(AppPaths.prefsDir, name.replace(Regex("[^A-Za-z0-9_.-]"), "_") + if (encrypted) ".sec" else ".json"), encrypted) }
}

internal class FilePrefs(private val file: File, private val encrypted: Boolean) : SharedPreferences {
    private val lock = Any()
    // Valeurs typées : ["s","texte"], ["b",true], ["i",1], ["l",1], ["f",1.0], ["ss",[...]]
    private val data = LinkedHashMap<String, Any?>()

    init { load() }

    private fun load() = synchronized(lock) {
        runCatching {
            if (!file.exists()) return@runCatching
            val raw = file.readBytes()
            val text = String(if (encrypted) Dpapi.unprotect(raw) else raw, Charsets.UTF_8)
            val obj = JSONObject(text)
            for (k in obj.keys()) {
                val a = obj.getJSONArray(k)
                data[k] = when (a.getString(0)) {
                    "s" -> a.getString(1)
                    "b" -> a.getBoolean(1)
                    "i" -> a.getInt(1)
                    "l" -> a.getLong(1)
                    "f" -> a.getDouble(1).toFloat()
                    "ss" -> (0 until a.getJSONArray(1).length()).map { a.getJSONArray(1).getString(it) }.toMutableSet()
                    else -> null
                }
            }
        }
        Unit
    }

    private fun save(): Boolean = synchronized(lock) {
        runCatching {
            val obj = JSONObject()
            for ((k, v) in data) {
                val a = JSONArray()
                when (v) {
                    is String -> a.put("s").put(v)
                    is Boolean -> a.put("b").put(v)
                    is Int -> a.put("i").put(v)
                    is Long -> a.put("l").put(v)
                    is Float -> a.put("f").put(v.toDouble())
                    is Set<*> -> a.put("ss").put(JSONArray(v.map { it.toString() }))
                    else -> continue
                }
                obj.put(k, a)
            }
            val bytes = obj.toString().toByteArray(Charsets.UTF_8)
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeBytes(if (encrypted) Dpapi.protect(bytes) else bytes)
            if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
            true
        }.getOrDefault(false)
    }

    override fun getString(key: String, defValue: String?): String? = synchronized(lock) { data[key] as? String ?: defValue }
    override fun getBoolean(key: String, defValue: Boolean): Boolean = synchronized(lock) { data[key] as? Boolean ?: defValue }
    override fun getInt(key: String, defValue: Int): Int = synchronized(lock) { (data[key] as? Number)?.toInt() ?: defValue }
    override fun getLong(key: String, defValue: Long): Long = synchronized(lock) { (data[key] as? Number)?.toLong() ?: defValue }
    override fun getFloat(key: String, defValue: Float): Float = synchronized(lock) { (data[key] as? Number)?.toFloat() ?: defValue }
    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String, defValues: Set<String>?): MutableSet<String>? = synchronized(lock) {
        (data[key] as? Set<String>)?.toMutableSet() ?: defValues?.toMutableSet()
    }
    override fun contains(key: String): Boolean = synchronized(lock) { data.containsKey(key) }
    override fun getAll(): Map<String, Any?> = synchronized(lock) { LinkedHashMap(data) }
    override fun edit(): SharedPreferences.Editor = EditorImpl()

    private inner class EditorImpl : SharedPreferences.Editor {
        private val pending = LinkedHashMap<String, Any?>()
        private val removed = LinkedHashSet<String>()
        private var clearAll = false
        override fun putString(key: String, value: String?) = apply { if (value == null) remove(key) else { pending[key] = value; removed.remove(key) } }
        override fun putBoolean(key: String, value: Boolean) = apply { pending[key] = value; removed.remove(key) }
        override fun putInt(key: String, value: Int) = apply { pending[key] = value; removed.remove(key) }
        override fun putLong(key: String, value: Long) = apply { pending[key] = value; removed.remove(key) }
        override fun putFloat(key: String, value: Float) = apply { pending[key] = value; removed.remove(key) }
        override fun putStringSet(key: String, values: Set<String>?) = apply { if (values == null) remove(key) else { pending[key] = values.toSet(); removed.remove(key) } }
        override fun remove(key: String) = apply { pending.remove(key); removed.add(key) }
        override fun clear() = apply { clearAll = true; pending.clear(); removed.clear() }
        override fun apply() { commit() }
        override fun commit(): Boolean {
            synchronized(lock) {
                if (clearAll) data.clear()
                removed.forEach { data.remove(it) }
                data.putAll(pending)
            }
            return save()
        }
    }
}

/** Protection Windows DPAPI (liée au compte Windows) ; sans effet hors Windows. */
internal object Dpapi {
    private val windows = System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)
    fun protect(bytes: ByteArray): ByteArray =
        if (windows) runCatching { com.sun.jna.platform.win32.Crypt32Util.cryptProtectData(bytes) }.getOrDefault(bytes) else bytes
    fun unprotect(bytes: ByteArray): ByteArray =
        if (windows) runCatching { com.sun.jna.platform.win32.Crypt32Util.cryptUnprotectData(bytes) }.getOrDefault(bytes) else bytes
}
