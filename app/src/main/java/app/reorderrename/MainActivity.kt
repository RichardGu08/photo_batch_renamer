package app.reorderrename

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.ItemTouchHelper
import app.reorderrename.databinding.ActivityMainBinding
import app.reorderrename.databinding.DialogProgressBinding
import app.reorderrename.databinding.ItemRecentFolderBinding
import app.reorderrename.rename.RenameEntry
import app.reorderrename.ui.DragCallback
import app.reorderrename.ui.GridSpacingDecoration
import app.reorderrename.ui.ImageAdapter
import app.reorderrename.ui.MainViewModel
import app.reorderrename.ui.ProgressState
import app.reorderrename.ui.RecentFolder
import app.reorderrename.ui.SortMode
import app.reorderrename.ui.Step
import app.reorderrename.ui.UiEvent
import app.reorderrename.ui.UiState
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private val viewModel: MainViewModel by viewModels()
    private lateinit var adapter: ImageAdapter

    private var progressDialog: AlertDialog? = null
    private var progressBinding: DialogProgressBinding? = null
    private var renderedRecents: List<RecentFolder>? = null
    private var checkingNames = false
    private lateinit var itemTouchHelper: ItemTouchHelper
    private var renderedStep: Step? = null

    private val backCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            goBack()
        }
    }

    private val pickFolder = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) {
            try {
                contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            } catch (e: SecurityException) {
                // Access is still granted for this session.
            }
            viewModel.openFolder(uri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupInsets()
        setupStart()
        setupGrid()
        onBackPressedDispatcher.addCallback(this, backCallback)

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { viewModel.state.collect { render(it) } }
                launch { viewModel.events.collect { handleEvent(it) } }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // Persisted permissions may have been revoked while away.
        if (viewModel.state.value.treeUri == null) viewModel.refreshRecents()
    }

    override fun onDestroy() {
        progressDialog?.dismiss()
        progressDialog = null
        progressBinding = null
        super.onDestroy()
    }

    // ---- Setup ----------------------------------------------------------------------------------

    private fun setupInsets() {
        val start = binding.startContainer
        val startLeft = start.paddingLeft
        val startTop = start.paddingTop
        val startRight = start.paddingRight
        val startBottom = start.paddingBottom
        val barBottom = binding.bottomBar.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
            )
            start.setPadding(
                startLeft + bars.left,
                startTop + bars.top,
                startRight + bars.right,
                startBottom + bars.bottom,
            )
            binding.gridContainer.updatePadding(left = bars.left, right = bars.right)
            binding.appBar.updatePadding(top = bars.top)
            binding.bottomBar.updatePadding(bottom = barBottom + bars.bottom)
            WindowInsetsCompat.CONSUMED
        }
    }

    private fun setupStart() {
        binding.chooseFolderButton.setOnClickListener { launchPicker() }
    }

    private fun setupGrid() {
        adapter = ImageAdapter(
            onTileClick = { item ->
                if (viewModel.state.value.step == Step.ORDER) {
                    viewModel.togglePick(item.documentId)
                } else {
                    viewModel.toggleSelect(item.documentId)
                }
            },
            onStartDrag = { holder, item ->
                // Holding a picked image gathers all picked images into it before the drag starts.
                if (viewModel.beginGroupDrag(item.documentId)) render(viewModel.state.value)
                itemTouchHelper.startDrag(holder)
            },
        )
        binding.grid.layoutManager = GridLayoutManager(this, SPAN_COUNT)
        binding.grid.adapter = adapter
        binding.grid.setHasFixedSize(true)
        binding.grid.addItemDecoration(
            GridSpacingDecoration(SPAN_COUNT, resources.getDimensionPixelSize(R.dimen.ui_grid_spacing)),
        )
        val dragCallback = DragCallback(
            adapter,
            resources.getDimension(R.dimen.ui_drag_elevation),
            isEnabled = { viewModel.state.value.step == Step.ORDER },
            onDragEnded = { viewModel.endGroupDrag() },
        ) { from, to -> viewModel.move(from, to) }
        itemTouchHelper = ItemTouchHelper(dragCallback)
        itemTouchHelper.attachToRecyclerView(binding.grid)

        binding.toolbar.inflateMenu(R.menu.main_menu)
        binding.toolbar.setNavigationOnClickListener { goBack() }
        binding.toolbar.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.action_select_all -> {
                    viewModel.selectAllOrClear()
                    true
                }
                R.id.action_sort -> {
                    viewModel.toggleSort()
                    true
                }
                R.id.action_clear_picks -> {
                    viewModel.clearPicks()
                    true
                }
                R.id.action_change_folder -> {
                    launchPicker()
                    true
                }
                else -> false
            }
        }

        binding.renameButton.setOnClickListener { onPrimaryClicked() }
        binding.undoButton.setOnClickListener { confirmUndo() }
        binding.backButton.setOnClickListener { viewModel.backToSelect() }
    }

    /** Step 2 -> step 1, step 1 -> start screen. */
    private fun goBack() {
        if (viewModel.state.value.step == Step.ORDER) viewModel.backToSelect() else viewModel.closeFolder()
    }

    private fun onPrimaryClicked() {
        if (viewModel.state.value.step == Step.ORDER) {
            onRenameClicked()
        } else if (!viewModel.goToOrder()) {
            Toast.makeText(this, R.string.ui_select_first, Toast.LENGTH_SHORT).show()
        }
    }

    private fun launchPicker() {
        try {
            pickFolder.launch(null)
        } catch (e: Exception) {
            showMessage(getString(R.string.ui_load_failed_title), e.message ?: e.javaClass.simpleName)
        }
    }

    // ---- Rendering ------------------------------------------------------------------------------

    private fun render(state: UiState) {
        val inGrid = state.treeUri != null
        binding.startContainer.visibility = if (inGrid) View.GONE else View.VISIBLE
        binding.gridContainer.visibility = if (inGrid) View.VISIBLE else View.GONE
        backCallback.isEnabled = inGrid

        renderRecents(state.recentFolders)

        if (inGrid) {
            val ordering = state.step == Step.ORDER
            if (ordering) {
                val n = state.fullOrder.size
                binding.toolbar.title = getString(R.string.ui_order_title)
                val images = resources.getQuantityString(R.plurals.ui_order_subtitle, n, n)
                binding.toolbar.subtitle = if (state.picked.isEmpty()) {
                    images
                } else {
                    getString(R.string.ui_order_subtitle_picked, images, state.picked.size)
                }
                adapter.submit(
                    state.ordered,
                    state.ordered.mapTo(HashSet()) { it.documentId },
                    ImageAdapter.Mode.ORDER,
                    state.picked,
                    state.carryAnchorId,
                    state.carrying.size,
                )
                binding.renameButton.text = resources.getQuantityString(R.plurals.ui_rename_button, n, n)
            } else {
                val n = state.selectedCount
                binding.toolbar.title = state.folderName
                binding.toolbar.subtitle = getString(R.string.ui_subtitle, n, state.items.size)
                adapter.submit(state.items, state.selected, ImageAdapter.Mode.SELECT)
                binding.renameButton.text = resources.getQuantityString(R.plurals.ui_next_button, n, n)
            }
            if (renderedStep != null && renderedStep != state.step) binding.grid.scrollToPosition(0)
            renderedStep = state.step

            binding.hintText.visibility = if (ordering) View.VISIBLE else View.GONE
            binding.undoButton.visibility = if (ordering) View.GONE else View.VISIBLE
            binding.backButton.visibility = if (ordering) View.VISIBLE else View.GONE
            binding.renameButton.setIconResource(if (ordering) R.drawable.ui_ic_edit else R.drawable.ui_ic_sort)

            binding.loading.visibility = if (state.loading && state.items.isEmpty()) View.VISIBLE else View.GONE
            binding.emptyText.visibility = if (!state.loading && state.items.isEmpty()) View.VISIBLE else View.GONE

            binding.renameButton.isEnabled = state.progress == null
            binding.undoButton.isEnabled = state.hasUndo && state.progress == null
            binding.backButton.isEnabled = state.progress == null

            renderMenu(state)
        } else {
            renderedStep = null
            adapter.submit(emptyList(), emptySet(), ImageAdapter.Mode.SELECT)
        }

        renderProgress(state.progress)
    }

    private fun renderMenu(state: UiState) {
        val menu = binding.toolbar.menu
        menu.findItem(R.id.action_select_all)?.let { item ->
            if (state.allSelected) {
                item.title = getString(R.string.ui_clear)
                item.setIcon(R.drawable.ui_ic_clear)
            } else {
                item.title = getString(R.string.ui_select_all)
                item.setIcon(R.drawable.ui_ic_select_all)
            }
            item.isEnabled = state.items.isNotEmpty()
            item.isVisible = state.step == Step.SELECT
        }
        menu.findItem(R.id.action_clear_picks)?.isVisible =
            state.step == Step.ORDER && state.picked.isNotEmpty()
        menu.findItem(R.id.action_sort)?.let { item ->
            if (state.sortMode == SortMode.NAME) {
                item.title = getString(R.string.ui_sort_by_date)
                item.setIcon(R.drawable.ui_ic_schedule)
            } else {
                item.title = getString(R.string.ui_sort_by_name)
                item.setIcon(R.drawable.ui_ic_sort)
            }
            item.isEnabled = state.items.isNotEmpty()
        }
    }

    private fun renderRecents(recents: List<RecentFolder>) {
        if (recents == renderedRecents) return
        renderedRecents = recents
        val container = binding.recentList
        container.removeAllViews()
        binding.recentHeader.visibility = if (recents.isEmpty()) View.GONE else View.VISIBLE
        for (folder in recents) {
            val row = ItemRecentFolderBinding.inflate(layoutInflater, container, false)
            row.folderName.text = folder.name
            row.root.setOnClickListener { viewModel.openFolder(folder.uri) }
            container.addView(row.root)
        }
    }

    private fun renderProgress(progress: ProgressState?) {
        if (progress == null) {
            progressDialog?.dismiss()
            progressDialog = null
            progressBinding = null
            return
        }
        val pb = progressBinding ?: createProgressDialog(progress.undo)
        val total = progress.total.coerceAtLeast(1)
        val done = progress.done.coerceIn(0, total)
        val percent = done * 100 / total
        pb.progressIndicator.setProgressCompat(percent, true)
        pb.progressText.text = getString(R.string.ui_progress_percent, percent)
    }

    private fun createProgressDialog(undo: Boolean): DialogProgressBinding {
        val pb = DialogProgressBinding.inflate(layoutInflater)
        pb.progressIndicator.max = 100
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(if (undo) R.string.ui_progress_undo_title else R.string.ui_progress_rename_title)
            .setView(pb.root)
            .setCancelable(false)
            .create()
        dialog.setCanceledOnTouchOutside(false)
        dialog.show()
        progressDialog = dialog
        progressBinding = pb
        return pb
    }

    // ---- Events ---------------------------------------------------------------------------------

    private fun handleEvent(event: UiEvent) {
        when (event) {
            is UiEvent.Renamed -> {
                Snackbar.make(
                    binding.root,
                    resources.getQuantityString(R.plurals.ui_renamed, event.count, event.count),
                    Snackbar.LENGTH_LONG,
                )
                    .setAnchorView(binding.bottomBar)
                    .setAction(R.string.ui_undo) { confirmUndo() }
                    .show()
            }
            is UiEvent.Undone -> {
                Snackbar.make(
                    binding.root,
                    resources.getQuantityString(R.plurals.ui_undone, event.count, event.count),
                    Snackbar.LENGTH_LONG,
                )
                    .setAnchorView(binding.bottomBar)
                    .show()
            }
            is UiEvent.RenameFailed -> showMessage(getString(R.string.ui_rename_failed_title), event.message)
            is UiEvent.UndoFailed -> showMessage(getString(R.string.ui_undo_failed_title), event.message)
            is UiEvent.LoadFailed -> showMessage(getString(R.string.ui_load_failed_title), event.message)
        }
    }

    // ---- Rename / undo --------------------------------------------------------------------------

    private fun onRenameClicked() {
        if (checkingNames || viewModel.state.value.progress != null) return
        val plan = viewModel.buildPlan()
        if (plan.isEmpty()) {
            Toast.makeText(this, R.string.ui_select_first, Toast.LENGTH_SHORT).show()
            return
        }
        checkingNames = true
        lifecycleScope.launch {
            val conflicts: List<String> = try {
                viewModel.findConflicts(plan)
            } catch (e: CancellationException) {
                checkingNames = false
                throw e
            } catch (e: Exception) {
                checkingNames = false
                showMessage(getString(R.string.ui_check_failed_title), e.message ?: e.javaClass.simpleName)
                return@launch
            }
            checkingNames = false
            if (conflicts.isNotEmpty()) {
                showConflicts(conflicts)
            } else {
                confirmRename(plan)
            }
        }
    }

    private fun confirmRename(plan: List<RenameEntry>) {
        val count = plan.size
        val message = buildString {
            append(previewText(plan))
            append("\n\n")
            append(getString(R.string.ui_confirm_note))
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(resources.getQuantityString(R.plurals.ui_confirm_title, count, count))
            .setMessage(message)
            .setNegativeButton(R.string.ui_cancel, null)
            .setPositiveButton(R.string.ui_rename) { _, _ -> viewModel.rename(plan) }
            .show()
    }

    private fun previewText(plan: List<RenameEntry>): String {
        fun line(e: RenameEntry) = getString(R.string.ui_preview_line, e.oldName, e.newName)
        val lines = if (plan.size <= PREVIEW_HEAD + 1) {
            plan.map { line(it) }
        } else {
            plan.take(PREVIEW_HEAD).map { line(it) } +
                getString(R.string.ui_preview_ellipsis) +
                line(plan.last())
        }
        return lines.joinToString("\n")
    }

    private fun showConflicts(conflicts: List<String>) {
        val shown = conflicts.take(MAX_CONFLICTS_SHOWN)
        val message = buildString {
            append(getString(R.string.ui_conflict_message))
            append("\n\n")
            append(shown.joinToString("\n"))
            val more = conflicts.size - shown.size
            if (more > 0) {
                append("\n")
                append(resources.getQuantityString(R.plurals.ui_conflict_more, more, more))
            }
        }
        showMessage(getString(R.string.ui_conflict_title), message)
    }

    private fun confirmUndo() {
        if (viewModel.state.value.progress != null) return
        val count = viewModel.undoCount()
        if (count == 0) return
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.ui_undo_title)
            .setMessage(resources.getQuantityString(R.plurals.ui_undo_message, count, count))
            .setNegativeButton(R.string.ui_cancel, null)
            .setPositiveButton(R.string.ui_undo) { _, _ -> viewModel.undo() }
            .show()
    }

    private fun showMessage(title: String, message: String) {
        MaterialAlertDialogBuilder(this)
            .setTitle(title)
            .setMessage(message)
            .setPositiveButton(R.string.ui_ok, null)
            .show()
    }

    private companion object {
        const val SPAN_COUNT = 4
        const val PREVIEW_HEAD = 3
        const val MAX_CONFLICTS_SHOWN = 20
    }
}
