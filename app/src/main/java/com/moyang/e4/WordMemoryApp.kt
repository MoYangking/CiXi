package com.moyang.e4

import android.app.Application
import android.content.Context
import androidx.room.Room
import com.moyang.e4.data.OpenAiCompatibleMeaningProvider
import com.moyang.e4.data.SettingsRepository
import com.moyang.e4.data.WordRepository
import com.moyang.e4.data.local.AppDatabase
import com.moyang.e4.data.local.MIGRATION_1_2
import com.moyang.e4.data.local.MIGRATION_2_3
import com.moyang.e4.data.local.MIGRATION_3_4
import com.moyang.e4.reminder.QuizPromptCoordinator
import com.moyang.e4.reminder.ReminderController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class WordMemoryApp : Application() {
    val container: AppContainer by lazy { AppContainer(this) }
}

class AppContainer(private val context: Context) {
    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val database: AppDatabase by lazy {
        Room.databaseBuilder(context, AppDatabase::class.java, "word-memory.db")
            .addMigrations(MIGRATION_1_2)
            .addMigrations(MIGRATION_2_3)
            .addMigrations(MIGRATION_3_4)
            .fallbackToDestructiveMigration()
            .build()
    }

    val settingsRepository: SettingsRepository by lazy { SettingsRepository(context) }
    val promptCoordinator: QuizPromptCoordinator by lazy { QuizPromptCoordinator() }
    val aiMeaningProvider: OpenAiCompatibleMeaningProvider by lazy {
        OpenAiCompatibleMeaningProvider(settingsRepository)
    }
    val wordRepository: WordRepository by lazy {
        WordRepository(
            appContext = context,
            wordDao = database.wordDao(),
            dailyDeckDao = database.dailyDeckDao(),
            quizRecordDao = database.quizRecordDao(),
            settingsRepository = settingsRepository,
            aiMeaningProvider = aiMeaningProvider,
        )
    }
    val reminderController: ReminderController by lazy {
        ReminderController(context)
    }

    init {
        applicationScope.launch {
            settingsRepository.ensureInitialized()
            wordRepository.ensureSeeded()
        }
    }
}

fun Context.appContainer(): AppContainer = (applicationContext as WordMemoryApp).container
