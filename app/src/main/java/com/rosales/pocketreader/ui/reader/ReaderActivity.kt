package com.rosales.pocketreader.ui.reader

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.util.Log
import android.view.KeyEvent
import android.widget.Toast
import android.widget.SeekBar
import androidx.activity.enableEdgeToEdge
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import androidx.viewpager2.widget.ViewPager2
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.rosales.pocketreader.R
import com.rosales.pocketreader.data.local.AppDatabase
import com.rosales.pocketreader.data.local.DailyStat
import com.rosales.pocketreader.data.local.ReaderPreferences
import com.rosales.pocketreader.databinding.ActivityReaderBinding
import com.rosales.pocketreader.databinding.BottomSheetReaderSettingsBinding
import com.rosales.pocketreader.utils.ComicArchiveHelper
import com.rosales.pocketreader.utils.ComicArchiveReader
import com.rosales.pocketreader.utils.ComicExtractor
import com.rosales.pocketreader.databinding.DialogBookmarksBinding
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import java.time.format.DateTimeFormatter

class ReaderActivity : AppCompatActivity() {

    private lateinit var binding: ActivityReaderBinding
    private var currentComicId: Int? = null
    private var lastViewedPage = 0
    private var archiveReader: ComicArchiveReader? = null

    private lateinit var readerPrefs: ReaderPreferences
    private var volumeKeysEnabled = false
    // Último valor del ajuste "estirar página a pantalla", aplicado al adaptador y a las páginas nuevas.
    private var pageStretch = false
    private var bottomSheetDialog: BottomSheetDialog? = null
    private var isUiVisible = true

    // Estadísticas de la sesión en curso: se acumulan en memoria y se vuelcan a la tabla diaria al salir del lector.
    private val visitedPages = HashSet<Int>()
    private var sessionStartMs = 0L
    private var pendingSeconds = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivityReaderBinding.inflate(layoutInflater)
        setContentView(binding.root)

        // Se arranca con los controles visibles; un toque en el centro entra en modo inmersivo.
        isUiVisible = true
        showSystemUI()

        readerPrefs = ReaderPreferences(this)
        observeSettings()

