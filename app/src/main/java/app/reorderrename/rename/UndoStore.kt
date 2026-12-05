package app.reorderrename.rename

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject

/** Remembers the last successful rename per folder so it can be undone. */
class UndoStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun save(treeUri: Uri, entries: List<RenameEntry>) {
        val json = JSONArray()
        entries.forEach { json.put(JSONObject().put(KEY_OLD, it.oldName).put(KEY_NEW, it.newName)) }
        prefs.edit().putString(keyFor(treeUri), json.toString()).apply()
    }

    /** The saved log, or null if there is none (or it is empty/corrupt). */
    fun load(treeUri: Uri): List<RenameEntry>? {
        val raw = prefs.getString(keyFor(treeUri), null) ?: return null
        val entries = runCatching {
            val json = JSONArray(raw)
            (0 until json.length()).map {
                val obj = json.getJSONObject(it)
                RenameEntry(obj.getString(KEY_OLD), obj.getString(KEY_NEW))
            }
        }.getOrNull()
        return entries?.takeIf { it.isNotEmpty() }
    }

    fun clear(treeUri: Uri) {
        prefs.edit().remove(keyFor(treeUri)).apply()
    }

    private fun keyFor(treeUri: Uri): String = KEY_PREFIX + treeUri.toString()

    private companion object {
        const val PREFS_NAME = "undo_store"
        const val KEY_PREFIX = "undo:"
        const val KEY_OLD = "old"
        const val KEY_NEW = "new"
    }
}
