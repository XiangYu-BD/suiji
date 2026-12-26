package com.autoledger.suiji.domain

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import com.autoledger.suiji.data.db.CategoryEntity
import com.autoledger.suiji.data.model.AiSettings
import com.autoledger.suiji.data.model.TransactionType
import com.autoledger.suiji.data.model.parseYuanToCents
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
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
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit

data class VisionReceiptDraft(
    val type: TransactionType,
    val amountCents: Long,
    val merchant: String,
    val itemSummary: String,
    val suggestedCategoryName: String,
    val cardLast4: String?,
    val note: String
)

class ReceiptVisionClient {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val mediaType = "application/json; charset=utf-8".toMediaType()

    @Serializable
    private data class RawVisionReceipt(
        val type: String = "EXPENSE",
        val amount: String = "",
        val merchant: String = "",
        val item: String = "",
        val category: String = "",
        val cardLast4: String? = null,
        val note: String = ""
    )

    suspend fun recognizeFromUri(
        context: Context,
        imageUri: Uri,
        settings: AiSettings,
        categories: List<CategoryEntity>
    ): Result<VisionReceiptDraft> = withContext(Dispatchers.IO) {
        val effectiveUrl = settings.visionBaseUrl.ifBlank { settings.baseUrl }.trim()
        val effectiveKey = settings.visionApiKey.ifBlank { settings.apiKey }.trim()
        val effectiveModel = settings.visionModel.ifBlank { settings.model }.trim()

        if (effectiveUrl.isBlank() || effectiveKey.isBlank()) {
            return@withContext Result.failure(
                IllegalStateException("请先在「设置 → 配置 AI」中填写支持识图的多模态模型 API Key（如 GLM-4V / Gemini Flash / Qwen-VL / GPT-4o-mini）")
            )
        }

        val base64 = runCatching { encodeImageToBase64(context, imageUri) }
            .getOrElse { return@withContext Result.failure(IllegalArgumentException("图片读取失败：${it.message}")) }

        val endpoint = if (effectiveUrl.trimEnd('/').endsWith("/chat/completions")) {
            effectiveUrl.trimEnd('/')
        } else {
            "${effectiveUrl.trimEnd('/')}/chat/completions"
        }

        val catHint = categories
            .filter { !it.isArchived }
            .joinToString("、") { it.name }

        val prompt = """
请识别这张小票、购物订单或支付截图中的记账信息。
必须只输出纯JSON，格式：
{"type":"EXPENSE或REFUND或INCOME","amount":"数字金额如107.60","merchant":"商户名","item":"购买商品摘要(15字内)","category":"从以下分类选一个:$catHint","cardLast4":"银行卡尾号4位或空字符串","note":"简短补充或空"}
如果金额有实付款与原价，优先取实付款。
        """.trimIndent()

        val bodyObj = buildJsonObject {
            put("model", effectiveModel)
            put("temperature", 0.1)
            put("max_tokens", 240)
            put("messages", buildJsonArray {
                add(buildJsonObject {
                    put("role", "user")
                    put("content", buildJsonArray {
                        add(buildJsonObject {
                            put("type", "text")
                            put("text", prompt)
                        })
                        add(buildJsonObject {
                            put("type", "image_url")
                            put("image_url", buildJsonObject {
                                put("url", "data:image/jpeg;base64,$base64")
                            })
                        })
                    })
                })
            })
        }

        val client = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(35, TimeUnit.SECONDS)
            .build()

        val req = Request.Builder()
            .url(endpoint)
            .header("Authorization", "Bearer $effectiveKey")
            .header("Content-Type", "application/json")
            .post(bodyObj.toString().toRequestBody(mediaType))
            .build()

        runCatching {
            client.newCall(req).execute().use { resp ->
                val rawBody = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val hint = if (effectiveModel.contains("deepseek-chat", ignoreCase = true)) {
                        "（注意：deepseek-chat 为纯文本模型，识图请在 AI 设置里填写多模态视觉模型，如 glm-4v-flash / gemini-2.5-flash / qwen-vl-plus）"
                    } else {
                        ""
                    }
                    error("HTTP ${resp.code}: ${rawBody.take(120)}$hint")
                }
                val root = json.parseToJsonElement(rawBody).jsonObject
                val content = root["choices"]?.jsonArray?.firstOrNull()?.jsonObject
                    ?.get("message")?.jsonObject?.get("content")?.jsonPrimitive?.content.orEmpty()
                parseDraft(content) ?: error("模型未返回有效记账 JSON：${content.take(80)}")
            }
        }
    }

    internal fun parseDraft(content: String): VisionReceiptDraft? {
        val stripped = content
            .replace("```json", "", ignoreCase = true)
            .replace("```", "")
            .trim()
        val start = stripped.indexOf('{')
        val end = stripped.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        val parsed = runCatching {
            json.decodeFromString<RawVisionReceipt>(stripped.substring(start, end + 1))
        }.getOrNull() ?: return null

        val cents = parseYuanToCents(parsed.amount) ?: return null
        val txType = when (parsed.type.uppercase()) {
            "REFUND" -> TransactionType.REFUND
            "INCOME" -> TransactionType.INCOME
            else -> TransactionType.EXPENSE
        }
        return VisionReceiptDraft(
            type = txType,
            amountCents = cents,
            merchant = parsed.merchant.trim(),
            itemSummary = parsed.item.trim(),
            suggestedCategoryName = parsed.category.trim(),
            cardLast4 = parsed.cardLast4?.filter(Char::isDigit)?.takeIf { it.length == 4 },
            note = parsed.note.trim()
        )
    }

    private fun encodeImageToBase64(context: Context, uri: Uri): String {
        val original = context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it)
        } ?: error("无法解码图片")

        val maxSide = 1280
        val width = original.width
        val height = original.height
        val scaled = if (width > maxSide || height > maxSide) {
            val scale = maxSide.toFloat() / maxOf(width, height).toFloat()
            Bitmap.createScaledBitmap(
                original,
                (width * scale).toInt().coerceAtLeast(1),
                (height * scale).toInt().coerceAtLeast(1),
                true
            )
        } else {
            original
        }

        val baos = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 80, baos)
        if (scaled !== original) scaled.recycle()
        original.recycle()
        return Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
    }
}
