package app.reorderrename.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import app.reorderrename.data.FolderRepository
import app.reorderrename.data.ImageItem
import app.reorderrename.data.RecentFolders
import app.reorderrename.rename.NaturalOrderComparator
import app.reorderrename.rename.RenameEntry
import app.reorderrename.rename.RenamePlanner
import app.reorderrename.rename.RenameResult
import app.reorderrename.rename.Renamer
import app.reorderrename.rename.UndoStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class SortMode { NAME, DATE }

/** Step 1: pick images. Step 2: drag them into the order they'll be numbered in. */
enum class Step { SELECT, ORDER }

data class RecentFolder(val uri: Uri, val name: String)

/** Progress of a running rename ([undo] = false) or undo ([undo] = true). */
data class ProgressState(val undo: Boolean, val done: Int, val total: Int)

data class UiState(
    val treeUri: Uri? = null,
    val folderName: String = "",
    /** Images in current grid order. */
    val items: List<ImageItem> = emptyList(),
    /** documentIds of selected items (always a subset of [items]). */
    val selected: Set<String> = emptySet(),
    val sortMode: SortMode = SortMode.NAME,
    val loading: Boolean = false,
    val hasUndo: Boolean = false,
    val recentFolders: List<RecentFolder> = emptyList(),
    val progress: ProgressState? = null,
    val step: Step = Step.SELECT,
    /** Selected images in the order they'll be numbered (step 2). */
    val ordered: List<ImageItem> = emptyList(),
    /** Step 2: images tapped to move together (documentIds). */
    val picked: Set<String> = emptySet(),
    /** Step 2, during a group drag: the whole group in order; [ordered] holds only its anchor. */
    val carrying: List<ImageItem> = emptyList(),
    val carryAnchorId: String? = null,
) {
    /** [ordered] with any group being dragged put back in place. */
    val fullOrder: List<ImageItem>
        get() {
            val anchor = carryAnchorId ?: return ordered
            val idx = ordered.indexOfFirst { it.documentId == anchor }
            val list = ordered.toMutableList()
            if (idx >= 0) {
                list.removeAt(idx)
                list.addAll(idx, carrying)
            } else {
                list.addAll(carrying)
            }
            return list
        }

    val selectedCount: Int get() = selected.size
    val allSelected: Boolean get() = items.isNotEmpty() && selected.size == items.size
}

sealed class UiEvent {
    data class Renamed(val count: Int) : UiEvent()
    data class Undone(val count: Int) : UiEvent()
    data class RenameFailed(val message: String) : UiEvent()
    data class UndoFailed(val message: String) : UiEvent()
    data class LoadFailed(val message: String) : UiEvent()
}

