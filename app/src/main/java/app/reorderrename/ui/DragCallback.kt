package app.reorderrename.ui

import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.RecyclerView

/**
 * Drag in all four directions, no swipe. Lifts the dragged tile.
 * Drags are started by the adapter (short hold) and only while [isEnabled] is true.
 */
class DragCallback(
    private val adapter: ImageAdapter,
    private val liftElevationPx: Float,
    private val isEnabled: () -> Boolean,
    private val onDragEnded: () -> Unit,
    private val onMoved: (from: Int, to: Int) -> Unit,
) : ItemTouchHelper.SimpleCallback(
    ItemTouchHelper.UP or ItemTouchHelper.DOWN or ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT,
    0,
) {

    override fun isLongPressDragEnabled(): Boolean = false

    override fun getDragDirs(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder): Int =
        if (isEnabled()) super.getDragDirs(recyclerView, viewHolder) else 0

    override fun isItemViewSwipeEnabled(): Boolean = false

    override fun onMove(
        recyclerView: RecyclerView,
        viewHolder: RecyclerView.ViewHolder,
        target: RecyclerView.ViewHolder,
    ): Boolean {
        val from = viewHolder.bindingAdapterPosition
        val to = target.bindingAdapterPosition
        if (from == RecyclerView.NO_POSITION || to == RecyclerView.NO_POSITION || from == to) return false
        adapter.moveItem(from, to)
        onMoved(from, to)
        return true
    }

    override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) {
        // Swipe is disabled.
    }

    override fun onSelectedChanged(viewHolder: RecyclerView.ViewHolder?, actionState: Int) {
        super.onSelectedChanged(viewHolder, actionState)
        if (actionState == ItemTouchHelper.ACTION_STATE_DRAG && viewHolder != null) {
            adapter.startDrag()
            viewHolder.itemView.animate()
                .scaleX(LIFT_SCALE)
                .scaleY(LIFT_SCALE)
                .translationZ(liftElevationPx)
                .setDuration(ANIM_MS)
                .start()
        }
    }

    override fun clearView(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder) {
        super.clearView(recyclerView, viewHolder)
        viewHolder.itemView.animate()
            .scaleX(1f)
            .scaleY(1f)
            .translationZ(0f)
            .setDuration(ANIM_MS)
            .start()
        onDragEnded()
        // Post so adapter updates never run while RecyclerView is in a layout pass.
        recyclerView.post { adapter.endDrag() }
    }

    private companion object {
        const val LIFT_SCALE = 1.08f
        const val ANIM_MS = 150L
    }
}
