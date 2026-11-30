package com.rosales.pocketreader.utils

import android.content.Context
import android.net.Uri
import com.github.awxkee.unrar.RarFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipFile

object ComicExtractor {

    /** Número de páginas extraídas y portada guardada, si la hubo. */
    data class ExtractionResult(val totalPages: Int, val coverFile: File?)

    /** Devuelve el archivo temporal compartido por importación y lector para no copiar dos veces. */
    fun tempFileFor(context: Context, comicId: Int): File =
        File(context.cacheDir, "reader_temp_$comicId")

    /** Devuelve la ruta de la portada de un cómic, creando la carpeta si hace falta. */
    fun coverFileFor(context: Context, comicId: Int): File {
        val coversFolder = File(context.filesDir, "covers")
        if (!coversFolder.exists()) coversFolder.mkdirs()
        return File(coversFolder, "${comicId}_cover.jpg")
    }

    /** Guarda la portada a partir de los bytes de la primera página ya leídos por el lector. */
    suspend fun saveCoverFromBytes(
        context: Context,
        comicId: Int,
        bytes: ByteArray
    ): File? = withContext(Dispatchers.IO) {
        try {
            val coverFile = coverFileFor(context, comicId)
            FileOutputStream(coverFile).use { it.write(bytes) }
            if (coverFile.length() > 0) coverFile else null
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    /** Extrae la portada y cuenta las páginas; opcionalmente conserva la copia temporal. */
    suspend fun extractCoverAndCountPages(
        context: Context, 
        comicUri: Uri, 
        comicId: Int,
        isCbz: Boolean,
        keepTempFile: Boolean = true
    ): Result<ExtractionResult> = withContext(Dispatchers.IO) {
        val coverFile = coverFileFor(context, comicId)
        val tempFile = tempFileFor(context, comicId)

        try {
            val totalPages = if (isCbz) {
                processCbz(context, comicUri, coverFile, tempFile)
            } else {
                processCbr(context, comicUri, coverFile, tempFile)
            }

            if (totalPages == 0) {
                tempFile.delete()
                return@withContext Result.failure(Exception("El archivo no contiene imágenes válidas."))
            }

            // Se conserva en caché para que ReaderActivity lo reutilice sin recopiar.
            if (!keepTempFile) tempFile.delete()

            return@withContext Result.success(ExtractionResult(totalPages, if (coverFile.exists()) coverFile else null))

        } catch (e: Exception) {
            e.printStackTrace()
            tempFile.delete()
            return@withContext Result.failure(e)
        }
    }

    /** Cuenta las páginas de un CBZ y guarda la primera como portada. */
    private fun processCbz(context: Context, uri: Uri, coverFile: File, tempFile: File): Int {
        ComicArchiveHelper.copyUriToTempFile(context, uri, tempFile)
        var totalPages = 0

        ZipFile(tempFile).use { zipFile ->
            val entries = zipFile.entries().asSequence()
                .filter { !it.isDirectory && ComicArchiveHelper.isImageFile(it.name) }
                .sortedBy { it.name }
                .toList()

            totalPages = entries.size
            if (entries.isNotEmpty()) {
                val firstEntry = entries.first()
                zipFile.getInputStream(firstEntry).use { input ->
                    FileOutputStream(coverFile).use { output ->
                        input.copyTo(output, 64 * 1024)
                    }
                }
            }
        }
        return totalPages
    }

    /** Cuenta las páginas de un CBR y guarda la primera como portada. */
    private fun processCbr(context: Context, uri: Uri, coverFile: File, tempFile: File): Int {
        ComicArchiveHelper.copyUriToTempFile(context, uri, tempFile)
        var totalPages = 0

        val rarFile = RarFile(tempFile.absolutePath)
        val entries = rarFile.getEntries(object : com.github.awxkee.unrar.UnrarCallback {
            override fun processData(p0: java.nio.ByteBuffer, p1: Int) {}
            override fun close() {}
        }).filter { ComicArchiveHelper.isImageFile(it.name) }.sortedBy { it.name }

        totalPages = entries.size
        if (entries.isNotEmpty()) {
            val firstEntryName = entries.first().name
            rarFile.getInputStream(firstEntryName).use { input ->
                FileOutputStream(coverFile).use { output ->
                    input.copyTo(output, 64 * 1024)
                }
            }
        }
        return totalPages
    }
}
