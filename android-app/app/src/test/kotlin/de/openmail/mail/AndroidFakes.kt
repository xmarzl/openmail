package de.openmail.mail

/** Einstellungen im Speicher, für Tests von [AppSettings]. */
class FakePrefs : android.content.SharedPreferences {
    val map = mutableMapOf<String, Any?>()
    override fun getAll(): MutableMap<String, *> = map
    override fun getString(key: String, def: String?) = map[key] as String? ?: def
    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String, def: MutableSet<String>?) = map[key] as MutableSet<String>? ?: def
    override fun getInt(key: String, def: Int) = map[key] as Int? ?: def
    override fun getLong(key: String, def: Long) = map[key] as Long? ?: def
    override fun getFloat(key: String, def: Float) = map[key] as Float? ?: def
    override fun getBoolean(key: String, def: Boolean) = map[key] as Boolean? ?: def
    override fun contains(key: String) = key in map
    override fun registerOnSharedPreferenceChangeListener(l: android.content.SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(l: android.content.SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun edit(): android.content.SharedPreferences.Editor = object : android.content.SharedPreferences.Editor {
        private val pending = mutableListOf<() -> Unit>()
        private fun put(key: String, value: Any?) = apply { pending += { map[key] = value } }
        override fun putString(key: String, value: String?) = put(key, value)
        override fun putStringSet(key: String, values: MutableSet<String>?) = put(key, values)
        override fun putInt(key: String, value: Int) = put(key, value)
        override fun putLong(key: String, value: Long) = put(key, value)
        override fun putFloat(key: String, value: Float) = put(key, value)
        override fun putBoolean(key: String, value: Boolean) = put(key, value)
        override fun remove(key: String) = apply { pending += { map.remove(key) } }
        override fun clear() = apply { pending += { map.clear() } }
        override fun commit(): Boolean { apply(); return true }
        override fun apply() { pending.forEach { it() }; pending.clear() }
    }
}
