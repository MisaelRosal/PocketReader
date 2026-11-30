package com.rosales.pocketreader.utils

import android.content.Context
import android.net.Uri
import android.util.Log
import com.rosales.pocketreader.R
import com.rosales.pocketreader.data.local.AppDatabase
import com.rosales.pocketreader.data.local.ComicBook
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/** Sincronización de carpetas compartida por MainActivity y SettingsFragment para que ambas rutas hagan lo mismo. */
object FolderSync {

    private const val TAG = "POCKET_READER"

    /** Resultado del escaneo, para que el caller arme su mensaje. */
    data class Result(val added: Int, val renamed: Int, val coversPending: Int)

    /** Cómic pendiente de recibir portada y número de páginas. */
    private data class PendingCover(val comic: ComicBook, val isCbz: Boolean)

    /** Sincroniza las carpetas SAF con la biblioteca: escanea, deduplica, renombra y purga huérfanos. */
    suspend fun sync(
        context: Context,
        folders: Collection<String>,
        onProgress: suspend (String) -> Unit = {}
    ): Result = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        val dao = AppDatabase.getDatabase(appContext).comicDao()

        // Índice de la biblioteca por clave de documento para no duplicar cómics ya importados.
        val known = LinkedHashMap<String, ComicBook>()
        for (comic in dao.getAllComics().first()) {
            known[ComicFolderScanner.documentKey(Uri.parse(comic.filePath))] = comic
        }

        // Escaneo de todas las carpetas, deduplicado por clave de documento.
        val scanned = LinkedHashMap<String, ComicFolderScanner.FoundComic>()
        for (rawUri in folders) {
            for (found in ComicFolderScanner.scan(appContext, Uri.parse(rawUri))) {
                scanned[ComicFolderScanner.documentKey(found.uri)] = found
            }
        }

        // ---------- Fase 1a: renombrados/movidos fuera de la app (su clave ya no aparece en el escaneo) ----------
        val orphans = known.filterValues { comic ->
            ComicFolderScanner.documentKey(Uri.parse(comic.filePath)) !in scanned &&
                ComicFolderScanner.isFromTree(comic.filePath, folders)
        }.values

        // Archivos nuevos del escaneo que la biblioteca aún no conoce: son nuevos o los renombrados de arriba.
        val unclaimed = scanned.filterKeys { it !in known }.values.toMutableList()

        var renamed = 0
        val needsCover = LinkedHashMap<Int, PendingCover>()

        for (orphan in orphans) {
            if (unclaimed.isEmpty()) break
            val match = unclaimed.firstOrNull { candidate ->
                sameExtension(orphan.filePath, candidate.uri.toString()) &&
                    ((orphan.fileSize > 0 && candidate.size > 0 &&
                        orphan.fileSize == candidate.size) ||   // renombrado
                        orphan.title == candidate.title)        // movido
            } ?: continue

            unclaimed.remove(match)
            val updated = orphan.copy(
                title = match.title,
                filePath = match.uri.toString(),
                fileSize = if (match.size > 0) match.size else orphan.fileSize
            )
            dao.updateComic(updated)

            // La clave cambió con el nombre: se reindexa para que el resto del escaneo no lo trate como desconocido.
            known.remove(ComicFolderScanner.documentKey(Uri.parse(orphan.filePath)))
            known[ComicFolderScanner.documentKey(match.uri)] = updated
            renamed++

            if (updated.coverFilePath == null || updated.totalPages <= 0) {
                needsCover[updated.id] = PendingCover(updated, match.isCbz)
            }
            Log.i(TAG, "Carpeta: '${orphan.title}' ahora se llama '${updated.title}'")
        }

        // ---------- Fase 1b: inserción de cómics nuevos ----------
        var added = 0
        for (found in unclaimed) {
            // Duplicado con otra URI (p. ej. importado con el gestor de archivos): se adopta la URI escaneada en lugar de insertarlo otra vez.
            val foundName = found.title + if (found.isCbz) ".cbz" else ".cbr"
            val twin = known.values.firstOrNull {
                ComicFolderScanner.isSameComicFile(it, foundName, found.size)
            }
            if (twin != null) {
                known.remove(ComicFolderScanner.documentKey(Uri.parse(twin.filePath)))
                val adopted = twin.copy(
                    filePath = found.uri.toString(),
                    fileSize = if (found.size > 0) found.size else twin.fileSize
                )
                dao.updateComic(adopted)
                known[ComicFolderScanner.documentKey(found.uri)] = adopted
                Log.i(TAG, "'${found.title}' ya estaba en la biblioteca: se enlaza a la carpeta")
                continue
            }

            val id = dao.insertComic(
                ComicBook(
                    title = found.title,
                    filePath = found.uri.toString(),
                    coverFilePath = null,
                    totalPages = 0,
                    fileSize = found.size
                )
            ).toInt()
            if (id <= 0) continue

            added++
            val inserted = ComicBook(
                id = id,
                title = found.title,
                filePath = found.uri.toString(),
                coverFilePath = null,
                totalPages = 0,
                fileSize = found.size
            )
            known[ComicFolderScanner.documentKey(found.uri)] = inserted
            needsCover[id] = PendingCover(inserted, found.isCbz)
        }

        // ---------- Fase 1c: arreglos de los cómics que ya estaban ----------
        for (found in scanned.values) {
            val existing = known[ComicFolderScanner.documentKey(found.uri)] ?: continue
            if (existing.coverFilePath == null || existing.totalPages <= 0) {
                if (existing.id !in needsCover) {
                    needsCover[existing.id] = PendingCover(existing, found.isCbz)
                }
            }
            // Tamaño desconocido (importado antes de existir el campo): se completa en este escaneo.
            if (existing.fileSize <= 0 && found.size > 0) {
                dao.updateComic(existing.copy(fileSize = found.size))
            }
        }

        // ---------- Fase 2: portadas y número de páginas ----------
        var processed = 0
        for (item in needsCover.values) {
            processed++
            onProgress(
                appContext.getString(R.string.folder_scan_progress, processed, needsCover.size)
            )
            try {
                val result = ComicExtractor.extractCoverAndCountPages(
                    context = appContext,
                    comicUri = Uri.parse(item.comic.filePath),
                    comicId = item.comic.id,
                    isCbz = item.isCbz,
                    // No se conserva la copia: una carpeta entera llenaría la caché; el lector la recrea al abrir.
                    keepTempFile = false
                )
                result.fold(
                    onSuccess = { r ->
                        val current = dao.getComicById(item.comic.id) ?: return@fold
                        dao.updateComic(
                            current.copy(
                                totalPages = r.totalPages,
                                coverFilePath = r.coverFile?.absolutePath
                            )
                        )
                    },
                    onFailure = { e ->
                        // Un archivo dañado no interrumpe el resto del escaneo.
                        Log.w(TAG, "No se pudo procesar '${item.comic.title}': ${e.message}")
                    }
                )
            } catch (e: Exception) {
                Log.w(TAG, "Error al preparar '${item.comic.title}': ${e.message}")
            }
        }

        Result(added = added, renamed = renamed, coversPending = needsCover.size)
    }

    /** ¿Ambos caminos de archivo terminan en la misma extensión (.cbz/.cbr)? */
    private fun sameExtension(a: String, b: String): Boolean {
        val extA = a.substringAfterLast('.', "").lowercase()
        val extB = b.substringAfterLast('.', "").lowercase()
        return extA.isNotEmpty() && extA == extB
    }
}