        ViewCompat.setOnApplyWindowInsetsListener(binding.topAppBarLayout) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(0, systemBars.top, 0, 0)
            insets
        }
        
        ViewCompat.setOnApplyWindowInsetsListener(binding.bottomControlLayout) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val px16 = (16 * resources.displayMetrics.density).toInt()
            v.setPadding(px16, px16, px16, systemBars.bottom + px16)
            insets
        }

        val comicIdString = intent.getStringExtra("EXTRA_COMIC_ID")
        val comicId = comicIdString?.toIntOrNull()
        if (comicId == null) {
            Toast.makeText(this, "No se pudo abrir el cómic.", Toast.LENGTH_LONG).show()
            finish()
            return
        }
        currentComicId = comicId 
        val startPage = intent.getIntExtra("EXTRA_START_PAGE", 0)

        loadComicPages(comicId, startPage)
        
        binding.topToolbar.setNavigationOnClickListener {
            finish()
        }
        
        binding.topToolbar.setOnMenuItemClickListener { menuItem ->
            when (menuItem.itemId) {
                R.id.action_settings -> {
                    showSettingsMenu()
                    true
                }
                R.id.action_add_bookmark -> {
                    addBookmark()
                    true
                }
                R.id.action_view_bookmarks -> {
                    showBookmarks()
                    true
                }
                else -> false
            }
        }
        
        binding.viewPager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                super.onPageSelected(position)
                lastViewedPage = position
                // Cada página distinta visitada cuenta como leída en la sesión.
                visitedPages.add(position)

                val count = binding.viewPager.adapter?.itemCount ?: 0
                if (count > 0) {
                    binding.topToolbar.title = "${position + 1} / $count"
                    binding.seekBarPages.progress = position
                }
            }
        })

        // Un toque alterna las barras; se distingue así del zoom con dos dedos.
        binding.viewPager.getChildAt(0)?.setOnClickListener {
            toggleUiVisibility()
        }

        binding.seekBarPages.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    binding.viewPager.setCurrentItem(progress, false)
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })
    }

    private fun toggleUiVisibility() {
        isUiVisible = !isUiVisible
        val visibility = if (isUiVisible) View.VISIBLE else View.GONE
        binding.topAppBarLayout.visibility = visibility
        binding.bottomControlLayout.visibility = visibility
        if (isUiVisible) {
            showSystemUI()
        } else {
            hideSystemUI()
            bottomSheetDialog?.dismiss()
        }
    }

    private fun addBookmark() {
        val currentKey = "${currentComicId}_bookmarks"
        lifecycleScope.launch {
            val existingBookmarks = readerPrefs.bookmarks.first()
            val bookmarkStr = "${currentKey}_$lastViewedPage"
            if (!existingBookmarks.contains(bookmarkStr)) {
                val newSet = existingBookmarks + bookmarkStr
                readerPrefs.saveBookmarks(newSet)
                Toast.makeText(this@ReaderActivity, getString(R.string.bookmark_added, lastViewedPage + 1), Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun showBookmarks() {
        val currentKey = "${currentComicId}_bookmarks"
        lifecycleScope.launch {
            val existingBookmarks = readerPrefs.bookmarks.first()
            val pages = existingBookmarks.filter { it.startsWith(currentKey) }
                .mapNotNull { it.split("_").last().toIntOrNull() }
                .sorted()
            
            val sheetBinding = DialogBookmarksBinding.inflate(layoutInflater)
            val dialog = BottomSheetDialog(this@ReaderActivity).apply { setContentView(sheetBinding.root) }
            
            sheetBinding.rvBookmarks.layoutManager = LinearLayoutManager(this@ReaderActivity)
            sheetBinding.rvBookmarks.adapter = BookmarkAdapter(pages) { page ->
                binding.viewPager.setCurrentItem(page, false)
                dialog.dismiss()
            }
            
            if (pages.isEmpty()) sheetBinding.tvNoBookmarks.visibility = View.VISIBLE
            dialog.show()
        }
    }

    private fun showSettingsMenu() {
        val sheetBinding = BottomSheetReaderSettingsBinding.inflate(layoutInflater)
        bottomSheetDialog = BottomSheetDialog(this).apply {
            setContentView(sheetBinding.root)
        }

        lifecycleScope.launch {
            val direction = readerPrefs.readingDirection.first()
            val btnId = when (direction) {
                1 -> R.id.btnDirManga
                2 -> R.id.btnDirWebtoon
                else -> R.id.btnDirComic
            }
            sheetBinding.toggleDirection.check(btnId)

            sheetBinding.switchBlueLight.isChecked = readerPrefs.blueLightFilter.first()
            sheetBinding.sliderBlueLight.value = readerPrefs.blueLightIntensity.first()
            sheetBinding.switchKeepScreenOn.isChecked = readerPrefs.keepScreenOn.first()
            sheetBinding.switchVolumeKeys.isChecked = readerPrefs.volumeKeysTurn.first()
            sheetBinding.switchStretchPage.isChecked = readerPrefs.stretchPage.first()
        }

        sheetBinding.toggleDirection.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (isChecked) {
                val dir = when (checkedId) {
                    R.id.btnDirManga -> 1
                    R.id.btnDirWebtoon -> 2
                    else -> 0
                }
                lifecycleScope.launch { readerPrefs.saveReadingDirection(dir) }
            }
        }

        sheetBinding.switchBlueLight.setOnCheckedChangeListener { _, isChecked ->
            lifecycleScope.launch { readerPrefs.saveBlueLightFilter(isChecked) }
        }

        sheetBinding.sliderBlueLight.addOnChangeListener { _, value, _ ->
            lifecycleScope.launch { readerPrefs.saveBlueLightIntensity(value) }
        }

        sheetBinding.switchKeepScreenOn.setOnCheckedChangeListener { _, isChecked ->
            lifecycleScope.launch { readerPrefs.saveKeepScreenOn(isChecked) }
        }

        sheetBinding.switchVolumeKeys.setOnCheckedChangeListener { _, isChecked ->
            lifecycleScope.launch { readerPrefs.saveVolumeKeysTurn(isChecked) }
        }

        sheetBinding.switchStretchPage.setOnCheckedChangeListener { _, isChecked ->
            lifecycleScope.launch { readerPrefs.saveStretchPage(isChecked) }
        }

        bottomSheetDialog?.show()
    }

    private fun observeSettings() {
        lifecycleScope.launch {
            readerPrefs.keepScreenOn.collect { keepOn ->
                if (keepOn) {
                    window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                } else {
                    window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }
        }

        lifecycleScope.launch {
            readerPrefs.readingDirection.collect { direction ->
                when (direction) {
                    0 -> { // Cómic (Izquierda a Derecha)
                        if (binding.viewPager.layoutDirection != View.LAYOUT_DIRECTION_LTR) {
                            binding.viewPager.layoutDirection = View.LAYOUT_DIRECTION_LTR
                            binding.viewPager.adapter = binding.viewPager.adapter
                        }
                        binding.viewPager.orientation = ViewPager2.ORIENTATION_HORIZONTAL
                    }
                    1 -> { // Manga (Derecha a Izquierda)
                        if (binding.viewPager.layoutDirection != View.LAYOUT_DIRECTION_RTL) {
                            binding.viewPager.layoutDirection = View.LAYOUT_DIRECTION_RTL
                            binding.viewPager.adapter = binding.viewPager.adapter
                        }
                        binding.viewPager.orientation = ViewPager2.ORIENTATION_HORIZONTAL
                    }
                    2 -> { // Webtoon (Arriba a Abajo)
                        binding.viewPager.orientation = ViewPager2.ORIENTATION_VERTICAL
                    }
                }
            }
        }

        lifecycleScope.launch {
            readerPrefs.volumeKeysTurn.collect { enabled ->
                volumeKeysEnabled = enabled
            }
        }

        lifecycleScope.launch {
            readerPrefs.stretchPage.collect { stretch ->
                pageStretch = stretch
                (binding.viewPager.adapter as? ComicPagerAdapter)?.stretchToFit = stretch
            }
        }

        lifecycleScope.launch {
            readerPrefs.blueLightFilter.collectLatest { enabled ->
                if (enabled) {
                    readerPrefs.blueLightIntensity.collect { intensity ->
                        binding.vBlueLightFilter.alpha = intensity
                    }
                } else {
                    binding.vBlueLightFilter.alpha = 0f
                }
            }
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (volumeKeysEnabled) {
            when (keyCode) {
                KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_UP -> {
                    val count = binding.viewPager.adapter?.itemCount ?: 0
                    if (count > 0) {
                        val isRtl = binding.viewPager.layoutDirection == View.LAYOUT_DIRECTION_RTL
                        val forwardKey = if (isRtl) KeyEvent.KEYCODE_VOLUME_UP else KeyEvent.KEYCODE_VOLUME_DOWN
                        val backwardKey = if (isRtl) KeyEvent.KEYCODE_VOLUME_DOWN else KeyEvent.KEYCODE_VOLUME_UP
                        
                        when (keyCode) {
                            forwardKey -> {
                                val nextItem = binding.viewPager.currentItem + 1
                                if (nextItem < count) {
                                    binding.viewPager.currentItem = nextItem
                                }
                                return true
                            }
                            backwardKey -> {
                                val prevItem = binding.viewPager.currentItem - 1
                                if (prevItem >= 0) {
                                    binding.viewPager.currentItem = prevItem
                                }
                                return true
                            }
                        }
                    }
                }
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun loadComicPages(comicId: Int, startPage: Int) {
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val comicDao = AppDatabase.getDatabase(this@ReaderActivity).comicDao()
                val comic = comicDao.getComicById(comicId)

                if (comic == null) {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(this@ReaderActivity, "No se encontró el cómic en la base de datos.", Toast.LENGTH_SHORT).show()
                        finish()
                    }
                    return@launch
                }

                val uri = Uri.parse(comic.filePath)
                val tempFile = ComicExtractor.tempFileFor(this@ReaderActivity, comicId)

                // Se reutiliza la copia en caché de la importación; si falta o es ilegible, se recopia desde la URI.
                var opened = openArchive(tempFile)
                if (opened == null || opened.getPageCount() == 0) {
                    opened?.close()
                    ComicArchiveHelper.copyUriToTempFile(this@ReaderActivity, uri, tempFile)
                    opened = openArchive(tempFile)
                }

                if (opened == null || opened.getPageCount() == 0) {
                    opened?.close()
                    withContext(Dispatchers.Main) {
                        Toast.makeText(this@ReaderActivity, "No se pudo abrir el cómic. El archivo está dañado o no es compatible.", Toast.LENGTH_LONG).show()
                        finish()
                    }
                    return@launch
                }

                archiveReader = opened

                // Auto-arreglo de cómics "No extraído": se guarda el conteo real y, si falta, se genera la portada con la primera página.
                val realCount = opened.getPageCount()
                val fresh = comicDao.getComicById(comicId)
                if (fresh != null) {
                    val coverMissing = fresh.coverFilePath == null ||
                        !File(fresh.coverFilePath).exists()
                    if (fresh.totalPages != realCount || coverMissing) {
                        val coverPath = if (coverMissing) {
                            opened.getPageBytes(0)?.let { firstPage ->
                                ComicExtractor.saveCoverFromBytes(
                                    this@ReaderActivity, comicId, firstPage
                                )?.absolutePath
                            } ?: fresh.coverFilePath
                        } else {
                            fresh.coverFilePath
                        }
                        comicDao.updateComic(
                            fresh.copy(totalPages = realCount, coverFilePath = coverPath)
                        )
                    }
                }

                withContext(Dispatchers.Main) {
                    val adapter = ComicPagerAdapter(archiveReader!!)
                    adapter.stretchToFit = pageStretch
                    binding.viewPager.adapter = adapter
                    val count = adapter.itemCount
                    if (count > 0) {
                        binding.seekBarPages.max = count - 1
                        binding.topToolbar.title = "${startPage + 1} / $count"
                    }
                    binding.viewPager.setCurrentItem(startPage, false)
                }
            } catch (e: Exception) {
                // Archivo corrupto o inaccesible: se informa al usuario sin cerrar la aplicación.
                e.printStackTrace()
                Log.e("POCKET_READER", "Error al cargar el cómic: ${e.message}")
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@ReaderActivity, "No se pudo abrir el cómic. El archivo está dañado o no es compatible.", Toast.LENGTH_LONG).show()
                    finish()
                }
            }
        }
    }

    /** Abre el archivo temporal solo si contiene un cómic legible; devuelve null si hay que recopiarlo desde la URI. */
    private fun openArchive(file: File): ComicArchiveReader? {
        if (!file.exists() || file.length() == 0L) return null

        val isCbz = try {
            java.util.zip.ZipFile(file).use { true }
        } catch (e: Exception) {
            false
        }

        return try {
            ComicArchiveReader(file, isCbz)
        } catch (e: Exception) {
            null
        }
    }

    override fun onResume() {
        super.onResume()
        sessionStartMs = System.currentTimeMillis()
    }

    override fun onPause() {
        super.onPause()
        if (sessionStartMs > 0L) {
            pendingSeconds += ((System.currentTimeMillis() - sessionStartMs) / 1000L).toInt()
            sessionStartMs = 0L
        }
        saveProgressToDatabase()
        saveDailyStats()
    }

    override fun onDestroy() {
        super.onDestroy()
        archiveReader?.close()
    }

    /** Vuelca las páginas vistas y el tiempo de la sesión a las estadísticas diarias, acumulando el resto de segundos entre sesiones. */
    private fun saveDailyStats() {
        val pages = visitedPages.size
        val seconds = pendingSeconds
        visitedPages.clear()
        pendingSeconds = 0
        if (pages == 0 && seconds <= 0) return

        val appContext = applicationContext
        val date = LocalDate.now().format(DAILY_DATE_FORMAT)

        CoroutineScope(Dispatchers.IO).launch {
            try {
                val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                val storedDate = prefs.getString(KEY_TIME_REMAINDER_DATE, null)
                val storedRemainder =
                    if (storedDate == date) prefs.getInt(KEY_TIME_REMAINDER_VALUE, 0) else 0
                val totalSeconds = storedRemainder + seconds
                prefs.edit()
                    .putString(KEY_TIME_REMAINDER_DATE, date)
                    .putInt(KEY_TIME_REMAINDER_VALUE, totalSeconds % 60)
                    .apply()

                val minutesToAdd = totalSeconds / 60
                if (minutesToAdd == 0 && pages == 0) return@launch

                val statsDao = AppDatabase.getDatabase(appContext).statsDao()
                val existing = statsDao.getStatForDate(date) ?: DailyStat(date)
                statsDao.insertDailyStat(
                    existing.copy(
                        pagesRead = existing.pagesRead + pages,
                        readingTimeMinutes = existing.readingTimeMinutes + minutesToAdd
                    )
                )
            } catch (e: Exception) {
                Log.e("POCKET_READER", "Error al guardar estadísticas: ${e.message}")
            }
        }
    }

    private fun saveProgressToDatabase() {
        val idToSearch = currentComicId ?: return
        val comicDao = AppDatabase.getDatabase(this).comicDao()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                comicDao.updateComicPage(comicId = idToSearch, page = lastViewedPage, time = System.currentTimeMillis())
            } catch (e: Exception) {
                Log.e("POCKET_READER", "Error al guardar progreso: ${e.message}")
            }
        }
    }

    private fun hideSystemUI() {
        WindowInsetsControllerCompat(window, binding.root).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    private fun showSystemUI() {
        WindowInsetsControllerCompat(window, binding.root).show(WindowInsetsCompat.Type.systemBars())
    }

    companion object {
        private const val PREFS_NAME = "PocketReaderPrefs"
        private const val KEY_TIME_REMAINDER_DATE = "TIME_REMAINDER_DATE"
        private const val KEY_TIME_REMAINDER_VALUE = "TIME_REMAINDER_VALUE"

        /** Mismo formato que usa la vista de Estadísticas para leer las fechas. */
        private val DAILY_DATE_FORMAT: DateTimeFormatter =
            DateTimeFormatter.ofPattern("yyyy-MM-dd")
    }
}
