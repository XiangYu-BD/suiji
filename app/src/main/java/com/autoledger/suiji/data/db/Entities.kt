package com.autoledger.suiji.data.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.autoledger.suiji.data.model.ReimburseStatus
import com.autoledger.suiji.data.model.SubscriptionCycle
import com.autoledger.suiji.data.model.TransactionStatus
import com.autoledger.suiji.data.model.TransactionType
import kotlinx.serialization.Serializable

@Serializable
@Entity(tableName = "categories")
data class CategoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val type: String = TransactionType.EXPENSE.name,
    val iconKey: String = "category",
    val colorHex: String = "#1E6BF1",
    val aiDescription: String = "",
    val monthlyBudgetCents: Long? = null,
    val sortOrder: Int = 0,
    val isArchived: Boolean = false,
    val parentId: Long? = null,
    val defaultReimbursePercent: Int = 0
)

@Serializable
@Entity(tableName = "credit_cards")
data class CreditCardEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val bankName: String,
    val cardName: String,
    val last4: String,
    val billingDay: Int = 10,
    val repaymentDay: Int = 28,
    val isDefault: Boolean = false,
    val isArchived: Boolean = false
) {
    val displayLabel: String
        get() = if (last4.isNotBlank()) "${cardName.ifBlank { bankName }}($last4)" else cardName.ifBlank { bankName }
}

@Serializable
@Entity(
    tableName = "transactions",
    indices = [
        Index(value = ["timestampMillis"]),
        Index(value = ["categoryId"]),
        Index(value = ["creditCardId"]),
        Index(value = ["linkedTransactionId"])
    ]
)
data class TransactionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val type: String = TransactionType.EXPENSE.name,
    val status: String = TransactionStatus.NORMAL.name,
    val amountCents: Long,
    val refundedCents: Long = 0L,
    val linkedTransactionId: Long? = null,
    val categoryId: Long? = null,
    val creditCardId: Long? = null,
    val paymentChannel: String = "手动记账",
    val paymentMethodDetail: String = "",
    val sourceApp: String = "手动",
    val merchant: String = "",
    val itemSummary: String = "",
    val note: String = "",
    val timestampMillis: Long = System.currentTimeMillis(),
    val needsReview: Boolean = false,
    val aiConfidence: Float = 1.0f,
    val classificationSource: String = "MANUAL",
    val dedupFingerprint: String = "",
    val mergedSources: String = "",
    val createdAtMillis: Long = System.currentTimeMillis(),
    val updatedAtMillis: Long = System.currentTimeMillis(),
    val tags: String = "",
    val reimbursePercent: Int = 0,
    val reimburseAmountCents: Long = 0L,
    val reimburseStatus: String = ReimburseStatus.NONE.name,
    val splitGroupId: String = ""
) {
    /**
     * 账面净支出（已扣退款，不扣公司报销）—— 用于信用卡应还周期汇总和“账面总支出”报表视角。
     */
    val netExpenseCents: Long
        get() {
            if (type != TransactionType.EXPENSE.name) return 0L
            if (status == TransactionStatus.EXCLUDED.name || status == TransactionStatus.FULLY_REFUNDED.name) {
                return 0L
            }
            return maxOf(0L, amountCents - refundedCents)
        }

    /**
     * 个人真实净支出（已扣退款 + 已扣公司报销）—— 用于默认个人消费分析视角。
     */
    val personalNetExpenseCents: Long
        get() {
            val base = netExpenseCents
            if (base <= 0L) return 0L
            if (reimburseStatus == ReimburseStatus.NONE.name || reimburseAmountCents <= 0L) return base
            return maxOf(0L, base - reimburseAmountCents)
        }

    val pendingReimburseCents: Long
        get() {
            if (netExpenseCents <= 0L) return 0L
            if (reimburseStatus != ReimburseStatus.PENDING.name) return 0L
            return reimburseAmountCents.coerceAtMost(netExpenseCents)
        }

    val effectiveReimburseCents: Long
        get() {
            if (netExpenseCents <= 0L) return 0L
            if (reimburseStatus == ReimburseStatus.NONE.name) return 0L
            return reimburseAmountCents.coerceAtMost(netExpenseCents)
        }

    val tagList: List<String>
        get() = tags.split(",", " ", "，")
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .map { if (it.startsWith("#")) it else "#$it" }
            .distinct()

    val remainingRefundableCents: Long
        get() {
            if (type != TransactionType.EXPENSE.name) return 0L
            if (status == TransactionStatus.EXCLUDED.name || status == TransactionStatus.FULLY_REFUNDED.name) {
                return 0L
            }
            return maxOf(0L, amountCents - refundedCents)
        }

    val displayTitle: String
        get() = when {
            itemSummary.isNotBlank() -> itemSummary
            merchant.isNotBlank() -> merchant
            else -> paymentChannel
        }

    val displaySubtitle: String
        get() = listOfNotNull(
            merchant.takeIf { it.isNotBlank() && it != displayTitle },
            note.takeIf { it.isNotBlank() }
        ).joinToString(" · ")
}

@Serializable
@Entity(tableName = "subscriptions")
data class SubscriptionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val amountCents: Long,
    val billingCycle: String = SubscriptionCycle.MONTHLY.name,
    val billingDay: Int = 1,
    val billingMonth: Int = 1,
    val categoryId: Long? = null,
    val creditCardId: Long? = null,
    val reimbursePercent: Int = 0,
    val note: String = "",
    val isActive: Boolean = true,
    val updatedAtMillis: Long = System.currentTimeMillis()
) {
    val monthlyEquivalentCents: Long
        get() = if (billingCycle == SubscriptionCycle.YEARLY.name) amountCents / 12L else amountCents

    val yearlyEquivalentCents: Long
        get() = if (billingCycle == SubscriptionCycle.YEARLY.name) amountCents else amountCents * 12L

    val personalMonthlyEquivalentCents: Long
        get() = (monthlyEquivalentCents * (100 - reimbursePercent.coerceIn(0, 100))) / 100L
}

@Serializable
@Entity(
    tableName = "category_rules",
    indices = [Index(value = ["pattern"], unique = true)]
)
data class CategoryRuleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val pattern: String,
    val matchField: String = "ANY",
    val categoryId: Long,
    val creditCardId: Long? = null,
    val hitCount: Int = 1,
    val updatedAtMillis: Long = System.currentTimeMillis()
)

@Serializable
@Entity(
    tableName = "capture_logs",
    indices = [Index(value = ["timestampMillis"])]
)
data class CaptureLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestampMillis: Long = System.currentTimeMillis(),
    val channel: String,
    val packageName: String,
    val appName: String,
    val title: String,
    val content: String,
    val outcome: String,
    val detail: String,
    val transactionId: Long? = null
)
