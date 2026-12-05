package app.reorderrename.ui

import android.graphics.Rect
import android.view.View
import androidx.recyclerview.widget.RecyclerView

/** Equal gaps of [spacingPx] between cells of a grid with [spanCount] columns (no outer edge). */
class GridSpacingDecoration(
    private val spanCount: Int,
    private val spacingPx: Int,
) : RecyclerView.ItemDecoration() {

    override fun getItemOffsets(outRect: Rect, view: View, parent: RecyclerView, state: RecyclerView.State) {
        val position = parent.getChildAdapterPosition(view)
        if (position == RecyclerView.NO_POSITION) {
            outRect.set(0, 0, 0, 0)
            return
        }
        val column = position % spanCount
        outRect.left = column * spacingPx / spanCount
        outRect.right = spacingPx - (column + 1) * spacingPx / spanCount
        outRect.top = if (position >= spanCount) spacingPx else 0
        outRect.bottom = 0
    }
}
