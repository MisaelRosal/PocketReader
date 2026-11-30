package com.rosales.pocketreader.ui.library

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.text.Editable
import android.text.TextWatcher
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.PopupMenu
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.chip.Chip
import com.rosales.pocketreader.R
import com.rosales.pocketreader.data.local.AppDatabase
import com.rosales.pocketreader.data.local.ComicBook
import com.rosales.pocketreader.databinding.BottomSheetAddCollectionBinding
import com.rosales.pocketreader.databinding.BottomSheetComicOptionsBinding
import com.rosales.pocketreader.databinding.BottomSheetDeleteCollectionBinding
import com.rosales.pocketreader.databinding.BottomSheetDeleteComicBinding
import com.rosales.pocketreader.databinding.BottomSheetEditNameBinding
import com.rosales.pocketreader.databinding.FragmentLibraryBinding
import com.rosales.pocketreader.ui.main.ComicLibraryAdapter
import com.rosales.pocketreader.ui.reader.ReaderActivity
import com.rosales.pocketreader.utils.ComicExtractor
import com.rosales.pocketreader.utils.FolderSync
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Calendar

class LibraryFragment : Fragment() {

    private var _binding: FragmentLibraryBinding? = null
    private val binding get() = _binding!!

    private lateinit var adapter: ComicLibraryAdapter
    private var allComics = listOf<ComicBook>()

    /** Chips de estado seleccionados; vacío = mostrar todo. */
    private var selectedFilterIds: Set<Int> = emptySet()

    private var searchQuery = ""
    private var selectedCollection: String? = null
    private var repairJob: Job? = null

    /** Rangos propios de tamaño y fecha (0 = sin filtro). */
    private var sizeFilter = 0
    private var dateFilter = 0

    /** Mismas preferencias que usan Ajustes y el lector. */
    private val prefs: SharedPreferences
        get() = requireContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentLibraryBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        setupRecyclerView()

        // Deslizar hacia abajo re-sincroniza las carpetas guardadas.
        binding.swipeRefresh.setColorSchemeResources(R.color.pocketreader_yellow)
        binding.swipeRefresh.setProgressBackgroundColorSchemeResource(R.color.pocketreader_ink)
        binding.swipeRefresh.setOnRefreshListener { resyncFromFolders() }

        // Restaura los filtros antes de registrar los listeners, para no disparar un filtrado prematuro.
        restoreSavedFilters()

