package com.rosales.pocketreader.utils

import android.content.Context
import android.net.Uri
import com.github.awxkee.unrar.RarFile
import com.github.awxkee.unrar.UnrarCallback
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.util.zip.ZipFile

object ComicArchiveHelper {

    fun copyUriToTempFile(context: Context, uri: Uri, tempFile: File) {
        context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
            FileInputStream(pfd.fileDescriptor).channel.use { inputChannel ->
                FileOutputStream(tempFile).channel.use { outputChannel ->
                    inputChannel.transferTo(0, inputChannel.size(), outputChannel)
                }
            }
        }
    }

    fun isImageFile(name: String): Boolean {
        val lower = name.lowercase()
        return lower.endsWith(".jpg") || lower.endsWith(".jpeg") ||
               lower.endsWith(".png") || lower.endsWith(".webp")
    }
}
