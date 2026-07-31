package com.moyang.e4.data.local

import android.content.Context
import androidx.room.Room

/** Keeps Room construction and migration registration in one place. */
object AppDatabaseFactory {
    fun create(context: Context): AppDatabase =
        Room.databaseBuilder(context, AppDatabase::class.java, DATABASE_NAME)
            .addMigrations(
                MIGRATION_1_2,
                MIGRATION_2_3,
                MIGRATION_3_4,
                MIGRATION_4_5,
                MIGRATION_5_6,
                MIGRATION_6_7,
            )
            .fallbackToDestructiveMigration()
            .build()

    // Retained across the rename so existing installations keep their data.
    private const val DATABASE_NAME = "word-memory.db"
}
