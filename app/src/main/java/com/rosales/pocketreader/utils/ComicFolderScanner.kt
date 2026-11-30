package com.rosales.pocketreader.utils

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import com.rosales.pocketreader.data.local.ComicBook

/** Escanea árboles SAF en busca de cómics .cbz/.cbr consultando solo metadatos. */
object ComicFolderScanner {

    private const val TAG = "POCKET_READER"

    /** Límite de seguridad para no recorrer árboles infinitos o enormes. */
    private const val MAX_DOCUMENTS_VISITED = 1000

    /** Cómic encontrado en una carpeta sincronizada, con el tamaño que informa el proveedor. */
    data class FoundComic(
        val title: String,
        val uri: Uri,
        val isCbz: Boolean,
        val size: Long = 0L
    )

    /** Clave estable de un documento: autoridad + identificador de documento. */
    fun documentKey(uri: Uri): String = try {
        val documentId = DocumentsContract.getDocumentId(uri)
        "${uri.authority.orEmpty()}/$documentId"
    } catch (e: IllegalArgumentException) {
        // No es una URI de documento (p. ej. file://): usamos la cadena tal cual.
        uri.toString()
    }

    /** Extrae el nombre de archivo con extensión que encierra una URI, sin consultar al proveedor. */
    fun fileNameOf(uri: Uri): String? {
        val raw = try {
            DocumentsContract.getDocumentId(uri)
        } catch (e: IllegalArgumentException) {
            uri.lastPathSegment ?: return null
        }
        // Corta en el último separador de ruta y en la raíz ("primary:").
        return raw.substringAfterLast('/').substringAfterLast(':')
            .takeIf { '.' in it }
    }

    /** Comprueba si nombre y tamaño corresponden al mismo cómic en otro proveedor. */
    fun isSameComicFile(comic: ComicBook, fileName: String, size: Long): Boolean {
        val base = fileName.substringBeforeLast('.')
        val ext = fileName.substringAfterLast('.', "").lowercase()
        if (base.isEmpty() || ext.isEmpty()) return false

        val storedName = fileNameOf(Uri.parse(comic.filePath))
        val sameBase = base.equals(comic.title, ignoreCase = true) ||
            storedName?.substringBeforeLast('.')?.equals(base, ignoreCase = true) == true
        val sameExt = storedName == null ||
            storedName.substringAfterLast('.', "").equals(ext, ignoreCase = true)
        val sameSize = size <= 0L || comic.fileSize <= 0L || size == comic.fileSize
        return sameBase && sameExt && sameSize
    }

    /** Recorre el árbol SAF por niveles y devuelve los cómics encontrados. */
    fun scan(context: Context, treeUri: Uri): List<FoundComic> {
        val rootDocumentId = try {
            DocumentsContract.getTreeDocumentId(treeUri)
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "La URI no es un árbol de documentos: ${e.message}")
            return emptyList()
        }

        val found = LinkedHashMap<String, FoundComic>()
        val pending = ArrayDeque<String>()
        val visited = HashSet<String>()
        pending.addLast(rootDocumentId)

        while (pending.isNotEmpty() && visited.size < MAX_DOCUMENTS_VISITED) {
            val documentId = pending.removeFirst()
            if (!visited.add(documentId)) continue

            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, documentId)
            try {
                context.contentResolver.query(
                    childrenUri,
                    arrayOf(
                        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                        DocumentsContract.Document.COLUMN_MIME_TYPE,
                        DocumentsContract.Document.COLUMN_SIZE
                    ),
                    null, null, null
                )?.use { cursor ->
                    while (cursor.moveToNext()) {
                        val id = cursor.getString(0) ?: continue
                        val name = cursor.getString(1) ?: continue
                        val mimeType = cursor.getString(2)
                        // COLUMN_SIZE puede no estar soportado: el tamaño queda en 0.
                        val size = if (cursor.columnCount > 3 && !cursor.isNull(3)) {
                            cursor.getLong(3)
                        } else 0L

                        if (mimeType == DocumentsContract.Document.MIME_TYPE_DIR) {
                            pending.addLast(id)
                        } else if (name.endsWith(".cbz", ignoreCase = true) ||
                            name.endsWith(".cbr", ignoreCase = true)
                        ) {
                            val documentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, id)
                            // Se indexa por clave de documento para no duplicar el archivo.
                            found[documentKey(documentUri)] = FoundComic(
                                title = name.substringBeforeLast('.'),
                                uri = documentUri,
                                isCbz = name.endsWith(".cbz", ignoreCase = true),
                                size = size
                            )
                        }
                    }
                }
            } catch (e: SecurityException) {
                Log.w(TAG, "Sin permiso para leer '$documentId': ${e.message}")
            } catch (e: Exception) {
                Log.w(TAG, "Error al escanear '$documentId': ${e.message}")
            }
        }

        return found.values.toList()
    }

    /** Comprueba si una URI de contenido pertenece a uno de los árboles sincronizados. */
    fun isFromTree(filePath: String, treeUriStrings: Collection<String>): Boolean =
        treeUriStrings.any { filePath.startsWith(it) }
}
