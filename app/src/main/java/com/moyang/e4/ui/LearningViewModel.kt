package com.moyang.e4.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.moyang.e4.data.AddSource
import com.moyang.e4.data.AddWordResult
import com.moyang.e4.data.AppSettings
import com.moyang.e4.data.CurrentRoundDashboard
import com.moyang.e4.data.LearningRepository
import com.moyang.e4.data.ReviewBookType
import com.moyang.e4.data.ReviewBooksDashboard
import com.moyang.e4.data.RoundHistory
import com.moyang.e4.data.SettingsRepository
import com.moyang.e4.data.WordEntry
import com.moyang.e4.data.WordTextNormalizer
import com.moyang.e4.reminder.ReminderKeepAlivePermissions
import com.moyang.e4.reminder.ReminderKeepAliveStatus
import com.moyang.e4.reminder.ReminderController
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class ManualMeaningDialogState(
    val word: String,
    val reason: String?,
)

class LearningViewModel(
    private val learningRepository: LearningRepository,
    private val settingsRepository: SettingsRepository,
    private val reminderController: ReminderController,
) : ViewModel() {
    private val manualQueue = ArrayDeque<ManualMeaningDialogState>()
    private val _searchResults = MutableStateFlow<List<WordEntry>>(emptyList())
    private val _manualDialog = MutableStateFlow<ManualMeaningDialogState?>(null)
    private val _isBusy = MutableStateFlow(false)
    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    private val _keepAlivePermissions = MutableStateFlow(reminderController.snapshotKeepAlivePermissions())
    private var searchJob: Job? = null

    val settings: StateFlow<AppSettings> = settingsRepository.settings
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = AppSettings(),
        )

    val currentRoundDashboard: StateFlow<CurrentRoundDashboard> = settings
        .flatMapLatest { learningRepository.observeCurrentRoundDashboard(it.activeRoundKey) }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = CurrentRoundDashboard(
                totalWords = 0,
                answeredCount = 0,
                correctRate = 0f,
                masteredCount = 0,
                words = emptyList(),
            ),
        )

    val roundHistory: StateFlow<List<RoundHistory>> = learningRepository.observeRoundHistory()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList(),
        )

    val reviewBooks: StateFlow<ReviewBooksDashboard> = learningRepository.observeReviewBooks()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = ReviewBooksDashboard(),
        )

    val searchResults: StateFlow<List<WordEntry>> = _searchResults.asStateFlow()
    val manualDialog: StateFlow<ManualMeaningDialogState?> = _manualDialog.asStateFlow()
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()
    val messages = _messages.asSharedFlow()
    val keepAliveStatus: StateFlow<ReminderKeepAliveStatus> = combine(
        settings,
        _keepAlivePermissions,
        reminderController.serviceRunning,
    ) { settings, permissions, serviceRunning ->
        reminderController.resolveKeepAliveStatus(
            reminderEnabled = settings.reminderEnabled,
            permissions = permissions,
            serviceRunning = serviceRunning,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = reminderController.resolveKeepAliveStatus(
            reminderEnabled = false,
            permissions = _keepAlivePermissions.value,
        ),
    )

    fun updateSearchQuery(query: String) {
        searchJob?.cancel()
        if (query.isBlank()) {
            _searchResults.value = emptyList()
            return
        }

        searchJob = viewModelScope.launch {
            delay(180)
            _searchResults.value = learningRepository.searchWords(query)
        }
    }

    fun addExistingWord(wordId: Long) {
        viewModelScope.launch {
            val wasEmpty = currentRoundDashboard.value.totalWords == 0
            val added = learningRepository.addExistingWordToRound(
                wordId = wordId,
                roundKey = currentRoundKey(),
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
            val wasEmpty = currentRoundDashboard.value.totalWords == 0
            when (val result = learningRepository.resolveAndAddWord(query, currentRoundKey(), AddSource.SEARCH)) {
                is AddWordResult.Added -> {
                    if (result.addedToCurrentRound) {
                        restartReminderCycleIfNeeded(wasEmpty)
                    }
                    emitMessage(
                        if (result.addedToCurrentRound) {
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
                val wasEmpty = currentRoundDashboard.value.totalWords == 0
                val result = learningRepository.addBatchWords(entries, currentRoundKey())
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
            val wasEmpty = currentRoundDashboard.value.totalWords == 0
            runCatching {
                learningRepository.saveManualMeaning(
                    rawWord = word,
                    rawDefinitions = rawDefinitions,
                    roundKey = currentRoundKey(),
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
            settingsRepository.updateAiConfig(baseUrl, apiKey, model)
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

            settingsRepository.updateReminderConfig(intervalMinutes, questionsPerSession)
            if (settings.value.reminderEnabled) {
                settingsRepository.startReminderCycle()
                val permissions = refreshKeepAlivePermissions()
                reminderController.start(permissions)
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

            settingsRepository.updateHistoricalReviewConfig(wrongChance, fuzzyChance)
            emitMessage("历史薄弱词权重已保存")
        }
    }

    fun startReviewBook(type: ReviewBookType, preferredWordIds: Set<Long>? = null) {
        viewModelScope.launch {
            val targetCount = settings.value.questionsPerSession.coerceAtLeast(1)
            val wordIds = learningRepository.prepareReviewBookSession(
                type = type,
                limit = targetCount,
                roundKey = currentRoundKey(),
                preferredWordIds = preferredWordIds,
            )
            if (wordIds.isEmpty()) {
                emitMessage(
                    if (!preferredWordIds.isNullOrEmpty()) {
                        "当前筛选下没有可复习的词，换个关键词或筛选条件试试"
                    } else if (type == ReviewBookType.WRONG) {
                        "错词本还是空的，先做几题再来复习吧"
                    } else {
                        "模糊词本还是空的，先做几题再来复习吧"
                    }
                )
                return@launch
            }

            val question = learningRepository.buildNextQuestion(
                roundKey = currentRoundKey(),
                allowedWordIds = wordIds,
                reviewBookType = type,
                includeHistoricalReview = false,
            )
            if (question == null) {
                emitMessage("这组复习词暂时还出不了题，稍后再试试")
                return@launch
            }

            val permissions = refreshKeepAlivePermissions()
            when {
                !permissions.overlayGranted -> {
                    emitMessage("没有悬浮窗权限时，专项复习无法显示全局弹窗")
                }

                !permissions.notificationGranted -> {
                    emitMessage("没有通知权限时，专项复习无法稳定拉起")
                }

                !permissions.foregroundServiceAllowed -> {
                    reminderController.startReviewSession(
                        type = type,
                        allowedWordIds = wordIds,
                        roundKey = currentRoundKey(),
                        questionCount = minOf(targetCount, wordIds.size),
                    )
                    emitMessage("系统可能限制特殊用途前台服务；如果专项复习不稳定，再去应用详情页检查限制")
                }

                else -> {
                    reminderController.startReviewSession(
                        type = type,
                        allowedWordIds = wordIds,
                        roundKey = currentRoundKey(),
                        questionCount = minOf(targetCount, wordIds.size),
                    )
                    emitMessage("${reviewBookTitle(type)}专项复习开始了")
                }
            }
        }
    }

    fun archiveCurrentRoundAndStartNewRound() {
        viewModelScope.launch {
            val clearedCount = learningRepository.archiveRoundWords(currentRoundKey())
            if (clearedCount <= 0) {
                emitMessage("当前这一轮没有可归档的单词")
                return@launch
            }

            settingsRepository.startNewRound()
            if (settings.value.reminderEnabled) {
                reminderController.start(refreshKeepAlivePermissions())
            }
            emitMessage("已归档本轮的 $clearedCount 个单词，并开始新一轮")
        }
    }

    fun setReminderEnabled(enabled: Boolean) {
        viewModelScope.launch {
            if (enabled) {
                val permissions = refreshKeepAlivePermissions()
                settingsRepository.startReminderCycle()
                reminderController.start(permissions)
                emitMessage(
                    buildString {
                        append("提醒已开启，${settings.value.reminderIntervalMinutes} 分钟后会开始本轮，共 ${settings.value.questionsPerSession} 题")
                        if (!permissions.batteryOptimizationIgnored) {
                            append("。建议把省电策略设为“无限制”，否则保活会不稳定")
                        }
                    }
                )
            } else {
                settingsRepository.stopReminderCycle()
                reminderController.stop()
                refreshKeepAlivePermissions()
                emitMessage("提醒已关闭")
            }
        }
    }

    fun refreshKeepAliveStatus(ensureService: Boolean = false) {
        viewModelScope.launch {
            val permissions = refreshKeepAlivePermissions()
            if (ensureService) {
                reminderController.ensureRunningIfEnabled(permissions)
            }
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
        settingsRepository.startReminderCycle()
        reminderController.start(refreshKeepAlivePermissions())
    }

    private fun refreshKeepAlivePermissions(): ReminderKeepAlivePermissions {
        return reminderController.snapshotKeepAlivePermissions().also {
            _keepAlivePermissions.value = it
        }
    }

    private fun reviewBookTitle(type: ReviewBookType): String = when (type) {
        ReviewBookType.WRONG -> "错词本"
        ReviewBookType.FUZZY -> "模糊词本"
    }

    companion object {
        fun factory(
            learningRepository: LearningRepository,
            settingsRepository: SettingsRepository,
            reminderController: ReminderController,
        ): ViewModelProvider.Factory {
            return object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return LearningViewModel(
                        learningRepository = learningRepository,
                        settingsRepository = settingsRepository,
                        reminderController = reminderController,
                    ) as T
                }
            }
        }
    }
}
