package com.rosales.pocketreader.ui.settings

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.rosales.pocketreader.R
import com.rosales.pocketreader.data.local.AppDatabase
import com.rosales.pocketreader.data.local.ReaderPreferences
import com.rosales.pocketreader.databinding.BottomSheetBlueLightBinding
import com.rosales.pocketreader.databinding.BottomSheetReadingSettingsBinding
import com.rosales.pocketreader.databinding.FragmentSettingsBinding
import com.rosales.pocketreader.ui.main.MainActivity
import com.rosales.pocketreader.utils.ComicExtractor
import com.rosales.pocketreader.utils.ComicFolderScanner
import com.rosales.pocketreader.utils.FolderSync
import com.rosales.pocketreader.utils.StoragePermission
import com.rosales.pocketreader.utils.ThemeHelper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Fragmento de Ajustes con las secciones de lectura, apariencia y biblioteca local. */
class SettingsFragment : Fragment() {

    private var _binding: FragmentSettingsBinding? = null
    private val binding get() = _binding!!

    private lateinit var readerPrefs: ReaderPreferences
    private var openSheet: BottomSheetDialog? = null

    // Diálogo "Permiso requerido → Abrir ajustes" para negaciones fijas.
    private var permissionDialog: AlertDialog? = null

    // Overlay de carga reutilizado desde MainActivity con aparición diferida.
    private var pendingLoading: Runnable? = null
    private var loadingView: View? = null
    private var loadingShown = false
    private var loadingMessage: String = ""

