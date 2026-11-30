package com.rosales.pocketreader.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface StatsDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertDailyStat(stat: DailyStat)

    @Query("SELECT * FROM daily_stats_table WHERE date = :date LIMIT 1")
    suspend fun getStatForDate(date: String): DailyStat?

    @Query("SELECT * FROM daily_stats_table")
    fun getAllStats(): Flow<List<DailyStat>>

    @Query("SELECT SUM(pagesRead) FROM daily_stats_table")
    fun getTotalPagesRead(): Flow<Int?>

    @Query("SELECT SUM(readingTimeMinutes) FROM daily_stats_table")
    fun getTotalReadingTime(): Flow<Int?>
}