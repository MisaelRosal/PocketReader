package com.rosales.pocketreader.ui.main

import android.text.format.DateUtils
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.rosales.pocketreader.data.local.ComicBook
import com.rosales.pocketreader.R
import java.io.File
import java.util.Locale

class ComicLibraryAdapter(
    private val onComicClick: (ComicBook) -> Unit, // Acción al tocar la tarjeta
    private val onComicLongClick: (ComicBook) -> Unit, // Acción al mantener presionado
    // Alternativa visual al long-press (botón ⋯); null = sin botón.
    private val onComicOptionsClick: ((ComicBook) -> Unit)? = null
) : ListAdapter<ComicBook, ComicLibraryAdapter.ComicViewHolder>(ComicDiffCallback()) {

    /** Crea la tarjeta de cómic en cuadrícula. */
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ComicViewHolder {
        // Solo existe la vista en cuadrícula (la de lista se eliminó).
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_comic, parent, false)
        return ComicViewHolder(view)
    }

    /** Vincula el cómic de la posición indicada con su ViewHolder. */
    override fun onBindViewHolder(holder: ComicViewHolder, position: Int) {
        val comic = getItem(position)
        holder.bind(comic)
    }

    inner class ComicViewHolder(view: android.view.View) : RecyclerView.ViewHolder(view) {
        // Obtenemos las referencias manualmente ya que el layout puede ser grid o list
        private val tvComicTitle: android.widget.TextView = view.findViewById(R.id.tvComicTitle)
        private val tvComicMeta: android.widget.TextView = view.findViewById(R.id.tvComicMeta)
        private val tvProgress: android.widget.TextView = view.findViewById(R.id.tvProgress)
        private val pbComicProgress: android.widget.ProgressBar = view.findViewById(R.id.pbComicProgress)
        private val ivComicCover: android.widget.ImageView = view.findViewById(R.id.ivComicCover)
        private val btnComicOptions: android.widget.ImageButton =
            view.findViewById(R.id.btnComicOptions)

        /** Rellena la tarjeta con título, meta, progreso, portada y acciones. */
        fun bind(comic: ComicBook) {
            tvComicTitle.text = comic.title

            // Tamaño y fecha de adición; si el tamaño es desconocido, solo la fecha.
            val meta = buildMeta(itemView.context, comic)
            tvComicMeta.text = meta
            tvComicMeta.visibility = if (meta.isEmpty()) View.GONE else View.VISIBLE

            // Calcula el progreso si las páginas totales son mayores a 0
            if (comic.totalPages > 0) {
                tvProgress.text = "Páginas ${comic.currentPage + 1}/${comic.totalPages}"
                val progressPercentage = ((comic.currentPage.toFloat() + 1) / comic.totalPages.toFloat() * 100).toInt()
                pbComicProgress.progress = progressPercentage
            } else {
                // Estado transitorio que la reparación desbloquea; no es un error.
                tvProgress.text = "Portada pendiente"
                pbComicProgress.progress = 0
            }

            // Carga la portada con Coil y muestra un placeholder si falta o falla.
            val coverPath = comic.coverFilePath
            if (coverPath != null) {
                ivComicCover.load(File(coverPath)) {
                    crossfade(true)
                    placeholder(R.drawable.ic_cover_placeholder)
                    error(R.drawable.ic_cover_placeholder)
                }
            } else {
                ivComicCover.setImageResource(R.drawable.ic_cover_placeholder)
            }

            // Click listener para abrir el lector
            itemView.setOnClickListener {
                onComicClick(comic)
            }
            
            // Long click listener para abrir opciones (editar/eliminar)
            itemView.setOnLongClickListener {
                onComicLongClick(comic)
                true // Consume el evento para que no se dispare también el click normal
            }

            // Botón ⋯ con las mismas opciones que el long-press; consume su toque.
            val optionsHandler = onComicOptionsClick
            if (optionsHandler != null) {
                btnComicOptions.visibility = View.VISIBLE
                btnComicOptions.setOnClickListener { optionsHandler(comic) }
            } else {
                btnComicOptions.visibility = View.GONE
            }
        }
    }

    /** Línea de meta del listado con tamaño y fecha de adición; vacía si no hay nada. */
    private fun buildMeta(context: android.content.Context, comic: ComicBook): String {
        val parts = mutableListOf<String>()

        if (comic.fileSize > 0) parts.add(formatFileSize(comic.fileSize))

        if (comic.addedDate > 0L) {
            parts.add(
                DateUtils.formatDateTime(
                    context, comic.addedDate, DateUtils.FORMAT_ABBREV_MONTH
                )
            )
        }
        return parts.joinToString(" · ")
    }

    /** Tamaño legible con unidades binarias ("820 KB", "12,4 MB"). */
    private fun formatFileSize(bytes: Long): String = when {
        bytes >= 1024L * 1024L ->
            String.format(Locale.getDefault(), "%.1f MB", bytes / (1024.0 * 1024.0))
        bytes >= 1024L ->
            String.format(Locale.getDefault(), "%.1f KB", bytes / 1024.0)
        else -> "$bytes B"
    }

    /** Calcula cuándo debe actualizarse un elemento del RecyclerView. */
    class ComicDiffCallback : DiffUtil.ItemCallback<ComicBook>() {
        /** Comprueba si ambos ítems son el mismo cómic. */
        override fun areItemsTheSame(oldItem: ComicBook, newItem: ComicBook): Boolean {
            return oldItem.id == newItem.id
        }
        /** Comprueba si ambos ítems tienen el mismo contenido. */
        override fun areContentsTheSame(oldItem: ComicBook, newItem: ComicBook): Boolean {
            return oldItem == newItem
        }
    }
}