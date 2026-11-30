package com.rosales.pocketreader.ui.main

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.provider.Settings
import android.util.Log
import android.view.View
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.rosales.pocketreader.R
import com.rosales.pocketreader.data.local.AppDatabase
import com.rosales.pocketreader.data.local.ComicBook
import com.rosales.pocketreader.databinding.ActivityMainBinding
import com.rosales.pocketreader.ui.home.HomeFragment
import com.rosales.pocketreader.ui.library.LibraryFragment
import com.rosales.pocketreader.ui.reader.ReaderActivity
import com.rosales.pocketreader.ui.settings.SettingsFragment
import com.rosales.pocketreader.ui.statistics.StatisticsFragment
import com.rosales.pocketreader.utils.ComicExtractor
import com.rosales.pocketreader.utils.ComicFolderScanner
import com.rosales.pocketreader.utils.FolderSync
import com.rosales.pocketreader.utils.StoragePermission
import com.rosales.pocketreader.utils.ThemeHelper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding

    // Selector SAF de archivos que otorga permiso de lectura de URI persistente.
    private val filePickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        uri?.let { processSelectedFile(it) }
    }

    // Selector de carpetas (ACTION_OPEN_DOCUMENT_TREE) que reutiliza el permiso de medios.
    private val folderPickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? -> uri?.let { onFolderSelected(it) } }

    // Indica que falta conceder el permiso de medios antes de abrir el selector.
    private var pendingFilePicker = false

    // Selector de carpetas con botón "+".
    private var pendingFolderPicker = false

    // Diálogo "Permiso requerido → Abrir ajustes" para negaciones fijas.
    private var permissionSettingsDialog: AlertDialog? = null

    private val mediaPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val wasPendingFile = pendingFilePicker
        val wasPendingFolder = pendingFolderPicker
        pendingFilePicker = false
        pendingFolderPicker = false
        if (granted) {
            when {
                wasPendingFolder -> folderPickerLauncher.launch(null)
                wasPendingFile -> filePickerLauncher.launch(arrayOf("*/*"))
            }
        } else {
            // Denegado: se repite el permiso o se muestra "Abrir ajustes" si la negación es fija.
            Toast.makeText(this, R.string.media_permission_denied, Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()

        // Aplica el tema guardado o el del sistema antes de crear la vista.
        ThemeHelper.applySavedMode(this)

        // Restaura las peticiones de permiso pendientes antes de super.onCreate.
        pendingFilePicker = savedInstanceState?.getBoolean(STATE_PENDING_FILE_PICKER) ?: false
        pendingFolderPicker = savedInstanceState?.getBoolean(STATE_PENDING_FOLDER_PICKER) ?: false

        super.onCreate(savedInstanceState)

        // Conserva la configuración de Edge-to-Edge
        enableEdgeToEdge()
        
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        // Manejo de Insets adaptado para usar ViewBinding
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, 0) // Quitamos el bottom para que el Navigation Bar pinte detrás
            insets
        }

        // Reserva espacio para la barra de navegación del sistema.
        ViewCompat.setOnApplyWindowInsetsListener(binding.bottomNavigation) { v, insets ->
            val navBars = insets.getInsets(WindowInsetsCompat.Type.navigationBars())
            v.setPadding(v.paddingLeft, v.paddingTop, v.paddingRight, navBars.bottom)
            insets
        }

        // Abre Inicio y, si el intent traía un cómic o "Recordar último archivo" está activo, lo muestra.
        if (savedInstanceState == null) {
            loadFragment(HomeFragment())
            if (!openComicFromIntent(intent)) {
                openLastComicIfEnabled()
            }
        }

        // Configuración de la navegación inferior
        binding.bottomNavigation.setOnItemSelectedListener { item ->
            // Cambiar de pestaña cierra el Speed Dial al instante.
            if (speedDialOpen) closeSpeedDial(animate = false)
            when (item.itemId) {
                R.id.nav_home -> {
                    binding.fabAddComic.show()
                    loadFragment(HomeFragment())
                    true
                }
                R.id.nav_library -> {
                    binding.fabAddComic.show()
                    loadFragment(LibraryFragment())
                    true
                }
                R.id.nav_stats -> {
                    binding.fabAddComic.hide()
                    loadFragment(StatisticsFragment())
                    true
                }
                R.id.nav_settings -> {
                    binding.fabAddComic.hide()
                    loadFragment(SettingsFragment())
                    true
                }
                else -> false
            }
        }

        binding.fabAddComic.setOnClickListener { toggleSpeedDial() }

        // Tocar el fondo oscurecido cierra el despliegue.
        binding.viewSpeedDialScrim.setOnClickListener { closeSpeedDial() }

        // Sub-acciones: ejecutan y cierran el despliegue.
        binding.fabSpeedDialAdd.setOnClickListener {
            closeSpeedDial()
            launchFilePicker()
        }
        binding.fabSpeedDialSync.setOnClickListener {
            closeSpeedDial()
            requestFolderPicker()
        }
    }

    // SPEED DIAL del FAB (+ → ×)
    /** Estado actual del despliegue de sub-acciones. */
    private var speedDialOpen = false

    private fun toggleSpeedDial() {
        if (speedDialOpen) closeSpeedDial() else openSpeedDial()
    }

    /** Despliega el velo, rota el "+" a "×" y muestra los mini-FABs escalonados. */
    private fun openSpeedDial() {
        speedDialOpen = true

        val scrim = binding.viewSpeedDialScrim
        scrim.animate().cancel()
        scrim.isClickable = true
        scrim.alpha = 0f
        scrim.animate().alpha(1f).setDuration(SCRIM_ANIM_MS).start()

        binding.fabAddComic.animate().cancel()
        binding.fabAddComic.animate().rotation(45f).setDuration(FAB_ROTATE_MS).start()

        animateSpeedDialItem(
            binding.fabSpeedDialAdd, binding.tvSpeedDialLabelAdd,
            show = true, startDelay = 0L
        )
        animateSpeedDialItem(
            binding.fabSpeedDialSync, binding.tvSpeedDialLabelSync,
            show = true, startDelay = STAGGER_MS
        )
    }

    /** Contrae el despliegue; con animate = false el cierre es instantáneo. */
    private fun closeSpeedDial(animate: Boolean = true) {
        speedDialOpen = false

        val scrim = binding.viewSpeedDialScrim
        scrim.animate().cancel()
        if (animate) {
            scrim.animate().alpha(0f).setDuration(SCRIM_ANIM_MS)
                .withEndAction { scrim.isClickable = false }
                .start()
        } else {
            scrim.alpha = 0f
            scrim.isClickable = false
        }

        binding.fabAddComic.animate().cancel()
        binding.fabAddComic.animate()
            .rotation(0f)
            .setDuration(if (animate) FAB_ROTATE_MS else 0L)
            .start()

        animateSpeedDialItem(
            binding.fabSpeedDialAdd, binding.tvSpeedDialLabelAdd,
            show = false, startDelay = 0L, animate = animate
        )
        animateSpeedDialItem(
            binding.fabSpeedDialSync, binding.tvSpeedDialLabelSync,
            show = false, startDelay = if (animate) STAGGER_MS else 0L,
            animate = animate
        )
    }

    /** Anima un mini-FAB y su etiqueta entre su posición tras el FAB principal y su reposo. */
    private fun animateSpeedDialItem(
        miniFab: View,
        label: View,
        show: Boolean,
        startDelay: Long,
        animate: Boolean = true
    ) {
        val fallback = (80 * resources.displayMetrics.density).toInt()
        val duration = if (animate) MINI_ANIM_MS else 0L

        miniFab.animate().cancel()
        label.animate().cancel()

        // Cerrado: el sub-botón no es tocable ni anunciable para no interceptar el foco.
        miniFab.isClickable = show
        miniFab.importantForAccessibility =
            if (show) View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
            else View.IMPORTANT_FOR_ACCESSIBILITY_NO

        // Cada vista arranca detrás del FAB principal y termina en su posición real.
        for (view in listOf(miniFab, label)) {
            val offset = (binding.fabAddComic.top - view.top).takeIf { it > 0 } ?: fallback
            if (animate) {
                view.animate()
                    .translationY(if (show) 0f else offset.toFloat())
                    .alpha(if (show) 1f else 0f)
                    .scaleX(if (show) 1f else 0.8f)
                    .scaleY(if (show) 1f else 0.8f)
                    .setStartDelay(startDelay)
                    .setDuration(duration)
                    .start()
            } else {
                view.translationY = if (show) 0f else offset.toFloat()
                view.alpha = if (show) 1f else 0f
                view.scaleX = if (show) 1f else 0.8f
                view.scaleY = if (show) 1f else 0.8f
            }
        }
    }

    /** Abre el selector de carpetas o pide el permiso de medios; muestra Ajustes si está bloqueado. */
    private fun requestFolderPicker() {
        if (StoragePermission.isGranted(this)) {
            folderPickerLauncher.launch(null)
            return
        }
        if (StoragePermission.needsRequest(this) || StoragePermission.canAskAgain(this)) {
            pendingFolderPicker = true
            mediaPermissionLauncher.launch(StoragePermission.required())
        } else {
            showPermissionSettingsDialog()
        }
    }

    /** Abre el buscador de archivos; si el permiso no está concedido, lo solicita o abre Ajustes. */
    private fun launchFilePicker() {
        if (StoragePermission.isGranted(this)) {
            filePickerLauncher.launch(arrayOf("*/*"))
            return
        }
        if (StoragePermission.needsRequest(this) || StoragePermission.canAskAgain(this)) {
            pendingFilePicker = true
            mediaPermissionLauncher.launch(StoragePermission.required())
        } else {
            showPermissionSettingsDialog()
        }
    }

    /** Diálogo cuando el sistema ya no puede pedir el permiso (negación fija). */
    private fun showPermissionSettingsDialog() {
        permissionSettingsDialog = AlertDialog.Builder(this)
            .setTitle(R.string.permission_required_title)
            .setMessage(R.string.permission_blocked_message)
            .setPositiveButton(R.string.permission_open_settings) { _, _ ->
                startActivity(
                    Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", packageName, null)
                    )
                )
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    override fun onDestroy() {
        permissionSettingsDialog?.dismiss()
        permissionSettingsDialog = null
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_PENDING_FILE_PICKER, pendingFilePicker)
        outState.putBoolean(STATE_PENDING_FOLDER_PICKER, pendingFolderPicker)
    }

    companion object {
        private const val STATE_PENDING_FILE_PICKER = "pending_file_picker"
        private const val STATE_PENDING_FOLDER_PICKER = "pending_folder_picker"

        /** Mismo archivo de preferencias que usan Ajustes y la biblioteca. */
        private const val PREFS_NAME = "PocketReaderPrefs"
        private const val KEY_SYNCED_FOLDERS = "SYNCED_FOLDERS"

        // Microinteracción del Speed Diale
        private const val SCRIM_ANIM_MS = 200L   // velo (scrim)
        private const val FAB_ROTATE_MS = 200L   // + → ×
        private const val MINI_ANIM_MS = 180L    // despliegue de sub-FABs
        private const val STAGGER_MS = 70L       // retardo escalonado
    }

    private fun loadFragment(fragment: Fragment) {
        supportFragmentManager.beginTransaction()
            .replace(R.id.fragmentContainer, fragment)
            .commit()
    }

    /** Muestra el overlay de carga con el mensaje indicado, desde cualquier hilo. */
    fun showLoading(message: String) {
        runOnUiThread {
            if (!::binding.isInitialized) return@runOnUiThread
            binding.tvLoadingMessage.text = message
            binding.loadingOverlay.visibility = View.VISIBLE
        }
    }

    /** Oculta el overlay de carga. No hace nada si aún no se ha creado la vista. */
    fun hideLoading() {
        runOnUiThread {
            if (!::binding.isInitialized) return@runOnUiThread
            binding.loadingOverlay.visibility = View.GONE
        }
    }

    private fun openReader(comicId: Int, startPage: Int) {
        val intent = Intent(this, ReaderActivity::class.java)
        intent.putExtra("EXTRA_COMIC_ID", comicId.toString())
        intent.putExtra("EXTRA_START_PAGE", startPage)
        startActivity(intent)
    }

    /** Devuelve el cómic ya importado con esta URI o null para evitar duplicados. */
    private suspend fun findExistingComic(uri: Uri): ComicBook? = try {
        val comics = AppDatabase.getDatabase(this).comicDao().getAllComics().first()
        val key = ComicFolderScanner.documentKey(uri)
        comics.firstOrNull { ComicFolderScanner.documentKey(Uri.parse(it.filePath)) == key }
            ?: run {
                // Otra URI para el mismo archivo: se empareja por nombre y tamaño.
                val name = incomingFileName(uri)
                val size = queryFileSize(uri)
                comics.firstOrNull { ComicFolderScanner.isSameComicFile(it, name, size) }
            }
    } catch (e: Exception) {
        // Si la consulta falla, se sigue con la importación normal.
        Log.w("POCKET_READER", "No se pudo comprobar duplicados: ${e.message}")
        null
    }

    /** Nombre (con extensión) del archivo que trae una URI de apertura. */
    private fun incomingFileName(uri: Uri): String {
        val name = getFileNameFromUri(uri)
        if (name.endsWith(".cbz", ignoreCase = true) || name.endsWith(".cbr", ignoreCase = true)) {
            return name
        }
        // El proveedor no informó el nombre: se toma el de la propia URI.
        return uri.lastPathSegment ?: name
    }

    /** Tamaño en bytes del archivo (0 si el proveedor no lo informa). */
    @SuppressLint("Range")
    private fun queryFileSize(uri: Uri): Long = try {
        contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val i = c.getColumnIndex(OpenableColumns.SIZE)
                if (i >= 0 && !c.isNull(i)) c.getLong(i) else 0L
            } else 0L
        } ?: 0L
    } catch (e: Exception) {
        // Sin columna de tamaño: la comparación se queda solo con el nombre.
        0L
    }

    /** Abre el último libro leído si "Recordar último archivo" está activo; ignora errores. */
    private fun openLastComicIfEnabled() {
        val prefs = getSharedPreferences("PocketReaderPrefs", Context.MODE_PRIVATE)
        if (!prefs.getBoolean("REMEMBER_LAST", false)) return

        lifecycleScope.launch {
            try {
                val lastComic = withContext(Dispatchers.IO) {
                    AppDatabase.getDatabase(this@MainActivity)
                        .comicDao()
                        .getAllComics()
                        .first()
                        .filter { it.lastRead > 0L }
                        .maxByOrNull { it.lastRead }
                } ?: return@launch

                openReader(lastComic.id, lastComic.currentPage)
            } catch (e: Exception) {
                Log.w("POCKET_READER", "No se pudo reabrir el último libro: ${e.message}")
            }
        }
    }

    /** Abre un cómic recibido en un intent ACTION_VIEW; devuelve false si no hay datos. */
    private fun openComicFromIntent(intent: Intent?): Boolean {
        val uri = intent?.data ?: return false
        if (intent.action != Intent.ACTION_VIEW) return false
        intent.data = null
        processSelectedFile(uri)
        return true
    }

    /** Segunda apertura: el filtro de intentos redirige aquí sin crear otra instancia. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        openComicFromIntent(intent)
    }

    private fun processSelectedFile(uri: Uri) {
        // Conserva el permiso de lectura/escritura de la URI de forma persistente.
        try {
            try {
                contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            } catch (e: SecurityException) {
                // Proveedor de solo lectura: nos quedamos con el permiso base.
                contentResolver.takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
        } catch (e: SecurityException) {
            Log.w("POCKET_READER", "No se pudo conservar el permiso de la URI: ${e.message}")
        }

        val fileName = getFileNameFromUri(uri)

        // Desde el gestor el nombre puede venir sin extensión: se comprueba también la URI.
        val uriTail = uri.toString().substringBefore('?')
        if (fileName.endsWith(".cbz", ignoreCase = true) ||
            fileName.endsWith(".cbr", ignoreCase = true) ||
            uriTail.endsWith(".cbz", ignoreCase = true) ||
            uriTail.endsWith(".cbr", ignoreCase = true)
        ) {
            saveComicToDatabase(uri, fileName)
        } else {
            Toast.makeText(this, "Formato no soportado. Selecciona un .cbz o .cbr", Toast.LENGTH_LONG).show()
        }
    }

    private fun saveComicToDatabase(uri: Uri, fileName: String) {
        val database = AppDatabase.getDatabase(this)
        val comicDao = database.comicDao()

        lifecycleScope.launch(Dispatchers.IO) {
            val cleanTitle = fileName.substringBeforeLast(".")
            val isCbz = fileName.endsWith(".cbz", ignoreCase = true) ||
                uri.toString().substringBefore('?').endsWith(".cbz", ignoreCase = true)

            // Si el cómic ya está en la biblioteca se abre el ejemplar existente sin duplicar.
            val existing = findExistingComic(uri)
            if (existing != null) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(
                        this@MainActivity,
                        getString(R.string.comic_already_in_library),
                        Toast.LENGTH_SHORT
                    ).show()
                    openReader(existing.id, existing.currentPage)
                }
                return@launch
            }

            val newComic = ComicBook(
                title = cleanTitle,
                filePath = uri.toString(),
                coverFilePath = null,
                totalPages = 0
            )

            var insertedId = 0L

            try {
                insertedId = comicDao.insertComic(newComic)

                withContext(Dispatchers.Main) {
                    showLoading(getString(R.string.loading_comic))
                }

                val startTime = System.currentTimeMillis()

                val extractionResult = ComicExtractor.extractCoverAndCountPages(
                    context = this@MainActivity, 
                    comicUri = uri, 
                    comicId = insertedId.toInt(), 
                    isCbz = isCbz
                )

                val endTime = System.currentTimeMillis()
                val loadTimeMs = endTime - startTime

                extractionResult.fold(
                    onSuccess = { result ->
                        val updatedComic = newComic.copy(
                            id = insertedId.toInt(),
                            totalPages = result.totalPages,
                            coverFilePath = result.coverFile?.absolutePath
                        )
                        comicDao.insertComic(updatedComic)

                        withContext(Dispatchers.Main) {
                            hideLoading()
                            if (loadTimeMs > 3000) {
                                Toast.makeText(this@MainActivity, "El archivo es grande, tomó ${loadTimeMs/1000.0}s en cargar", Toast.LENGTH_SHORT).show()
                            }

                            Toast.makeText(this@MainActivity, "¡$cleanTitle añadido! (${result.totalPages} págs)", Toast.LENGTH_SHORT).show()

                            openReader(insertedId.toInt(), 0)
                        }
                    },
                    onFailure = { error ->
                        comicDao.deleteComic(newComic.copy(id = insertedId.toInt()))
                        withContext(Dispatchers.Main) {
                            hideLoading()
                            Toast.makeText(this@MainActivity, "Error: ${error.message ?: "Archivo dañado o formato inválido."}", Toast.LENGTH_LONG).show()
                        }
                    }
                )
            } catch (e: Exception) {
                // Cualquier fallo inesperado se informa al usuario sin cerrar la app.
                e.printStackTrace()
                Log.e("POCKET_READER", "Error al importar $cleanTitle: ${e.message}")

                if (insertedId > 0) {
                    try {
                        comicDao.deleteComic(newComic.copy(id = insertedId.toInt()))
                    } catch (cleanupError: Exception) {
                        cleanupError.printStackTrace()
                    }
                }

                withContext(Dispatchers.Main) {
                    hideLoading()
                    Toast.makeText(
                        this@MainActivity,
                        "No se pudo procesar el archivo. Está dañado o no es un cómic válido.",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    /** Guarda el permiso y la carpeta elegida y lanza su sincronización. */
    private fun onFolderSelected(treeUri: Uri) {
        try {
            try {
                contentResolver.takePersistableUriPermission(
                    treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            } catch (e: SecurityException) {
                // Proveedor de solo lectura: seguimos con lectura persistida.
                contentResolver.takePersistableUriPermission(
                    treeUri, Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
        } catch (e: SecurityException) {
            Toast.makeText(this, R.string.folder_permission_error, Toast.LENGTH_LONG).show()
            return
        }

        val folders = getSyncedFolders().toMutableSet()
        folders.add(treeUri.toString())
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putStringSet(KEY_SYNCED_FOLDERS, folders)
            .apply()

        syncFolders()
    }

    /** Sincroniza las carpetas guardadas con FolderSync mostrando el overlay de carga. */
    private fun syncFolders() {
        val folders = getSyncedFolders()
        if (folders.isEmpty()) return

        lifecycleScope.launch {
            showLoading(getString(R.string.folder_scan_start))
            try {
                val result = FolderSync.sync(this@MainActivity, folders) { message ->
                    showLoading(message)
                }

                val parts = mutableListOf<String>()
                if (result.added > 0) {
                    parts.add(getString(R.string.folder_scan_result, result.added))
                }
                if (result.renamed > 0) {
                    parts.add(getString(R.string.folder_scan_renamed, result.renamed))
                }
                if (parts.isEmpty()) {
                    parts.add(
                        if (result.coversPending > 0) {
                            getString(R.string.folder_scan_backfilled, result.coversPending)
                        } else {
                            getString(R.string.folder_scan_none)
                        }
                    )
                }
                Toast.makeText(
                    this@MainActivity, parts.joinToString("\n"), Toast.LENGTH_LONG
                ).show()
            } catch (e: CancellationException) {
                // La actividad se cerró mientras sincronizaba: no es un error.
                throw e
            } catch (e: Exception) {
                Log.e("POCKET_READER", "Error al sincronizar carpetas: ${e.message}")
                Toast.makeText(
                    this@MainActivity, R.string.folder_scan_error, Toast.LENGTH_LONG
                ).show()
            } finally {
                hideLoading()
            }
        }
    }

    /** Carpetas sincronizadas guardadas (copia: getStringSet es interno). */
    private fun getSyncedFolders(): Set<String> =
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getStringSet(KEY_SYNCED_FOLDERS, emptySet())
            ?.toSet()
            ?: emptySet()

    @SuppressLint("Range")
    private fun getFileNameFromUri(uri: Uri): String {
        var result: String? = null
        if (uri.scheme == "content") {
            contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    result = cursor.getString(cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME))
                }
            }
        }
        if (result == null) {
            result = uri.path
            val cut = result?.lastIndexOf('/') ?: -1
            if (result != null && cut != -1) {
                result = result?.substring(cut + 1)
            }
        }
        return result ?: "comic_desconocido"
    }
}