class MainViewModel(
    application: Application,
    private val savedState: SavedStateHandle,
) : AndroidViewModel(application) {

    private val repository = FolderRepository(application)
    private val recents = RecentFolders(application)
    private val renamer = Renamer(application)
    private val undoStore = UndoStore(application)

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private val _events = Channel<UiEvent>(Channel.BUFFERED)
    val events: Flow<UiEvent> = _events.receiveAsFlow()

    private var loadJob: Job? = null

    init {
        refreshRecents()
        val saved = savedState.get<String>(KEY_TREE_URI)
        if (saved != null) {
            openFolder(Uri.parse(saved), remember = false)
        }
    }

    // ---- Folder -------------------------------------------------------------------------------

    fun openFolder(treeUri: Uri, remember: Boolean = true) {
        savedState[KEY_TREE_URI] = treeUri.toString()
        if (remember) {
            try {
                recents.add(treeUri)
            } catch (e: Exception) {
                // Recents are a convenience only.
            }
        }
        val name = try {
            repository.folderDisplayName(treeUri)
        } catch (e: Exception) {
            treeUri.lastPathSegment ?: ""
        }
        _state.update {
            it.copy(
                treeUri = treeUri,
                folderName = name,
                items = emptyList(),
                selected = emptySet(),
                sortMode = SortMode.NAME,
                hasUndo = computeHasUndo(treeUri),
                step = Step.SELECT,
                ordered = emptyList(),
            )
        }
        refreshRecents()
        load(treeUri, clearSelection = true)
    }

    /** Back to the start screen. */
    fun closeFolder() {
        loadJob?.cancel()
        savedState.remove<String>(KEY_TREE_URI)
        _state.update {
            UiState(recentFolders = it.recentFolders, progress = it.progress)
        }
        refreshRecents()
    }

    fun reload() {
        val tree = _state.value.treeUri ?: return
        load(tree, clearSelection = false)
    }

    fun refreshRecents() {
        val list = try {
            recents.list().map { uri ->
                val label = try {
                    recents.displayName(uri)
                } catch (e: Exception) {
                    uri.lastPathSegment ?: uri.toString()
                }
                RecentFolder(uri, label)
            }
        } catch (e: Exception) {
            emptyList()
        }
        _state.update { it.copy(recentFolders = list) }
    }

    private fun load(treeUri: Uri, clearSelection: Boolean) {
        loadJob?.cancel()
        _state.update { it.copy(loading = true) }
        loadJob = viewModelScope.launch {
            val loaded: List<ImageItem>? = try {
                repository.listImages(treeUri)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _events.send(UiEvent.LoadFailed(e.message ?: e.javaClass.simpleName))
                null
            }
            if (_state.value.treeUri != treeUri) return@launch
            _state.update { current ->
                val sorted = sortItems(loaded ?: emptyList(), current.sortMode)
                val ids = sorted.mapTo(HashSet()) { it.documentId }
                val selected: Set<String> =
                    if (clearSelection) emptySet() else current.selected.filterTo(HashSet()) { it in ids }
                val byId = sorted.associateBy { it.documentId }
                val ordered = if (clearSelection) {
                    emptyList()
                } else {
                    current.fullOrder.mapNotNull { byId[it.documentId] }.filter { it.documentId in selected }
                }
                val step = if (clearSelection || ordered.isEmpty()) Step.SELECT else current.step
                current.copy(
                    items = sorted,
                    selected = selected,
                    loading = false,
                    hasUndo = computeHasUndo(treeUri),
                    step = step,
                    ordered = ordered,
                    picked = if (clearSelection) emptySet() else current.picked.filterTo(HashSet()) { it in selected },
                    carrying = emptyList(),
                    carryAnchorId = null,
                )
            }
        }
    }

    // ---- Selection & order --------------------------------------------------------------------

    fun toggleSelect(documentId: String) {
        if (_state.value.step != Step.SELECT) return
        _state.update {
            val next = if (documentId in it.selected) it.selected - documentId else it.selected + documentId
            it.copy(selected = next)
        }
    }

    fun selectAllOrClear() {
        _state.update {
            if (it.allSelected) {
                it.copy(selected = emptySet())
            } else {
                it.copy(selected = it.items.mapTo(HashSet()) { item -> item.documentId })
            }
        }
    }

    /**
     * Go to step 2. Images kept from an earlier visit keep their arranged order; newly selected
     * ones are added at the end in grid order. Returns false if nothing is selected.
     */
    fun goToOrder(): Boolean {
        val s = _state.value
        if (s.selected.isEmpty()) return false
        val selectedItems = s.items.filter { it.documentId in s.selected }
        val byId = selectedItems.associateBy { it.documentId }
        val kept = s.fullOrder.mapNotNull { byId[it.documentId] }
        val keptIds = kept.mapTo(HashSet()) { it.documentId }
        val ordered = kept + selectedItems.filter { it.documentId !in keptIds }
        _state.update {
            it.copy(step = Step.ORDER, ordered = ordered, picked = emptySet(), carrying = emptyList(), carryAnchorId = null)
        }
        return true
    }

    fun backToSelect() {
        _state.update {
            it.copy(step = Step.SELECT, ordered = it.fullOrder, picked = emptySet(), carrying = emptyList(), carryAnchorId = null)
        }
    }

    /** Step 2: tap picks / unpicks an image for moving several at once. */
    fun togglePick(documentId: String) {
        _state.update {
            if (it.step != Step.ORDER || it.carryAnchorId != null) {
                it
            } else {
                it.copy(picked = if (documentId in it.picked) it.picked - documentId else it.picked + documentId)
            }
        }
    }

    fun clearPicks() {
        _state.update { it.copy(picked = emptySet()) }
    }

    /**
     * Called when a drag starts on [anchorId]. If it is one of 2+ picked images, the other picked
     * images are lifted out so the group moves as one tile. Returns true if a group was formed.
     */
    fun beginGroupDrag(anchorId: String): Boolean {
        val s = _state.value
        if (s.step != Step.ORDER || s.carryAnchorId != null || anchorId !in s.picked || s.picked.size < 2) return false
        val group = s.ordered.filter { it.documentId in s.picked }
        if (group.size < 2) return false
        val collapsed = s.ordered.filter { it.documentId !in s.picked || it.documentId == anchorId }
        _state.update { it.copy(ordered = collapsed, carrying = group, carryAnchorId = anchorId) }
        return true
    }

    /** Called when any drag ends: puts a carried group back where its anchor was dropped. */
    fun endGroupDrag() {
        _state.update {
            if (it.carryAnchorId == null) {
                it
            } else {
                it.copy(ordered = it.fullOrder, carrying = emptyList(), carryAnchorId = null, picked = emptySet())
            }
        }
    }

    /** Drag move in step 2. */
    fun move(from: Int, to: Int) {
        _state.update {
            if (it.step != Step.ORDER || from !in it.ordered.indices || to !in it.ordered.indices || from == to) {
                it
            } else {
                val list = it.ordered.toMutableList()
                val moved = list.removeAt(from)
                list.add(to, moved)
                it.copy(ordered = list)
            }
        }
    }

    fun setSort(mode: SortMode) {
        _state.update {
            it.copy(
                sortMode = mode,
                items = sortItems(it.items, mode),
                ordered = sortItems(it.fullOrder, mode),
                carrying = emptyList(),
                carryAnchorId = null,
            )
        }
    }

    fun toggleSort() {
        setSort(if (_state.value.sortMode == SortMode.NAME) SortMode.DATE else SortMode.NAME)
    }

    private fun sortItems(items: List<ImageItem>, mode: SortMode): List<ImageItem> = when (mode) {
        SortMode.NAME -> items.sortedWith(Comparator { a, b -> NaturalOrderComparator.compare(a.name, b.name) })
        SortMode.DATE -> items.sortedWith(Comparator { a, b ->
            val byDate = a.lastModified.compareTo(b.lastModified)
            if (byDate != 0) byDate else NaturalOrderComparator.compare(a.name, b.name)
        })
    }

    // ---- Rename -------------------------------------------------------------------------------

    /** Arranged items (step 2) -> new names. Empty if nothing is arranged. */
    fun buildPlan(): List<RenameEntry> {
        val s = _state.value
        val names = s.fullOrder.map { it.name }
        if (names.isEmpty()) return emptyList()
        return RenamePlanner.plan(names)
    }

    /** New names that already belong to files outside the plan. May throw on I/O errors. */
    suspend fun findConflicts(plan: List<RenameEntry>): List<String> {
        val tree = _state.value.treeUri ?: return emptyList()
        val all = repository.listAllNames(tree)
        return RenamePlanner.conflicts(plan, all)
    }

    fun rename(plan: List<RenameEntry>) {
        val tree = _state.value.treeUri ?: return
        if (plan.isEmpty() || _state.value.progress != null) return
        _state.update { it.copy(progress = ProgressState(undo = false, done = 0, total = plan.size)) }
        viewModelScope.launch {
            val result = runRename(tree, plan, undo = false)
            _state.update { it.copy(progress = null) }
            when (result) {
                is RenameResult.Success -> {
                    if (result.entries.isNotEmpty()) {
                        undoStore.save(tree, result.entries)
                    }
                    _events.send(UiEvent.Renamed(plan.size))
                    if (_state.value.treeUri == tree) load(tree, clearSelection = true)
                }
                is RenameResult.Failure -> {
                    _events.send(UiEvent.RenameFailed(result.message))
                    if (_state.value.treeUri == tree) load(tree, clearSelection = true)
                }
            }
        }
    }

    // ---- Undo ---------------------------------------------------------------------------------

    fun hasUndo(): Boolean = _state.value.hasUndo

    fun undoCount(): Int {
        val tree = _state.value.treeUri ?: return 0
        return try {
            undoStore.load(tree)?.size ?: 0
        } catch (e: Exception) {
            0
        }
    }

    fun undo() {
        val tree = _state.value.treeUri ?: return
        if (_state.value.progress != null) return
        val log = try {
            undoStore.load(tree)
        } catch (e: Exception) {
            null
        }
        if (log.isNullOrEmpty()) {
            _state.update { it.copy(hasUndo = false) }
            return
        }
        val reverse = log.map { RenameEntry(it.newName, it.oldName) }
        _state.update { it.copy(progress = ProgressState(undo = true, done = 0, total = reverse.size)) }
        viewModelScope.launch {
            val result = runRename(tree, reverse, undo = true)
            _state.update { it.copy(progress = null) }
            when (result) {
                is RenameResult.Success -> {
                    undoStore.clear(tree)
                    _events.send(UiEvent.Undone(log.size))
                    if (_state.value.treeUri == tree) load(tree, clearSelection = true)
                }
                is RenameResult.Failure -> {
                    _events.send(UiEvent.UndoFailed(result.message))
                    if (_state.value.treeUri == tree) load(tree, clearSelection = true)
                }
            }
        }
    }

    private suspend fun runRename(tree: Uri, entries: List<RenameEntry>, undo: Boolean): RenameResult =
        try {
            renamer.renameAll(tree, entries) { done, total ->
                _state.update { it.copy(progress = ProgressState(undo = undo, done = done, total = total)) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            RenameResult.Failure(e.message ?: e.javaClass.simpleName)
        }

    private fun computeHasUndo(tree: Uri): Boolean = try {
        !undoStore.load(tree).isNullOrEmpty()
    } catch (e: Exception) {
        false
    }

    private companion object {
        const val KEY_TREE_URI = "tree_uri"
    }
}
