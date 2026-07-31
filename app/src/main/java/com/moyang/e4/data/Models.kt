package com.moyang.e4.data

import java.time.Instant
import java.time.ZoneId
import java.util.Locale

enum class WordSource {
    CET4,
    CUSTOM_AI,
    CUSTOM_MANUAL,
}

enum class AddSource {
    SEARCH,
    BULK,
    AI,
}

enum class LearningStatus {
    NEW,
    LEARNING,
    MASTERED,
}

enum class QuizMode {
    EN_TO_ZH,
    ZH_TO_EN,
}

enum class QuizRecordResult {
    CORRECT,
    WRONG,
    FUZZY,
    SNOOZED,
}

enum class MemoryStrength {
    FAMILIAR,
    EASY_CONFUSED,
    COMPLETELY_FORGOTTEN,
    UNSPECIFIED,
}

enum class ReviewBookType {
    WRONG,
    FUZZY,
}

data class WordEntry(
    val id: Long,
    val word: String,
    val partOfSpeech: String,
    val definitionsZh: List<String>,
    val primaryDefinitionZh: String,
    val memoryHint: String,
    val source: WordSource,
    val createdAt: Long,
)

data class RoundDeckItem(
    val roundKey: String,
    val wordId: Long,
    val addedFrom: AddSource,
    val status: LearningStatus,
    val correctCount: Int,
    val wrongCount: Int,
    val lastAskedAt: Long?,
    val nextEligibleAt: Long,
)

data class CurrentRoundWord(
    val roundKey: String,
    val wordId: Long,
    val word: String,
    val partOfSpeech: String,
    val primaryDefinitionZh: String,
    val definitionsZh: List<String>,
    val memoryHint: String,
    val source: WordSource,
    val addedFrom: AddSource,
    val status: LearningStatus,
    val correctCount: Int,
    val wrongCount: Int,
    val lastAskedAt: Long?,
)

data class CurrentRoundDashboard(
    val totalWords: Int,
    val answeredCount: Int,
    val correctRate: Float,
    val masteredCount: Int,
    val words: List<CurrentRoundWord>,
)

data class RoundHistory(
    val roundKey: String,
    val totalWords: Int,
    val answeredCount: Int,
    val correctCount: Int,
    val wrongCount: Int,
    val correctRate: Float,
    val masteredCount: Int,
    val archivedCount: Int,
    val archivedAt: Long?,
    val words: List<HistoryWord>,
    val quizEntries: List<HistoryQuizEntry>,
)

data class HistoryWord(
    val wordId: Long,
    val word: String,
    val partOfSpeech: String,
    val primaryDefinitionZh: String,
    val definitionsZh: List<String>,
    val memoryHint: String,
    val source: WordSource,
    val addedFrom: AddSource,
    val status: LearningStatus,
    val correctCount: Int,
    val wrongCount: Int,
    val lastAskedAt: Long?,
    val answeredCount: Int,
    val lastResult: QuizRecordResult?,
    val lastMemoryStrength: MemoryStrength?,
    val archivedAt: Long?,
)

data class HistoryQuizEntry(
    val wordId: Long,
    val word: String,
    val partOfSpeech: String,
    val prompt: String,
    val correctAnswer: String,
    val selectedAnswer: String?,
    val result: QuizRecordResult,
    val memoryStrength: MemoryStrength,
    val askedAt: Long,
    val mode: QuizMode,
)

data class ReviewBookWord(
    val wordId: Long,
    val word: String,
    val partOfSpeech: String,
    val primaryDefinitionZh: String,
    val definitionsZh: List<String>,
    val memoryHint: String,
    val source: WordSource,
    val lastAskedAt: Long,
    val lastResult: QuizRecordResult,
    val memoryStrength: MemoryStrength,
    val wrongCount: Int,
    val fuzzyCount: Int,
    val correctCount: Int,
)

