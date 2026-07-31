package com.moyang.e4.data

import com.moyang.e4.data.local.QuizRecordDao
import com.moyang.e4.data.local.QuizRecordEntity
import com.moyang.e4.data.local.RoundDeckDao
import com.moyang.e4.data.local.RoundDeckEntity
import com.moyang.e4.data.local.RoundWordRow
import com.moyang.e4.data.local.WordDao
import com.moyang.e4.data.local.WordEntryEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.withContext

private const val HISTORICAL_REVIEW_CANDIDATE_LIMIT = 24

private data class WrongQuestionAggregationKey(
    val wordId: Long,
    val mode: QuizMode,
    val prompt: String,
    val correctAnswer: String,
)

/**
 * Coordinates learning use cases across words, rounds and quiz records.
 *
 * Construction, seeding, question formatting and review policies are delegated to focused collaborators.
 */
class LearningRepository(
    private val wordDao: WordDao,
    private val roundDeckDao: RoundDeckDao,
    private val quizRecordDao: QuizRecordDao,
    private val settingsRepository: SettingsRepository,
    private val aiMeaningProvider: AiMeaningProvider,
    private val wordSeeder: WordSeeder,
    private val quizQuestionFactory: QuizQuestionFactory,
) {
    suspend fun ensureSeeded() = wordSeeder.seedIfNeeded()

    fun observeCurrentRoundDashboard(roundKey: String): Flow<CurrentRoundDashboard> {
        return combine(
            roundDeckDao.observeDeckWordsByRoundKey(roundKey),
            quizRecordDao.observeByRoundKey(roundKey),
        ) { deckRows, records ->
            val answeredCount = records.count { it.result != QuizRecordResult.SNOOZED }
            val correctCount = records.count { it.result == QuizRecordResult.CORRECT }
            val correctRate = if (answeredCount == 0) 0f else correctCount.toFloat() / answeredCount.toFloat()
            CurrentRoundDashboard(
                totalWords = deckRows.size,
                answeredCount = answeredCount,
                correctRate = correctRate,
                masteredCount = deckRows.count { it.status == LearningStatus.MASTERED },
                words = deckRows.map { it.toCurrentRoundWord() },
            )
        }
    }

    fun observeRoundHistory(): Flow<List<RoundHistory>> {
        return combine(
            roundDeckDao.observeAllDeckWords(),
            quizRecordDao.observeAll(),
        ) { deckRows, records ->
            val roundKeys = (deckRows.map { it.roundKey } + records.map { it.roundKey }).distinct().sortedDescending()
            roundKeys.map { roundKey ->
                val roundDeck = deckRows.filter { it.roundKey == roundKey }
                val roundRecords = records.filter { it.roundKey == roundKey }
                val scoredRecords = roundRecords.filter { it.result != QuizRecordResult.SNOOZED }
                val correctCount = scoredRecords.count { it.result == QuizRecordResult.CORRECT }
                val wrongCount = scoredRecords.count { it.result != QuizRecordResult.CORRECT }
                val answeredCount = scoredRecords.size
                val recordsByWordId = roundRecords.groupBy { it.wordId }
                val deckByWordId = roundDeck.associateBy { it.wordId }
                RoundHistory(
                    roundKey = roundKey,
                    totalWords = roundDeck.size,
                    answeredCount = answeredCount,
                    correctCount = correctCount,
                    wrongCount = wrongCount,
                    correctRate = if (answeredCount == 0) 0f else correctCount.toFloat() / answeredCount.toFloat(),
                    masteredCount = roundDeck.count { it.status == LearningStatus.MASTERED },
                    archivedCount = roundDeck.count { it.isArchived },
                    archivedAt = roundDeck.mapNotNull { it.archivedAt }.maxOrNull(),
                    words = roundDeck
                        .sortedWith(
                            compareByDescending<RoundWordRow> { it.archivedAt ?: Long.MIN_VALUE }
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
                                memoryHint = row.memoryHint,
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
                    quizEntries = roundRecords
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
            roundDeckDao.observeAllDeckWords(),
            quizRecordDao.observeAll(),
        ) { deckRows, records ->
            val latestDeckByWordId = deckRows
                .sortedBy { WordTextNormalizer.roundStartedAt(it.roundKey) ?: Long.MIN_VALUE }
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
                    memoryHint = deckRow.memoryHint,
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

            val wrongQuestionDetailsByWordId = scoredRecords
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
                    key.wordId to WrongQuestionDetail(
                        detailId = buildString {
                            append(key.wordId)
                            append('-')
                            append(key.mode.name)
                            append('-')
                            append(key.prompt.hashCode())
                            append('-')
                            append(key.correctAnswer.hashCode())
                        },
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
                .groupBy(
                    keySelector = { it.first },
                    valueTransform = { it.second },
                )

            val wrongQuestions = wrongQuestionDetailsByWordId
                .mapNotNull { (wordId, details) ->
                    val deckRow = latestDeckByWordId[wordId] ?: return@mapNotNull null
                    val wordRecords = scoredRecords.filter { it.wordId == wordId }
                    val latestRecord = wordRecords.maxByOrNull { it.askedAt } ?: return@mapNotNull null
                    val sortedDetails = details.sortedWith(
                        compareByDescending<WrongQuestionDetail> { it.lastWrongAt }
                            .thenByDescending { it.latestAskedAt }
                            .thenBy { it.prompt }
                    )
                    WrongQuestionBookWord(
                        wordId = deckRow.wordId,
                        word = deckRow.word,
                        partOfSpeech = deckRow.partOfSpeech,
                        primaryDefinitionZh = deckRow.primaryDefinitionZh,
                        definitionsZh = deckRow.definitionsZh,
                        memoryHint = deckRow.memoryHint,
                        wrongCount = sortedDetails.sumOf { it.wrongCount },
                        latestResult = latestRecord.result,
                        latestMemoryStrength = latestRecord.memoryStrength,
                        lastWrongAt = sortedDetails.maxOfOrNull { it.lastWrongAt } ?: return@mapNotNull null,
                        latestAskedAt = latestRecord.askedAt,
                        details = sortedDetails,
                    )
                }
                .sortedWith(
                    compareByDescending<WrongQuestionBookWord> { it.lastWrongAt }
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

    suspend fun addExistingWordToRound(
        wordId: Long,
        roundKey: String? = null,
        addedFrom: AddSource = AddSource.SEARCH,
    ): Boolean {
        return withContext(Dispatchers.IO) {
            val targetRoundKey = roundKey ?: settingsRepository.snapshot().activeRoundKey
            val now = System.currentTimeMillis()
            val existing = roundDeckDao.findByRoundKeyAndWord(targetRoundKey, wordId)
            if (existing != null) {
                if (!existing.isArchived) return@withContext false
                roundDeckDao.update(
                    existing.copy(
                        addedFrom = addedFrom,
                        isArchived = false,
                        archivedAt = null,
                        nextEligibleAt = now,
                    )
                )
                return@withContext true
            }
            val inserted = roundDeckDao.insert(
                RoundDeckEntity(
                    roundKey = targetRoundKey,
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
        roundKey: String? = null,
        addedFrom: AddSource,
    ): AddWordResult {
        return withContext(Dispatchers.IO) {
            val targetRoundKey = roundKey ?: settingsRepository.snapshot().activeRoundKey
            ensureSeeded()
            val normalized = WordTextNormalizer.normalizeWord(rawWord)
            require(normalized.isNotBlank()) { "单词不能为空" }

            val existing = wordDao.findByNormalizedWord(normalized)
            if (existing != null) {
                return@withContext AddWordResult.Added(
                    entry = existing.toDomain(),
                    addedToCurrentRound = addExistingWordToRound(existing.id, targetRoundKey, addedFrom),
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
                        addedToCurrentRound = addExistingWordToRound(entry.id, targetRoundKey, AddSource.AI),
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
        roundKey: String? = null,
        addedFrom: AddSource = AddSource.AI,
    ): AddWordResult {
        return withContext(Dispatchers.IO) {
            val targetRoundKey = roundKey ?: settingsRepository.snapshot().activeRoundKey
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
                addedToCurrentRound = addExistingWordToRound(entry.id, targetRoundKey, addedFrom),
                viaAi = false,
            )
        }
    }

    suspend fun addBatchWords(
        entries: List<BatchImportEntry>,
        roundKey: String? = null,
    ): BulkAddResult {
        return withContext(Dispatchers.IO) {
            val targetRoundKey = roundKey ?: settingsRepository.snapshot().activeRoundKey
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
                        memoryHint = entry.memoryHint,
                        source = WordSource.CUSTOM_MANUAL,
                    )
                    val added = addExistingWordToRound(importedEntry.id, targetRoundKey, AddSource.BULK)
                    if (added) addedCount++ else duplicateCount++
                    providedMeaningCount++
                } else {
                    when (val result = resolveAndAddWord(entry.word, targetRoundKey, AddSource.BULK)) {
                        is AddWordResult.Added -> {
                            if (result.addedToCurrentRound) addedCount++ else duplicateCount++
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
        roundKey: String? = null,
        excludeWordId: Long? = null,
        allowedWordIds: Set<Long>? = null,
        reviewBookType: ReviewBookType? = null,
        includeHistoricalReview: Boolean = true,
    ): QuizQuestion? {
        return withContext(Dispatchers.IO) {
            val settings = settingsRepository.snapshot()
            val targetRoundKey = roundKey ?: settings.activeRoundKey
            ensureSeeded()
            val now = System.currentTimeMillis()
            val deckRows = roundDeckDao.getDeckWordsByRoundKey(targetRoundKey)
            if (deckRows.isEmpty()) return@withContext null
            val baseRows = allowedWordIds
                ?.let { wordIds -> deckRows.filter { it.wordId in wordIds } }
                ?: deckRows
            if (baseRows.isEmpty()) return@withContext null
            val currentWordIds = deckRows.mapTo(linkedSetOf()) { it.wordId }

            if (includeHistoricalReview && allowedWordIds == null) {
                maybeBuildHistoricalReviewQuestion(
                    settings = settings,
                    roundKey = targetRoundKey,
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
                allowedWordIds != null -> candidateRows.minWithOrNull(deckComparator())
                    ?: candidateRows.minByOrNull { it.nextEligibleAt }
                else -> null
            } ?: return@withContext null

            val mode = QuizMode.EN_TO_ZH
            quizQuestionFactory.create(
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
            val deckItem = roundDeckDao.findByRoundKeyAndWord(question.roundKey, question.wordId) ?: return@withContext
            val wordEntry = wordDao.findById(question.wordId) ?: return@withContext
            val now = System.currentTimeMillis()
            val resolvedMemoryStrength = memoryStrength ?: QuizOutcomePolicy.defaultMemoryStrength(result)
            val scheduleResult = if (result == QuizRecordResult.SNOOZED) {
                null
            } else {
                ReviewScheduler.review(
                    current = wordEntry.toReviewScheduleState(),
                    result = result,
                    memoryStrength = resolvedMemoryStrength,
                    now = now,
                )
            }
            val updatedWordEntry = scheduleResult
                ?.let { result -> wordEntry.applyReviewSchedule(result) }
                ?: wordEntry
            val updated = QuizOutcomePolicy.applyToDeck(
                deckItem = deckItem,
                result = result,
                now = now,
                scheduleResult = scheduleResult,
            )

            roundDeckDao.update(updated)
            if (updatedWordEntry != wordEntry) {
                wordDao.update(updatedWordEntry)
            }
            quizRecordDao.insert(
                QuizRecordEntity(
                    roundKey = question.roundKey,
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

    suspend fun prepareReviewBookSession(
        type: ReviewBookType,
        limit: Int,
        roundKey: String? = null,
        preferredWordIds: Set<Long>? = null,
    ): Set<Long> {
        return withContext(Dispatchers.IO) {
            val targetRoundKey = roundKey ?: settingsRepository.snapshot().activeRoundKey
            val targetStrength = type.toMemoryStrength()
            val candidateWordIds = quizRecordDao.getHistoricalReviewWordIdsByStrength(
                memoryStrength = targetStrength,
                excludeRoundKey = null,
                excludeWordId = null,
                limit = limit.coerceAtLeast(1) * 3,
            ).distinct()
            val filteredCandidateWordIds = preferredWordIds
                ?.let { allowed -> candidateWordIds.filter { it in allowed } }
                ?: candidateWordIds

            if (filteredCandidateWordIds.isEmpty()) return@withContext emptySet()

            buildSet {
                filteredCandidateWordIds
                    .take(limit.coerceAtLeast(1))
                    .forEach { wordId ->
                        addExistingWordToRound(
                            wordId = wordId,
                            roundKey = targetRoundKey,
                            addedFrom = AddSource.SEARCH,
                        )
                        add(wordId)
                    }
            }
        }
    }

    suspend fun hasRoundWords(roundKey: String? = null): Boolean {
        return withContext(Dispatchers.IO) {
            val targetRoundKey = roundKey ?: settingsRepository.snapshot().activeRoundKey
            roundDeckDao.getActiveByRoundKey(targetRoundKey).isNotEmpty()
        }
    }

    suspend fun getReminderQuestionAvailability(
        roundKey: String? = null,
        now: Long = System.currentTimeMillis(),
    ): ReminderQuestionAvailability {
        return withContext(Dispatchers.IO) {
            val targetRoundKey = roundKey ?: settingsRepository.snapshot().activeRoundKey
            val activeWords = roundDeckDao.getActiveByRoundKey(targetRoundKey)
            if (activeWords.isEmpty()) {
                return@withContext ReminderQuestionAvailability(
                    hasWords = false,
                    availableNow = false,
                    nextEligibleAt = null,
                )
            }

            ReminderQuestionAvailability(
                hasWords = true,
                availableNow = activeWords.any { it.nextEligibleAt <= now },
                nextEligibleAt = activeWords.minOfOrNull { it.nextEligibleAt },
            )
        }
    }

    suspend fun archiveRoundWords(roundKey: String? = null): Int {
        return withContext(Dispatchers.IO) {
            val targetRoundKey = roundKey ?: settingsRepository.snapshot().activeRoundKey
            val activeWords = roundDeckDao.getActiveByRoundKey(targetRoundKey)
            if (activeWords.isEmpty()) return@withContext 0
            roundDeckDao.archiveByRoundKey(targetRoundKey, System.currentTimeMillis())
        }
    }

    private suspend fun upsertCustomWord(
        word: String,
        partOfSpeech: String,
        definitions: List<String>,
        memoryHint: String = "",
        source: WordSource,
    ): WordEntryEntity {
        val normalized = WordTextNormalizer.normalizeWord(word)
        val cleanedPartOfSpeech = WordTextNormalizer.cleanPartOfSpeech(partOfSpeech)
        val cleanedDefinitions = definitions.flatMap(WordTextNormalizer::cleanDefinitionSegments).distinct()
        val cleanedMemoryHint = WordTextNormalizer.cleanMemoryHint(memoryHint)
        require(cleanedDefinitions.isNotEmpty()) { "释义不能为空" }

        val existing = wordDao.findByNormalizedWord(normalized)
        if (existing != null) {
            val updated = existing.copy(
                word = normalized,
                normalizedWord = normalized,
                partOfSpeech = cleanedPartOfSpeech.ifBlank { existing.partOfSpeech },
                definitionsZh = cleanedDefinitions,
                primaryDefinitionZh = cleanedDefinitions.first(),
                memoryHint = cleanedMemoryHint.ifBlank { existing.memoryHint },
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
                memoryHint = cleanedMemoryHint,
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
            excludeRoundKey = roundKey,
            excludeWordId = excludeWordId,
            limit = HISTORICAL_REVIEW_CANDIDATE_LIMIT,
        ).distinct()
        if (historicalWordIds.isEmpty()) return null
        val historicalEntries = wordDao.findByIds(historicalWordIds).associateBy { it.id }
        val dueHistoricalWordIds = historicalWordIds.filter { wordId ->
            val dueAt = historicalEntries[wordId]?.reviewDueAt ?: 0L
            dueAt <= 0L || dueAt <= timestamp
        }
        if (dueHistoricalWordIds.isEmpty()) return null

        val preferredWordIds = dueHistoricalWordIds.filterNot(currentWordIds::contains)
        val reviewWordId = (preferredWordIds.ifEmpty { dueHistoricalWordIds }).randomOrNull() ?: return null

        addExistingWordToRound(
            wordId = reviewWordId,
            roundKey = roundKey,
            addedFrom = AddSource.SEARCH,
        )

        val reviewRow = roundDeckDao.getDeckWordsByRoundKey(roundKey)
            .firstOrNull { it.wordId == reviewWordId }
            ?: return null

        return quizQuestionFactory.create(
            row = reviewRow,
            mode = QuizMode.EN_TO_ZH,
            timestamp = timestamp,
        )
    }

    private fun pickHistoricalReviewBookType(settings: AppSettings): ReviewBookType? =
        HistoricalReviewSelector.select(settings)

    private fun ReviewBookType.toMemoryStrength(): MemoryStrength = when (this) {
        ReviewBookType.WRONG -> MemoryStrength.COMPLETELY_FORGOTTEN
        ReviewBookType.FUZZY -> MemoryStrength.EASY_CONFUSED
    }

    private fun deckComparator(): Comparator<RoundWordRow> {
        return compareBy<RoundWordRow> { statusRank(it.status) }
            .thenBy { it.nextEligibleAt }
            .thenBy { it.lastAskedAt ?: 0L }
            .thenBy { it.word }
    }

    private fun statusRank(status: LearningStatus): Int = when (status) {
        LearningStatus.NEW -> 0
        LearningStatus.LEARNING -> 1
        LearningStatus.MASTERED -> 2
    }

    private fun RoundWordRow.toCurrentRoundWord(): CurrentRoundWord {
        return CurrentRoundWord(
            roundKey = roundKey,
            wordId = wordId,
            word = word,
            partOfSpeech = partOfSpeech,
            primaryDefinitionZh = primaryDefinitionZh,
            definitionsZh = definitionsZh,
            memoryHint = memoryHint,
            source = source,
            addedFrom = addedFrom,
            status = status,
            correctCount = correctCount,
            wrongCount = wrongCount,
            lastAskedAt = lastAskedAt,
        )
    }

    private fun WordEntryEntity.toReviewScheduleState(): ReviewScheduleState {
        return ReviewScheduleState(
            reviewCount = reviewCount,
            intervalDays = reviewIntervalDays,
            easeFactor = reviewEaseFactor,
            dueAt = reviewDueAt,
            lastReviewedAt = lastReviewedAt,
            lapseCount = lapseCount,
        )
    }

    private fun WordEntryEntity.applyReviewSchedule(scheduleResult: ReviewScheduleResult): WordEntryEntity {
        return copy(
            reviewCount = scheduleResult.state.reviewCount,
            reviewIntervalDays = scheduleResult.state.intervalDays,
            reviewEaseFactor = scheduleResult.state.easeFactor,
            reviewDueAt = scheduleResult.state.dueAt,
            lastReviewedAt = scheduleResult.state.lastReviewedAt,
            lapseCount = scheduleResult.state.lapseCount,
        )
    }

    private fun WordEntryEntity.toDomain(): WordEntry {
        return WordEntry(
            id = id,
            word = word,
            partOfSpeech = partOfSpeech,
            definitionsZh = definitionsZh,
            primaryDefinitionZh = primaryDefinitionZh,
            memoryHint = memoryHint,
            source = source,
            createdAt = createdAt,
        )
    }
}
