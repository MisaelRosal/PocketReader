package com.rosales.pocketreader.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(entities = [ComicBook::class, DailyStat::class], version = 5, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {

    /** DAO de la biblioteca de cómics. */
    abstract fun comicDao(): ComicDao
    /** DAO de las estadísticas diarias. */
    abstract fun statsDao(): StatsDao

    /** Singleton que garantiza una única instancia de la base de datos. */
    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        /** v4→v5: agrega el tamaño del archivo a la biblioteca SIN borrar datos. */
        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE comics_table ADD COLUMN fileSize INTEGER NOT NULL DEFAULT 0"
                )
            }
        }

        /** Devuelve la instancia única de la base de datos, creándola si hace falta. */
        fun getDatabase(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "pocketreader_database" //Sera el nombre del archivo SQLite
                )
                // Migración explícita para conservar la biblioteca existente.
                .addMigrations(MIGRATION_4_5)
                // Permitimos borrar la base de datos vieja en caso de migración destructiva (Solo para desarrollo)
                .fallbackToDestructiveMigration(true)
                .build()
                
                INSTANCE = instance
                instance
            }
        }
    }

}