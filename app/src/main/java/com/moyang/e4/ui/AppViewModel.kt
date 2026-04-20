package com.moyang.e4.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.moyang.e4.AppContainer
import com.moyang.e4.data.AddSource
import com.moyang.e4.data.AddWordResult
import com.moyang.e4.data.AppSettings
import com.moyang.e4.data.HistoryDay
import com.moyang.e4.data.MemoryStrength
import com.moyang.e4.data.QuizQuestion
import com.moyang.e4.data.QuizRecordResult
import com.moyang.e4.data.ReviewBookType
import com.moyang.e4.data.ReviewBooksDashboard
import com.moyang.e4.data.TodayDashboard
import com.moyang.e4.data.WordEntry
import com.moyang.e4.data.WordTextNormalizer
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class ManualMeaningDialogState(
    val word: String,
    val reason: String?,
)

private data class ActiveReviewSession(
    val type: ReviewBookType,
    val allowedWordIds: Set<Long>,
    val remainingCount: Int,
)

class AppViewModel(
    private val container: AppContainer,
) : ViewModel() {
    private val manualQueue = ArrayDeque<ManualMeaningDialogState>()
    private val _searchResults = MutableStateFlow<List<WordEntry>>(emptyList())
    private val _manualDialog = MutableStateFlow<ManualMeaningDialogState?>(null)
    private val _isBusy = MutableStateFlow(false)
    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    private var searchJob: Job? = null

    val settings: StateFlow<AppSettings> = container.wordRepository.observeSettings()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = AppSettings(),
        )

    val todayDashboard: StateFlow<TodayDashboard> = settings
        .flatMapLatest { container.wordRepository.observeTodayDashboard(it.activeRoundKey) }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = TodayDashboard(
                totalWords = 0,
                answeredCount = 0,
                correctRate = 0f,
                masteredCount = 0,
                words = emptyList(),
            ),
        )

    val historyDays: StateFlow<List<HistoryDay>> = container.wordRepository.observeHistory()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList(),
        )

    val reviewBooks: StateFlow<ReviewBooksDashboard> = container.wordRepository.observeReviewBooks()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = ReviewBooksDashboard(),
        )

    val searchResults: StateFlow<List<WordEntry>> = _searchResults.asStateFlow()
    val manualDialog: StateFlow<ManualMeaningDialogState?> = _manualDialog.asStateFlow()
    val pendingQuiz = container.promptCoordinator.inAppQuestion
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()
    val messages = _messages.asSharedFlow()
    private var activeReviewSession: ActiveReviewSession? = null

    fun updateSearchQuery(query: String) {
        searchJob?.cancel()
        if (query.isBlank()) {
            _searchResults.value = emptyList()
            return
        }

        searchJob = viewModelScope.launch {
            delay(180)
            _searchResults.value = container.wordRepository.searchWords(query)
        }
    }

    fun addExistingWord(wordId: Long) {
        viewModelScope.launch {
            val wasEmpty = todayDashboard.value.totalWords == 0
            val added = container.wordRepository.addExistingWordToToday(
                wordId = wordId,
                date = currentRoundKey(),
                addedFrom = AddSource.SEARCH,
            )
            if (added) {
                restartReminderCycleIfNeeded(wasEmpty)
            }
            emitMessage(if (added) "已加入当前这一轮的单词列表" else "这个单词已经在当前这一轮里了")
        }
    }

    fun generateWordFromQuery(query: String) {
        viewModelScope.launch {
            setBusy(true)
            val wasEmpty = todayDashboard.value.totalWords == 0
            when (val result = container.wordRepository.resolveAndAddWord(query, currentRoundKey(), AddSource.SEARCH)) {
                is AddWordResult.Added -> {
                    if (result.addedToToday) {
                        restartReminderCycleIfNeeded(wasEmpty)
                    }
                    emitMessage(
                        if (result.addedToToday) {
                            if (result.viaAi) "已用 AI 生成释义并加入当前这一轮" else "已加入当前这一轮"
                        } else {
                            "这个单词已经在当前这一轮里了"
                        }
                    )
                }

                is AddWordResult.NeedsManual -> {
                    enqueueManual(ManualMeaningDialogState(result.word, result.reason))
                }
            }
            setBusy(false)
        }
    }

    fun importBatchWords(rawInput: String) {
        if (rawInput.isBlank()) {
            viewModelScope.launch { emitMessage("先贴一些单词吧，一行一个") }
            return
        }

        viewModelScope.launch {
            setBusy(true)
            runCatching {
                val entries = WordTextNormalizer.parseBatchImportEntries(rawInput)
                require(entries.isNotEmpty()) { "先贴一些单词吧，一行一个" }
                val wasEmpty = todayDashboard.value.totalWords == 0
                val result = container.wordRepository.addBatchWords(entries, currentRoundKey())
                if (result.addedCount > 0) {
                    restartReminderCycleIfNeeded(wasEmpty)
                }
                result to entries.size
            }.fold(
                onSuccess = { (result, totalCount) ->
                    emitMessage(
                        buildString {
                            append("批量导入完成：处理 $totalCount 行，新增 ${result.addedCount} 个")
                            if (result.duplicateCount > 0) append("，已在当前轮次 ${result.duplicateCount} 个")
                            if (result.providedMeaningCount > 0) append("，直接导入释义 ${result.providedMeaningCount} 个")
                            if (result.aiCreatedCount > 0) append("，AI 新建 ${result.aiCreatedCount} 个")
                        }
                    )
                    result.manualQueue.forEach { word ->
                        enqueueManual(ManualMeaningDialogState(word, "这一行只有单词，且 AI 释义失败，请手动补中文意思"))
                    }
                },
                onFailure = {
                    emitMessage(it.message ?: "批量导入失败")
                },
            )
            setBusy(false)
        }
    }

    fun saveManualMeaning(word: String, rawDefinitions: String) {
        viewModelScope.launch {
            setBusy(true)
            val wasEmpty = todayDashboard.value.totalWords == 0
            runCatching {
                container.wordRepository.saveManualMeaning(
                    rawWord = word,
                    rawDefinitions = rawDefinitions,
                    date = currentRoundKey(),
                    addedFrom = AddSource.AI,
                )
            }.fold(
                onSuccess = {
                    restartReminderCycleIfNeeded(wasEmpty)
                    advanceManualQueue()
                    emitMessage("已保存手动释义并加入当前这一轮")
                },
                onFailure = {
                    emitMessage(it.message ?: "手动释义保存失败")
                },
            )
            setBusy(false)
        }
    }

    fun skipManualMeaning() {
        advanceManualQueue()
    }

    fun saveAiConfig(baseUrl: String, apiKey: String, model: String) {
        viewModelScope.launch {
            container.wordRepository.saveAiConfig(baseUrl, apiKey, model)
            emitMessage("AI 接口设置已保存")
        }
    }

    fun saveReminderConfig(intervalMinutesInput: String, questionsPerSessionInput: String) {
        viewModelScope.launch {
            val intervalMinutes = intervalMinutesInput.trim().toIntOrNull()
            if (intervalMinutes == null || intervalMinutes !in 1..180) {
                emitMessage("提醒间隔请输入 1 到 180 分钟")
                return@launch
            }

            val questionsPerSession = questionsPerSessionInput.trim().toIntOrNull()
            if (questionsPerSession == null || questionsPerSession !in 1..20) {
                emitMessage("每轮题数请输入 1 到 20")
                return@launch
            }

            container.wordRepository.saveReminderConfig(intervalMinutes, questionsPerSession)
            if (settings.value.reminderEnabled) {
                container.settingsRepository.startReminderCycle()
                container.reminderController.start()
                emitMessage("提醒设置已保存，新的倒计时会从现在开始")
            } else {
                emitMessage("提醒设置已保存")
            }
        }
    }

    fun saveHistoricalReviewConfig(wrongChanceInput: String, fuzzyChanceInput: String) {
        viewModelScope.launch {
            val wrongChance = wrongChanceInput.trim().toIntOrNull()
            if (wrongChance == null || wrongChance !in 0..100) {
                emitMessage("历史错词插题概率请输入 0 到 100")
                return@launch
            }

            val fuzzyChance = fuzzyChanceInput.trim().toIntOrNull()
            if (fuzzyChance == null || fuzzyChance !in 0..100) {
                emitMessage("历史模糊词插题概率请输入 0 到 100")
                return@launch
            }

            if (wrongChance + fuzzyChance > 100) {
                emitMessage("错词和模糊词的概率相加不能超过 100")
                return@launch
            }

            container.wordRepository.saveHistoricalReviewConfig(wrongChance, fuzzyChance)
            emitMessage("历史薄弱词权重已保存")
        }
    }

    fun startReviewBook(type: ReviewBookType) {
        viewModelScope.launch {
            val targetCount = settings.value.questionsPerSession.coerceAtLeast(1)
            val wordIds = container.wordRepository.prepareReviewBookSession(
                type = type,
                limit = targetCount,
                date = currentRoundKey(),
            )
            if (wordIds.isEmpty()) {
                emitMessage(
                    if (type == ReviewBookType.WRONG) {
                        "错词本还是空的，先做几题再来复习吧"
                    } else {
                        "模糊词本还是空的，先做几题再来复习吧"
                    }
                )
                return@launch
            }

            activeReviewSession = ActiveReviewSession(
                type = type,
                allowedWordIds = wordIds,
                remainingCount = minOf(targetCount, wordIds.size),
            )
            container.settingsRepository.clearReminderSession()
            container.promptCoordinator.dismissInApp()
            val question = container.wordRepository.buildNextQuestion(
                date = currentRoundKey(),
                allowedWordIds = wordIds,
                reviewBookType = type,
                includeHistoricalReview = false,
            )
            if (question == null) {
                activeReviewSession = null
                emitMessage("这组复习词暂时还出不了题，稍后再试试")
                return@launch
            }

            container.promptCoordinator.tryShowInApp(question)
            emitMessage("${reviewBookTitle(type)}专项复习开始了")
        }
    }

    fun clearTodayWords() {
        viewModelScope.launch {
            val clearedCount = container.wordRepository.clearTodayWords(currentRoundKey())
            if (clearedCount <= 0) {
                emitMessage("当前这一轮没有可归档的单词")
                return@launch
            }

            activeReviewSession = null
            container.settingsRepository.startNewRound()
            container.promptCoordinator.dismissInApp()
            if (settings.value.reminderEnabled) {
                container.reminderController.start()
            }
            emitMessage("已归档本轮的 $clearedCount 个单词，并开始新一轮")
        }
    }

    fun setReminderEnabled(enabled: Boolean) {
        viewModelScope.launch {
            if (enabled) {
                container.settingsRepository.startReminderCycle()
                container.reminderController.start()
                emitMessage(
                    "提醒已开启，${settings.value.reminderIntervalMinutes} 分钟后会开始本轮，共 ${settings.value.questionsPerSession} 题"
                )
            } else {
                activeReviewSession = null
                container.settingsRepository.stopReminderCycle()
                container.promptCoordinator.dismissInApp()
                container.reminderController.stop()
                emitMessage("提醒已关闭")
            }
        }
    }

    fun answerQuiz(question: QuizQuestion, selectedIndex: Int) {
        viewModelScope.launch {
            val correct = container.wordRepository.answerQuestion(question, selectedIndex)
            val remaining = finishQuestionSession(question)
            if (!correct) {
                advanceQuizAfterFeedback(question)
                return@launch
            }

            if (remaining <= 0) {
                container.promptCoordinator.dismissInApp(question.questionId)
                emitMessage(if (isReviewQuestion(question)) "答对了，本次专项复习完成了" else "答对了，这一轮完成了")
                return@launch
            }

            container.promptCoordinator.dismissInApp(question.questionId)
            emitMessage("答对了，还剩 $remaining 题")
            delay(400)
            nextQuestionFor(question)?.let { nextQuestion ->
                container.promptCoordinator.tryShowInApp(nextQuestion)
            } ?: run {
                clearSessionAfterExhausted(question)
                emitMessage(if (isReviewQuestion(question)) "本次专项复习完成了" else "这一轮完成了")
            }
        }
    }

    fun markQuizAsForgotten(question: QuizQuestion) {
        viewModelScope.launch {
            container.wordRepository.recordQuizResult(
                question = question,
                result = QuizRecordResult.WRONG,
                selectedAnswer = "完全不会",
                memoryStrength = MemoryStrength.COMPLETELY_FORGOTTEN,
            )
            finishQuestionSession(question)
        }
    }

    fun markQuizAsFuzzy(question: QuizQuestion) {
        viewModelScope.launch {
            container.wordRepository.recordQuizResult(
                question = question,
                result = QuizRecordResult.FUZZY,
                selectedAnswer = "易混",
                memoryStrength = MemoryStrength.EASY_CONFUSED,
            )
            finishQuestionSession(question)
        }
    }

    fun answerQuizWrong(question: QuizQuestion, selectedIndex: Int) {
        viewModelScope.launch {
            container.wordRepository.answerQuestion(question, selectedIndex)
            finishQuestionSession(question)
        }
    }

    fun continueQuizAfterFeedback(question: QuizQuestion) {
        viewModelScope.launch {
            advanceQuizAfterFeedback(question)
        }
    }

    fun snoozeQuiz(question: QuizQuestion) {
        viewModelScope.launch {
            container.wordRepository.snoozeQuestion(question)
            if (isReviewQuestion(question)) {
                activeReviewSession = null
            } else {
                container.settingsRepository.setLastReminderAt(System.currentTimeMillis())
                container.settingsRepository.clearReminderSession()
            }
            container.promptCoordinator.dismissInApp(question.questionId)
            emitMessage(
                if (isReviewQuestion(question)) {
                    "已结束这次专项复习，这道题会稍后再问"
                } else {
                    "这道题会在 ${settings.value.reminderIntervalMinutes} 分钟后再问你一次"
                }
            )
        }
    }

    fun showMessage(message: String) {
        viewModelScope.launch {
            emitMessage(message)
        }
    }

    private fun enqueueManual(item: ManualMeaningDialogState) {
        if (_manualDialog.value == null) {
            _manualDialog.value = item
        } else {
            manualQueue += item
        }
    }

    private fun advanceManualQueue() {
        _manualDialog.value = manualQueue.removeFirstOrNull()
    }

    private suspend fun emitMessage(message: String) {
        _messages.emit(message)
    }

    private fun setBusy(value: Boolean) {
        _isBusy.value = value
    }

    private fun currentRoundKey(): String = settings.value.activeRoundKey

    private suspend fun restartReminderCycleIfNeeded(wasEmpty: Boolean) {
        if (!wasEmpty || !settings.value.reminderEnabled) return
        container.settingsRepository.startReminderCycle()
        container.reminderController.start()
    }

    private suspend fun finishQuestionSession(question: QuizQuestion): Int {
        if (!isReviewQuestion(question)) {
            return container.settingsRepository.finishAnsweredQuestion()
        }

        val session = activeReviewSession?.takeIf { it.type == question.reviewBookType } ?: return 0
        val remaining = (session.remainingCount - 1).coerceAtLeast(0)
        activeReviewSession = if (remaining > 0) session.copy(remainingCount = remaining) else null
        return remaining
    }

    private suspend fun nextQuestionFor(question: QuizQuestion): QuizQuestion? {
        val reviewSession = activeReviewSession
        return if (isReviewQuestion(question)) {
            if (reviewSession == null) return null
            container.wordRepository.buildNextQuestion(
                date = question.date,
                excludeWordId = question.wordId,
                allowedWordIds = reviewSession.allowedWordIds,
                reviewBookType = reviewSession.type,
                includeHistoricalReview = false,
            )
        } else {
            container.wordRepository.buildNextQuestion(
                date = question.date,
                excludeWordId = question.wordId,
            )
        }
    }

    private suspend fun clearSessionAfterExhausted(question: QuizQuestion) {
        if (isReviewQuestion(question)) {
            activeReviewSession = null
        } else {
            container.settingsRepository.clearReminderSession()
        }
    }

    private suspend fun advanceQuizAfterFeedback(question: QuizQuestion) {
        container.promptCoordinator.dismissInApp(question.questionId)
        delay(80)
        val remaining = if (isReviewQuestion(question)) {
            activeReviewSession?.remainingCount ?: 0
        } else {
            container.settingsRepository.snapshot().sessionRemainingCount
        }
        if (remaining <= 0) {
            emitMessage(if (isReviewQuestion(question)) "本次专项复习完成了" else "这一轮完成了")
            return
        }

        delay(250)
        val nextQuestion = nextQuestionFor(question)
        if (nextQuestion != null) {
            container.promptCoordinator.tryShowInApp(nextQuestion)
        } else {
            clearSessionAfterExhausted(question)
            emitMessage(if (isReviewQuestion(question)) "本次专项复习完成了" else "这一轮完成了")
        }
    }

    private fun isReviewQuestion(question: QuizQuestion): Boolean = question.reviewBookType != null

    private fun reviewBookTitle(type: ReviewBookType): String = when (type) {
        ReviewBookType.WRONG -> "错词本"
        ReviewBookType.FUZZY -> "模糊词本"
    }

    companion object {
        fun factory(container: AppContainer): ViewModelProvider.Factory {
            return object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return AppViewModel(container) as T
                }
            }
        }
    }
}
