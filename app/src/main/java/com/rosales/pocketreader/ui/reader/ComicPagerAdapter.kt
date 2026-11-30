package com.rosales.pocketreader.ui.reader

import android.graphics.Bitmap
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import androidx.recyclerview.widget.RecyclerView
import coil.load
import coil.size.Precision
import coil.size.Size
import com.rosales.pocketreader.databinding.ItemComicPageBinding
import com.rosales.pocketreader.utils.ComicArchiveReader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ComicPagerAdapter(
    private val archiveReader: ComicArchiveReader
) : RecyclerView.Adapter<ComicPagerAdapter.PageViewHolder>() {

    inner class PageViewHolder(val binding: ItemComicPageBinding) : RecyclerView.ViewHolder(binding.root)

    /** Páginas actualmente en pantalla, para aplicarles cambios sin recargarlas. */
    private val liveHolders = HashSet<PageViewHolder>()

    /** true estira cada página a toda la pantalla (FIT_XY); false conserva su proporción (FIT_CENTER). */
    var stretchToFit: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            for (holder in liveHolders) {
                holder.binding.ivPage.scaleType = pageScaleType()
            }
        }

    /** Tipo de escala de página según la preferencia stretchToFit. */
    private fun pageScaleType(): ImageView.ScaleType =
        if (stretchToFit) ImageView.ScaleType.FIT_XY else ImageView.ScaleType.FIT_CENTER

    /** Infla la página del cómic con ViewBinding. */
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PageViewHolder {
        val binding = ItemComicPageBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return PageViewHolder(binding)
    }

    /** Número de páginas del archivo. */
    override fun getItemCount(): Int = archiveReader.getPageCount()

    /** Carga la página de la posición desde el archivo y la muestra en el ImageView. */
    override fun onBindViewHolder(holder: PageViewHolder, position: Int) {
        liveHolders.add(holder)
        holder.binding.ivPage.scaleType = pageScaleType()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val imageBytes = archiveReader.getPageBytes(position)
                withContext(Dispatchers.Main) {
                    if (imageBytes != null) {
                        holder.binding.ivPage.load(java.nio.ByteBuffer.wrap(imageBytes)) {
                            // Resolución alta (máx. 3000 px) para que el zoom no pixelice.
                            size(Size(3000, 3000))
                            precision(Precision.INEXACT)
                            bitmapConfig(Bitmap.Config.ARGB_8888)
                            crossfade(true)
                        }
                    } else {
                        holder.binding.ivPage.setImageDrawable(null)
                    }
                }
            } catch (e: Exception) {
                // Nunca dejamos que una página ilegible cierre la aplicación
                e.printStackTrace()
                withContext(Dispatchers.Main) {
                    holder.binding.ivPage.setImageDrawable(null)
                }
            }
        }
        holder.binding.ivPage.setOnClickListener {
            // Propaga el clic al padre para alternar la inmersión.
            holder.itemView.parent?.let { parent -> (parent as? View)?.performClick() }
        }
    }

    /** Olvida el holder cuando su página se recicla. */
    override fun onViewRecycled(holder: PageViewHolder) {
        liveHolders.remove(holder)
        super.onViewRecycled(holder)
    }

    /** Limpia los holders visibles al desacoplarse el adaptador. */
    override fun onDetachedFromRecyclerView(recyclerView: RecyclerView) {
        liveHolders.clear()
        super.onDetachedFromRecyclerView(recyclerView)
    }
}
