package app.reorderrename.rename

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import app.reorderrename.data.DocumentTree
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.io.IOException
import java.security.SecureRandom

sealed class RenameResult {
    data class Success(val entries: List<RenameEntry>) : RenameResult()
    data class Failure(val message: String) : RenameResult()
}

/**
 * Renames files inside a SAF folder in two phases (old -> unique temp, temp -> new) so that
 * swapped / overlapping names never collide. On error everything is rolled back best-effort.
 */
class Renamer(context: Context) {

    private val resolver: ContentResolver = context.applicationContext.contentResolver

    /** Mutable state of one file during the operation. */
    private class Slot(val oldName: String, val newName: String, var uri: Uri, var currentName: String)

    /**
     * Two-phase: every source -> unique temp name, then temp -> final. Entries whose old == new are skipped.
     * Looks up current documents by name in [treeUri]. On error, best-effort roll back to old names.
     * [onProgress] is called on the MAIN thread with (done, total), total = 2 * renamed files.
     * Success carries only the entries that were actually renamed.
     */
    suspend fun renameAll(
        treeUri: Uri,
        entries: List<RenameEntry>,
        onProgress: (done: Int, total: Int) -> Unit,
    ): RenameResult = withContext(Dispatchers.IO) {
        val work = entries.filter { it.oldName != it.newName }
        validate(work)?.let { return@withContext RenameResult.Failure(it) }
        val total = work.size * 2
        if (work.isEmpty()) return@withContext RenameResult.Success(work)

        // Resolve old names to document uris by listing the folder once.
        val children = try {
            DocumentTree.listChildren(resolver, treeUri)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            return@withContext RenameResult.Failure("Could not list folder: ${describe(e)}")
        }
        val idByName = children.associate { it.name to it.documentId }
        val missing = work.map { it.oldName }.filter { it !in idByName }
        if (missing.isNotEmpty()) {
            return@withContext RenameResult.Failure(
                "File(s) not found in folder: ${missing.take(5).joinToString(", ")}" +
                    if (missing.size > 5) " and ${missing.size - 5} more" else ""
            )
        }
        // Safety net: a target name held by a file that is not part of this operation.
        val oldNamesLower = work.mapTo(HashSet()) { it.oldName.lowercase() }
        val occupied = children.map { it.name.lowercase() }.filterTo(HashSet()) { it !in oldNamesLower }
        val blocked = work.map { it.newName }.filter { it.lowercase() in occupied }
        if (blocked.isNotEmpty()) {
            return@withContext RenameResult.Failure(
                "Target name(s) already used by other files: ${blocked.take(5).joinToString(", ")}"
            )
        }

        val slots = work.map {
            val id = idByName.getValue(it.oldName)
            Slot(it.oldName, it.newName, DocumentTree.documentUri(treeUri, id), it.oldName)
        }
        val existingLower = children.mapTo(HashSet()) { it.name.lowercase() }
        val token = uniqueToken(slots, existingLower)

        var done = 0
        try {
            // Phase 1: everything to a unique temp name.
            slots.forEachIndexed { index, slot ->
                renameSlot(slot, tempName(index, token, slot.oldName))
                done++
                withContext(Dispatchers.Main) { onProgress(done, total) }
            }
            // Phase 2: temp -> final name.
            slots.forEach { slot ->
                renameSlot(slot, slot.newName)
                done++
                withContext(Dispatchers.Main) { onProgress(done, total) }
            }
            RenameResult.Success(work)
        } catch (e: Exception) {
            val failedAt = "Rename failed after $done of $total steps: ${describe(e)}"
            val notRestored = withContext(NonCancellable) { rollback(slots, existingLower) }
            if (e is CancellationException) throw e
            val rollbackText = if (notRestored.isEmpty()) {
                "All changes were rolled back."
            } else {
                "Rollback incomplete: ${notRestored.size} file(s) could not be restored to their old name: " +
                    notRestored.take(10).joinToString(", ") { "${it.currentName} (was ${it.oldName})" }
            }
            RenameResult.Failure("$failedAt\n$rollbackText")
        }
    }

    /** Rejects plans with duplicate sources or targets. Returns an error message or null. */
    private fun validate(work: List<RenameEntry>): String? {
        val dupOld = work.groupBy { it.oldName }.filterValues { it.size > 1 }.keys
        if (dupOld.isNotEmpty()) return "Duplicate source names: ${dupOld.joinToString(", ")}"
        val dupNew = work.groupBy { it.newName.lowercase() }.filterValues { it.size > 1 }.keys
        if (dupNew.isNotEmpty()) return "Duplicate target names: ${dupNew.joinToString(", ")}"
        return null
    }

    /**
     * Renames one document, always continuing with the uri the provider returns, and verifies
     * the resulting display name (some providers silently append " (1)").
     */
    private fun renameSlot(slot: Slot, newName: String) {
        val from = slot.currentName
        val newUri = DocumentsContract.renameDocument(resolver, slot.uri, newName)
            ?: throw IOException("Provider refused to rename '$from' to '$newName'")
        slot.uri = newUri
        val actual = DocumentTree.queryDisplayName(resolver, newUri)
        if (actual == null) {
            // Unknown state: assume the requested name so rollback can try to restore it.
            slot.currentName = newName
            throw IOException("Could not read name of '$from' after renaming to '$newName'")
        }
        slot.currentName = actual
        if (actual != newName) {
            throw IOException("Renaming '$from' to '$newName' produced '$actual' instead")
        }
    }

    /**
     * Best-effort restore of every renamed slot. First moves changed files to fresh temp names
     * (so swapped names cannot collide), then to their old names. Returns slots not restored.
     */
    private fun rollback(slots: List<Slot>, existingLower: Set<String>): List<Slot> {
        val changed = slots.filter { it.currentName != it.oldName }
        if (changed.isEmpty()) return emptyList()
        val token = uniqueToken(slots, existingLower)
        slots.forEachIndexed { index, slot ->
            if (slot.currentName != slot.oldName && !slot.currentName.startsWith(TEMP_PREFIX)) {
                runCatching { renameSlot(slot, tempName(index, token, slot.oldName)) }
            }
        }
        changed.forEach { slot -> runCatching { renameSlot(slot, slot.oldName) } }
        return changed.filter { it.currentName != it.oldName }
    }

    private fun tempName(index: Int, token: String, oldName: String): String =
        "$TEMP_PREFIX${index}_$token${RenamePlanner.extensionOf(oldName)}"

    /** Random token whose temp names don't clash with any existing child name. */
    private fun uniqueToken(slots: List<Slot>, existingLower: Set<String>): String {
        while (true) {
            val token = randomToken()
            val clash = slots.indices.any { tempName(it, token, slots[it].oldName).lowercase() in existingLower }
            if (!clash) return token
        }
    }

    private fun randomToken(): String {
        val chars = "abcdefghijklmnopqrstuvwxyz0123456789"
        return buildString { repeat(8) { append(chars[random.nextInt(chars.length)]) } }
    }

    private fun describe(e: Exception): String = e.message ?: e.javaClass.simpleName

    private companion object {
        const val TEMP_PREFIX = "~rr_tmp_"
        val random = SecureRandom()
    }
}
