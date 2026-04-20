package com.moyang.e4.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

interface AiMeaningProvider {
    suspend fun generate(word: String): Result<AiWordMeaningResult>
}

class OpenAiCompatibleMeaningProvider(
    private val settingsRepository: SettingsRepository,
) : AiMeaningProvider {
    override suspend fun generate(word: String): Result<AiWordMeaningResult> = withContext(Dispatchers.IO) {
        runCatching {
            val settings = settingsRepository.snapshot()
            require(settings.openAiBaseUrl.isNotBlank()) { "请先在设置里填写 OpenAI 兼容接口地址" }
            require(settings.openAiApiKey.isNotBlank()) { "请先在设置里填写 API Key" }
            require(settings.openAiModel.isNotBlank()) { "请先在设置里填写模型名称" }

            val endpoint = buildEndpoint(settings.openAiBaseUrl)
            val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 20_000
                readTimeout = 20_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Authorization", "Bearer ${settings.openAiApiKey}")
            }

            val requestBody = JSONObject().apply {
                put("model", settings.openAiModel)
                put("temperature", 0.2)
                put(
                    "messages",
                    JSONArray().apply {
                        put(
                            JSONObject().apply {
                                put("role", "system")
                                put(
                                    "content",
                                    "你是一个英汉词典助手。请只返回 JSON 对象，格式为 {\"word\":\"英文单词\",\"partOfSpeech\":\"词性\",\"definitionsZh\":[\"中文释义1\",\"中文释义2\"]}。partOfSpeech 用简短英文词性缩写表示，例如 n. / v. / adj. / vt. / vi.，没有把握时可留空字符串。definitionsZh 最多 3 个，必须是简洁自然的中文释义，不要额外解释。"
                                )
                            }
                        )
                        put(
                            JSONObject().apply {
                                put("role", "user")
                                put(
                                    "content",
                                    "为英文单词 \"$word\" 生成词性和 1 到 3 个中文释义，只返回 JSON。"
                                )
                            }
                        )
                    }
                )
            }

            connection.outputStream.bufferedWriter().use { it.write(requestBody.toString()) }
            val responseCode = connection.responseCode
            val responseText = if (responseCode in 200..299) {
                connection.inputStream.bufferedReader().use(BufferedReader::readText)
            } else {
                connection.errorStream?.bufferedReader()?.use(BufferedReader::readText).orEmpty()
            }

            check(responseCode in 200..299) {
                "AI 接口请求失败（HTTP $responseCode）${responseText.take(160)}"
            }

            val responseJson = JSONObject(responseText)
            val content = responseJson.getJSONArray("choices")
                .getJSONObject(0)
                .getJSONObject("message")
                .getString("content")

            val jsonPayload = extractJsonObject(content)
            val result = JSONObject(jsonPayload)
            val partOfSpeech = WordTextNormalizer.cleanPartOfSpeech(result.optString("partOfSpeech"))
            val definitions = buildList {
                val array = result.optJSONArray("definitionsZh") ?: JSONArray()
                for (index in 0 until array.length()) {
                    addAll(WordTextNormalizer.cleanDefinitionSegments(array.optString(index)))
                }
            }.distinct()

            require(definitions.isNotEmpty()) { "AI 没有返回可用释义" }

            AiWordMeaningResult(
                word = WordTextNormalizer.normalizeWord(result.optString("word").ifBlank { word }),
                partOfSpeech = partOfSpeech,
                definitionsZh = definitions.take(3),
            )
        }
    }

    private fun buildEndpoint(baseUrl: String): String {
        val trimmed = baseUrl.trim().trimEnd('/')
        return if (trimmed.endsWith("/chat/completions")) trimmed else "$trimmed/chat/completions"
    }

    private fun extractJsonObject(raw: String): String {
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        require(start >= 0 && end > start) { "AI 返回内容不是合法 JSON" }
        return raw.substring(start, end + 1)
    }
}
