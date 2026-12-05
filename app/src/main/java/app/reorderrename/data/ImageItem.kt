package app.reorderrename.data

import android.net.Uri

/** One image file inside the picked folder. */
data class ImageItem(
    val documentId: String,
    /** Document uri built with DocumentsContract.buildDocumentUriUsingTree. */
    val uri: Uri,
    val name: String,
    val lastModified: Long,
    val mimeType: String,
)
