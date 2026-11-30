package com.rosales.pocketreader.ui.reader

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.rosales.pocketreader.R

class BookmarkAdapter(
    private val bookmarks: List<Int>,
    private val onItemClick: (Int) -> Unit
) : RecyclerView.Adapter<BookmarkAdapter.ViewHolder>() {

    class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val textView: TextView = view.findViewById(R.id.tvBookmarkText)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_bookmark, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val page = bookmarks[position]
        holder.textView.text = holder.itemView.context.getString(R.string.bookmark_page, page + 1)
        holder.itemView.setOnClickListener { onItemClick(page) }
    }

    override fun getItemCount() = bookmarks.size
}
