package app.reorderrename.rename

/** One planned rename inside a folder. */
data class RenameEntry(val oldName: String, val newName: String)

/** Pure naming logic: sequential zero-padded numbers, extension preserved. */
object RenamePlanner {

    /** Just enough digits for [count]: 9 -> 1, 45 -> 2, 120 -> 3, 1000 -> 4. */
    fun padWidth(count: Int): Int = if (count <= 0) 1 else count.toString().length

    /**
     * Extension including the dot, in its original case (".WEBP"), or "" if none.
     * Dotfiles like ".hidden" and names ending in "." have no extension.
     */
    fun extensionOf(name: String): String {
        val dot = name.lastIndexOf('.')
        return if (dot <= 0 || dot == name.length - 1) "" else name.substring(dot)
    }

    /** Maps names (in desired order) to "1", "2", ... padded to [padWidth] of the count. */
    fun plan(orderedNames: List<String>): List<RenameEntry> {
        val width = padWidth(orderedNames.size)
        return orderedNames.mapIndexed { index, name ->
            RenameEntry(name, (index + 1).toString().padStart(width, '0') + extensionOf(name))
        }
    }

    /**
     * New names that already belong to a file NOT among the plan's old names.
     * Compared case-insensitively because shared storage is usually case-insensitive.
     */
    fun conflicts(plan: List<RenameEntry>, allNamesInFolder: Set<String>): List<String> {
        val renamed = plan.mapTo(HashSet()) { it.oldName.lowercase() }
        val others = allNamesInFolder.map { it.lowercase() }.filterTo(HashSet()) { it !in renamed }
        return plan.map { it.newName }.filter { it.lowercase() in others }.distinct()
    }
}
