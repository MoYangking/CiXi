package com.moyang.e4.data

import com.moyang.e4.data.local.RoundWordRow
import com.moyang.e4.data.local.WordDao
import com.moyang.e4.data.local.WordEntryEntity

/** Builds a quiz question and its distractors; persistence stays in [LearningRepository]. */
class QuizQuestionFactory(
    private val wordDao: WordDao,
) {
    suspend fun create(
        row: RoundWordRow,
        mode: QuizMode,
        timestamp: Long,
        reviewBookType: ReviewBookType? = null,
    ): QuizQuestion? {
        val distractorWords = wordDao.getRandomWordsExcept(row.wordId, DISTRACTOR_CANDIDATE_LIMIT)
        val correctDefinition = row.quizDefinition()
        val fullMeaning = row.fullMeaningText()

        return when (mode) {
            QuizMode.EN_TO_ZH -> createEnglishToChinese(
                row = row,
                timestamp = timestamp,
                correctDefinition = correctDefinition,
                fullMeaning = fullMeaning,
                distractors = distractorWords,
                reviewBookType = reviewBookType,
            )

            QuizMode.ZH_TO_EN -> createChineseToEnglish(
                row = row,
                timestamp = timestamp,
                correctDefinition = correctDefinition,
                fullMeaning = fullMeaning,
                distractors = distractorWords,
                reviewBookType = reviewBookType,
            )
        }
    }

    private fun createEnglishToChinese(
        row: RoundWordRow,
        timestamp: Long,
        correctDefinition: String,
        fullMeaning: String,
        distractors: List<WordEntryEntity>,
        reviewBookType: ReviewBookType?,
    ): QuizQuestion? {
        val options = QuizChoiceFactory.build(
            correct = correctDefinition,
            distractors = distractors.map { it.quizDefinition() },
            fallback = listOf("边界", "柔软", "迟疑", "宽阔"),
        ) ?: return null
        return question(
            row = row,
            mode = QuizMode.EN_TO_ZH,
            timestamp = timestamp,
            prompt = row.word,
            options = options,
            correctAnswer = correctDefinition,
            fullMeaning = fullMeaning,
            reviewBookType = reviewBookType,
        )
    }

    private fun createChineseToEnglish(
        row: RoundWordRow,
        timestamp: Long,
        correctDefinition: String,
        fullMeaning: String,
        distractors: List<WordEntryEntity>,
        reviewBookType: ReviewBookType?,
    ): QuizQuestion? {
        val options = QuizChoiceFactory.build(
            correct = row.word,
            distractors = distractors.map { it.word },
            fallback = listOf("harbor", "gentle", "narrow", "vivid"),
        ) ?: return null
        return question(
            row = row,
            mode = QuizMode.ZH_TO_EN,
            timestamp = timestamp,
            prompt = correctDefinition,
            options = options,
            correctAnswer = row.word,
            fullMeaning = fullMeaning,
            reviewBookType = reviewBookType,
        )
    }

    private fun question(
        row: RoundWordRow,
        mode: QuizMode,
        timestamp: Long,
        prompt: String,
        options: List<String>,
        correctAnswer: String,
        fullMeaning: String,
        reviewBookType: ReviewBookType?,
    ) = QuizQuestion(
        questionId = "${row.wordId}-$timestamp-${mode.name}",
        roundKey = row.roundKey,
        wordId = row.wordId,
        mode = mode,
        prompt = prompt,
        options = options,
        correctIndex = options.indexOf(correctAnswer),
        meaningText = fullMeaning,
        memoryHint = row.memoryHint,
        reviewBookType = reviewBookType,
    )

    private fun RoundWordRow.quizDefinition(): String =
        definitionsZh.randomOrNull() ?: primaryDefinitionZh

    private fun WordEntryEntity.quizDefinition(): String =
        definitionsZh.randomOrNull() ?: primaryDefinitionZh

    private fun RoundWordRow.fullMeaningText(): String {
        val definitions = definitionsZh.ifEmpty { listOf(primaryDefinitionZh) }
        return listOf(partOfSpeech.takeIf { it.isNotBlank() }, definitions.joinToString(" / "))
            .filterNotNull()
            .joinToString(" ")
    }

    private companion object {
        const val DISTRACTOR_CANDIDATE_LIMIT = 64
    }
}
