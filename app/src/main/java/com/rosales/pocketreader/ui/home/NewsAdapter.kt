package com.rosales.pocketreader.ui.home

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.format.DateUtils
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.rosales.pocketreader.data.network.NewsItem
import com.rosales.pocketreader.databinding.ItemNewsBinding
import java.text.SimpleDateFormat
import java.util.Locale

class NewsAdapter : ListAdapter<NewsItem, NewsAdapter.NewsViewHolder>(NewsDiffCallback()) {

    /** Infla la tarjeta de una noticia. */
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): NewsViewHolder {
        val binding = ItemNewsBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return NewsViewHolder(binding)
    }

    /** Vincula la noticia de la posición con su ViewHolder. */
    override fun onBindViewHolder(holder: NewsViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class NewsViewHolder(private val binding: ItemNewsBinding) : RecyclerView.ViewHolder(binding.root) {
        /** Rellena la tarjeta con título, fecha e imagen de la noticia. */
        fun bind(news: NewsItem) {
            binding.tvNewsTitle.text = news.title
            // Solo la fecha de publicación, sin la hora ("18 nov 2026").
            binding.tvNewsDate.text = formatNewsDate(binding.root.context, news.pubDate)

            val imageUrl = news.imageUrl
            if (imageUrl != null) {
                binding.ivNewsImage.visibility = View.VISIBLE
                binding.ivNewsImage.load(imageUrl) {
                    crossfade(true)
                    // Si la imagen no llega, el recuadro desaparece en vez de quedar vacío.
                    listener(onError = { _, _ ->
                        binding.ivNewsImage.visibility = View.GONE
                    })
                }
            } else {
                // Feed sin imagen en la nota: no se muestra el recuadro.
                binding.ivNewsImage.visibility = View.GONE
            }

            binding.root.setOnClickListener {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(news.link))
                it.context.startActivity(intent)
            }
        }
    }

    /** Compara noticias para que el RecyclerView solo actualice las que cambiaron. */
    class NewsDiffCallback : DiffUtil.ItemCallback<NewsItem>() {
        /** Comprueba si ambos ítems son la misma noticia. */
        override fun areItemsTheSame(oldItem: NewsItem, newItem: NewsItem) = oldItem.link == newItem.link
        /** Comprueba si ambos ítems tienen el mismo contenido. */
        override fun areContentsTheSame(oldItem: NewsItem, newItem: NewsItem) = oldItem == newItem
    }
}

/** Muestra el `pubDate` RSS como fecha localizada sin hora; si no se parsea, el texto tal cual. */
private fun formatNewsDate(context: Context, pubDate: String): String {
    val millis = parsePubDate(pubDate) ?: return pubDate
    return DateUtils.formatDateTime(context, millis, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH)
}

/** Convierte un `pubDate` RSS en milisegundos; null si ningún patrón encaja. */
private fun parsePubDate(pubDate: String): Long? {
    val patterns = arrayOf(
        "EEE, dd MMM yyyy HH:mm:ss Z", // RFC 822 numérico: -0600
        "EEE, dd MMM yyyy HH:mm:ss z", // RFC 822 con zona: GMT, UTC
        "EEE, dd MMM yyyy HH:mm Z",
        "yyyy-MM-dd'T'HH:mm:ssXXX"     // ISO-8601, por si algún feed lo usa
    )
    for (pattern in patterns) {
        try {
            val format = SimpleDateFormat(pattern, Locale.US)
            format.isLenient = false
            format.parse(pubDate)?.let { return it.time }
        } catch (_: Exception) {
            // Siguiente patrón
        }
    }
    return null
}
