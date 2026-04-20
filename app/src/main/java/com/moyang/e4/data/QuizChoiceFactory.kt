package com.moyang.e4.data

import kotlin.random.Random

internal object QuizChoiceFactory {
    fun build(
        correct: String,
        distractors: List<String>,
        fallback: List<String>,
    ): List<String>? {
        val choices = mutableListOf(correct)
        distractors.asSequence()
            .filter { it.isNotBlank() && it != correct && it !in choices }
            .take(3)
            .forEach(choices::add)

        if (choices.size < 4) {
            fallback.asSequence()
                .filter { it.isNotBlank() && it != correct && it !in choices }
                .take(4 - choices.size)
                .forEach(choices::add)
        }

        return if (choices.size == 4) choices.shuffled(Random.Default) else null
    }
}
