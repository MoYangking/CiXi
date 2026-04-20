package com.moyang.e4.data

import com.moyang.e4.data.local.Cet4AssetParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WordLogicTest {
    @Test
    fun `normalizer should split and clean definitions`() {
        val definitions = WordTextNormalizer.cleanDefinitionSegments(
            "vt. 放弃，抛弃; 离弃，丢\n弃; 使屈从"
        )

        assertEquals(listOf("放弃，抛弃", "离弃，丢弃", "使屈从"), definitions)
    }

    @Test
    fun `manual definitions should ignore blank lines`() {
        val definitions = WordTextNormalizer.parseManualDefinitions(
            "放弃\n\n抛弃；离弃  "
        )

        assertEquals(listOf("放弃", "抛弃", "离弃"), definitions)
    }

    @Test
    fun `parser should read CET4 shaped json`() {
        val json = """
            {
              "CET46:CET4_info": { "TEXT": ["2"] },
              "CET46:CET4_0": {
                "TEXT": ["abandon", "vt. 放弃，抛弃; 离弃", "n. 放任"]
              },
              "CET46:CET4_1": {
                "TEXT": ["aboard", "prep. 在船上; 上车"]
              }
            }
        """.trimIndent()

        val entries = Cet4AssetParser.parseFromText(json)

        assertEquals(2, entries.size)
        assertEquals("abandon", entries.first().word)
        assertEquals("放弃，抛弃", entries.first().primaryDefinitionZh)
        assertTrue(entries.first().definitionsZh.contains("放任"))
    }

    @Test
    fun `choice factory should return four unique options`() {
        val options = QuizChoiceFactory.build(
            correct = "放弃",
            distractors = listOf("减少", "扩展", "鼓励", "减少"),
            fallback = listOf("缝合", "修补"),
        )

        requireNotNull(options)
        assertEquals(4, options.size)
        assertTrue(options.contains("放弃"))
        assertEquals(4, options.distinct().size)
    }
}
