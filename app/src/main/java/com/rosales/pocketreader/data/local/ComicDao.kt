package com.rosales.pocketreader.data.local

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface ComicDao {
    /** Inserta un cómic; la clave ya existente se sustituye. */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertComic(comic: ComicBook): Long

    /** Devuelve todos los cómics ordenados por fecha de adición, con actualización automática por Flow. */
    @Query("SELECT * FROM comics_table ORDER BY addedDate DESC")
    fun getAllComics(): Flow<List<ComicBook>>

    /** Obtiene un cómic por su id, o null si no existe. */
    @Query("SELECT * FROM comics_table WHERE id = :id LIMIT 1")
    suspend fun getComicById(id: Int): ComicBook?

    /** Actualiza el progreso de lectura de un cómic. */
    @Update
    suspend fun updateComic(comic: ComicBook)

    /** Actualiza solo la página actual y la fecha de última lectura. */
    @Query("UPDATE comics_table SET currentPage = :page, lastRead = :time WHERE id = :comicId")
    suspend fun updateComicPage(comicId: Int, page: Int, time: Long)

    /** Elimina un cómic de la biblioteca. */
    @Delete
    suspend fun deleteComic(comic: ComicBook)

    /** Cambia la colección de un cómic. */
    @Query("UPDATE comics_table SET collectionName = :collectionName WHERE id = :comicId")
    suspend fun updateComicCollection(comicId: Int, collectionName: String?)

    /** Vacía la colección de todos sus cómics sin tocar los archivos. */
    @Query("UPDATE comics_table SET collectionName = NULL WHERE collectionName = :collectionName")
    suspend fun clearCollection(collectionName: String)
}