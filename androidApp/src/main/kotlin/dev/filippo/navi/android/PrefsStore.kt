package dev.filippo.navi.android

import android.content.Context
import dev.filippo.navi.platform.KeyValueStore

class PrefsStore(context: Context) : KeyValueStore {
    private val prefs = context.getSharedPreferences("navi-player", Context.MODE_PRIVATE)
    override fun read(key: String): String? = prefs.getString(key, null)
    override fun write(key: String, value: String?) {
        prefs.edit().apply { if (value == null) remove(key) else putString(key, value) }.apply()
    }
}
