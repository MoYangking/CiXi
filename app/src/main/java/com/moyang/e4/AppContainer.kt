package com.moyang.e4

import android.content.Context
import com.moyang.e4.data.Cet4WordSeeder
import com.moyang.e4.data.LearningRepository
import com.moyang.e4.data.OpenAiCompatibleMeaningProvider
import com.moyang.e4.data.QuizQuestionFactory
import com.moyang.e4.data.SettingsRepository
import com.moyang.e4.data.local.AppDatabaseFactory
import com.moyang.e4.reminder.QuizPromptCoordinator
import com.moyang.e4.reminder.ReminderController

/** Owns object construction only; startup work lives in [AppStartup]. */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext
    private val database by lazy { AppDatabaseFactory.create(appContext) }

    val settingsRepository: SettingsRepository by lazy { SettingsRepository(appContext) }
    val promptCoordinator: QuizPromptCoordinator by lazy { QuizPromptCoordinator() }
    val reminderController: ReminderController by lazy {
        ReminderController(appContext, settingsRepository)
    }

    private val aiMeaningProvider by lazy {
        OpenAiCompatibleMeaningProvider(settingsRepository)
    }
    private val wordSeeder by lazy {
        Cet4WordSeeder(appContext, database.wordDao())
    }
    private val quizQuestionFactory by lazy {
        QuizQuestionFactory(database.wordDao())
    }

    val learningRepository: LearningRepository by lazy {
        LearningRepository(
            wordDao = database.wordDao(),
            roundDeckDao = database.roundDeckDao(),
            quizRecordDao = database.quizRecordDao(),
            settingsRepository = settingsRepository,
            aiMeaningProvider = aiMeaningProvider,
            wordSeeder = wordSeeder,
            quizQuestionFactory = quizQuestionFactory,
        )
    }

    val startup: AppStartup by lazy {
        AppStartup(
            settingsRepository = settingsRepository,
            reminderController = reminderController,
            learningRepository = learningRepository,
        )
    }
}
