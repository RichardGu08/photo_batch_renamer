package app.reorderrename.data

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import org.json.JSONArray

/** Most-recently-used picked folders, persisted in SharedPreferences. */
class RecentFolders(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** Moves [treeUri] to the front of the list (max [MAX_ENTRIES]). */
    fun add(treeUri: Uri) {
        val key = treeUri.toString()
        val updated = (listOf(key) + loadRaw().filter { it != key }).take(MAX_ENTRIES)
        val json = JSONArray()
        updated.forEach { json.put(it) }
        prefs.edit().putString(KEY_LIST, json.toString()).apply()
    }

    /** Recent folders we still hold a persisted permission for, most recent first. */
    fun list(): List<Uri> {
        val granted = appContext.contentResolver.persistedUriPermissions
            .filter { it.isReadPermission }
            .map { it.uri.toString() }
            .toSet()
        return loadRaw().filter { it in granted }.map { Uri.parse(it) }
    }

    /** Readable path such as "Download/Comics/ch12" derived from the tree document id. */
    fun displayName(treeUri: Uri): String {
        val docId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
            ?: return treeUri.toString()
        val volume = docId.substringBefore(':', "")
        var path = docId.substringAfter(':', docId)
        // Downloads provider "raw:" ids hold absolute file paths.
        if (path.startsWith("/")) {
            path = path.removePrefix("/storage/emulated/0").trim('/')
            return path.ifBlank { "Internal storage" }
        }
        path = path.trim('/')
        return when {
            volume == "primary" -> path.ifBlank { "Internal storage" }
            // Opaque ids (e.g. "msf:1234") or a bare root: fall back to the folder's display name.
            volume.isEmpty() || path.isEmpty() || path.all { it.isDigit() } ->
                FolderRepository(appContext).folderDisplayName(treeUri)
            else -> "$volume/$path" // e.g. SD card "1234-ABCD/DCIM"
        }
    }

    private fun loadRaw(): List<String> {
        val raw = prefs.getString(KEY_LIST, null) ?: return emptyList()
        return runCatching {
            val json = JSONArray(raw)
            (0 until json.length()).map { json.getString(it) }
        }.getOrDefault(emptyList())
    }

    private companion object {
        const val PREFS_NAME = "recent_folders"
        const val KEY_LIST = "list"
        const val MAX_ENTRIES = 5
    }
}
