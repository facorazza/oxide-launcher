package dev.oxide.launcher

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import uniffi.launcher_core.Entry

/**
 * The pinned apps in the carousel above the search box.
 *
 * A plain adapter rather than a [androidx.recyclerview.widget.ListAdapter]:
 * the carousel is reordered by dragging, so the activity moves rows in place
 * and must be able to read the current order back without waiting for a diff.
 */
class FavouriteAdapter(
    private val iconLoader: IconLoader,
    private val onClick: (Entry) -> Unit,
    private val onStartDrag: (Entry, View) -> Unit,
) : RecyclerView.Adapter<FavouriteAdapter.Holder>() {

    private val items = ArrayList<Entry>()

    /** The pinned apps, in the order shown. */
    fun entries(): List<Entry> = items.toList()

    /** The row for [id], or -1 when it is not pinned. */
    fun indexOf(id: String): Int = items.indexOfFirst { it.id == id }

    /** Replace the whole carousel; the core has already ordered [entries]. */
    fun submit(entries: List<Entry>) {
        items.clear()
        items.addAll(entries)
        notifyDataSetChanged()
    }

    /** Move one row, as the drag passes over another. */
    fun move(from: Int, to: Int) {
        if (from == to || from !in items.indices || to !in items.indices) return
        items.add(to, items.removeAt(from))
        notifyItemMoved(from, to)
    }

    override fun getItemCount(): Int = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.row_favourite, parent, false)
        return Holder(view)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        holder.bind(items[position], iconLoader, onClick, onStartDrag)
    }

    class Holder(itemView: View) : RecyclerView.ViewHolder(itemView) {

        private val icon: ImageView = itemView.findViewById(R.id.icon)
        private val label: TextView = itemView.findViewById(R.id.label)

        fun bind(
            entry: Entry,
            iconLoader: IconLoader,
            onClick: (Entry) -> Unit,
            onStartDrag: (Entry, View) -> Unit,
        ) {
            label.text = entry.label
            itemView.contentDescription = entry.label
            itemView.alpha = 1f
            itemView.setOnClickListener { onClick(entry) }
            // Long-press picks the icon up; the activity follows the drag and
            // turns a drop outside the carousel into an unpin.
            itemView.setOnLongClickListener {
                onStartDrag(entry, itemView)
                true
            }
            // Guards against a recycled row receiving a stale icon.
            itemView.tag = entry.id
            icon.setImageDrawable(null)
            iconLoader.load(entry.id) { bitmap ->
                if (itemView.tag == entry.id) {
                    icon.setImageBitmap(bitmap)
                }
            }
        }
    }
}
