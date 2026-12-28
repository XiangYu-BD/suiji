package com.autoledger.suiji.domain

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import com.autoledger.suiji.capture.EventParser
import com.autoledger.suiji.data.db.CategoryEntity
import com.autoledger.suiji.data.db.CategoryRuleEntity
import com.autoledger.suiji.data.model.AiSettings
import com.autoledger.suiji.data.model.ParsedEvent
import com.autoledger.suiji.data.model.TransactionType
import com.autoledger.suiji.data.model.parseYuanToCents
import java.time.LocalDate
import java.time.LocalTime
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
    val note: String,
    val transactionDate: LocalDate? = null,
    val transactionTime: LocalTime? = null,
    val paymentMethodDetail: String = "",
    val sourceLabel: String = "离线识图",
    val sourceImageUri: String? = null,
    val bankHint: String? = null,
    val duplicateTxId: Long? = null,
    val duplicateSummary: String? = null
)

class ReceiptVisionClient {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val mediaType = "application/json; charset=utf-8".toMediaType()
    private val localOcr = LocalOcrRecognizer()

    /**
     * 端侧离线优先的账单截图识别：
     * 1. 默认先跑本机 ML Kit 中文离线 OCR + LocalReceiptOcrParser + SmartClassifier（0 API Key、0 联网）；
     * 2. 若离线未提取到有效金额，且用户主动配置了多模态云端视觉 Key，再自动回退云端视觉识别。
     */
    suspend fun recognizeBatchOfflineFirst(
        context: Context,
        imageUri: Uri,
        settings: AiSettings,
        categories: List<CategoryEntity>,
        rules: List<CategoryRuleEntity>,
        classifier: SmartClassifier
    ): Result<List<VisionReceiptDraft>> = withContext(Dispatchers.IO) {
        val ocrResult = localOcr.extractTextLines(context, imageUri)
        val rawText = ocrResult.getOrNull().orEmpty()
        val parsedList = if (rawText.isNotBlank()) {
            LocalReceiptOcrParser.parseReceipts(rawText)
        } else {
            emptyList()
        }

        if (parsedList.isNotEmpty()) {
            val offlineAi = settings.copy(enabled = false)
            val drafts = parsedList.map { parsed ->
                val baseParsed = ParsedEvent(
                    type = parsed.type,
                    amountCents = parsed.amountCents,
                    merchant = parsed.merchant,
                    itemSummary = parsed.itemSummary,
                    paymentChannel = "离线识图",
                    paymentMethodDetail = parsed.paymentMethodDetail.ifBlank {
                        parsed.cardLast4?.let { "尾号$it" }.orEmpty()
                    },
                    cardLast4 = parsed.cardLast4,
                    sourceApp = "截图"
                )
                var cls = classifier.classify(
                    parsed = baseParsed,
                    categories = categories,
                    rules = rules,
                    aiSettings = offlineAi
                )
                if (cls.source == com.autoledger.suiji.data.model.ClassificationSource.DEFAULT &&
                    !parsed.categoryHint.isNullOrBlank()
                ) {
                    cls = classifier.classify(
                        parsed = baseParsed.copy(itemSummary = "${parsed.itemSummary} ${parsed.categoryHint}".trim()),
                        categories = categories,
                        rules = rules,
                        aiSettings = offlineAi
                    )
                }
                VisionReceiptDraft(
                    type = parsed.type,
                    amountCents = parsed.amountCents,
                    merchant = parsed.merchant,
                    itemSummary = parsed.itemSummary,
                    suggestedCategoryName = cls.categoryName,
                    cardLast4 = parsed.cardLast4,
                    note = parsed.note,
                    transactionDate = parsed.transactionDate,
                    transactionTime = parsed.transactionTime,
                    paymentMethodDetail = parsed.paymentMethodDetail,
                    sourceLabel = "离线识图",
                    sourceImageUri = imageUri.toString(),
                    bankHint = EventParser.detectBankName("${parsed.paymentMethodDetail} $rawText ${parsed.merchant} ${parsed.note}")
                )
            }
            return@withContext Result.success(drafts)
        }

        // 离线未提取到金额时：若用户主动配了多模态云端 Key，则无缝兜底云端识别
        val hasCloudKey = settings.visionApiKey.ifBlank { settings.apiKey }.isNotBlank() &&
            settings.visionBaseUrl.ifBlank { settings.baseUrl }.isNotBlank()
        if (hasCloudKey) {
            return@withContext recognizeFromUri(context, imageUri, settings, categories)
                .map { listOf(it.copy(sourceLabel = "云端识图", sourceImageUri = imageUri.toString())) }
        }

        val errReason = if (ocrResult.isFailure) {
            "本地离线识图异常：${ocrResult.exceptionOrNull()?.message ?: "图片无法解码"}"
        } else if (rawText.isBlank()) {
            "未在图片中识别到清晰文字，请换一张更清晰的账单截图重试"
        } else {
            "本地已识别图片文字，但未定位到有效金额数字，请确认截图中包含完整交易金额"
        }
        Result.failure(IllegalStateException(errReason))
    }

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