    private val prefs: SharedPreferences
        get() = requireContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    // SAF: elección de una carpeta entera (ACTION_OPEN_DOCUMENT_TREE)
    private val folderPickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? -> uri?.let { onFolderSelected(it) } }

    // Guarda la petición de carpeta mientras se pide el permiso de medios.
    private var pendingFolderPicker = false

    private val mediaPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val wasPending = pendingFolderPicker
        pendingFolderPicker = false
        if (!isAdded) return@registerForActivityResult
        if (granted) {
            if (wasPending) folderPickerLauncher.launch(null)
        } else {
            // Denegado: no se abre el selector y se muestra un aviso.
            Toast.makeText(requireContext(), R.string.media_permission_denied, Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // Restaura la petición de permiso pendiente tras una rotación o recreación.
        pendingFolderPicker = savedInstanceState?.getBoolean(STATE_PENDING_FOLDER_PICKER) ?: false
        super.onCreate(savedInstanceState)
    }

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentSettingsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        readerPrefs = ReaderPreferences(requireContext())

        setupReadingSection()
        setupAppearanceSection()
        setupLibrarySection()
        observeBlueLightSummary()
        updateFoldersSummary()
    }

    /** Asocia la tarjeta de lectura con su hoja de ajustes. */
    private fun setupReadingSection() {
        binding.cardReadingSettings.setOnClickListener { showReadingSettingsSheet() }
    }

    private fun showReadingSettingsSheet() {
        val sheet = BottomSheetReadingSettingsBinding.inflate(layoutInflater)
        val dialog = BottomSheetDialog(requireContext()).apply { setContentView(sheet.root) }

        // Carga el estado guardado (DataStore) antes de adjuntar los listeners
        viewLifecycleOwner.lifecycleScope.launch {
            sheet.switchKeepScreenOn.isChecked = readerPrefs.keepScreenOn.first()
            sheet.switchVolumeKeys.isChecked = readerPrefs.volumeKeysTurn.first()
            sheet.toggleDirection.check(
                when (readerPrefs.readingDirection.first()) {
                    1 -> R.id.btnDirManga
                    2 -> R.id.btnDirWebtoon
                    else -> R.id.btnDirComic
                }
            )
            sheet.switchStretchPage.isChecked = readerPrefs.stretchPage.first()
        }

        sheet.switchKeepScreenOn.setOnCheckedChangeListener { _, isChecked ->
            lifecycleScope.launch { readerPrefs.saveKeepScreenOn(isChecked) }
        }

        sheet.switchStretchPage.setOnCheckedChangeListener { _, isChecked ->
            lifecycleScope.launch { readerPrefs.saveStretchPage(isChecked) }
        }

        sheet.switchVolumeKeys.setOnCheckedChangeListener { _, isChecked ->
            lifecycleScope.launch { readerPrefs.saveVolumeKeysTurn(isChecked) }
        }

        sheet.toggleDirection.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (isChecked) {
                val direction = when (checkedId) {
                    R.id.btnDirManga -> 1
                    R.id.btnDirWebtoon -> 2
                    else -> 0
                }
                lifecycleScope.launch { readerPrefs.saveReadingDirection(direction) }
            }
        }

        openSheet = dialog
        dialog.show()
    }

    /** Configura el modo oscuro y el filtro de luz azul. */
    private fun setupAppearanceSection() {
        // Sincroniza el switch con el estado real del modo oscuro del sistema.
        binding.switchDarkMode.isChecked = ThemeHelper.isDarkModeActive(requireContext())
        binding.switchDarkMode.setOnCheckedChangeListener { _, isChecked ->
            ThemeHelper.setDarkMode(requireContext(), isChecked)
        }
        // Toda la fila conmuta el switch (el switch en sí no es clicable)
        binding.cardDarkMode.setOnClickListener { binding.switchDarkMode.toggle() }

        binding.cardBlueLight.setOnClickListener { showBlueLightSheet() }
    }

    private fun showBlueLightSheet() {
        val sheet = BottomSheetBlueLightBinding.inflate(layoutInflater)
        val dialog = BottomSheetDialog(requireContext()).apply { setContentView(sheet.root) }

        viewLifecycleOwner.lifecycleScope.launch {
            sheet.switchBlueLight.isChecked = readerPrefs.blueLightFilter.first()
            sheet.sliderBlueLight.value = readerPrefs.blueLightIntensity.first()
        }

        sheet.switchBlueLight.setOnCheckedChangeListener { _, isChecked ->
            lifecycleScope.launch { readerPrefs.saveBlueLightFilter(isChecked) }
        }

        sheet.sliderBlueLight.addOnChangeListener { _, value, _ ->
            lifecycleScope.launch { readerPrefs.saveBlueLightIntensity(value) }
        }

        openSheet = dialog
        dialog.show()
    }

    private fun observeBlueLightSummary() {
        viewLifecycleOwner.lifecycleScope.launch {
            combine(readerPrefs.blueLightFilter, readerPrefs.blueLightIntensity) { enabled, intensity ->
                enabled to intensity
            }.collect { (enabled, intensity) ->
                if (_binding == null) return@collect
                binding.tvBlueLightSummary.text = if (enabled) {
                    val percent = (intensity * 100).toInt()
                    getString(R.string.blue_light_enabled, percent)
                } else {
                    getString(R.string.blue_light_disabled)
                }
            }
        }
    }

    /** Configura recordar último archivo y las carpetas sincronizadas. */
    private fun setupLibrarySection() {
        binding.switchRememberLast.isChecked = prefs.getBoolean(KEY_REMEMBER_LAST, false)
        binding.switchRememberLast.setOnCheckedChangeListener { _, isChecked ->
            prefs.edit().putBoolean(KEY_REMEMBER_LAST, isChecked).apply()
        }
        binding.cardRememberLast.setOnClickListener { binding.switchRememberLast.toggle() }

        binding.cardSyncedFolders.setOnClickListener { showFoldersDialog() }
    }

    private fun showFoldersDialog() {
        val folders = getSyncedFolders()
        val options = ArrayList<String>()
        val actions = ArrayList<() -> Unit>()

        options.add(getString(R.string.add_folder))
        actions.add { requestFolderPicker() }

        if (folders.isNotEmpty()) {
            options.add(getString(R.string.rescan_folders))
            actions.add { syncFolders() }

            options.add(getString(R.string.remove_folders))
            actions.add { clearFolders() }
        }

        AlertDialog.Builder(requireContext())
            .setTitle(R.string.synced_folders)
            .setItems(options.toTypedArray()) { _, which -> actions[which]() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** Abre el selector de carpetas o pide el permiso de medios si falta. */
    private fun requestFolderPicker() {
        val context = context ?: return
        if (StoragePermission.isGranted(context)) {
            folderPickerLauncher.launch(null)
            return
        }
        if (StoragePermission.needsRequest(context) ||
            StoragePermission.canAskAgain(requireActivity())
        ) {
            pendingFolderPicker = true
            mediaPermissionLauncher.launch(StoragePermission.required())
        } else {
            showPermissionSettingsDialog()
        }
    }

    /** Diálogo cuando el sistema ya no puede pedir el permiso (negación fija). */
    private fun showPermissionSettingsDialog() {
        if (!isAdded) return
        permissionDialog = AlertDialog.Builder(requireContext())
            .setTitle(R.string.permission_required_title)
            .setMessage(R.string.permission_blocked_message)
            .setPositiveButton(R.string.permission_open_settings) { _, _ ->
                if (!isAdded) return@setPositiveButton
                startActivity(
                    Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", requireContext().packageName, null)
                    )
                )
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_PENDING_FOLDER_PICKER, pendingFolderPicker)
    }

    private fun onFolderSelected(treeUri: Uri) {
        // Conserva de forma persistente el permiso sobre la carpeta elegida.
        try {
            try {
                requireContext().contentResolver.takePersistableUriPermission(
                    treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            } catch (e: SecurityException) {
                // Proveedor de solo lectura: seguimos con lectura persistida.
                requireContext().contentResolver.takePersistableUriPermission(
                    treeUri, Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
        } catch (e: SecurityException) {
            Toast.makeText(requireContext(), R.string.folder_permission_error, Toast.LENGTH_LONG).show()
            return
        }

        val folders = getSyncedFolders().toMutableSet()
        folders.add(treeUri.toString())
        prefs.edit().putStringSet(KEY_SYNCED_FOLDERS, folders).apply()

        updateFoldersSummary()
        syncFolders()
    }

    /** Escanea las carpetas sincronizadas y muestra el resultado en un aviso. */
    private fun syncFolders() {
        val folders = getSyncedFolders()
        if (folders.isEmpty()) return

        val appContext = requireContext().applicationContext

        lifecycleScope.launch {
            beginLoading(appContext.getString(R.string.folder_scan_start))
            try {
                val result = FolderSync.sync(appContext, folders) { message ->
                    // FolderSync trabaja en IO: el overlay se toca en el hilo principal.
                    withContext(Dispatchers.Main) { updateLoading(message) }
                }

                updateFoldersSummary()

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
                withContext(Dispatchers.Main) {
                    Toast.makeText(appContext, parts.joinToString("\n"), Toast.LENGTH_LONG).show()
                }
            } catch (e: CancellationException) {
                // La corrutina se canceló: el finally oculta el overlay.
                throw e
            } catch (e: Exception) {
                Log.e("POCKET_READER", "Error al sincronizar carpetas: ${e.message}")
                if (isActive) {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(appContext, R.string.folder_scan_error, Toast.LENGTH_LONG)
                            .show()
                    }
                }
            } finally {
                endLoading()
            }
        }
    }

    /** Carga diferida: solo se muestra si la tarea no termina enseguida. */
    private fun beginLoading(message: String) {
        loadingMessage = message
        endLoading()

        val decor = activity?.window?.decorView ?: return
        val runnable = Runnable {
            pendingLoading = null
            loadingView = null
            (activity as? MainActivity)?.showLoading(loadingMessage)
            loadingShown = true
        }
        pendingLoading = runnable
        loadingView = decor
        decor.postDelayed(runnable, LOADING_DELAY_MS)
    }

    /** Actualiza el texto del overlay; si aún no se ha mostrado, solo lo guarda. */
    private fun updateLoading(message: String) {
        loadingMessage = message
        if (loadingShown) {
            (activity as? MainActivity)?.showLoading(message)
        }
    }

    private fun endLoading() {
        pendingLoading?.let { loadingView?.removeCallbacks(it) }
        pendingLoading = null
        loadingView = null
        if (loadingShown) {
            loadingShown = false
            (activity as? MainActivity)?.hideLoading()
        }
    }

    /** Quita el permiso de las carpetas y sus cómics de la biblioteca. */
    private fun clearFolders() {
        val folders = getSyncedFolders()
        if (folders.isEmpty()) return

        val context = requireContext()

        // Liberamos los permisos persistidos
        for (rawUri in folders) {
            try {
                context.contentResolver.releasePersistableUriPermission(
                    Uri.parse(rawUri), Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (e: Exception) {
                // Un permiso ya liberado no debe interrumpir la operación
            }
        }
        prefs.edit().remove(KEY_SYNCED_FOLDERS).apply()

        viewLifecycleOwner.lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                val dao = AppDatabase.getDatabase(context).comicDao()
                val comics = dao.getAllComics().first()
                for (comic in comics) {
                    if (ComicFolderScanner.isFromTree(comic.filePath, folders)) {
                        dao.deleteComic(comic)
                        // Se retiran también la portada y la copia en caché.
                        File(context.filesDir, "covers/${comic.id}_cover.jpg").delete()
                        ComicExtractor.tempFileFor(context, comic.id).delete()
                    }
                }
            }
            if (_binding != null) updateFoldersSummary()
        }

        Toast.makeText(context, R.string.folders_removed, Toast.LENGTH_SHORT).show()
    }

    private fun getSyncedFolders(): Set<String> {
        // getStringSet devuelve una referencia interna: siempre se copia
        return (prefs.getStringSet(KEY_SYNCED_FOLDERS, emptySet()) ?: emptySet()).toSet()
    }

    private fun updateFoldersSummary() {
        if (_binding == null) return
        val count = getSyncedFolders().size
        binding.tvFoldersSummary.text = if (count == 0) {
            getString(R.string.synced_folders_none)
        } else {
            getString(R.string.synced_folders_count, count)
        }
    }

    override fun onDestroyView() {
        openSheet?.dismiss()
        openSheet = null
        permissionDialog?.dismiss()
        permissionDialog = null
        super.onDestroyView()
        _binding = null
    }

    override fun onDestroy() {
        // Seguro extra para no dejar el overlay de carga bloqueando la pantalla.
        endLoading()
        super.onDestroy()
    }

    companion object {
        private const val PREFS_NAME = "PocketReaderPrefs"
        private const val KEY_REMEMBER_LAST = "REMEMBER_LAST"
        private const val KEY_SYNCED_FOLDERS = "SYNCED_FOLDERS"

        /** Petición de permiso de medios pendiente al girar/recrear la vista. */
        private const val STATE_PENDING_FOLDER_PICKER = "pending_folder_picker"

        /** Margen antes de mostrar el overlay de carga. */
        private const val LOADING_DELAY_MS = 400L
    }
}
