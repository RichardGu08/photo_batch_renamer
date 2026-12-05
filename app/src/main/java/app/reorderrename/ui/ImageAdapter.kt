package app.reorderrename.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import app.reorderrename.R
import app.reorderrename.data.ImageItem
import app.reorderrename.databinding.ItemImageBinding
import coil.dispose
import coil.load

/**
 * Grid of thumbnails. Selected tiles get an order badge (1-based position among selected tiles
 * in grid order) and a filled check circle; unselected tiles are slightly dimmed.
 */
class ImageAdapter(
    private val onTileClick: (ImageItem) -> Unit,
) : RecyclerView.Adapter<ImageAdapter.Holder>() {

    class Holder(val binding: ItemImageBinding) : RecyclerView.ViewHolder(binding.root)

    private data class Tile(val item: ImageItem, val selected: Boolean, val badge: Int)

    private var tiles: MutableList<Tile> = mutableListOf()
    private val stableIds = HashMap<String, Long>()
    private var nextStableId = 1L

    private var dragging = false
    private var pending: Pair<List<ImageItem>, Set<String>>? = null

    init {
        setHasStableIds(true)
    }

    /** Replace contents. While a drag is in progress the update is deferred until the drop. */
    fun submit(items: List<ImageItem>, selected: Set<String>) {
        if (dragging) {
            pending = items to selected
            return
        }
        pending = null
        val newTiles = buildTiles(items, selected)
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
            submit(p.first, p.second)
        } else {
            // Recompute badges for the moved order.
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
        tiles = buildTiles(items, selected).toMutableList()
        if (tiles.isNotEmpty()) notifyItemRangeChanged(0, tiles.size, PAYLOAD_STATE)
    }

    private fun buildTiles(items: List<ImageItem>, selected: Set<String>): List<Tile> {
        var order = 0
        return items.map { item ->
            val isSelected = item.documentId in selected
            Tile(item, isSelected, if (isSelected) ++order else 0)
        }
    }

    override fun getItemCount(): Int = tiles.size

    override fun getItemId(position: Int): Long {
        val id = tiles[position].item.documentId
        return stableIds.getOrPut(id) { nextStableId++ }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val binding = ItemImageBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        val holder = Holder(binding)
        binding.root.setOnClickListener {
            val pos = holder.bindingAdapterPosition
            if (pos != RecyclerView.NO_POSITION && pos < tiles.size) {
                onTileClick(tiles[pos].item)
            }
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
        holder.binding.thumb.dispose()
    }

    private fun bindState(holder: Holder, tile: Tile) {
        val b = holder.binding
        val context = b.root.context
        if (tile.selected) {
            b.badge.text = tile.badge.toString()
            b.badge.visibility = View.VISIBLE
            b.check.setImageResource(R.drawable.ui_check_selected)
            b.thumb.alpha = 1f
        } else {
            b.badge.visibility = View.GONE
            b.check.setImageResource(R.drawable.ui_check_unselected)
            b.thumb.alpha = UNSELECTED_ALPHA
        }
        val state = context.getString(if (tile.selected) R.string.ui_selected else R.string.ui_not_selected)
        b.root.contentDescription = "${tile.item.name}, $state"
    }

    private companion object {
        const val PAYLOAD_STATE = "state"
        const val THUMB_SIZE_PX = 300
        const val UNSELECTED_ALPHA = 0.85f
    }
}
