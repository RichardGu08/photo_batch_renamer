package app.reorderrename.ui

import android.annotation.SuppressLint
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import app.reorderrename.R
import app.reorderrename.data.ImageItem
import app.reorderrename.databinding.ItemImageBinding
import coil.dispose
import coil.load
import kotlin.math.abs

/**
 * Grid of thumbnails, used for both steps:
 * - [Mode.SELECT]: tap toggles selection; check circle shown; unselected tiles slightly dimmed.
 * - [Mode.ORDER]: only the selected images; each shows its future number (zero-padded);
 *   tap picks several (check + shrink), touch-and-hold briefly starts a drag via [onStartDrag].
 *   A carried group shows as one tile with its number range, e.g. "04–07".
 */
class ImageAdapter(
    private val onTileClick: (ImageItem) -> Unit,
    private val onStartDrag: (RecyclerView.ViewHolder, ImageItem) -> Unit,
) : RecyclerView.Adapter<ImageAdapter.Holder>() {

    enum class Mode { SELECT, ORDER }

    class Holder(val binding: ItemImageBinding) : RecyclerView.ViewHolder(binding.root) {
        var downX = 0f
        var downY = 0f
        var startDragRunnable: Runnable? = null
    }

    private data class Tile(
        val item: ImageItem,
        val selected: Boolean,
        val badge: String?,
        val showCheck: Boolean,
        val shrunk: Boolean = false,
    )

    private data class Submission(
        val items: List<ImageItem>,
        val selected: Set<String>,
        val mode: Mode,
        val picked: Set<String>,
        val carryAnchorId: String?,
        val carryCount: Int,
    )

    var mode: Mode = Mode.SELECT
        private set

    private var tiles: MutableList<Tile> = mutableListOf()
    private val stableIds = HashMap<String, Long>()
    private var nextStableId = 1L

    private var dragging = false
    private var pending: Submission? = null
    private var picked: Set<String> = emptySet()
    private var carryAnchorId: String? = null
    private var carryCount: Int = 0

    init {
        setHasStableIds(true)
    }

    /** Replace contents. While a drag is in progress the update is deferred until the drop. */
    fun submit(
        items: List<ImageItem>,
        selected: Set<String>,
        newMode: Mode,
        newPicked: Set<String> = emptySet(),
        newCarryAnchorId: String? = null,
        newCarryCount: Int = 0,
    ) {
        if (dragging) {
            pending = Submission(items, selected, newMode, newPicked, newCarryAnchorId, newCarryCount)
            return
        }
        pending = null
        mode = newMode
        picked = newPicked
        carryAnchorId = newCarryAnchorId
        carryCount = newCarryCount
        val newTiles = buildTiles(items, selected, newMode)
        val oldTiles = tiles
        val diff = DiffUtil.calculateDiff(object : DiffUtil.Callback() {
            override fun getOldListSize(): Int = oldTiles.size
            override fun getNewListSize(): Int = newTiles.size

            override fun areItemsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean =
                oldTiles[oldItemPosition].item.documentId == newTiles[newItemPosition].item.documentId

            override fun areContentsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean =
                oldTiles[oldItemPosition] == newTiles[newItemPosition]

            override fun getChangePayload(oldItemPosition: Int, newItemPosition: Int): Any? {
                val o = oldTiles[oldItemPosition]
                val n = newTiles[newItemPosition]
                return if (o.item == n.item) PAYLOAD_STATE else null
            }
        }, true)
        tiles = newTiles.toMutableList()
        diff.dispatchUpdatesTo(this)
    }

    fun startDrag() {
        dragging = true
    }

    fun endDrag() {
        if (!dragging) return
        dragging = false
        val p = pending
        if (p != null) {
            submit(p.items, p.selected, p.mode, p.picked, p.carryAnchorId, p.carryCount)
        } else {
            refreshBadges()
        }
    }

    /** Local move during a drag (the ViewModel is told separately). */
    fun moveItem(from: Int, to: Int) {
        if (from !in tiles.indices || to !in tiles.indices) return
        val tile = tiles.removeAt(from)
        tiles.add(to, tile)
        notifyItemMoved(from, to)
    }

    private fun refreshBadges() {
        val items = tiles.map { it.item }
        val selected = tiles.filter { it.selected }.mapTo(HashSet()) { it.item.documentId }
        tiles = buildTiles(items, selected, mode).toMutableList()
        if (tiles.isNotEmpty()) notifyItemRangeChanged(0, tiles.size, PAYLOAD_STATE)
    }

    private fun buildTiles(items: List<ImageItem>, selected: Set<String>, mode: Mode): List<Tile> {
        return when (mode) {
            Mode.SELECT -> items.map { item ->
                Tile(item, item.documentId in selected, badge = null, showCheck = true)
            }
            Mode.ORDER -> {
                val anchor = carryAnchorId
                val extra = if (anchor != null && carryCount > 1) carryCount - 1 else 0
                // Same width rule as the renamer: digits of the (full) count.
                val width = (items.size + extra).toString().length
                fun pad(n: Int) = n.toString().padStart(width, '0')
                var number = 0
                items.map { item ->
                    val isAnchor = extra > 0 && item.documentId == anchor
                    val first = number + 1
                    number += if (isAnchor) carryCount else 1
                    val badge = if (isAnchor) "${pad(first)}–${pad(number)}" else pad(first)
                    val isPicked = item.documentId in picked
                    Tile(item, isPicked, badge = badge, showCheck = isPicked, shrunk = isPicked && !isAnchor)
                }
            }
        }
    }

    override fun getItemCount(): Int = tiles.size

    override fun getItemId(position: Int): Long {
        val id = tiles[position].item.documentId
        return stableIds.getOrPut(id) { nextStableId++ }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val binding = ItemImageBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        val holder = Holder(binding)
        val slop = ViewConfiguration.get(parent.context).scaledTouchSlop
        binding.root.setOnClickListener {
            val pos = holder.bindingAdapterPosition
            if (pos != RecyclerView.NO_POSITION && pos < tiles.size) {
                onTileClick(tiles[pos].item)
            }
        }
        // In ORDER mode, a short hold (finger still) picks the tile up; moving first scrolls.
        binding.root.setOnTouchListener { v, ev ->
            if (mode != Mode.ORDER) return@setOnTouchListener false
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    holder.downX = ev.rawX
                    holder.downY = ev.rawY
                    holder.startDragRunnable?.let { v.removeCallbacks(it) }
                    val r = Runnable {
                        val pos = holder.bindingAdapterPosition
                        if (pos != RecyclerView.NO_POSITION && pos < tiles.size) {
                            v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                            onStartDrag(holder, tiles[pos].item)
                        }
                    }
                    holder.startDragRunnable = r
                    v.postDelayed(r, HOLD_TO_DRAG_MS)
                }
                MotionEvent.ACTION_MOVE -> {
                    if (abs(ev.rawX - holder.downX) > slop || abs(ev.rawY - holder.downY) > slop) {
                        holder.startDragRunnable?.let { v.removeCallbacks(it) }
                        holder.startDragRunnable = null
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    holder.startDragRunnable?.let { v.removeCallbacks(it) }
                    holder.startDragRunnable = null
                }
            }
            false
        }
        return holder
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val tile = tiles[position]
        holder.binding.thumb.load(tile.item.uri) {
            crossfade(true)
            size(THUMB_SIZE_PX)
        }
        bindState(holder, tile)
    }

    override fun onBindViewHolder(holder: Holder, position: Int, payloads: MutableList<Any>) {
        if (payloads.isNotEmpty() && payloads.all { it == PAYLOAD_STATE }) {
            bindState(holder, tiles[position])
        } else {
            onBindViewHolder(holder, position)
        }
    }

    override fun onViewRecycled(holder: Holder) {
        super.onViewRecycled(holder)
        holder.startDragRunnable?.let { holder.itemView.removeCallbacks(it) }
        holder.startDragRunnable = null
        holder.binding.thumb.dispose()
    }

    private fun bindState(holder: Holder, tile: Tile) {
        val b = holder.binding
        val context = b.root.context
        if (tile.badge != null) {
            b.badge.text = tile.badge
            b.badge.visibility = View.VISIBLE
        } else {
            b.badge.visibility = View.GONE
        }
        if (tile.showCheck) {
            b.check.visibility = View.VISIBLE
            b.check.setImageResource(if (tile.selected) R.drawable.ui_check_selected else R.drawable.ui_check_unselected)
        } else {
            b.check.visibility = View.GONE
        }
        b.thumb.alpha = if (mode == Mode.ORDER || tile.selected) 1f else UNSELECTED_ALPHA
        val scale = if (tile.shrunk) PICKED_SCALE else 1f
        b.thumb.scaleX = scale
        b.thumb.scaleY = scale
        b.root.contentDescription = if (tile.badge != null) {
            context.getString(R.string.ui_order_tile_description, tile.badge, tile.item.name)
        } else {
            val state = context.getString(if (tile.selected) R.string.ui_selected else R.string.ui_not_selected)
            "${tile.item.name}, $state"
        }
    }

    private companion object {
        const val PAYLOAD_STATE = "state"
        const val THUMB_SIZE_PX = 300
        const val UNSELECTED_ALPHA = 0.6f
        const val PICKED_SCALE = 0.86f
        const val HOLD_TO_DRAG_MS = 150L
    }
}
