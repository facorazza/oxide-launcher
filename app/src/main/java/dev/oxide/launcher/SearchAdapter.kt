package dev.oxide.launcher

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView

class SearchAdapter(
    private val iconLoader: IconLoader,
    private val onClick: (SearchRow) -> Unit,
    private val onLongClick: (SearchRow) -> Unit,
) : ListAdapter<SearchRow, SearchAdapter.Holder>(Diff) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.row_result, parent, false)
        return Holder(view)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        holder.bind(getItem(position), iconLoader, onClick, onLongClick)
    }

    class Holder(itemView: View) : RecyclerView.ViewHolder(itemView) {

        private val icon: ImageView = itemView.findViewById(R.id.icon)
        private val label: TextView = itemView.findViewById(R.id.label)

        fun bind(
            row: SearchRow,
            iconLoader: IconLoader,
            onClick: (SearchRow) -> Unit,
            onLongClick: (SearchRow) -> Unit,
        ) {
            itemView.setOnClickListener { onClick(row) }
            // Only apps can be pinned; the other row types ignore a long press.
            itemView.setOnLongClickListener(
                if (row is SearchRow.App) {
                    View.OnLongClickListener {
                        onLongClick(row)
                        true
                    }
                } else {
                    null
                },
            )
            when (row) {
                is SearchRow.App -> {
                    label.text = row.entry.label
                    icon.visibility = View.VISIBLE
                    icon.setImageDrawable(null)
                    // Guards against a recycled row receiving a stale icon.
                    itemView.tag = row.entry.id
                    iconLoader.load(row.entry.id) { bitmap ->
                        if (itemView.tag == row.entry.id) {
                            icon.setImageBitmap(bitmap)
                        }
                    }
                }
                is SearchRow.Contact -> {
                    label.text = row.entry.label
                    icon.visibility = View.VISIBLE
                    icon.setImageResource(R.drawable.ic_person)
                    itemView.tag = null
                }
                is SearchRow.Calc -> {
                    label.text = itemView.context.getString(R.string.calc_result, row.query, row.result)
                    icon.visibility = View.GONE
                    icon.setImageDrawable(null)
                    itemView.tag = null
                }
                is SearchRow.WebSearch -> {
                    label.text = itemView.context.getString(R.string.search_web, row.query)
                    icon.visibility = View.GONE
                    icon.setImageDrawable(null)
                    itemView.tag = null
                }
                is SearchRow.OpenUrl -> {
                    label.text = itemView.context.getString(R.string.open_link, row.url)
                    icon.visibility = View.GONE
                    icon.setImageDrawable(null)
                    itemView.tag = null
                }
            }
        }
    }

    private object Diff : DiffUtil.ItemCallback<SearchRow>() {
        override fun areItemsTheSame(oldItem: SearchRow, newItem: SearchRow): Boolean = when {
            oldItem is SearchRow.App && newItem is SearchRow.App ->
                oldItem.entry.id == newItem.entry.id
            oldItem is SearchRow.Contact && newItem is SearchRow.Contact ->
                oldItem.entry.id == newItem.entry.id
            oldItem is SearchRow.Calc && newItem is SearchRow.Calc -> true
            oldItem is SearchRow.WebSearch && newItem is SearchRow.WebSearch -> true
            oldItem is SearchRow.OpenUrl && newItem is SearchRow.OpenUrl -> true
            else -> false
        }

        override fun areContentsTheSame(oldItem: SearchRow, newItem: SearchRow): Boolean =
            oldItem == newItem
    }
}
