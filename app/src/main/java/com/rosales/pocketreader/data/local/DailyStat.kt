package com.rosales.pocketreader.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "daily_stats_table")
data class DailyStat(
    @PrimaryKey
    val date: String, // Formato "YYYY-MM-DD"
    val pagesRead: Int = 0,
    val readingTimeMinutes: Int = 0
)