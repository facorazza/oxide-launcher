package dev.oxide.launcher

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import uniffi.launcher_core.Entry

/** The pinned apps in the carousel above the search box. */
class FavouriteAdapter(
    private val iconLoader: IconLoader,
    private val onClick: (Entry) -> Unit,
    private val onLongClick: (Entry) -> Unit,
) : ListAdapter<Entry, FavouriteAdapter.Holder>(Diff) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.row_favourite, parent, false)
        return Holder(view)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        holder.bind(getItem(position), iconLoader, onClick, onLongClick)
    }

    class Holder(itemView: View) : RecyclerView.ViewHolder(itemView) {

        private val icon: ImageView = itemView.findViewById(R.id.icon)
        private val label: TextView = itemView.findViewById(R.id.label)

        fun bind(
            entry: Entry,
            iconLoader: IconLoader,
            onClick: (Entry) -> Unit,
            onLongClick: (Entry) -> Unit,
        ) {
            label.text = entry.label
            itemView.contentDescription = entry.label
            itemView.setOnClickListener { onClick(entry) }
            itemView.setOnLongClickListener {
                onLongClick(entry)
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

    private object Diff : DiffUtil.ItemCallback<Entry>() {
        override fun areItemsTheSame(oldItem: Entry, newItem: Entry): Boolean =
            oldItem.id == newItem.id

        override fun areContentsTheSame(oldItem: Entry, newItem: Entry): Boolean =
            oldItem == newItem
    }
}
