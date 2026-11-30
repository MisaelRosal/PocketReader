package com.rosales.pocketreader.ui.home

import android.annotation.SuppressLint
import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.text.format.DateUtils
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import coil.load
import com.rosales.pocketreader.R
import com.rosales.pocketreader.data.local.AppDatabase
import com.rosales.pocketreader.data.local.ComicBook
import com.rosales.pocketreader.databinding.FragmentHomeBinding
import com.rosales.pocketreader.data.network.RssParser
import com.rosales.pocketreader.ui.main.ComicLibraryAdapter
import com.rosales.pocketreader.ui.reader.ReaderActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.io.File

class HomeFragment : Fragment() {

    private var _binding: FragmentHomeBinding? = null
    private val binding get() = _binding!!

    private lateinit var recentAdapter: ComicLibraryAdapter
    private lateinit var newsAdapter: NewsAdapter
    private var allComics = listOf<ComicBook>()

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentHomeBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        setupRecentRecyclerView()
        setupSearchBox()
        observeComicsFromDatabase()
        setupNewsRecyclerView()
        fetchNews()
    }

    /** Configura la lista horizontal de cómics recientes de la pantalla de inicio. */
    private fun setupRecentRecyclerView() {
        binding.rvRecentComics.layoutManager = LinearLayoutManager(requireContext(), LinearLayoutManager.HORIZONTAL, false)
        
        recentAdapter = ComicLibraryAdapter(
            onComicClick = { comicClickeado ->
                val intent = Intent(requireContext(), ReaderActivity::class.java).apply {
                    putExtra("EXTRA_COMIC_ID", comicClickeado.id.toString())
                    putExtra("EXTRA_START_PAGE", comicClickeado.currentPage)
                }
                startActivity(intent)
            },
            onComicLongClick = {
                // El long click no hace nada en el Home; se gestiona en la biblioteca.
            }
        )
        // Se asigna el adaptador de portadas a la lista de recientes.
        binding.rvRecentComics.adapter = recentAdapter
    }

    private fun setupSearchBox() {
        binding.etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val query = s.toString().trim()
                if (query.isNotEmpty()) {
                    val filtered = allComics.filter { it.title.contains(query, ignoreCase = true) }
                    recentAdapter.submitList(filtered)
                } else {
                    // Si está vacío, muestra los 5 más recientes
                    recentAdapter.submitList(allComics.take(5))
                }
            }
        })
    }

    private fun observeComicsFromDatabase() {
        val database = AppDatabase.getDatabase(requireContext())
        viewLifecycleOwner.lifecycleScope.launch {
            database.comicDao().getAllComics().collectLatest { comicsList ->
                allComics = comicsList
                updateMiniStatsAndContinueReading()
                
                // Si no hay búsqueda activa, muestra los 5 más recientes
                if (binding.etSearch.text.isNullOrEmpty()) {
                    recentAdapter.submitList(allComics.take(5))
                }
            }
        }
    }

    private fun setupNewsRecyclerView() {
        binding.rvNews.layoutManager = LinearLayoutManager(requireContext())
        newsAdapter = NewsAdapter()
        binding.rvNews.adapter = newsAdapter
    }

    private fun fetchNews() {
        val appContext = requireContext().applicationContext
        binding.shimmerNews.visibility = View.VISIBLE
        binding.shimmerNews.startShimmer()
        binding.rvNews.visibility = View.GONE
        binding.tvNewsError.visibility = View.GONE

        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val news = RssParser.fetchNews("https://bleedingcool.com/comics/feed/")
                // Si la vista se destruyó mientras se descargaba, no queda nada que actualizar.
                val bind = _binding ?: return@launch

                // Offline-first: lo nuevo se guarda en caché y, sin conexión, se muestran los artículos guardados.
                if (news.isNotEmpty()) {
                    RssParser.cacheNews(appContext, news)
                }
                val visible = if (news.isNotEmpty()) news
                else RssParser.loadCachedNews(appContext)

                if (visible.isNotEmpty()) {
                    newsAdapter.submitList(visible.take(6)) // Solo las 6 mas recientes
                    bind.shimmerNews.stopShimmer()
                    bind.shimmerNews.visibility = View.GONE
                    bind.rvNews.visibility = View.VISIBLE
                } else {
                    showNewsError()
                }
            } catch (e: CancellationException) {
                // La cancelación no es un error: la pantalla se cerró y la corrutina termina sin tocar la UI.
                throw e
            } catch (_: Exception) {
                // Sin red también se intenta la caché local antes de dar error.
                val cached = RssParser.loadCachedNews(appContext)
                if (cached.isNotEmpty()) {
                    val bind = _binding ?: return@launch
                    newsAdapter.submitList(cached.take(6))
                    bind.shimmerNews.stopShimmer()
                    bind.shimmerNews.visibility = View.GONE
                    bind.rvNews.visibility = View.VISIBLE
                } else {
                    showNewsError()
                }
            }
        }
    }

    private fun showNewsError() {
        // Defensa ante una vista ya destruida: simplemente no se actualiza nada.
        val bind = _binding ?: return
        bind.shimmerNews.stopShimmer()
        bind.shimmerNews.visibility = View.GONE
        bind.tvNewsError.visibility = View.VISIBLE
    }

    @SuppressLint("SetTextI18n")
    private fun updateMiniStatsAndContinueReading() {
        // Mismo criterio que Estadísticas: solo cuenta como leído un cómic abierto alguna vez (lastRead > 0).
        val opened = allComics.filter { it.lastRead > 0L }
        val total = allComics.size
        val finished = opened.count { it.totalPages > 0 && it.currentPage >= it.totalPages - 1 }
        val reading = opened.size - finished

        binding.tvStatMiniTotal.text = total.toString()
        binding.tvStatMiniFinished.text = finished.toString()
        binding.tvStatMiniReading.text = reading.toString()

        val lastRead = allComics.filter { it.lastRead > 0L }.maxByOrNull { it.lastRead }
        if (lastRead != null && lastRead.totalPages > 0 &&
            lastRead.currentPage > 0 && lastRead.currentPage < lastRead.totalPages - 1
        ) {
            binding.tvContinueLabel.visibility = View.VISIBLE
            binding.cvContinueReading.visibility = View.VISIBLE

            binding.tvContinueTitle.text = lastRead.title

            // Última actividad en formato relativo ("Abierto hace 2 meses")
            binding.tvContinueLastRead.text = "Abierto " + DateUtils.getRelativeTimeSpanString(
                lastRead.lastRead, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS
            )

            val pct = ((lastRead.currentPage + 1).toFloat() / lastRead.totalPages.toFloat() * 100).toInt()
            binding.tvContinuePages.text =
                "${lastRead.currentPage + 1}/${lastRead.totalPages} páginas"
            binding.tvContinueProgress.text = "$pct%"
            binding.pbContinueProgress.progress = pct

            val coverPath = lastRead.coverFilePath
            if (coverPath != null) {
                binding.ivContinueCover.load(File(coverPath)) {
                    crossfade(true)
                    error(R.drawable.ic_cover_placeholder)
                }
            } else {
                binding.ivContinueCover.setImageResource(R.drawable.ic_cover_placeholder)
            }

            // La tarjeta entera y el botón píldora abren el cómic donde se dejó.
            val openComic = {
                val intent = Intent(requireContext(), ReaderActivity::class.java).apply {
                    putExtra("EXTRA_COMIC_ID", lastRead.id.toString())
                    putExtra("EXTRA_START_PAGE", lastRead.currentPage)
                }
                startActivity(intent)
            }
            binding.cvContinueReading.setOnClickListener { openComic() }
            binding.btnContinueReading.setOnClickListener { openComic() }
        } else {
            binding.tvContinueLabel.visibility = View.GONE
            binding.cvContinueReading.visibility = View.GONE
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}