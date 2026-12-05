package dev.oxide.launcher

import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView

class SearchAdapter(
    private val onClick: (SearchRow) -> Unit,
) : ListAdapter<SearchRow, SearchAdapter.Holder>(Diff) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.row_result, parent, false) as TextView
        return Holder(view)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        holder.bind(getItem(position), onClick)
    }

    class Holder(private val view: TextView) : RecyclerView.ViewHolder(view) {
        fun bind(row: SearchRow, onClick: (SearchRow) -> Unit) {
            view.text = when (row) {
                is SearchRow.App -> row.entry.label
                is SearchRow.WebSearch -> view.context.getString(R.string.search_web, row.query)
            }
            view.setOnClickListener { onClick(row) }
        }
    }

    private object Diff : DiffUtil.ItemCallback<SearchRow>() {
        override fun areItemsTheSame(oldItem: SearchRow, newItem: SearchRow): Boolean =
            oldItem == newItem

        override fun areContentsTheSame(oldItem: SearchRow, newItem: SearchRow): Boolean =
            oldItem == newItem
    }
}
