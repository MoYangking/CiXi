package com.moyang.e4.data

import android.content.Context
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.appDataStore by preferencesDataStore(name = "word_memory_settings")
private const val RUNTIME_PREFS_NAME = "word_memory_runtime"
private const val KEY_REMINDER_ENABLED_SNAPSHOT = "reminder_enabled_snapshot"
private const val DEFAULT_REMINDER_INTERVAL_MINUTES = 5
private const val DEFAULT_QUESTIONS_PER_SESSION = 1
private const val DEFAULT_HISTORICAL_WRONG_REVIEW_CHANCE_PERCENT = 10
private const val DEFAULT_HISTORICAL_FUZZY_REVIEW_CHANCE_PERCENT = 5

data class AppSettings(
    val reminderEnabled: Boolean = false,
    val reminderIntervalMinutes: Int = DEFAULT_REMINDER_INTERVAL_MINUTES,
    val questionsPerSession: Int = DEFAULT_QUESTIONS_PER_SESSION,
    val historicalWrongReviewChancePercent: Int = DEFAULT_HISTORICAL_WRONG_REVIEW_CHANCE_PERCENT,
    val historicalFuzzyReviewChancePercent: Int = DEFAULT_HISTORICAL_FUZZY_REVIEW_CHANCE_PERCENT,
    val openAiBaseUrl: String = "",
    val openAiApiKey: String = "",
    val openAiModel: String = "gpt-4.1-mini",
    val lastReminderAt: Long = 0L,
    val activeRoundKey: String = WordTextNormalizer.initialRoundKey(),
    val sessionRemainingCount: Int = 0,
)

class SettingsRepository(private val context: Context) {
    private object Keys {
        val reminderEnabled = booleanPreferencesKey("reminder_enabled")
        val reminderIntervalMinutes = intPreferencesKey("reminder_interval_minutes")
        val questionsPerSession = intPreferencesKey("questions_per_session")
        val historicalWrongReviewChancePercent = intPreferencesKey("historical_wrong_review_chance_percent")
        val historicalFuzzyReviewChancePercent = intPreferencesKey("historical_fuzzy_review_chance_percent")
        val openAiBaseUrl = stringPreferencesKey("open_ai_base_url")
        val openAiApiKey = stringPreferencesKey("open_ai_api_key")
        val openAiModel = stringPreferencesKey("open_ai_model")
        val lastReminderAt = longPreferencesKey("last_reminder_at")
        val activeRoundKey = stringPreferencesKey("active_round_key")
        val sessionRemainingCount = intPreferencesKey("session_remaining_count")
    }

    val settings: Flow<AppSettings> = context.appDataStore.data.map { preferences ->
        AppSettings(
            reminderEnabled = preferences[Keys.reminderEnabled] ?: false,
            reminderIntervalMinutes = preferences[Keys.reminderIntervalMinutes] ?: DEFAULT_REMINDER_INTERVAL_MINUTES,
            questionsPerSession = preferences[Keys.questionsPerSession] ?: DEFAULT_QUESTIONS_PER_SESSION,
            historicalWrongReviewChancePercent = preferences[Keys.historicalWrongReviewChancePercent]
                ?: DEFAULT_HISTORICAL_WRONG_REVIEW_CHANCE_PERCENT,
            historicalFuzzyReviewChancePercent = preferences[Keys.historicalFuzzyReviewChancePercent]
                ?: DEFAULT_HISTORICAL_FUZZY_REVIEW_CHANCE_PERCENT,
            openAiBaseUrl = preferences[Keys.openAiBaseUrl].orEmpty(),
            openAiApiKey = preferences[Keys.openAiApiKey].orEmpty(),
            openAiModel = preferences[Keys.openAiModel] ?: "gpt-4.1-mini",
            lastReminderAt = preferences[Keys.lastReminderAt] ?: 0L,
            activeRoundKey = preferences[Keys.activeRoundKey] ?: WordTextNormalizer.initialRoundKey(),
            sessionRemainingCount = preferences[Keys.sessionRemainingCount] ?: 0,
        )
    }

