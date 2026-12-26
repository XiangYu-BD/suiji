package com.autoledger.suiji.domain

import com.autoledger.suiji.data.db.CategoryEntity
import com.autoledger.suiji.data.model.AiSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

data class LlmClassificationReply(
    val categoryName: String,
    val confidence: Float,
    val normalizedItem: String? = null
)

interface LlmClassifierClient {
    suspend fun classify(
        settings: AiSettings,
        categories: List<CategoryEntity>,
        merchant: String,
        itemSummary: String,
        sourceApp: String,
        paymentChannel: String,
        amountYuan: String
    ): LlmClassificationReply?

    suspend fun testConnection(settings: AiSettings): Result<String>
}

class OpenAiCompatibleLlmClient : LlmClassifierClient {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val mediaType = "application/json; charset=utf-8".toMediaType()

    @Serializable
    private data class RawLlmJson(
        val category: String = "",
        val confidence: Float = 0.7f,
        val item: String? = null
    )

    override suspend fun classify(
        settings: AiSettings,
        categories: List<CategoryEntity>,
        merchant: String,
        itemSummary: String,
        sourceApp: String,
        paymentChannel: String,
        amountYuan: String
    ): LlmClassificationReply? = withContext(Dispatchers.IO) {
        if (!settings.enabled || settings.apiKey.isBlank() || settings.baseUrl.isBlank()) {
            return@withContext null
        }

        val endpoint = buildEndpoint(settings.baseUrl)
        val catLines = categories.joinToString("\n") { c ->
            if (c.aiDescription.isNotBlank()) "- ${c.name}: ${c.aiDescription}" else "- ${c.name}"
        }

        val systemPrompt = """
你是精准的个人记账分类助手。根据消费信息从候选分类中选择最贴合的一个。
必须只输出纯JSON，格式：{"category":"分类名","confidence":0.85,"item":"精简商品名"}
规则：
1. category 必须严格等于候选分类名之一。
2. 信息太少(如仅个人转账/无商品无商户名)时选"其他支出"，confidence <= 0.45。
3. item 可选，把冗长订单标题精简到12字以内；没有则为空字符串。
候选分类：
$catLines
        """.trimIndent()

        val userPrompt = buildString {
            append("来源:").append(sourceApp.ifBlank { paymentChannel })
            append(" | 渠道:").append(paymentChannel)
            append(" | 金额:¥").append(amountYuan)
            if (merchant.isNotBlank()) append(" | 商户:").append(merchant)
            if (itemSummary.isNotBlank()) append(" | 商品:").append(itemSummary)
        }

        val bodyObj = buildJsonObject {
            put("model", settings.model.ifBlank { "deepseek-chat" })
            put("temperature", 0.1)
            put("max_tokens", 100)
            put("messages", buildJsonArray {
                add(buildJsonObject {
                    put("role", "system")
                    put("content", systemPrompt)
                })
                add(buildJsonObject {
                    put("role", "user")
                    put("content", userPrompt)
                })
            })
        }

        val client = OkHttpClient.Builder()
            .connectTimeout(settings.timeoutSeconds.toLong(), TimeUnit.SECONDS)
            .readTimeout(settings.timeoutSeconds.toLong(), TimeUnit.SECONDS)
            .build()

        val request = Request.Builder()
            .url(endpoint)
            .header("Authorization", "Bearer ${settings.apiKey.trim()}")
            .header("Content-Type", "application/json")
            .post(bodyObj.toString().toRequestBody(mediaType))
            .build()

        runCatching {
            client.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext null
                val rawBody = resp.body?.string().orEmpty()
                val root = json.parseToJsonElement(rawBody).jsonObject
                val content = root["choices"]
                    ?.jsonArray
                    ?.firstOrNull()
                    ?.jsonObject
                    ?.get("message")
                    ?.jsonObject
                    ?.get("content")
                    ?.jsonPrimitive
                    ?.content
                    .orEmpty()

                parseReplyJson(content)
            }
        }.getOrNull()
    }

    override suspend fun testConnection(settings: AiSettings): Result<String> = withContext(Dispatchers.IO) {
        if (settings.baseUrl.isBlank() || settings.apiKey.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("请先填写 API 地址和 API Key"))
        }
        val endpoint = buildEndpoint(settings.baseUrl)
        val bodyObj = buildJsonObject {
            put("model", settings.model.ifBlank { "deepseek-chat" })
            put("max_tokens", 16)
            put("messages", buildJsonArray {
                add(buildJsonObject {
                    put("role", "user")
                    put("content", "回复OK即可")
                })
            })
        }
        val client = OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .build()

        val request = Request.Builder()
            .url(endpoint)
            .header("Authorization", "Bearer ${settings.apiKey.trim()}")
            .header("Content-Type", "application/json")
            .post(bodyObj.toString().toRequestBody(mediaType))
            .build()

        runCatching {
            client.newCall(request).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    error("HTTP ${resp.code}: ${text.take(120)}")
                }
                val root = json.parseToJsonElement(text).jsonObject
                val reply = root["choices"]?.jsonArray?.firstOrNull()?.jsonObject
                    ?.get("message")?.jsonObject?.get("content")?.jsonPrimitive?.content.orEmpty()
                "连接成功（模型响应：${reply.trim().take(30)}）"
            }
        }
    }

    private fun buildEndpoint(baseUrl: String): String {
        val trimmed = baseUrl.trim().trimEnd('/')
        return if (trimmed.endsWith("/chat/completions")) trimmed else "$trimmed/chat/completions"
    }

    internal fun parseReplyJson(content: String): LlmClassificationReply? {
        val stripped = content
            .replace("```json", "", ignoreCase = true)
            .replace("```", "")
            .trim()
        val start = stripped.indexOf('{')
        val end = stripped.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        val jsonStr = stripped.substring(start, end + 1)
        val parsed = runCatching { json.decodeFromString<RawLlmJson>(jsonStr) }.getOrNull() ?: return null
        if (parsed.category.isBlank()) return null
        return LlmClassificationReply(
            categoryName = parsed.category.trim(),
            confidence = parsed.confidence.coerceIn(0f, 1f),
            normalizedItem = parsed.item?.trim()?.takeIf { it.isNotBlank() }
        )
    }
}
