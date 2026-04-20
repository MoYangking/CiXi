package com.moyang.e4.data

import android.content.Context
import com.moyang.e4.data.local.Cet4AssetParser
import com.moyang.e4.data.local.DailyDeckDao
import com.moyang.e4.data.local.DailyDeckEntity
import com.moyang.e4.data.local.DeckWordRow
import com.moyang.e4.data.local.QuizRecordDao
import com.moyang.e4.data.local.QuizRecordEntity
import com.moyang.e4.data.local.WordDao
import com.moyang.e4.data.local.WordEntryEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.random.Random

private const val FIVE_MINUTES = 5 * 60 * 1000L
private const val TWO_MINUTES = 2 * 60 * 1000L
private const val FIFTEEN_MINUTES = 15 * 60 * 1000L
private const val FOUR_HOURS = 4 * 60 * 60 * 1000L
private const val HISTORICAL_REVIEW_CANDIDATE_LIMIT = 24

private data class WrongQuestionAggregationKey(
    val wordId: Long,
    val mode: QuizMode,
    val prompt: String,
    val correctAnswer: String,
)

class WordRepository(
    private val appContext: Context,
    private val wordDao: WordDao,
    private val dailyDeckDao: DailyDeckDao,
    private val quizRecordDao: QuizRecordDao,
    private val settingsRepository: SettingsRepository,
    private val aiMeaningProvider: AiMeaningProvider,
) {
    private val seedMutex = Mutex()
    @Volatile
    private var seedPrepared = false

    suspend fun ensureSeeded() {
        if (seedPrepared) return
        seedMutex.withLock {
            if (seedPrepared) return@withLock
            withContext(Dispatchers.IO) {
                val entries = Cet4AssetParser.parse(appContext)
                val seededCount = wordDao.countBySource(WordSource.CET4)
                if (seededCount == 0) {
                    wordDao.insertAll(entries)
                } else {
                    syncCet4Entries(entries)
                }
            }
            seedPrepared = true
        }
    }

    fun observeTodayDashboard(date: String): Flow<TodayDashboard> {
        return combine(
            dailyDeckDao.observeDeckWordsByDate(date),
            quizRecordDao.observeByDate(date),
        ) { deckRows, records ->
            val answeredCount = records.count { it.result != QuizRecordResult.SNOOZED }
            val correctCount = records.count { it.result == QuizRecordResult.CORRECT }
            val correctRate = if (answeredCount == 0) 0f else correctCount.toFloat() / answeredCount.toFloat()
            TodayDashboard(
                totalWords = deckRows.size,
                answeredCount = answeredCount,
                correctRate = correctRate,
                masteredCount = deckRows.count { it.status == LearningStatus.MASTERED },
                words = deckRows.map { it.toTodayDeckWord() },
            )
        }
    }

    fun observeHistory(): Flow<List<HistoryDay>> {
        return combine(
            dailyDeckDao.observeAllDeckWords(),
            quizRecordDao.observeAll(),
        ) { deckRows, records ->
            val dates = (deckRows.map { it.date } + records.map { it.date }).distinct().sortedDescending()
            dates.map { date ->
                val dateDeck = deckRows.filter { it.date == date }
                val dateRecords = records.filter { it.date == date }
                val scoredRecords = dateRecords.filter { it.result != QuizRecordResult.SNOOZED }
                val correctCount = scoredRecords.count { it.result == QuizRecordResult.CORRECT }
                val wrongCount = scoredRecords.count { it.result != QuizRecordResult.CORRECT }
                val answeredCount = scoredRecords.size
                val recordsByWordId = dateRecords.groupBy { it.wordId }
                val deckByWordId = dateDeck.associateBy { it.wordId }
                HistoryDay(
                    date = date,
                    totalWords = dateDeck.size,
                    answeredCount = answeredCount,
                    correctCount = correctCount,
                    wrongCount = wrongCount,
                    correctRate = if (answeredCount == 0) 0f else correctCount.toFloat() / answeredCount.toFloat(),
                    masteredCount = dateDeck.count { it.status == LearningStatus.MASTERED },
                    archivedCount = dateDeck.count { it.isArchived },
                    clearedAt = dateDeck.mapNotNull { it.archivedAt }.maxOrNull(),
                    words = dateDeck
                        .sortedWith(
                            compareByDescending<DeckWordRow> { it.archivedAt ?: Long.MIN_VALUE }
                                .thenByDescending { it.lastAskedAt ?: Long.MIN_VALUE }
                                .thenBy { it.word }
                        )
                        .map { row ->
                            val wordRecords = recordsByWordId[row.wordId].orEmpty()
                            val lastRecord = wordRecords.maxByOrNull { it.askedAt }
                            HistoryWord(
                                wordId = row.wordId,
                                word = row.word,
                                partOfSpeech = row.partOfSpeech,
                                primaryDefinitionZh = row.primaryDefinitionZh,
                                definitionsZh = row.definitionsZh,
                                source = row.source,
                                addedFrom = row.addedFrom,
                                status = row.status,
                                correctCount = row.correctCount,
                                wrongCount = row.wrongCount,
                                lastAskedAt = row.lastAskedAt,
                                answeredCount = wordRecords.count { it.result != QuizRecordResult.SNOOZED },
                                lastResult = lastRecord?.result,
                                lastMemoryStrength = lastRecord?.memoryStrength,
                                archivedAt = row.archivedAt,
                            )
                        },
                    quizEntries = dateRecords
                        .sortedByDescending { it.askedAt }
                        .map { record ->
                            val deckRow = deckByWordId[record.wordId]
                            HistoryQuizEntry(
                                wordId = record.wordId,
                                word = deckRow?.word ?: "word#${record.wordId}",
                                partOfSpeech = deckRow?.partOfSpeech.orEmpty(),
                                prompt = record.prompt,
                                correctAnswer = record.correctAnswer,
                                selectedAnswer = record.selectedAnswer,
                                result = record.result,
                                memoryStrength = record.memoryStrength,
                                askedAt = record.askedAt,
                                mode = record.mode,
                            )
                        },
                )
            }
        }
    }

    fun observeReviewBooks(): Flow<ReviewBooksDashboard> {
        return combine(
            dailyDeckDao.observeAllDeckWords(),
            quizRecordDao.observeAll(),
        ) { deckRows, records ->
            val latestDeckByWordId = deckRows
                .sortedBy { WordTextNormalizer.roundStartedAt(it.date) ?: Long.MIN_VALUE }
                .associateBy { it.wordId }
            val scoredRecords = records.filter { it.result != QuizRecordResult.SNOOZED }
            val latestRecords = scoredRecords
                .groupBy { it.wordId }
                .mapValues { (_, value) -> value.maxByOrNull { it.askedAt } }
                .values
                .filterNotNull()
                .sortedByDescending { it.askedAt }

            val wrongWords = mutableListOf<ReviewBookWord>()
            val fuzzyWords = mutableListOf<ReviewBookWord>()

            latestRecords.forEach { record ->
                val deckRow = latestDeckByWordId[record.wordId] ?: return@forEach
                val wordRecords = scoredRecords.filter { it.wordId == record.wordId }
                val reviewWord = ReviewBookWord(
                    wordId = deckRow.wordId,
                    word = deckRow.word,
                    partOfSpeech = deckRow.partOfSpeech,
                    primaryDefinitionZh = deckRow.primaryDefinitionZh,
                    definitionsZh = deckRow.definitionsZh,
                    source = deckRow.source,
                    lastAskedAt = record.askedAt,
                    lastResult = record.result,
                    memoryStrength = record.memoryStrength,
                    wrongCount = wordRecords.count { it.memoryStrength == MemoryStrength.COMPLETELY_FORGOTTEN },
                    fuzzyCount = wordRecords.count { it.memoryStrength == MemoryStrength.EASY_CONFUSED },
                    correctCount = wordRecords.count { it.memoryStrength == MemoryStrength.FAMILIAR },
                )
                when (record.memoryStrength) {
                    MemoryStrength.COMPLETELY_FORGOTTEN -> wrongWords += reviewWord
                    MemoryStrength.EASY_CONFUSED -> fuzzyWords += reviewWord
                    else -> Unit
                }
            }

            val wrongQuestions = scoredRecords
                .groupBy {
                    WrongQuestionAggregationKey(
                        wordId = it.wordId,
                        mode = it.mode,
                        prompt = it.prompt,
                        correctAnswer = it.correctAnswer,
                    )
                }
                .mapNotNull { (key, questionRecords) ->
                    val latestRecord = questionRecords.maxByOrNull { it.askedAt } ?: return@mapNotNull null
                    val lastWrongRecord = questionRecords
                        .filter { it.result == QuizRecordResult.WRONG }
                        .maxByOrNull { it.askedAt }
                        ?: return@mapNotNull null
                    val deckRow = latestDeckByWordId[key.wordId] ?: return@mapNotNull null
                    WrongQuestionBookEntry(
                        entryId = buildString {
                            append(key.wordId)
                            append('-')
                            append(key.mode.name)
                            append('-')
                            append(key.prompt.hashCode())
                            append('-')
                            append(key.correctAnswer.hashCode())
                        },
                        wordId = deckRow.wordId,
                        word = deckRow.word,
                        partOfSpeech = deckRow.partOfSpeech,
                        prompt = key.prompt,
                        correctAnswer = key.correctAnswer,
                        lastWrongAnswer = lastWrongRecord.selectedAnswer,
                        mode = key.mode,
                        wrongCount = questionRecords.count { it.result == QuizRecordResult.WRONG },
                        latestResult = latestRecord.result,
                        latestMemoryStrength = latestRecord.memoryStrength,
                        lastWrongAt = lastWrongRecord.askedAt,
                        latestAskedAt = latestRecord.askedAt,
                    )
                }
                .sortedWith(
                    compareByDescending<WrongQuestionBookEntry> { it.lastWrongAt }
                        .thenByDescending { it.latestAskedAt }
                        .thenBy { it.word }
                )

            ReviewBooksDashboard(
                wrongWords = wrongWords,
                fuzzyWords = fuzzyWords,
                wrongQuestions = wrongQuestions,
            )
        }
    }

    suspend fun searchWords(query: String, limit: Int = 30): List<WordEntry> {
        return withContext(Dispatchers.IO) {
            ensureSeeded()
            val normalized = WordTextNormalizer.normalizeWord(query)
            if (normalized.isBlank()) return@withContext emptyList()
            wordDao.search(normalized, limit).map { it.toDomain() }
        }
    }

    suspend fun addExistingWordToToday(
        wordId: Long,
        date: String? = null,
        addedFrom: AddSource = AddSource.SEARCH,
    ): Boolean {
        return withContext(Dispatchers.IO) {
            val roundKey = date ?: settingsRepository.snapshot().activeRoundKey
            val now = System.currentTimeMillis()
            val existing = dailyDeckDao.findByDateAndWord(roundKey, wordId)
            if (existing != null) {
                if (!existing.isArchived) return@withContext false
                dailyDeckDao.update(
                    existing.copy(
                        addedFrom = addedFrom,
                        isArchived = false,
                        archivedAt = null,
                        nextEligibleAt = now,
                    )
                )
                return@withContext true
            }
            val inserted = dailyDeckDao.insert(
                DailyDeckEntity(
                    date = roundKey,
                    wordId = wordId,
                    addedFrom = addedFrom,
                    status = LearningStatus.NEW,
                    correctCount = 0,
                    wrongCount = 0,
                    lastAskedAt = null,
                    nextEligibleAt = now,
                    isArchived = false,
                    archivedAt = null,
                )
            )
            inserted != -1L
        }
    }

    suspend fun resolveAndAddWord(
        rawWord: String,
        date: String? = null,
        addedFrom: AddSource,
    ): AddWordResult {
        return withContext(Dispatchers.IO) {
            val roundKey = date ?: settingsRepository.snapshot().activeRoundKey
            ensureSeeded()
            val normalized = WordTextNormalizer.normalizeWord(rawWord)
            require(normalized.isNotBlank()) { "单词不能为空" }

            val existing = wordDao.findByNormalizedWord(normalized)
            if (existing != null) {
                return@withContext AddWordResult.Added(
                    entry = existing.toDomain(),
                    addedToToday = addExistingWordToToday(existing.id, roundKey, addedFrom),
                    viaAi = false,
                )
            }

            aiMeaningProvider.generate(normalized).fold(
                onSuccess = { aiResult ->
                    val entry = upsertCustomWord(
                        word = aiResult.word.ifBlank { normalized },
                        partOfSpeech = aiResult.partOfSpeech,
                        definitions = aiResult.definitionsZh,
                        source = WordSource.CUSTOM_AI,
                    )
                    AddWordResult.Added(
                        entry = entry.toDomain(),
                        addedToToday = addExistingWordToToday(entry.id, roundKey, AddSource.AI),
                        viaAi = true,
                    )
                },
                onFailure = {
                    AddWordResult.NeedsManual(
                        word = normalized,
                        reason = it.message,
                    )
                },
            )
        }
    }

    suspend fun saveManualMeaning(
        rawWord: String,
        rawDefinitions: String,
        date: String? = null,
        addedFrom: AddSource = AddSource.AI,
    ): AddWordResult {
        return withContext(Dispatchers.IO) {
            val roundKey = date ?: settingsRepository.snapshot().activeRoundKey
            val normalized = WordTextNormalizer.normalizeWord(rawWord)
            val definitions = WordTextNormalizer.parseManualDefinitions(rawDefinitions)
            require(normalized.isNotBlank()) { "单词不能为空" }
            require(definitions.isNotEmpty()) { "请至少填写一个中文释义" }

            val entry = upsertCustomWord(
                word = normalized,
                partOfSpeech = "",
                definitions = definitions,
                source = WordSource.CUSTOM_MANUAL,
            )

            AddWordResult.Added(
                entry = entry.toDomain(),
                addedToToday = addExistingWordToToday(entry.id, roundKey, addedFrom),
                viaAi = false,
            )
        }
    }

    suspend fun addBatchWords(
        entries: List<BatchImportEntry>,
        date: String? = null,
    ): BulkAddResult {
        return withContext(Dispatchers.IO) {
            val roundKey = date ?: settingsRepository.snapshot().activeRoundKey
            var addedCount = 0
            var duplicateCount = 0
            var aiCreatedCount = 0
            var providedMeaningCount = 0
            val manualQueue = mutableListOf<String>()

            entries.asReversed().distinctBy { it.word }.asReversed().forEach { entry ->
                if (entry.definitionsZh.isNotEmpty()) {
                    val importedEntry = upsertCustomWord(
                        word = entry.word,
                        partOfSpeech = entry.partOfSpeech,
                        definitions = entry.definitionsZh,
                        source = WordSource.CUSTOM_MANUAL,
                    )
                    val added = addExistingWordToToday(importedEntry.id, roundKey, AddSource.BULK)
                    if (added) addedCount++ else duplicateCount++
                    providedMeaningCount++
                } else {
                    when (val result = resolveAndAddWord(entry.word, roundKey, AddSource.BULK)) {
                        is AddWordResult.Added -> {
                            if (result.addedToToday) addedCount++ else duplicateCount++
                            if (result.viaAi) aiCreatedCount++
                        }

                        is AddWordResult.NeedsManual -> manualQueue += result.word
                    }
                }
            }

            BulkAddResult(
                addedCount = addedCount,
                duplicateCount = duplicateCount,
                aiCreatedCount = aiCreatedCount,
                providedMeaningCount = providedMeaningCount,
                manualQueue = manualQueue,
            )
        }
    }

    suspend fun buildNextQuestion(
        date: String? = null,
        excludeWordId: Long? = null,
        allowedWordIds: Set<Long>? = null,
        reviewBookType: ReviewBookType? = null,
        includeHistoricalReview: Boolean = true,
    ): QuizQuestion? {
        return withContext(Dispatchers.IO) {
            val settings = settingsRepository.snapshot()
            val roundKey = date ?: settings.activeRoundKey
            ensureSeeded()
            val now = System.currentTimeMillis()
            val deckRows = dailyDeckDao.getDeckWordsByDate(roundKey)
            if (deckRows.isEmpty()) return@withContext null
            val baseRows = allowedWordIds
                ?.let { wordIds -> deckRows.filter { it.wordId in wordIds } }
                ?: deckRows
            if (baseRows.isEmpty()) return@withContext null
            val currentWordIds = deckRows.mapTo(linkedSetOf()) { it.wordId }

            if (includeHistoricalReview && allowedWordIds == null) {
                maybeBuildHistoricalReviewQuestion(
                    settings = settings,
                    roundKey = roundKey,
                    currentWordIds = currentWordIds,
                    excludeWordId = excludeWordId,
                    timestamp = now,
                )?.let { return@withContext it }
            }

            val candidateRows = excludeWordId
                ?.let { excludedId ->
                    baseRows.filter { it.wordId != excludedId }.ifEmpty { baseRows }
                }
                ?: baseRows

            val eligibleRows = candidateRows.filter { it.nextEligibleAt <= now }
            val row = when {
                eligibleRows.isNotEmpty() -> eligibleRows.minWithOrNull(deckComparator())
                else -> candidateRows.filter { it.status != LearningStatus.MASTERED }.minWithOrNull(deckComparator())
                    ?: candidateRows.minByOrNull { it.nextEligibleAt }
            } ?: return@withContext null

            val mode = QuizMode.EN_TO_ZH
            buildQuestionFromRow(
                row = row,
                mode = mode,
                timestamp = now,
                reviewBookType = reviewBookType,
            )
        }
    }

    suspend fun answerQuestion(question: QuizQuestion, selectedIndex: Int): Boolean {
        return withContext(Dispatchers.IO) {
            val isCorrect = selectedIndex == question.correctIndex
            recordQuizResult(
                question = question,
                result = if (isCorrect) QuizRecordResult.CORRECT else QuizRecordResult.WRONG,
                selectedAnswer = question.options.getOrNull(selectedIndex),
                memoryStrength = if (isCorrect) {
                    MemoryStrength.FAMILIAR
                } else {
                    MemoryStrength.EASY_CONFUSED
                },
            )
            isCorrect
        }
    }

    suspend fun recordQuizResult(
        question: QuizQuestion,
        result: QuizRecordResult,
        selectedAnswer: String? = null,
        memoryStrength: MemoryStrength? = null,
    ) {
        withContext(Dispatchers.IO) {
            val deckItem = dailyDeckDao.findByDateAndWord(question.date, question.wordId) ?: return@withContext
            val now = System.currentTimeMillis()
            val resolvedMemoryStrength = memoryStrength ?: defaultMemoryStrength(result)
            val updated = applyQuizOutcome(deckItem, result, resolvedMemoryStrength, now)

            dailyDeckDao.update(updated)
            quizRecordDao.insert(
                QuizRecordEntity(
                    date = question.date,
                    wordId = question.wordId,
                    askedAt = now,
                    mode = question.mode,
                    prompt = question.prompt,
                    correctAnswer = question.meaningText.ifBlank {
                        question.options[question.correctIndex]
                    },
                    selectedAnswer = selectedAnswer,
                    result = result,
                    memoryStrength = resolvedMemoryStrength,
                )
            )
        }
    }

    suspend fun snoozeQuestion(question: QuizQuestion) {
        withContext(Dispatchers.IO) {
            recordQuizResult(question, QuizRecordResult.SNOOZED)
        }
    }

    fun observeSettings(): Flow<AppSettings> = settingsRepository.settings

    suspend fun saveAiConfig(baseUrl: String, apiKey: String, model: String) {
        withContext(Dispatchers.IO) {
            settingsRepository.updateAiConfig(baseUrl, apiKey, model)
        }
    }

    suspend fun saveReminderConfig(intervalMinutes: Int, questionsPerSession: Int) {
        withContext(Dispatchers.IO) {
            settingsRepository.updateReminderConfig(intervalMinutes, questionsPerSession)
        }
    }

    suspend fun saveHistoricalReviewConfig(wrongChancePercent: Int, fuzzyChancePercent: Int) {
        withContext(Dispatchers.IO) {
            settingsRepository.updateHistoricalReviewConfig(wrongChancePercent, fuzzyChancePercent)
        }
    }

    suspend fun prepareReviewBookSession(
        type: ReviewBookType,
        limit: Int,
        date: String? = null,
    ): Set<Long> {
        return withContext(Dispatchers.IO) {
            val roundKey = date ?: settingsRepository.snapshot().activeRoundKey
            val targetStrength = type.toMemoryStrength()
            val candidateWordIds = quizRecordDao.getHistoricalReviewWordIdsByStrength(
                memoryStrength = targetStrength,
                excludeDate = null,
                excludeWordId = null,
                limit = limit.coerceAtLeast(1) * 3,
            ).distinct()

            if (candidateWordIds.isEmpty()) return@withContext emptySet()

            buildSet {
                candidateWordIds
                    .take(limit.coerceAtLeast(1))
                    .forEach { wordId ->
                        addExistingWordToToday(
                            wordId = wordId,
                            date = roundKey,
                            addedFrom = AddSource.SEARCH,
                        )
                        add(wordId)
                    }
            }
        }
    }

    suspend fun hasTodayWords(date: String? = null): Boolean {
        return withContext(Dispatchers.IO) {
            val roundKey = date ?: settingsRepository.snapshot().activeRoundKey
            dailyDeckDao.getActiveByDate(roundKey).isNotEmpty()
        }
    }

    suspend fun clearTodayWords(date: String? = null): Int {
        return withContext(Dispatchers.IO) {
            val roundKey = date ?: settingsRepository.snapshot().activeRoundKey
            val activeWords = dailyDeckDao.getActiveByDate(roundKey)
            if (activeWords.isEmpty()) return@withContext 0
            dailyDeckDao.archiveByDate(roundKey, System.currentTimeMillis())
        }
    }

    private suspend fun upsertCustomWord(
        word: String,
        partOfSpeech: String,
        definitions: List<String>,
        source: WordSource,
    ): WordEntryEntity {
        val normalized = WordTextNormalizer.normalizeWord(word)
        val cleanedPartOfSpeech = WordTextNormalizer.cleanPartOfSpeech(partOfSpeech)
        val cleanedDefinitions = definitions.flatMap(WordTextNormalizer::cleanDefinitionSegments).distinct()
        require(cleanedDefinitions.isNotEmpty()) { "释义不能为空" }

        val existing = wordDao.findByNormalizedWord(normalized)
        if (existing != null) {
            val updated = existing.copy(
                word = normalized,
                normalizedWord = normalized,
                partOfSpeech = cleanedPartOfSpeech.ifBlank { existing.partOfSpeech },
                definitionsZh = cleanedDefinitions,
                primaryDefinitionZh = cleanedDefinitions.first(),
                source = source,
            )
            if (updated != existing) {
                wordDao.update(updated)
            }
            return updated
        }

        val insertedId = wordDao.insert(
            WordEntryEntity(
                word = normalized,
                normalizedWord = normalized,
                partOfSpeech = cleanedPartOfSpeech,
                definitionsZh = cleanedDefinitions,
                primaryDefinitionZh = cleanedDefinitions.first(),
                source = source,
                createdAt = System.currentTimeMillis(),
            )
        )

        return if (insertedId == -1L) {
            wordDao.findByNormalizedWord(normalized)
                ?: error("单词已存在但无法重新读取：$normalized")
        } else {
            wordDao.findById(insertedId)
                ?: error("无法读取刚写入的单词：$normalized")
        }
    }

    private suspend fun buildQuestionFromRow(
        row: DeckWordRow,
        mode: QuizMode,
        timestamp: Long,
        reviewBookType: ReviewBookType? = null,
    ): QuizQuestion? {
        val distractorWords = wordDao.getRandomWordsExcept(row.wordId, 64)
        val correctDefinition = row.quizDefinition()
        val fullMeaning = row.fullMeaningText()
        return when (mode) {
            QuizMode.EN_TO_ZH -> {
                val options = buildChoicePool(
                    correct = correctDefinition,
                    distractors = distractorWords.map { it.quizDefinition() },
                    fallback = listOf("边界", "柔软", "迟疑", "宽阔"),
                ) ?: return null
                QuizQuestion(
                    questionId = "${row.wordId}-$timestamp-${mode.name}",
                    date = row.date,
                    wordId = row.wordId,
                    mode = mode,
                    prompt = row.word,
                    options = options,
                    correctIndex = options.indexOf(correctDefinition),
                    meaningText = fullMeaning,
                    reviewBookType = reviewBookType,
                )
            }

            QuizMode.ZH_TO_EN -> {
                val options = buildChoicePool(
                    correct = row.word,
                    distractors = distractorWords.map { it.word },
                    fallback = listOf("harbor", "gentle", "narrow", "vivid"),
                ) ?: return null
                QuizQuestion(
                    questionId = "${row.wordId}-$timestamp-${mode.name}",
                    date = row.date,
                    wordId = row.wordId,
                    mode = mode,
                    prompt = correctDefinition,
                    options = options,
                    correctIndex = options.indexOf(row.word),
                    meaningText = fullMeaning,
                    reviewBookType = reviewBookType,
                )
            }
        }
    }

    private suspend fun maybeBuildHistoricalReviewQuestion(
        settings: AppSettings,
        roundKey: String,
        currentWordIds: Set<Long>,
        excludeWordId: Long?,
        timestamp: Long,
    ): QuizQuestion? {
        val reviewBookType = pickHistoricalReviewBookType(settings) ?: return null
        val historicalWordIds = quizRecordDao.getHistoricalReviewWordIdsByStrength(
            memoryStrength = reviewBookType.toMemoryStrength(),
            excludeDate = roundKey,
            excludeWordId = excludeWordId,
            limit = HISTORICAL_REVIEW_CANDIDATE_LIMIT,
        ).distinct()
        if (historicalWordIds.isEmpty()) return null

        val preferredWordIds = historicalWordIds.filterNot(currentWordIds::contains)
        val reviewWordId = (preferredWordIds.ifEmpty { historicalWordIds }).randomOrNull() ?: return null

        addExistingWordToToday(
            wordId = reviewWordId,
            date = roundKey,
            addedFrom = AddSource.SEARCH,
        )

        val reviewRow = dailyDeckDao.getDeckWordsByDate(roundKey)
            .firstOrNull { it.wordId == reviewWordId }
            ?: return null

        return buildQuestionFromRow(
            row = reviewRow,
            mode = QuizMode.EN_TO_ZH,
            timestamp = timestamp,
        )
    }

    private fun buildChoicePool(
        correct: String,
        distractors: List<String>,
        fallback: List<String>,
    ): List<String>? {
        return QuizChoiceFactory.build(correct, distractors, fallback)
    }

    private fun applyQuizOutcome(
        deckItem: DailyDeckEntity,
        result: QuizRecordResult,
        memoryStrength: MemoryStrength,
        now: Long,
    ): DailyDeckEntity {
        return when (result) {
            QuizRecordResult.CORRECT -> {
                val newCorrectCount = deckItem.correctCount + 1
                val mastered = newCorrectCount >= 2
                deckItem.copy(
                    status = if (mastered) LearningStatus.MASTERED else LearningStatus.LEARNING,
                    correctCount = newCorrectCount,
                    lastAskedAt = now,
                    nextEligibleAt = now + if (mastered) FOUR_HOURS else FIFTEEN_MINUTES,
                )
            }

            QuizRecordResult.FUZZY -> deckItem.copy(
                status = LearningStatus.LEARNING,
                wrongCount = deckItem.wrongCount + 1,
                lastAskedAt = now,
                nextEligibleAt = now + FIVE_MINUTES,
            )

            QuizRecordResult.WRONG -> deckItem.copy(
                status = LearningStatus.LEARNING,
                wrongCount = deckItem.wrongCount + 1,
                lastAskedAt = now,
                nextEligibleAt = now + when (memoryStrength) {
                    MemoryStrength.COMPLETELY_FORGOTTEN -> TWO_MINUTES
                    MemoryStrength.EASY_CONFUSED -> FIVE_MINUTES
                    else -> FIVE_MINUTES
                },
            )

            QuizRecordResult.SNOOZED -> deckItem.copy(
                status = LearningStatus.LEARNING,
                lastAskedAt = now,
                nextEligibleAt = now + FIVE_MINUTES,
            )
        }
    }

    private fun defaultMemoryStrength(result: QuizRecordResult): MemoryStrength = when (result) {
        QuizRecordResult.CORRECT -> MemoryStrength.FAMILIAR
        QuizRecordResult.FUZZY -> MemoryStrength.EASY_CONFUSED
        QuizRecordResult.WRONG -> MemoryStrength.COMPLETELY_FORGOTTEN
        QuizRecordResult.SNOOZED -> MemoryStrength.UNSPECIFIED
    }

    private fun pickHistoricalReviewBookType(settings: AppSettings): ReviewBookType? {
        val wrongChance = settings.historicalWrongReviewChancePercent.coerceIn(0, 100)
        val fuzzyChance = settings.historicalFuzzyReviewChancePercent.coerceIn(0, 100)
        val totalChance = (wrongChance + fuzzyChance).coerceAtMost(100)
        if (totalChance <= 0) return null

        val roll = Random.nextInt(100)
        if (roll >= totalChance) return null
        return if (roll < wrongChance) {
            ReviewBookType.WRONG
        } else {
            ReviewBookType.FUZZY
        }
    }

    private fun ReviewBookType.toMemoryStrength(): MemoryStrength = when (this) {
        ReviewBookType.WRONG -> MemoryStrength.COMPLETELY_FORGOTTEN
        ReviewBookType.FUZZY -> MemoryStrength.EASY_CONFUSED
    }

    private suspend fun syncCet4Entries(parsedEntries: List<WordEntryEntity>) {
        val existingEntries = wordDao.getBySource(WordSource.CET4).associateBy { it.normalizedWord }
        val inserts = mutableListOf<WordEntryEntity>()

        parsedEntries.forEach { parsed ->
            val existing = existingEntries[parsed.normalizedWord]
            if (existing == null) {
                inserts += parsed
                return@forEach
            }

            if (
                existing.partOfSpeech != parsed.partOfSpeech ||
                existing.definitionsZh != parsed.definitionsZh ||
                existing.primaryDefinitionZh != parsed.primaryDefinitionZh
            ) {
                wordDao.update(
                    existing.copy(
                        partOfSpeech = parsed.partOfSpeech,
                        definitionsZh = parsed.definitionsZh,
                        primaryDefinitionZh = parsed.primaryDefinitionZh,
                    )
                )
            }
        }

        if (inserts.isNotEmpty()) {
            wordDao.insertAll(inserts)
        }
    }

    private fun deckComparator(): Comparator<DeckWordRow> {
        return compareBy<DeckWordRow> { statusRank(it.status) }
            .thenBy { it.nextEligibleAt }
            .thenBy { it.lastAskedAt ?: 0L }
            .thenBy { it.word }
    }

    private fun statusRank(status: LearningStatus): Int = when (status) {
        LearningStatus.NEW -> 0
        LearningStatus.LEARNING -> 1
        LearningStatus.MASTERED -> 2
    }

    private fun DeckWordRow.toTodayDeckWord(): TodayDeckWord {
        return TodayDeckWord(
            date = date,
            wordId = wordId,
            word = word,
            partOfSpeech = partOfSpeech,
            primaryDefinitionZh = primaryDefinitionZh,
            definitionsZh = definitionsZh,
            source = source,
            addedFrom = addedFrom,
            status = status,
            correctCount = correctCount,
            wrongCount = wrongCount,
            lastAskedAt = lastAskedAt,
        )
    }

    private fun DeckWordRow.quizDefinition(): String {
        return definitionsZh.randomOrNull() ?: primaryDefinitionZh
    }

    private fun DeckWordRow.fullMeaningText(): String {
        val definitions = definitionsZh.ifEmpty { listOf(primaryDefinitionZh) }
        return buildString {
            if (partOfSpeech.isNotBlank()) {
                append(partOfSpeech)
                append(' ')
            }
            append(definitions.joinToString(" / "))
        }.trim()
    }

    private fun com.moyang.e4.data.local.WordEntryEntity.quizDefinition(): String {
        return definitionsZh.randomOrNull() ?: primaryDefinitionZh
    }

    private fun WordEntryEntity.toDomain(): WordEntry {
        return WordEntry(
            id = id,
            word = word,
            partOfSpeech = partOfSpeech,
            definitionsZh = definitionsZh,
            primaryDefinitionZh = primaryDefinitionZh,
            source = source,
            createdAt = createdAt,
        )
    }
}
