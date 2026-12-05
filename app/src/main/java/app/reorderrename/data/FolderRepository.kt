package app.reorderrename.data

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

/** Reads the contents of a SAF folder (tree uri). */
class FolderRepository(context: Context) {

    private val resolver = context.applicationContext.contentResolver

    /** Image files (webp/jpg/jpeg/png) directly inside the folder. Unsorted. */
    suspend fun listImages(treeUri: Uri): List<ImageItem> = withContext(Dispatchers.IO) {
        DocumentTree.listChildren(resolver, treeUri)
            .filter { !it.isDirectory && isSupportedImage(it.name, it.mimeType) }
            .map {
                ImageItem(
                    documentId = it.documentId,
                    uri = DocumentTree.documentUri(treeUri, it.documentId),
                    name = it.name,
                    lastModified = it.lastModified,
                    mimeType = it.mimeType,
                )
            }
    }

    /** Names of every direct child (files and folders). */
    suspend fun listAllNames(treeUri: Uri): Set<String> = withContext(Dispatchers.IO) {
        DocumentTree.listChildren(resolver, treeUri).mapTo(HashSet()) { it.name }
    }

    /** Human readable name of the folder itself. */
    fun folderDisplayName(treeUri: Uri): String {
        val name = runCatching {
            DocumentTree.queryDisplayName(resolver, DocumentTree.rootDocumentUri(treeUri))
        }.getOrNull()
        if (!name.isNullOrBlank()) return name
        // Fallback: last path segment of the tree document id, e.g. "primary:Download/Comics" -> "Comics".
        val docId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
            ?: return treeUri.toString()
        return docId.substringAfter(':').trimEnd('/').substringAfterLast('/').ifBlank { docId }
    }

    private fun isSupportedImage(name: String, mimeType: String): Boolean {
        val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return ext in IMAGE_EXTENSIONS || mimeType.lowercase(Locale.ROOT) in IMAGE_MIME_TYPES
    }

    private companion object {
        val IMAGE_EXTENSIONS = setOf("webp", "jpg", "jpeg", "png")
        val IMAGE_MIME_TYPES = setOf("image/webp", "image/jpeg", "image/png")
    }
}