data class WrongQuestionDetail(
    val detailId: String,
    val prompt: String,
    val correctAnswer: String,
    val lastWrongAnswer: String?,
    val mode: QuizMode,
    val wrongCount: Int,
    val latestResult: QuizRecordResult,
    val latestMemoryStrength: MemoryStrength,
    val lastWrongAt: Long,
    val latestAskedAt: Long,
)

data class WrongQuestionBookWord(
    val wordId: Long,
    val word: String,
    val partOfSpeech: String,
    val primaryDefinitionZh: String,
    val definitionsZh: List<String>,
    val memoryHint: String,
    val wrongCount: Int,
    val latestResult: QuizRecordResult,
    val latestMemoryStrength: MemoryStrength,
    val lastWrongAt: Long,
    val latestAskedAt: Long,
    val details: List<WrongQuestionDetail>,
)

data class ReviewBooksDashboard(
    val wrongWords: List<ReviewBookWord> = emptyList(),
    val fuzzyWords: List<ReviewBookWord> = emptyList(),
    val wrongQuestions: List<WrongQuestionBookWord> = emptyList(),
)

data class QuizQuestion(
    val questionId: String,
    val roundKey: String,
    val wordId: Long,
    val mode: QuizMode,
    val prompt: String,
    val options: List<String>,
    val correctIndex: Int,
    val meaningText: String,
    val memoryHint: String,
    val reviewBookType: ReviewBookType? = null,
)

data class ReminderQuestionAvailability(
    val hasWords: Boolean,
    val availableNow: Boolean,
    val nextEligibleAt: Long?,
)

data class AiWordMeaningResult(
    val word: String,
    val partOfSpeech: String,
    val definitionsZh: List<String>,
)

data class BatchImportEntry(
    val word: String,
    val partOfSpeech: String,
    val definitionsZh: List<String>,
    val memoryHint: String,
)

sealed interface AddWordResult {
    data class Added(
        val entry: WordEntry,
        val addedToCurrentRound: Boolean,
        val viaAi: Boolean,
    ) : AddWordResult

    data class NeedsManual(
        val word: String,
        val reason: String?,
    ) : AddWordResult
}

data class BulkAddResult(
    val addedCount: Int,
    val duplicateCount: Int,
    val aiCreatedCount: Int,
    val providedMeaningCount: Int,
    val manualQueue: List<String>,
)

object WordTextNormalizer {
    private val partOfSpeechPrefix = Regex(
        pattern = "^(?:(?:adj|adv|n|vt|vi|v|prep|pron|conj|int|num|aux|art|abbr)\\.?\\s*(?:[&/、]\\s*)?)+",
        option = RegexOption.IGNORE_CASE,
    )
    private val partOfSpeechToken = Regex(
        pattern = "(adj|adv|n|vt|vi|v|prep|pron|conj|int|num|aux|art|abbr)\\.?",
        option = RegexOption.IGNORE_CASE,
    )

    fun normalizeWord(raw: String): String {
        return raw.trim()
            .replace("’", "'")
            .replace(Regex("\\s+"), " ")
            .lowercase(Locale.US)
    }

    fun extractPartOfSpeech(raw: String): String {
        val prefix = partOfSpeechPrefix.find(raw.trim())?.value.orEmpty()
        return parsePartOfSpeechTokens(prefix).joinToString(" / ")
    }

    fun cleanPartOfSpeech(raw: String): String {
        return parsePartOfSpeechTokens(raw).joinToString(" / ")
    }

    fun mergePartOfSpeech(values: Iterable<String>): String {
        return values
            .flatMap(::parsePartOfSpeechTokens)
            .distinct()
            .joinToString(" / ")
    }

