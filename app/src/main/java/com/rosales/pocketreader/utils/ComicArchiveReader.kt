package com.rosales.pocketreader.utils

import com.github.awxkee.unrar.RarFile
import java.io.File
import java.util.zip.ZipFile

class ComicArchiveReader(private val tempFile: File, private val isCbz: Boolean) {

    private val entriesList = mutableListOf<String>()
    private var zipFile: ZipFile? = null
    private var rarFile: RarFile? = null

    init {
        if (isCbz) {
            zipFile = ZipFile(tempFile)
            entriesList.addAll(
                zipFile!!.entries().asSequence()
                    .filter { !it.isDirectory && ComicArchiveHelper.isImageFile(it.name) }
                    .map { it.name }
                    .sorted()
            )
        } else {
            rarFile = RarFile(tempFile.absolutePath)
            entriesList.addAll(
                rarFile!!.getEntries(object : com.github.awxkee.unrar.UnrarCallback {
                    override fun processData(p0: java.nio.ByteBuffer, p1: Int) {}
                    override fun close() {}
                }).filter { ComicArchiveHelper.isImageFile(it.name) }.map { it.name }.sorted()
            )
        }
    }

    /** Devuelve el número de páginas del archivo. */
    fun getPageCount(): Int = entriesList.size

    /** Devuelve los bytes de la página indicada o null si no se puede leer. */
    fun getPageBytes(position: Int): ByteArray? {
        if (position < 0 || position >= entriesList.size) return null
        val entryName = entriesList[position]

        return try {
            if (isCbz) {
                val entry = zipFile!!.getEntry(entryName) ?: return null
                zipFile!!.getInputStream(entry).use { it.readBytes() }
            } else {
                rarFile!!.getInputStream(entryName).use { it.readBytes() }
            }
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    /** Cierra el archivo y elimina la copia temporal. */
    fun close() {
        try { zipFile?.close() } catch (e: Exception) {}
        // El RarFile no expone cierre, así que solo se borra la temporal.
        tempFile.delete()
    }
}