    suspend fun ensureInitialized() {
        var reminderEnabled = false
        update { preferences ->
            if (preferences[Keys.reminderIntervalMinutes] == null) {
                preferences[Keys.reminderIntervalMinutes] = DEFAULT_REMINDER_INTERVAL_MINUTES
            }
            if (preferences[Keys.questionsPerSession] == null) {
                preferences[Keys.questionsPerSession] = DEFAULT_QUESTIONS_PER_SESSION
            }
            if (preferences[Keys.historicalWrongReviewChancePercent] == null) {
                preferences[Keys.historicalWrongReviewChancePercent] = DEFAULT_HISTORICAL_WRONG_REVIEW_CHANCE_PERCENT
            }
            if (preferences[Keys.historicalFuzzyReviewChancePercent] == null) {
                preferences[Keys.historicalFuzzyReviewChancePercent] = DEFAULT_HISTORICAL_FUZZY_REVIEW_CHANCE_PERCENT
            }
            if (preferences[Keys.activeRoundKey].isNullOrBlank()) {
                preferences[Keys.activeRoundKey] = WordTextNormalizer.initialRoundKey()
            }
            if (preferences[Keys.sessionRemainingCount] == null) {
                preferences[Keys.sessionRemainingCount] = 0
            }
            reminderEnabled = preferences[Keys.reminderEnabled] ?: false
        }
        persistReminderEnabledSnapshot(reminderEnabled)
    }

    suspend fun snapshot(): AppSettings {
        ensureInitialized()
        return settings.first()
    }

    suspend fun setReminderEnabled(enabled: Boolean) {
        update { it[Keys.reminderEnabled] = enabled }
        persistReminderEnabledSnapshot(enabled)
    }

    suspend fun updateReminderConfig(intervalMinutes: Int, questionsPerSession: Int) {
        update {
            it[Keys.reminderIntervalMinutes] = intervalMinutes.coerceIn(1, 180)
            it[Keys.questionsPerSession] = questionsPerSession.coerceIn(1, 20)
        }
    }

    suspend fun updateHistoricalReviewConfig(wrongChancePercent: Int, fuzzyChancePercent: Int) {
        update {
            it[Keys.historicalWrongReviewChancePercent] = wrongChancePercent.coerceIn(0, 100)
            it[Keys.historicalFuzzyReviewChancePercent] = fuzzyChancePercent.coerceIn(0, 100)
        }
    }

    suspend fun updateAiConfig(baseUrl: String, apiKey: String, model: String) {
        update {
            it[Keys.openAiBaseUrl] = baseUrl.trim()
            it[Keys.openAiApiKey] = apiKey.trim()
            it[Keys.openAiModel] = model.trim().ifBlank { "gpt-4.1-mini" }
        }
    }

    suspend fun setActiveRoundKey(roundKey: String) {
        update { it[Keys.activeRoundKey] = roundKey }
    }

    suspend fun startNewRound(now: Long = System.currentTimeMillis()): String {
        val roundKey = WordTextNormalizer.createRoundKey(now)
        update {
            it[Keys.activeRoundKey] = roundKey
            it[Keys.sessionRemainingCount] = 0
        }
        return roundKey
    }

    suspend fun setLastReminderAt(timestamp: Long) {
        update { it[Keys.lastReminderAt] = timestamp }
    }

    suspend fun startReminderCycle(now: Long = System.currentTimeMillis()) {
        update {
            it[Keys.reminderEnabled] = true
            it[Keys.lastReminderAt] = now
            it[Keys.sessionRemainingCount] = 0
        }
        persistReminderEnabledSnapshot(true)
    }

    suspend fun beginReminderSession(
        questionCount: Int,
        now: Long = System.currentTimeMillis(),
    ) {
        update {
            it[Keys.reminderEnabled] = true
            it[Keys.lastReminderAt] = now
            it[Keys.sessionRemainingCount] = questionCount.coerceIn(1, 20)
        }
        persistReminderEnabledSnapshot(true)
    }

    suspend fun finishAnsweredQuestion(): Int {
        var remaining = 0
        context.appDataStore.edit { preferences ->
            val current = preferences[Keys.sessionRemainingCount] ?: 0
            remaining = (current - 1).coerceAtLeast(0)
            preferences[Keys.sessionRemainingCount] = remaining
        }
        return remaining
    }

    suspend fun clearReminderSession() {
        update { it[Keys.sessionRemainingCount] = 0 }
    }

    suspend fun stopReminderCycle() {
        update {
            it[Keys.reminderEnabled] = false
            it[Keys.sessionRemainingCount] = 0
        }
        persistReminderEnabledSnapshot(false)
    }

    fun peekReminderEnabled(): Boolean {
        return context.getSharedPreferences(RUNTIME_PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_REMINDER_ENABLED_SNAPSHOT, false)
    }

    private fun persistReminderEnabledSnapshot(enabled: Boolean) {
        context.getSharedPreferences(RUNTIME_PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_REMINDER_ENABLED_SNAPSHOT, enabled)
            .apply()
    }

    private suspend fun update(block: suspend (MutablePreferences) -> Unit) {
        context.appDataStore.edit { preferences ->
            block(preferences)
        }
    }
}
