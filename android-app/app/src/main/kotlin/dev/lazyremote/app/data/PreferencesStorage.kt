package dev.lazyremote.app.data

import android.content.Context
import dev.lazyremote.client.KeyValueStorage

/** A private preferences file. Writes reach memory at once and the disk shortly after. */
class PreferencesStorage(context: Context, name: String) : KeyValueStorage {
    private val preferences = context.getSharedPreferences(name, Context.MODE_PRIVATE)

    // A value of another type, left by some other version of the app, reads as missing.
    override fun read(key: String): String? = preferences.all[key] as? String

    override fun keys(): Set<String> = preferences.all.keys

    override fun write(changes: Map<String, String?>) {
        val editor = preferences.edit()
        for ((key, value) in changes) {
            if (value == null) editor.remove(key) else editor.putString(key, value)
        }
        editor.apply()
    }
}