        // Búsqueda por título dentro de la biblioteca (mismo patrón que Inicio)
        binding.etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                searchQuery = s.toString().trim()
                applyFilters()
            }
        })

        // Selección múltiple de chips de estado; sin ninguno marcado se muestra todo.
        binding.chipGroupFilters.setOnCheckedStateChangeListener { group, _ ->
            selectedFilterIds = group.checkedChipIds.toSet()
            saveFilterSelection()
            applyFilters()
        }

        // El toque solo despliega el menú; el marcado del chip lo decide la elección.
        binding.chipSizeFilter.setOnClickListener { anchor ->
            syncModifierChips()
            showSizeFilterMenu(anchor)
        }
        binding.chipDateFilter.setOnClickListener { anchor ->
            syncModifierChips()
            showDateFilterMenu(anchor)
        }

        observeComicsFromDatabase()
    }

    /** Restaura en los chips los filtros guardados, con A-Z activo por defecto. */
    private fun restoreSavedFilters() {
        // Clave nueva con respaldo a la antigua, para migrar sin perder la selección.
        val hasSaved = prefs.contains(KEY_FILTER_IDS) || prefs.contains(KEY_FILTER_ID)
        // Versión anterior: existe selección pero aún no los rangos nuevos.
        val legacyUpgrade = hasSaved && !prefs.contains(KEY_SIZE_FILTER)

        // Los ids obsoletos se descartan al filtrar: sin estados se muestra todo.
        var restored = if (hasSaved) {
            (prefs.getStringSet(KEY_FILTER_IDS, null)
                ?.mapNotNull { it.toIntOrNull() }?.toSet()
                ?: setOf(prefs.getInt(KEY_FILTER_ID, 0)))
                .filter { it in KNOWN_FILTER_IDS }.toSet()
        } else {
            setOf(R.id.chipSortAlpha) // defecto: sin filtros de estado, A-Z
        }

        // Las versiones viejas podían no tener el orden A-Z marcado.
        if (legacyUpgrade) restored = restored + R.id.chipSortAlpha

        // Rangos de tamaño/fecha (0 = sin filtro; defensa ante basura).
        sizeFilter = prefs.getInt(KEY_SIZE_FILTER, 0).coerceIn(0, 3)
        dateFilter = prefs.getInt(KEY_DATE_FILTER, 0).coerceIn(0, 3)

        binding.chipGroupFilters.clearCheck()
        restored.forEach { binding.chipGroupFilters.check(it) }
        // Texto y marcado de los chips con valor propio ("Tamaño: …").
        syncModifierChips()

        selectedFilterIds = binding.chipGroupFilters.checkedChipIds.toSet()

        selectedCollection = prefs.getString(KEY_COLLECTION, null)
            ?.takeIf { it.isNotEmpty() && it != DEFAULT_COLLECTION }

        // Deja constancia de la migración (A-Z + claves de rangos).
        if (legacyUpgrade) saveFilterSelection()
    }

    /** Guarda la selección actual de filtros para la próxima apertura. */
    private fun saveFilterSelection() {
        prefs.edit()
            .putStringSet(
                KEY_FILTER_IDS,
                selectedFilterIds.map { it.toString() }.toSet()
            )
            .remove(KEY_FILTER_ID) // clave antigua: ya migrada
            .putInt(KEY_SIZE_FILTER, sizeFilter)
            .putInt(KEY_DATE_FILTER, dateFilter)
            .putString(KEY_COLLECTION, selectedCollection)
            .apply()
    }

    private fun setupRecyclerView() {
        // La biblioteca se muestra siempre en cuadrícula; el orden lo decide el chip "A-Z".
        binding.rvComics.layoutManager = GridLayoutManager(requireContext(), 2)
        adapter = ComicLibraryAdapter(
            onComicClick = { comicClickeado ->
                val intent = Intent(requireContext(), ReaderActivity::class.java).apply {
                    putExtra("EXTRA_COMIC_ID", comicClickeado.id.toString())
                    putExtra("EXTRA_START_PAGE", comicClickeado.currentPage)
                }
                startActivity(intent)
            },
            onComicLongClick = { comicClickeado ->
                showComicOptionsDialog(comicClickeado)
            },
            // Alternativa visual al long-press: botón ⋯ sobre la portada.
            onComicOptionsClick = { comicClickeado ->
                showComicOptionsDialog(comicClickeado)
            }
        )
        binding.rvComics.adapter = adapter
    }

    private fun observeComicsFromDatabase() {
        val database = AppDatabase.getDatabase(requireContext())
        viewLifecycleOwner.lifecycleScope.launch {
            database.comicDao().getAllComics().collectLatest { comicsList ->
                allComics = comicsList
                setupCollectionChips()
                applyFilters()
                startPendingRepairs(comicsList)
                backfillMissingSizes(comicsList)
            }
        }
    }

    /** Repara en segundo plano los cómics sin extraer (sin páginas ni portada). */
    private fun startPendingRepairs(comics: List<ComicBook>) {
        if (repairJob?.isActive == true) return

        val pending = comics.filter {
            (it.totalPages <= 0 || it.coverFilePath == null) &&
                it.id !in repairAttempted
        }
        if (pending.isEmpty()) return

        val appContext = requireContext().applicationContext
        repairJob = viewLifecycleOwner.lifecycleScope.launch {
            for (comic in pending) {
                try {
                    // La extensión decide por el nombre del documento, como en el escáner.
                    val isCbz = Uri.parse(comic.filePath).lastPathSegment
                        ?.endsWith(".cbz", ignoreCase = true) ?: true

                    val result = ComicExtractor.extractCoverAndCountPages(
                        context = appContext,
                        comicUri = Uri.parse(comic.filePath),
                        comicId = comic.id,
                        isCbz = isCbz,
                        // No se conserva la copia: el lector la recrea al abrir.
                        keepTempFile = false
                    )

                    val extracted = result.getOrNull()
                    if (extracted != null) {
                        val dao = AppDatabase.getDatabase(appContext).comicDao()
                        val current = dao.getComicById(comic.id)
                        if (current != null) {
                            dao.updateComic(
                                current.copy(
                                    totalPages = extracted.totalPages,
                                    coverFilePath = extracted.coverFile?.absolutePath
                                        ?: current.coverFilePath
                                )
                            )
                        }
                    } else {
                        repairAttempted.add(comic.id)
                        Log.w(
                            "POCKET_READER",
                            "No se pudo reparar '${comic.title}': " +
                                result.exceptionOrNull()?.message
                        )
                    }
                } catch (e: CancellationException) {
                    // La vista se cerró a mitad: no cuenta como fallo.
                    throw e
                } catch (e: Exception) {
                    repairAttempted.add(comic.id)
                    Log.w("POCKET_READER", "Error al reparar '${comic.title}': ${e.message}")
                }
            }
        }
    }

    /** Completa el tamaño en bytes de los cómics que lo tienen en 0. */
    private fun backfillMissingSizes(comics: List<ComicBook>) {
        val pending = comics.filter {
            it.fileSize <= 0 && it.id !in sizeLookupAttempted
        }
        if (pending.isEmpty()) return

        val appContext = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
            val dao = AppDatabase.getDatabase(appContext).comicDao()
            for (comic in pending) {
                sizeLookupAttempted.add(comic.id)
                val size = queryComicSize(appContext, comic.filePath)
                if (size > 0) {
                    val current = dao.getComicById(comic.id) ?: continue
                    if (current.fileSize <= 0) {
                        dao.updateComic(current.copy(fileSize = size))
                    }
                }
            }
        }
    }

    /** Tamaño en bytes del archivo apuntado por [path] (URI SAF o ruta). */
    private fun queryComicSize(context: Context, path: String): Long = try {
        val uri = Uri.parse(path)
        if (uri.scheme == "content") {
            context.contentResolver
                .query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(OpenableColumns.SIZE)
                        if (idx >= 0 && !cursor.isNull(idx)) cursor.getLong(idx) else 0L
                    } else 0L
                } ?: 0L
        } else {
            File(path).takeIf { it.exists() }?.length() ?: 0L
        }
    } catch (e: Exception) {
        Log.w("POCKET_READER", "No se pudo leer el tamaño de '$path': ${e.message}")
        0L
    }

    private fun setupCollectionChips() {
        // "General" no se ofrece como chip: "Todas" ya muestra todos los cómics.
        val collections = allComics
            .mapNotNull { it.collectionName }
            .filter { it != DEFAULT_COLLECTION }
            .distinct()
            .sorted()

        // Si la colección guardada ya no existe, se limpia el filtro.
        if (selectedCollection != null && selectedCollection !in collections) {
            selectedCollection = null
            saveFilterSelection()
        }

        binding.chipGroupCollections.removeAllViews()

        val chipAll = com.google.android.material.chip.Chip(requireContext()).apply {
            text = "Todas"
            isCheckable = true
            isChecked = selectedCollection == null
            setOnClickListener {
                selectedCollection = null
                saveFilterSelection()
                applyFilters()
            }
        }
        binding.chipGroupCollections.addView(chipAll)

        collections.forEach { col ->
            val chip = com.google.android.material.chip.Chip(requireContext()).apply {
                text = col
                isCheckable = true
                isChecked = selectedCollection == col
                setOnClickListener {
                    selectedCollection = col
                    saveFilterSelection()
                    applyFilters()
                }
                // Mantener presionado ofrece eliminar la colección.
                setOnLongClickListener {
                    showDeleteCollectionSheet(col)
                    true
                }
            }
            binding.chipGroupCollections.addView(chip)
        }
    }

    private fun applyFilters() {
        var filteredList = allComics

        // Filtros de estado combinables (unión); sin ninguno no se filtra por estado.
        val states = selectedFilterIds.filter { it !in MODIFIER_FILTER_IDS }
        if (states.isNotEmpty()) {
            filteredList = filteredList.filter { comic ->
                states.any { matchesState(comic, it) }
            }
        }

        // Rango de tamaño: los sin tamaño conocido no entran en ningún rango.
        if (sizeFilter != 0) {
            val mb = 1024L * 1024L
            filteredList = filteredList.filter { comic ->
                when (sizeFilter) {
                    1 -> comic.fileSize in 1L until 20 * mb     // < 20 MB
                    2 -> comic.fileSize in 20 * mb..100 * mb    // 20–100 MB
                    3 -> comic.fileSize > 100 * mb              // > 100 MB
                    else -> true
                }
            }
        }

        // Rango de fecha: los sin fecha no entran en ningún rango.
        if (dateFilter != 0) {
            val now = System.currentTimeMillis()
            val thirtyDays = now - 30L * 24 * 60 * 60 * 1000
            val oneYear = now - 365L * 24 * 60 * 60 * 1000
            val yearStart = Calendar.getInstance().apply {
                set(Calendar.DAY_OF_MONTH, 1)
                set(Calendar.MONTH, Calendar.JANUARY)
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis
            filteredList = filteredList.filter { comic ->
                when (dateFilter) {
                    1 -> comic.addedDate in 1L..thirtyDays  // últimos 30 días
                    2 -> comic.addedDate >= yearStart       // este año
                    3 -> comic.addedDate in 1L..oneYear     // más de 1 año
                    else -> true
                }
            }
        }

        // Filtrar por colección (nunca puede ser "General": ya no es chip)
        if (selectedCollection != null) {
            filteredList = filteredList.filter {
                (it.collectionName ?: DEFAULT_COLLECTION) == selectedCollection
            }
        }

        // Búsqueda por título (insensible a mayúsculas)
        if (searchQuery.isNotEmpty()) {
            filteredList = filteredList.filter { it.title.contains(searchQuery, ignoreCase = true) }
        }

        // Orden alfabético si "A-Z" está activo; si no, el orden de la consulta.
        if (R.id.chipSortAlpha in selectedFilterIds) {
            filteredList = filteredList.sortedBy { it.title.lowercase() }
        }

        // Solo se envía a la cuadrícula si el resultado cambió.
        if (filteredList != adapter.currentList) {
            adapter.submitList(filteredList)
        }

        if (filteredList.isEmpty()) {
            // Sin coincidencias se oculta la cuadrícula y se avisa al usuario.
            binding.tvEmptyLibrary.text = if (allComics.isEmpty()) {
                "Tu biblioteca está vacía. Importa cómics para empezar."
            } else {
                "No se encontraron cómics con los filtros actuales."
            }
            binding.tvEmptyLibrary.visibility = View.VISIBLE
            binding.rvComics.visibility = View.GONE
        } else {
            binding.tvEmptyLibrary.visibility = View.GONE
            binding.rvComics.visibility = View.VISIBLE
        }
    }

    /** ¿Cumple el cómic el estado que representa este chip? */
    private fun matchesState(comic: ComicBook, filterId: Int): Boolean = when (filterId) {
        R.id.chipReading -> comic.currentPage > 0 && comic.currentPage < comic.totalPages - 1
        R.id.chipUnread -> comic.currentPage == 0
        R.id.chipFinished -> comic.totalPages > 0 && comic.currentPage >= comic.totalPages - 1
        else -> false
    }

    /** Muestra el menú de rangos de tamaño anclado al chip y aplica la elección. */
    private fun showSizeFilterMenu(anchor: View) {
        val popup = PopupMenu(requireContext(), anchor)
        val menu = popup.menu
        SIZE_MENU.forEach { (value, label) -> menu.add(0, value, value, label) }
        menu.setGroupCheckable(0, true, true)
        menu.findItem(sizeFilter)?.isChecked = true

        popup.setOnMenuItemClickListener { item ->
            sizeFilter = item.itemId
            syncModifierChips()
            saveFilterSelection()
            applyFilters()
            true
        }
        popup.show()
    }

    /** Menú de rangos de FECHA de adición (mismo esquema que el de tamaño). */
    private fun showDateFilterMenu(anchor: View) {
        val popup = PopupMenu(requireContext(), anchor)
        val menu = popup.menu
        DATE_MENU.forEach { (value, label) -> menu.add(0, value, value, label) }
        menu.setGroupCheckable(0, true, true)
        menu.findItem(dateFilter)?.isChecked = true

        popup.setOnMenuItemClickListener { item ->
            dateFilter = item.itemId
            syncModifierChips()
            saveFilterSelection()
            applyFilters()
            true
        }
        popup.show()
    }

    /** Sincroniza el marcado y el texto de los chips de tamaño y fecha con los rangos activos. */
    private fun syncModifierChips() {
        binding.chipSizeFilter.isChecked = sizeFilter != 0
        binding.chipSizeFilter.text = if (sizeFilter != 0) {
            "Tamaño: ${SIZE_MENU.first { it.first == sizeFilter }.second}"
        } else {
            "Tamaño"
        }

        binding.chipDateFilter.isChecked = dateFilter != 0
        binding.chipDateFilter.text = if (dateFilter != 0) {
            "Fecha: ${DATE_MENU.first { it.first == dateFilter }.second}"
        } else {
            "Fecha"
        }
    }

    /** Abre el bottom sheet con las opciones del cómic (estilo de la app). */
    private fun showComicOptionsDialog(comic: ComicBook) {
        val sheet = BottomSheetComicOptionsBinding.inflate(layoutInflater)
        val dialog = BottomSheetDialog(requireContext()).apply { setContentView(sheet.root) }

        sheet.tvOptionsTitle.text = comic.title

        // Subtítulo con el progreso actual, si la BD conoce el recuento de páginas.
        if (comic.totalPages > 0) {
            val pct = ((comic.currentPage + 1).toFloat() / comic.totalPages * 100).toInt()
            sheet.tvOptionsSubtitle.text =
                "Página ${comic.currentPage + 1} de ${comic.totalPages} · $pct%"
            sheet.tvOptionsSubtitle.visibility = View.VISIBLE
        } else {
            sheet.tvOptionsSubtitle.visibility = View.GONE
        }

        // Sin recuento de páginas no tiene sentido marcarlo como leído.
        sheet.rowMarkRead.visibility = if (comic.totalPages > 0) View.VISIBLE else View.GONE

        // "Quitar de colección" solo se muestra si el cómic tiene colección propia.
        val currentCollection = comic.collectionName?.takeIf { it != DEFAULT_COLLECTION }
        sheet.rowRemoveCollection.visibility =
            if (currentCollection != null) View.VISIBLE else View.GONE

        sheet.rowEditName.setOnClickListener {
            dialog.dismiss()
            showEditNameSheet(comic)
        }
        sheet.rowAddCollection.setOnClickListener {
            dialog.dismiss()
            showAddToCollectionSheet(comic)
        }
        sheet.rowRemoveCollection.setOnClickListener {
            dialog.dismiss()
            updateComicCollection(comic, null)
        }
        sheet.rowMarkRead.setOnClickListener {
            dialog.dismiss()
            markComicRead(comic, read = true)
        }
        sheet.rowMarkUnread.setOnClickListener {
            dialog.dismiss()
            markComicRead(comic, read = false)
        }
        sheet.rowDelete.setOnClickListener {
            dialog.dismiss()
            showDeleteConfirmationSheet(comic)
        }

        dialog.show()
    }

    /** Marca el cómic como leído o no leído; la cuadrícula se refresca sola. */
    private fun markComicRead(comic: ComicBook, read: Boolean) {
        val database = AppDatabase.getDatabase(requireContext())
        lifecycleScope.launch(Dispatchers.IO) {
            if (read && comic.totalPages > 0) {
                database.comicDao().updateComicPage(
                    comic.id, comic.totalPages - 1, System.currentTimeMillis()
                )
            } else {
                database.comicDao().updateComicPage(comic.id, 0, 0L)
            }
            withContext(Dispatchers.Main) {
                Toast.makeText(
                    requireContext(),
                    if (read) "Marcado como leído" else "Marcado como no leído",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    /** Abre la hoja para mover el cómic a otra colección o crear una nueva. */
    private fun showAddToCollectionSheet(comic: ComicBook) {
        val sheet = BottomSheetAddCollectionBinding.inflate(layoutInflater)
        val dialog = BottomSheetDialog(requireContext()).apply { setContentView(sheet.root) }

        // La colección actual del cómic no se ofrece de nuevo.
        val current = comic.collectionName?.takeIf { it != DEFAULT_COLLECTION }
        sheet.tvCollectionComic.text = if (current != null) {
            "${comic.title}\nColección actual: $current"
        } else {
            comic.title
        }

        // Sin "General": es la colección por defecto y ya no es un filtro.
        val existing = allComics
            .mapNotNull { it.collectionName }
            .filter { it != DEFAULT_COLLECTION && it != current }
            .distinct()
            .sorted()

        var selectedCollection: String? = null
        var createNew = false
        val chipViews = ArrayList<Chip>()

        fun refreshActionState() {
            sheet.btnAddCollection.isEnabled = createNew || selectedCollection != null
        }

        fun selectChip(chosen: Chip) {
            // Selección visual única aunque el ChipGroup no la imponga.
            for (chip in chipViews) chip.isChecked = (chip === chosen)
        }

        fun addChip(label: String): Chip {
            val chip = layoutInflater.inflate(
                R.layout.item_collection_chip, sheet.chipGroupCollections, false
            ) as Chip
            chip.text = label
            chipViews.add(chip)
            sheet.chipGroupCollections.addView(chip)
            return chip
        }

        existing.forEach { name ->
            val chip = addChip(name)
            chip.setOnClickListener {
                createNew = false
                selectedCollection = name
                selectChip(chip)
                sheet.inputNewCollection.visibility = View.GONE
                sheet.inputNewCollection.error = null
                refreshActionState()
            }
        }

        val newChip = addChip("+ Crear nueva colección")
        newChip.setOnClickListener {
            createNew = true
            selectedCollection = null
            selectChip(newChip)
            sheet.inputNewCollection.visibility = View.VISIBLE
            sheet.inputNewCollection.error = null
            sheet.editNewCollection.requestFocus()
            sheet.editNewCollection.post {
                val imm = context
                    ?.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                imm?.showSoftInput(sheet.editNewCollection, 0)
            }
            refreshActionState()
        }

        sheet.btnCancel.setOnClickListener { dialog.dismiss() }

        sheet.btnAddCollection.setOnClickListener {
            if (createNew) {
                val name = sheet.editNewCollection.text?.toString()?.trim().orEmpty()
                if (name.isEmpty()) {
                    sheet.inputNewCollection.error = "Escribe un nombre"
                } else {
                    dialog.dismiss()
                    updateComicCollection(comic, name)
                }
            } else {
                selectedCollection?.let { chosen ->
                    dialog.dismiss()
                    updateComicCollection(comic, chosen)
                }
            }
        }

        // "Hecho" del teclado ejecuta la misma acción que "Agregar".
        sheet.editNewCollection.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                sheet.btnAddCollection.performClick()
                true
            } else false
        }

        dialog.show()
    }

    /** Asigna o quita la colección del cómic, avisando si ya está en ella. */
    private fun updateComicCollection(comic: ComicBook, colName: String?) {
        val current = comic.collectionName?.takeIf { it != DEFAULT_COLLECTION }

        if (colName != null && current == colName) {
            Toast.makeText(
                requireContext(),
                "El cómic ya está en '$colName'",
                Toast.LENGTH_SHORT
            ).show()
            return
        }

        val database = AppDatabase.getDatabase(requireContext())
        lifecycleScope.launch(Dispatchers.IO) {
            database.comicDao().updateComicCollection(comic.id, colName)
            withContext(Dispatchers.Main) {
                Toast.makeText(
                    requireContext(),
                    if (colName == null) "Cómic quitado de la colección"
                    else "Agregado a '$colName'",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    /** Abre la confirmación para eliminar una colección sin borrar archivos. */
    private fun showDeleteCollectionSheet(collectionName: String) {
        val sheet = BottomSheetDeleteCollectionBinding.inflate(layoutInflater)
        val dialog = BottomSheetDialog(requireContext()).apply { setContentView(sheet.root) }

        val count = allComics.count { it.collectionName == collectionName }
        sheet.tvDeleteMessage.text = if (count > 0) {
            "Se eliminará \"$collectionName\" y sus $count cómic" +
                (if (count == 1) "" else "s") +
                " volverán a \"Todas\". Los archivos no se borran."
        } else {
            "Se eliminará \"$collectionName\". Los archivos no se borran."
        }

        sheet.btnCancel.setOnClickListener { dialog.dismiss() }
        sheet.btnDelete.setOnClickListener {
            dialog.dismiss()
            deleteCollection(collectionName)
        }

        dialog.show()
    }

    /** Elimina la colección de la BD y vuelve el filtro a "Todas" si estaba activa. */
    private fun deleteCollection(collectionName: String) {
        val appContext = requireContext().applicationContext
        val database = AppDatabase.getDatabase(appContext)

        lifecycleScope.launch(Dispatchers.IO) {
            database.comicDao().clearCollection(collectionName)
            withContext(Dispatchers.Main) {
                if (selectedCollection == collectionName) {
                    selectedCollection = null
                    saveFilterSelection()
                    // La vista puede haberse destruido mientras se escribía.
                    if (_binding != null) applyFilters()
                }
                Toast.makeText(appContext, "Colección eliminada", Toast.LENGTH_SHORT).show()
            }
        }
    }

    /** Abre la hoja para renombrar el cómic en la biblioteca y el archivo. */
    private fun showEditNameSheet(comic: ComicBook) {
        val sheet = BottomSheetEditNameBinding.inflate(layoutInflater)
        val dialog = BottomSheetDialog(requireContext()).apply { setContentView(sheet.root) }
        val imm = requireContext()
            .getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager

        sheet.editComicName.setText(comic.title)
        sheet.editComicName.setSelection(sheet.editComicName.text?.length ?: 0)

        sheet.btnCancel.setOnClickListener { dialog.dismiss() }
        sheet.btnSave.setOnClickListener {
            val newTitle = sheet.editComicName.text?.toString()?.trim().orEmpty()
            if (newTitle.isEmpty()) {
                sheet.inputName.error = "Escribe un nombre"
            } else {
                sheet.inputName.error = null
                dialog.dismiss()
                renameComic(comic, newTitle)
            }
        }
        dialog.setOnDismissListener {
            imm?.hideSoftInputFromWindow(sheet.editComicName.windowToken, 0)
        }

        dialog.show()

        // Teclado automático con el texto seleccionado para escribir el nombre nuevo.
        sheet.editComicName.requestFocus()
        sheet.editComicName.post {
            imm?.showSoftInput(sheet.editComicName, 0)
        }
    }

    /** Renombra el cómic en la biblioteca e intenta renombrar el archivo real. */
    private fun renameComic(comic: ComicBook, newTitle: String) {
        val appContext = requireContext().applicationContext
        lifecycleScope.launch(Dispatchers.IO) {
            val dao = AppDatabase.getDatabase(appContext).comicDao()
            val newUri = renameComicFile(appContext, comic, newTitle)
            val updated = comic.copy(
                title = newTitle,
                filePath = newUri?.toString() ?: comic.filePath
            )
            dao.updateComic(updated)

            withContext(Dispatchers.Main) {
                if (newUri == null) {
                    // La biblioteca refleja el nombre pero el archivo no cambió.
                    Toast.makeText(
                        appContext,
                        "Nombre actualizado, pero el archivo no se pudo renombrar",
                        Toast.LENGTH_LONG
                    ).show()
                } else {
                    Toast.makeText(appContext, "Nombre actualizado", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    /** Renombra el archivo conservando la extensión; devuelve la URI nueva o null. */
    private fun renameComicFile(context: Context, comic: ComicBook, newTitle: String): Uri? {
        val oldUri = Uri.parse(comic.filePath)
        val oldName = documentDisplayName(context, oldUri) ?: return null

        val extension = oldName.substringAfterLast('.', "")
        val safeBase = sanitizeFileName(newTitle)
        val safeName = if (extension.isEmpty()) safeBase else "$safeBase.$extension"
        if (safeName == oldName) return oldUri

        return try {
            if (oldUri.scheme == "content") {
                DocumentsContract.renameDocument(
                    context.contentResolver, oldUri, safeName
                )
            } else {
                // Ruta local (file://): renombrado directo en disco.
                val oldFile = File(comic.filePath)
                val newFile = File(oldFile.parentFile, safeName)
                if (oldFile.exists() && !newFile.exists() && oldFile.renameTo(newFile)) {
                    Uri.fromFile(newFile)
                } else null
            }
        } catch (e: Exception) {
            Log.w("POCKET_READER", "No se pudo renombrar '${comic.title}': ${e.message}")
            null
        }
    }

    /** Nombre visible del archivo apuntado por [uri] (SAF o ruta local). */
    private fun documentDisplayName(context: Context, uri: Uri): String? {
        if (uri.scheme == "content") {
            try {
                context.contentResolver
                    .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use { cursor ->
                        if (cursor.moveToFirst()) {
                            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                            if (idx >= 0 && !cursor.isNull(idx)) return cursor.getString(idx)
                        }
                    }
            } catch (e: Exception) {
                // Fallback al último segmento de la URI.
            }
        }
        val lastSegment = uri.lastPathSegment ?: return null
        val decoded = try {
            java.net.URLDecoder.decode(lastSegment, "UTF-8")
        } catch (e: Exception) {
            lastSegment
        }
        // Los documentos de almacenamiento tienen forma "primary:archivo.cbz".
        return decoded.substringAfterLast(':').takeIf { it.isNotEmpty() }
    }

    /** Quita caracteres prohibidos en nombres de archivo (SAF los rechaza). */
    private fun sanitizeFileName(name: String): String {
        val cleaned = name
            .replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_")
            .trim()
            .trim('.')
            .trim()
        return cleaned.ifEmpty { "comic" }
    }

    /** Abre la confirmación para eliminar el cómic de la biblioteca sin tocar el archivo. */
    private fun showDeleteConfirmationSheet(comic: ComicBook) {
        val sheet = BottomSheetDeleteComicBinding.inflate(layoutInflater)
        val dialog = BottomSheetDialog(requireContext()).apply { setContentView(sheet.root) }

        sheet.tvDeleteMessage.text =
            "¿Estás seguro de que deseas eliminar '${comic.title}' de tu biblioteca? " +
                "El archivo no se borrará."

        sheet.btnCancel.setOnClickListener { dialog.dismiss() }
        sheet.btnDelete.setOnClickListener {
            dialog.dismiss()
            deleteComic(comic)
        }

        dialog.show()
    }

    private fun deleteComic(comic: ComicBook) {
        val appContext = requireContext().applicationContext
        lifecycleScope.launch(Dispatchers.IO) {
            AppDatabase.getDatabase(appContext).comicDao().deleteComic(comic)
            // Se retiran también la portada y la copia en caché.
            val coverFile = File(appContext.filesDir, "covers/${comic.id}_cover.jpg")
            if (coverFile.exists()) {
                coverFile.delete()
            }
            ComicExtractor.tempFileFor(appContext, comic.id).delete()

            withContext(Dispatchers.Main) {
                Toast.makeText(appContext, "Cómic eliminado", Toast.LENGTH_SHORT).show()
            }
        }
    }

    /** Re-sincroniza las carpetas guardadas al deslizar hacia abajo. */
    private fun resyncFromFolders() {
        val appContext = requireContext().applicationContext
        val folders = prefs.getStringSet(KEY_SYNCED_FOLDERS, emptySet())?.toSet() ?: emptySet()

        if (folders.isEmpty()) {
            binding.swipeRefresh.isRefreshing = false
            Toast.makeText(appContext, R.string.sync_no_folders, Toast.LENGTH_LONG).show()
            return
        }

        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val result = FolderSync.sync(appContext, folders)

                val parts = mutableListOf<String>()
                if (result.added > 0) {
                    parts.add(appContext.getString(R.string.folder_scan_result, result.added))
                }
                if (result.renamed > 0) {
                    parts.add(appContext.getString(R.string.folder_scan_renamed, result.renamed))
                }
                if (parts.isEmpty()) {
                    parts.add(
                        if (result.coversPending > 0) {
                            appContext.getString(
                                R.string.folder_scan_backfilled, result.coversPending
                            )
                        } else {
                            appContext.getString(R.string.folder_scan_none)
                        }
                    )
                }
                Toast.makeText(appContext, parts.joinToString("\n"), Toast.LENGTH_LONG).show()
            } catch (e: CancellationException) {
                // La pantalla se cerró mientras sincronizaba: no es un error.
                throw e
            } catch (e: Exception) {
                Log.e("POCKET_READER", "Error al sincronizar carpetas: ${e.message}")
                Toast.makeText(appContext, R.string.folder_scan_error, Toast.LENGTH_LONG).show()
            } finally {
                if (_binding != null) binding.swipeRefresh.isRefreshing = false
            }
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    companion object {
        /** Mismo archivo de preferencias que usan Ajustes, Inicio y el lector. */
        private const val PREFS_NAME = "PocketReaderPrefs"

        /** Clave antigua (un solo filtro): se migra a [KEY_FILTER_IDS]. */
        private const val KEY_FILTER_ID = "LIBRARY_FILTER_ID"
        /** Conjunto de chips de filtro seleccionados (combinables). */
        private const val KEY_FILTER_IDS = "LIBRARY_FILTER_IDS"
        private const val KEY_COLLECTION = "LIBRARY_COLLECTION"

        /** Rango del filtro de tamaño (0 = sin filtro, 1–3 = menú). */
        private const val KEY_SIZE_FILTER = "LIBRARY_SIZE_FILTER"
        /** Rango del filtro de fecha de adición (0 = sin filtro, 1–3). */
        private const val KEY_DATE_FILTER = "LIBRARY_DATE_FILTER"

        /** Carpetas sincronizadas (mismas claves que Ajustes y el "+"). */
        private const val KEY_SYNCED_FOLDERS = "SYNCED_FOLDERS"

        /** Colección por defecto: no se muestra como chip ni como destino. */
        private const val DEFAULT_COLLECTION = "General"

        /** Chips que no son filtros de estado: A-Z = orden; Tamaño/Fecha = rangos. */
        private val MODIFIER_FILTER_IDS = setOf(
            R.id.chipSortAlpha, R.id.chipSizeFilter, R.id.chipDateFilter
        )

        /** Chips válidos al restaurar; los ids obsoletos se descartan. */
        private val KNOWN_FILTER_IDS = intArrayOf(
            R.id.chipReading, R.id.chipUnread, R.id.chipFinished,
            R.id.chipSortAlpha, R.id.chipSizeFilter, R.id.chipDateFilter
        )

        /** Opciones del menú de tamaño: valor (clave del chip) → texto. */
        private val SIZE_MENU = listOf(
            0 to "Todos los tamaños",
            1 to "Menos de 20 MB",
            2 to "20 – 100 MB",
            3 to "Más de 100 MB"
        )

        /** Opciones del menú de fecha de adición: valor → texto. */
        private val DATE_MENU = listOf(
            0 to "Cualquier fecha",
            1 to "Últimos 30 días",
            2 to "Este año",
            3 to "Más de 1 año"
        )

        /** Ids de cómics cuya reparación ya falló en esta sesión. */
        private val repairAttempted: MutableSet<Int> =
            java.util.concurrent.ConcurrentHashMap.newKeySet()

        /** Ids de cómics cuyo tamaño ya se intentó leer del proveedor. */
        private val sizeLookupAttempted: MutableSet<Int> =
            java.util.concurrent.ConcurrentHashMap.newKeySet()
    }
}