package com.rosales.pocketreader.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "comics_table")
data class ComicBook(
    @PrimaryKey(autoGenerate = true)
    val id: Int = 0,
    val title: String,
    val filePath: String, // Ruta al archivo CBR o CBZ
    val coverFilePath: String?, // Ruta al archivo de la portada
    val currentPage: Int = 0, // Página actual
    val totalPages: Int = 0, // Total de páginas
    val addedDate: Long = System.currentTimeMillis(), // Fecha de adición a la biblioteca
    val lastRead: Long = 0L, // Fecha de última apertura
    val collectionName: String? = "General", // Colección a la que pertenece
    // Tamaño en bytes (0 = desconocido), relleno al importar o en el relleno diferido.
    @ColumnInfo(defaultValue = "0")
    val fileSize: Long = 0L
)