    fun cleanDefinitionSegments(raw: String): List<String> {
        val flattened = raw.replace("\n", " ")
            .replace("\r", " ")
            .replace(Regex("\\s+"), " ")
            .replace(Regex("(?<=[\\u4e00-\\u9fff])\\s+(?=[\\u4e00-\\u9fff])"), "")
            .trim()

        return flattened.split(';', '；')
            .map { segment ->
                segment.trim()
                    .replace(partOfSpeechPrefix, "")
                    .replace(Regex("^[&/、,，.。:：\\-\\s]+"), "")
                    .trim()
            }
            .filter { it.isNotBlank() }
            .distinct()
    }

    fun parseManualDefinitions(raw: String): List<String> {
        return raw.lineSequence()
            .flatMap { cleanDefinitionSegments(it).asSequence() }
            .distinct()
            .toList()
    }

    fun cleanMemoryHint(raw: String): String {
        return raw.replace("\n", " ")
            .replace("\r", " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    fun parseBatchImportEntries(raw: String): List<BatchImportEntry> {
        return raw.lineSequence()
            .mapIndexedNotNull { index, line ->
                parseBatchImportLine(index + 1, line)
            }
            .toList()
    }

    private fun parseBatchImportLine(lineNumber: Int, rawLine: String): BatchImportEntry? {
        val line = rawLine.trim()
        if (line.isBlank()) return null

        val columns = splitBatchColumns(rawLine)
        val word = normalizeWord(columns.firstOrNull().orEmpty())
        require(word.isNotBlank()) { "第 $lineNumber 行没有单词" }

        return when (columns.size) {
            1 -> BatchImportEntry(
                word = word,
                partOfSpeech = "",
                definitionsZh = emptyList(),
                memoryHint = "",
            )

            2 -> {
                val definitions = parseManualDefinitions(columns[1])
                require(definitions.isNotEmpty()) { "第 $lineNumber 行缺少可用释义" }
                BatchImportEntry(
                    word = word,
                    partOfSpeech = "",
                    definitionsZh = definitions,
                    memoryHint = "",
                )
            }

            3 -> {
                val definitions = parseManualDefinitions(columns[2])
                require(definitions.isNotEmpty()) { "第 $lineNumber 行缺少可用释义" }
                BatchImportEntry(
                    word = word,
                    partOfSpeech = cleanPartOfSpeech(columns[1]),
                    definitionsZh = definitions,
                    memoryHint = "",
                )
            }

            else -> {
                val definitions = parseManualDefinitions(columns[2])
                require(definitions.isNotEmpty()) { "第 $lineNumber 行缺少可用释义" }
                BatchImportEntry(
                    word = word,
                    partOfSpeech = cleanPartOfSpeech(columns[1]),
                    definitionsZh = definitions,
                    memoryHint = cleanMemoryHint(columns[3]),
                )
            }
        }
    }

    private fun splitBatchColumns(rawLine: String): List<String> {
        val delimiter = when {
            rawLine.contains('\t') -> '\t'
            rawLine.contains('|') -> '|'
            rawLine.contains('｜') -> '｜'
            else -> null
        }

        return if (delimiter == null) {
            listOf(rawLine.trim())
        } else {
            rawLine.split(delimiter, limit = 4).map { it.trim() }
        }
    }

    private fun parsePartOfSpeechTokens(raw: String): List<String> {
        return partOfSpeechToken.findAll(raw)
            .map { canonicalizePartOfSpeech(it.groupValues[1]) }
            .distinct()
            .toList()
    }

    private fun canonicalizePartOfSpeech(raw: String): String {
        return raw.trim().trimEnd('.').lowercase(Locale.US) + "."
    }

    fun initialRoundKey(now: Long = System.currentTimeMillis()): String = createRoundKey(now)

    fun createRoundKey(now: Long = System.currentTimeMillis()): String {
        val date = Instant.ofEpochMilli(now)
            .atZone(ZoneId.systemDefault())
            .toLocalDate()
            .toString()
        return "$date@$now"
    }

    fun roundDate(roundKey: String): String = roundKey.substringBefore('@').ifBlank { roundKey }

    fun roundStartedAt(roundKey: String): Long? = roundKey.substringAfter('@', "").toLongOrNull()
}
