package com.autoledger.suiji.data.model

import kotlinx.serialization.Serializable
import java.util.Locale

enum class TransactionType {
    EXPENSE,
    INCOME,
    REFUND,
    REPAYMENT,
    TRANSFER
}

enum class TransactionStatus {
    NORMAL,
    PARTIALLY_REFUNDED,
    FULLY_REFUNDED,
    EXCLUDED
}

enum class ReimburseStatus {
    NONE,
    PENDING,
    REIMBURSED
}

enum class SubscriptionCycle {
    MONTHLY,
    YEARLY
}

enum class ThemeMode {
    SYSTEM,
    LIGHT,
    DARK
}

enum class ClassificationSource {
    MANUAL,
    RULE,
    BUILTIN,
    AI,
    DEFAULT
}

enum class CaptureChannel {
    NOTIFICATION,
    ACCESSIBILITY,
    MANUAL
}

enum class CaptureOutcome {
    CREATED,
    MERGED,
    REFUND_MATCHED,
    REFUND_UNMATCHED,
    IGNORED,
    ERROR
}

enum class RuleMatchField {
    MERCHANT,
    ITEM,
    ANY
}

data class RawCaptureEvent(
    val channel: CaptureChannel,
    val packageName: String,
    val appName: String,
    val title: String,
    val content: String,
    val timestampMillis: Long = System.currentTimeMillis()
)

data class ParsedEvent(
    val type: TransactionType,
    val amountCents: Long,
    val paymentChannel: String,
    val sourceApp: String,
    val merchant: String,
    val itemSummary: String,
    val paymentMethodDetail: String,
    val bankHint: String? = null,
    val cardLast4: String? = null,
    val isOrderDetailSource: Boolean = false,
    val isBankNoticeSource: Boolean = false,
    val isLowInfoPersonalTransfer: Boolean = false,
    val dedupKey: String = "",
    val eventTimestampMillis: Long? = null,
    val isBillDetailBackfill: Boolean = false
)

data class ClassificationResult(
    val categoryId: Long,
    val categoryName: String,
    val confidence: Float,
    val source: ClassificationSource,
    val normalizedItem: String? = null,
    val needsReview: Boolean = false
)

@Serializable
data class AiSettings(
    val enabled: Boolean = false,
    val baseUrl: String = "https://api.deepseek.com/v1",
    val model: String = "deepseek-chat",
    val apiKey: String = "",
    val visionBaseUrl: String = "",
    val visionModel: String = "",
    val visionApiKey: String = "",
    val timeoutSeconds: Int = 15
)

@Serializable
data class WebDavSettings(
    val enabled: Boolean = false,
    val url: String = "",
    val username: String = "",
    val password: String = "",
    val wifiOnly: Boolean = true,
    val lastSyncMillis: Long = 0L,
    val lastSyncMessage: String = "尚未同步"
)

data class AppSettings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val autoCaptureEnabled: Boolean = true,
    val bubbleEnabled: Boolean = true,
    val bubbleDurationSeconds: Int = 5,
    val bubbleOffsetYDp: Int = -1, // -1 表示按屏幕挖孔/状态栏自动适配；>=0 为用户拖动记忆的高度(dp)
    val autoConfirmOnTimeout: Boolean = true,
    val notificationFallbackEnabled: Boolean = true,
    val autoChannelTagsEnabled: Boolean = false,
    val keepAliveServiceEnabled: Boolean = true,
    val excludeFromRecentsEnabled: Boolean = true,
    val onboardingDismissed: Boolean = false,
    val monthlyBudgetCents: Long = 0L, // 默认未设置预算，由用户按需自行填写
    val ai: AiSettings = AiSettings(),
    val webDav: WebDavSettings = WebDavSettings()
)

fun formatYuan(cents: Long, includeSymbol: Boolean = true): String {
    val negative = cents < 0
    val absCents = kotlin.math.abs(cents)
    val yuan = absCents / 100
    val rem = absCents % 100
    val number = String.format(Locale.CHINA, "%d.%02d", yuan, rem)
    val prefix = buildString {
        if (negative) append("-")
        if (includeSymbol) append("¥")
    }
    return "$prefix$number"
}

fun parseYuanToCents(input: String): Long? {
    val cleaned = input.trim()
        .replace(",", "")
        .replace("¥", "")
        .replace("￥", "")
        .replace("元", "")
        .trim()
    if (cleaned.isEmpty()) return null
    val value = cleaned.toDoubleOrNull() ?: return null
    if (value <= 0.0) return null
    return kotlin.math.round(value * 100.0).toLong()
}
