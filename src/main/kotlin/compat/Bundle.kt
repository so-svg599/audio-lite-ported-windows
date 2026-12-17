package android.os

/** Remplaçant minimal d'android.os.Bundle (dictionnaire clé/valeur). */
class Bundle() {
    private val map = LinkedHashMap<String, Any?>()

    fun putString(key: String, value: String?) { map[key] = value }
    fun putBoolean(key: String, value: Boolean) { map[key] = value }
    fun putLong(key: String, value: Long) { map[key] = value }
    fun putInt(key: String, value: Int) { map[key] = value }
    fun putFloat(key: String, value: Float) { map[key] = value }
    fun putDouble(key: String, value: Double) { map[key] = value }

    fun getString(key: String): String? = map[key] as? String
    fun getString(key: String, default: String): String = map[key] as? String ?: default
    fun getBoolean(key: String): Boolean = map[key] as? Boolean ?: false
    fun getBoolean(key: String, default: Boolean): Boolean = map[key] as? Boolean ?: default
    fun getLong(key: String): Long = (map[key] as? Number)?.toLong() ?: 0L
    fun getLong(key: String, default: Long): Long = (map[key] as? Number)?.toLong() ?: default
    fun getInt(key: String): Int = (map[key] as? Number)?.toInt() ?: 0
    fun getInt(key: String, default: Int): Int = (map[key] as? Number)?.toInt() ?: default
    fun getFloat(key: String, default: Float): Float = (map[key] as? Number)?.toFloat() ?: default
    fun getDouble(key: String, default: Double): Double = (map[key] as? Number)?.toDouble() ?: default

    fun containsKey(key: String): Boolean = map.containsKey(key)
    fun keySet(): Set<String> = map.keys
    fun remove(key: String) { map.remove(key) }
    fun isEmpty(): Boolean = map.isEmpty()
    fun size(): Int = map.size
    fun putAll(other: Bundle) { map.putAll(other.map) }
    fun deepCopy(): Bundle = Bundle().also { it.map.putAll(map) }
    override fun toString(): String = "Bundle$map"
}
