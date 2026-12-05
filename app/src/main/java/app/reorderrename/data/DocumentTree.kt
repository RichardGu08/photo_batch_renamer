package app.reorderrename.data

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract

/** A direct child of a document tree, as reported by the provider. */
internal data class TreeChild(
    val documentId: String,
    val name: String,
    val mimeType: String,
    val lastModified: Long,
) {
    val isDirectory: Boolean get() = mimeType == DocumentsContract.Document.MIME_TYPE_DIR
}

/** Small blocking helpers around DocumentsContract queries. Call from a background thread. */
internal object DocumentTree {

    private val CHILD_PROJECTION = arrayOf(
        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
        DocumentsContract.Document.COLUMN_MIME_TYPE,
        DocumentsContract.Document.COLUMN_LAST_MODIFIED,
    )

    /** Lists the direct (non-recursive) children of the tree root. */
    fun listChildren(resolver: ContentResolver, treeUri: Uri): List<TreeChild> {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(
            treeUri,
            DocumentsContract.getTreeDocumentId(treeUri),
        )
        val result = ArrayList<TreeChild>()
        resolver.query(childrenUri, CHILD_PROJECTION, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val id = if (c.isNull(0)) null else c.getString(0)
                val name = if (c.isNull(1)) null else c.getString(1)
                if (id == null || name == null) continue
                val mime = if (c.isNull(2)) "" else (c.getString(2) ?: "")
                val modified = if (c.isNull(3)) 0L else c.getLong(3)
                result.add(TreeChild(id, name, mime, modified))
            }
        }
        return result
    }

    /** Document uri of a child given its document id. */
    fun documentUri(treeUri: Uri, documentId: String): Uri =
        DocumentsContract.buildDocumentUriUsingTree(treeUri, documentId)

    /** Uri of the tree's root document (the picked folder itself). */
    fun rootDocumentUri(treeUri: Uri): Uri =
        DocumentsContract.buildDocumentUriUsingTree(treeUri, DocumentsContract.getTreeDocumentId(treeUri))

    /** Current display name of a single document, or null if it can't be read. */
    fun queryDisplayName(resolver: ContentResolver, documentUri: Uri): String? =
        resolver.query(
            documentUri,
            arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
            null, null, null,
        )?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getString(0) else null
        }
}
