package com.autoledger.suiji.domain

import com.autoledger.suiji.capture.EventParser
import com.autoledger.suiji.capture.Sanitizer
import com.autoledger.suiji.data.db.CaptureLogEntity
import com.autoledger.suiji.data.db.CategoryEntity
import com.autoledger.suiji.data.db.CategoryRuleEntity
import com.autoledger.suiji.data.db.CreditCardEntity
import com.autoledger.suiji.data.db.TransactionEntity
import com.autoledger.suiji.data.model.AiSettings
import com.autoledger.suiji.data.model.CaptureOutcome
import com.autoledger.suiji.data.model.ClassificationSource
import com.autoledger.suiji.data.model.ParsedEvent
import com.autoledger.suiji.data.model.RawCaptureEvent
import com.autoledger.suiji.data.model.ReimburseStatus
import com.autoledger.suiji.data.model.TransactionStatus
import com.autoledger.suiji.data.model.TransactionType
import java.util.UUID
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.math.abs

data class IngestionResult(
    val outcome: CaptureOutcome,
    val transaction: TransactionEntity? = null,
    val affectedOriginalExpense: TransactionEntity? = null,
    val detail: String = ""
)

interface LedgerStorage {
    suspend fun getActiveCategories(): List<CategoryEntity>
    suspend fun getActiveCreditCards(): List<CreditCardEntity>
    suspend fun insertCreditCard(card: CreditCardEntity): Long = 0L
    suspend fun getCategoryRules(): List<CategoryRuleEntity>
    suspend fun incrementRuleHit(rule: CategoryRuleEntity)
    suspend fun upsertRule(pattern: String, categoryId: Long, creditCardId: Long?)
    suspend fun findRecentSameAmount(amountCents: Long, type: String, minTime: Long, maxTime: Long): List<TransactionEntity>
    suspend fun findRefundCandidates(sinceMillis: Long, minRemainingCents: Long): List<TransactionEntity>
    suspend fun getTransactionById(id: Long): TransactionEntity?
    suspend fun insertTransaction(entity: TransactionEntity): Long
    suspend fun updateTransaction(entity: TransactionEntity)
    suspend fun insertCaptureLog(log: CaptureLogEntity)
}

class TransactionIngestionEngine(
    private val storage: LedgerStorage,
    private val classifier: SmartClassifier,
    private val aiSettingsProvider: suspend () -> AiSettings
) {
    private val mutex = Mutex()

    companion object {
        const val CROSS_SOURCE_MERGE_WINDOW_MS = 180_000L          // ±3 分钟跨 APP 合并窗口
        const val STALE_PAGE_DEDUP_WINDOW_MS = 2L * 3600 * 1000L   // 同源无障碍支付完成页防重窗口（2 小时内切回同一停留页不重复记）
        const val BILL_DETAIL_DEDUP_WINDOW_MS = 12L * 3600 * 1000L // 账单详情页补漏：±12 小时同金额防重窗口
        const val SAME_SOURCE_DEDUP_WINDOW_MS = 20_000L            // 同来源 20 秒内去重
        const val REFUND_LOOKBACK_DAYS_MS = 45L * 24 * 60 * 60 * 1000L
    }

    suspend fun ingest(event: RawCaptureEvent): IngestionResult = mutex.withLock {
        val sanitizedTitle = Sanitizer.sanitizeForLog(event.title, 200)
        val sanitizedContent = Sanitizer.sanitizeForLog(event.content, 1500)

        val parsed = EventParser.parse(event)
        if (parsed == null) {
            storage.insertCaptureLog(
                CaptureLogEntity(
                    timestampMillis = event.timestampMillis,
                    channel = event.channel.name,
                    packageName = event.packageName,
                    appName = event.appName,
                    title = sanitizedTitle,
                    content = sanitizedContent,
                    outcome = CaptureOutcome.IGNORED.name,
                    detail = "未匹配到有效支付/退款/还款事件"
                )
            )
            return@withLock IngestionResult(CaptureOutcome.IGNORED, detail = "忽略非交易事件")
        }

        val cards = storage.getActiveCreditCards()
        val matchedCard = resolveOrAutoRegisterCreditCard(parsed, cards)
        val sourceTag = if (parsed.isBillDetailBackfill) {
            "${parsed.sourceApp}(账单详情)"
        } else {
            "${parsed.sourceApp}(${if (event.channel.name == "ACCESSIBILITY") "页面" else "通知"})"
        }
        val effectiveTimestampMillis = parsed.eventTimestampMillis ?: event.timestampMillis
        val isStaleCheckAccessibility = event.channel == com.autoledger.suiji.data.model.CaptureChannel.ACCESSIBILITY && !parsed.isBillDetailBackfill
        val mergeWindowMs = if (parsed.isBillDetailBackfill) BILL_DETAIL_DEDUP_WINDOW_MS else CROSS_SOURCE_MERGE_WINDOW_MS

        // 0. 针对无障碍支付完成页的长窗防重：防止京东/淘宝等停留在「支付成功」页，切回 App 时超过 3 分钟又重复记一笔
        if (isStaleCheckAccessibility) {
            val staleSameSource = storage.findRecentSameAmount(
                amountCents = parsed.amountCents,
                type = parsed.type.name,
                minTime = effectiveTimestampMillis - STALE_PAGE_DEDUP_WINDOW_MS,
                maxTime = effectiveTimestampMillis + CROSS_SOURCE_MERGE_WINDOW_MS
            ).firstOrNull { prev ->
                prev.dedupFingerprint == parsed.dedupKey || prev.mergedSources.contains(sourceTag)
            }
            if (staleSameSource != null) {
                storage.insertCaptureLog(
                    CaptureLogEntity(
                        timestampMillis = event.timestampMillis,
                        channel = event.channel.name,
                        packageName = event.packageName,
                        appName = event.appName,
                        title = sanitizedTitle,
                        content = sanitizedContent,
                        outcome = CaptureOutcome.IGNORED.name,
                        detail = "2小时内同源支付成功页重复停留，已防重(#${staleSameSource.id})",
                        transactionId = staleSameSource.id
                    )
                )
                return@withLock IngestionResult(CaptureOutcome.IGNORED, transaction = staleSameSource, detail = "同源页面防重")
            }
        }

        // 1. 检查同金额同类型记录（实时采集用 ±3 分钟；账单详情补漏用原交易时间 ±12 小时防重）
        val recentMatches = storage.findRecentSameAmount(
            amountCents = parsed.amountCents,
            type = parsed.type.name,
            minTime = effectiveTimestampMillis - mergeWindowMs,
            maxTime = effectiveTimestampMillis + mergeWindowMs
        )

        if (recentMatches.isNotEmpty()) {
            val target = recentMatches.minByOrNull { abs(it.timestampMillis - effectiveTimestampMillis) } ?: recentMatches.first()
            val timeDiff = abs(event.timestampMillis - target.timestampMillis)
            val isSameSource = target.dedupFingerprint == parsed.dedupKey ||
                target.mergedSources.contains(sourceTag)

            if (isSameSource && (parsed.isBillDetailBackfill || timeDiff <= SAME_SOURCE_DEDUP_WINDOW_MS)) {
                storage.insertCaptureLog(
                    CaptureLogEntity(
                        timestampMillis = event.timestampMillis,
                        channel = event.channel.name,
                        packageName = event.packageName,
                        appName = event.appName,
                        title = sanitizedTitle,
                        content = sanitizedContent,
                        outcome = CaptureOutcome.IGNORED.name,
                        detail = if (parsed.isBillDetailBackfill) "账单详情防重：已记过该笔(#${target.id})" else "20秒内同源重复触发，已去重(#${target.id})",
                        transactionId = target.id
                    )
                )
                return@withLock IngestionResult(CaptureOutcome.IGNORED, transaction = target, detail = "同源去重")
            }

            // 跨来源合并 / 账单详情补全原单（绝不记重）
            val merged = mergeTransaction(target, parsed, matchedCard, sourceTag)
            if (parsed.isBillDetailBackfill) {
                val enriched = merged.creditCardId != target.creditCardId ||
                    merged.paymentMethodDetail != target.paymentMethodDetail ||
                    merged.itemSummary != target.itemSummary ||
                    merged.merchant != target.merchant
                if (!enriched) {
                    storage.insertCaptureLog(
                        CaptureLogEntity(
                            timestampMillis = event.timestampMillis,
                            channel = event.channel.name,
                            packageName = event.packageName,
                            appName = event.appName,
                            title = sanitizedTitle,
                            content = sanitizedContent,
                            outcome = CaptureOutcome.IGNORED.name,
                            detail = "账单详情防重：账本中已有完整记录(#${target.id})，未重复记账",
                            transactionId = target.id
                        )
                    )
                    return@withLock IngestionResult(CaptureOutcome.IGNORED, transaction = target, detail = "账本已存在，跳过重复")
                }
            }
            val shouldReclassify = parsed.type == TransactionType.EXPENSE &&
                (merged.itemSummary != target.itemSummary || merged.merchant != target.merchant) &&
                target.classificationSource != ClassificationSource.MANUAL.name &&
                (target.classificationSource == ClassificationSource.DEFAULT.name || target.aiConfidence < 0.75f)

            val finalMerged = if (shouldReclassify) {
                val categories = storage.getActiveCategories()
                val rules = storage.getCategoryRules()
                val reclass = classifier.classify(
                    parsed = parsed.copy(
                        merchant = merged.merchant,
                        itemSummary = merged.itemSummary,
                        sourceApp = merged.sourceApp
                    ),
                    categories = categories,
                    rules = rules,
                    aiSettings = aiSettingsProvider(),
                    onRuleHit = { storage.incrementRuleHit(it) }
                )
                merged.copy(
                    categoryId = reclass.categoryId,
                    aiConfidence = reclass.confidence,
                    classificationSource = reclass.source.name,
                    needsReview = reclass.needsReview,
                    itemSummary = reclass.normalizedItem ?: merged.itemSummary,
                    updatedAtMillis = System.currentTimeMillis()
                )
            } else {
                merged
            }

            storage.updateTransaction(finalMerged)
            storage.insertCaptureLog(
                CaptureLogEntity(
                    timestampMillis = event.timestampMillis,
                    channel = event.channel.name,
                    packageName = event.packageName,
                    appName = event.appName,
                    title = sanitizedTitle,
                    content = sanitizedContent,
                    outcome = CaptureOutcome.MERGED.name,
                    detail = "跨源合并到交易 #${finalMerged.id}（${finalMerged.mergedSources}）",
                    transactionId = finalMerged.id
                )
            )
            return@withLock IngestionResult(
                outcome = CaptureOutcome.MERGED,
                transaction = finalMerged,
                detail = "已合并补全交易"
            )
        }

        // 2. 退款处理：尝试自动匹配最近 45 天内原支出并冲抵
        if (parsed.type == TransactionType.REFUND) {
            return@withLock handleRefundEvent(event, parsed, matchedCard, sourceTag, sanitizedTitle, sanitizedContent)
        }

        // 3. 信用卡还款 / 内部转账：自动入库并标记不计入收支
        if (parsed.type == TransactionType.REPAYMENT || parsed.type == TransactionType.TRANSFER) {
            val entity = TransactionEntity(
                type = parsed.type.name,
                status = TransactionStatus.EXCLUDED.name,
                amountCents = parsed.amountCents,
                creditCardId = matchedCard?.id,
                paymentChannel = parsed.paymentChannel,
                paymentMethodDetail = parsed.paymentMethodDetail.ifBlank { matchedCard?.displayLabel.orEmpty() },
                sourceApp = parsed.sourceApp,
                merchant = parsed.merchant.ifBlank { if (parsed.type == TransactionType.REPAYMENT) "信用卡还款" else "内部转账" },
                itemSummary = parsed.itemSummary.ifBlank { if (parsed.type == TransactionType.REPAYMENT) "还款不计支出" else "转账不计收支" },
                timestampMillis = effectiveTimestampMillis,
                needsReview = parsed.isBillDetailBackfill,
                aiConfidence = 0.95f,
                classificationSource = ClassificationSource.BUILTIN.name,
                dedupFingerprint = parsed.dedupKey,
                mergedSources = sourceTag
            )
            val id = storage.insertTransaction(entity)
            val saved = entity.copy(id = id)
            storage.insertCaptureLog(
                CaptureLogEntity(
                    timestampMillis = event.timestampMillis,
                    channel = event.channel.name,
                    packageName = event.packageName,
                    appName = event.appName,
                    title = sanitizedTitle,
                    content = sanitizedContent,
                    outcome = CaptureOutcome.CREATED.name,
                    detail = "已识别为${if (parsed.type == TransactionType.REPAYMENT) "信用卡还款" else "内部转账"}，不计入支出",
                    transactionId = id
                )
            )
            return@withLock IngestionResult(CaptureOutcome.CREATED, transaction = saved, detail = "还款/转账已自动排除")
        }

        // 4. 正常支出 / 收入 -> 三层智能分类入库
        val categories = storage.getActiveCategories()
        val rules = storage.getCategoryRules()
        val classification = classifier.classify(
            parsed = parsed,
            categories = categories,
            rules = rules,
            aiSettings = aiSettingsProvider(),
            onRuleHit = { storage.incrementRuleHit(it) }
        )

        val matchedCat = categories.find { it.id == classification.categoryId }
        val parentCat = matchedCat?.parentId?.let { pid -> categories.find { it.id == pid } }
        val defaultReimbPct = when {
            (matchedCat?.defaultReimbursePercent ?: 0) > 0 -> matchedCat!!.defaultReimbursePercent
            (parentCat?.defaultReimbursePercent ?: 0) > 0 -> parentCat!!.defaultReimbursePercent
            else -> 0
        }
        val autoChannelTags = TagAndReimburseHelper.detectChannelTags(parsed.merchant, parsed.itemSummary, parsed.sourceApp)
        val extraTags = if (defaultReimbPct > 0 && parsed.type == TransactionType.EXPENSE) {
            autoChannelTags + "#公司报销"
        } else {
            autoChannelTags
        }
        val reimbCents = if (defaultReimbPct > 0 && parsed.type == TransactionType.EXPENSE) {
            TagAndReimburseHelper.calcReimburseAmountCents(parsed.amountCents, defaultReimbPct)
        } else {
            0L
        }
        val reimbStatus = if (reimbCents > 0L) ReimburseStatus.PENDING.name else ReimburseStatus.NONE.name

        val newTx = TransactionEntity(
            type = parsed.type.name,
            status = TransactionStatus.NORMAL.name,
            amountCents = parsed.amountCents,
            categoryId = classification.categoryId,
            creditCardId = matchedCard?.id,
            paymentChannel = parsed.paymentChannel,
            paymentMethodDetail = parsed.paymentMethodDetail.ifBlank { matchedCard?.displayLabel.orEmpty() },
            sourceApp = parsed.sourceApp,
            merchant = parsed.merchant,
            itemSummary = classification.normalizedItem ?: parsed.itemSummary,
            timestampMillis = effectiveTimestampMillis,
            needsReview = classification.needsReview || parsed.isBillDetailBackfill,
            aiConfidence = classification.confidence,
            classificationSource = classification.source.name,
            dedupFingerprint = parsed.dedupKey,
            mergedSources = sourceTag,
            tags = TagAndReimburseHelper.mergeTags("", extraTags),
            reimbursePercent = if (reimbCents > 0L) defaultReimbPct else 0,
            reimburseAmountCents = reimbCents,
            reimburseStatus = reimbStatus
        )
        val id = storage.insertTransaction(newTx)
        val saved = newTx.copy(id = id)

        storage.insertCaptureLog(
            CaptureLogEntity(
                timestampMillis = event.timestampMillis,
                channel = event.channel.name,
                packageName = event.packageName,
                appName = event.appName,
                title = sanitizedTitle,
                content = sanitizedContent,
                outcome = CaptureOutcome.CREATED.name,
                detail = "新建交易 #$id -> ${classification.categoryName} (${classification.source.name}, conf=${"%.2f".format(classification.confidence)})",
                transactionId = id
            )
        )

        IngestionResult(
            outcome = CaptureOutcome.CREATED,
            transaction = saved,
            detail = if (parsed.isBillDetailBackfill) "账单详情补漏（待确认）" else "已自动记账"
        )
    }

    private suspend fun handleRefundEvent(
        event: RawCaptureEvent,
        parsed: ParsedEvent,
        matchedCard: CreditCardEntity?,
        sourceTag: String,
        sanitizedTitle: String,
        sanitizedContent: String
    ): IngestionResult {
        val candidates = storage.findRefundCandidates(
            sinceMillis = event.timestampMillis - REFUND_LOOKBACK_DAYS_MS,
            minRemainingCents = parsed.amountCents
        )

        val scored = candidates.map { candidate ->
            candidate to scoreRefundMatch(candidate, parsed, matchedCard, event.timestampMillis)
        }.sortedByDescending { it.second }

        val best = scored.firstOrNull()
        val secondScore = scored.getOrNull(1)?.second ?: 0
        val canAutoMatch = best != null && best.second >= 55 && (best.second - secondScore >= 10 || scored.size == 1)

        if (canAutoMatch) {
            val orig = best!!.first
            val updatedOrig = applyRefundDeltaToExpense(orig, parsed.amountCents)
            storage.updateTransaction(updatedOrig)

            val refundTx = TransactionEntity(
                type = TransactionType.REFUND.name,
                status = TransactionStatus.NORMAL.name,
                amountCents = parsed.amountCents,
                linkedTransactionId = orig.id,
                categoryId = orig.categoryId,
                creditCardId = matchedCard?.id ?: orig.creditCardId,
                paymentChannel = parsed.paymentChannel,
                paymentMethodDetail = parsed.paymentMethodDetail.ifBlank { orig.paymentMethodDetail },
                sourceApp = parsed.sourceApp,
                merchant = parsed.merchant.ifBlank { orig.merchant },
                itemSummary = parsed.itemSummary.ifBlank { "退款冲抵：${orig.displayTitle}" },
                timestampMillis = event.timestampMillis,
                needsReview = false,
                aiConfidence = 0.92f,
                classificationSource = ClassificationSource.BUILTIN.name,
                dedupFingerprint = parsed.dedupKey,
                mergedSources = sourceTag
            )
            val refundId = storage.insertTransaction(refundTx)
            val savedRefund = refundTx.copy(id = refundId)

            storage.insertCaptureLog(
                CaptureLogEntity(
                    timestampMillis = event.timestampMillis,
                    channel = event.channel.name,
                    packageName = event.packageName,
                    appName = event.appName,
                    title = sanitizedTitle,
                    content = sanitizedContent,
                    outcome = CaptureOutcome.REFUND_MATCHED.name,
                    detail = "退款 #$refundId 自动冲抵原支出 #${orig.id}（得分 ${best.second}）",
                    transactionId = refundId
                )
            )
            return IngestionResult(
                outcome = CaptureOutcome.REFUND_MATCHED,
                transaction = savedRefund,
                affectedOriginalExpense = updatedOrig,
                detail = "已自动冲抵原支出"
            )
        } else {
            val unmatchedRefund = TransactionEntity(
                type = TransactionType.REFUND.name,
                status = TransactionStatus.NORMAL.name,
                amountCents = parsed.amountCents,
                linkedTransactionId = null,
                creditCardId = matchedCard?.id,
                paymentChannel = parsed.paymentChannel,
                paymentMethodDetail = parsed.paymentMethodDetail.ifBlank { matchedCard?.displayLabel.orEmpty() },
                sourceApp = parsed.sourceApp,
                merchant = parsed.merchant.ifBlank { "待关联退款" },
                itemSummary = parsed.itemSummary.ifBlank { "请手动关联原支出以冲抵净额" },
                timestampMillis = event.timestampMillis,
                needsReview = true,
                aiConfidence = 0.4f,
                classificationSource = ClassificationSource.DEFAULT.name,
                dedupFingerprint = parsed.dedupKey,
                mergedSources = sourceTag
            )
            val refundId = storage.insertTransaction(unmatchedRefund)
            val saved = unmatchedRefund.copy(id = refundId)

            storage.insertCaptureLog(
                CaptureLogEntity(
                    timestampMillis = event.timestampMillis,
                    channel = event.channel.name,
                    packageName = event.packageName,
                    appName = event.appName,
                    title = sanitizedTitle,
                    content = sanitizedContent,
                    outcome = CaptureOutcome.REFUND_UNMATCHED.name,
                    detail = "未唯一匹配原单，已进入待确认退款(#$refundId)",
                    transactionId = refundId
                )
            )
            return IngestionResult(
                outcome = CaptureOutcome.REFUND_UNMATCHED,
                transaction = saved,
                detail = "退款待手动关联原单"
            )
        }
    }

    private fun scoreRefundMatch(
        expense: TransactionEntity,
        refund: ParsedEvent,
        refundCard: CreditCardEntity?,
        refundTimeMillis: Long
    ): Int {
        var score = 0
        // 1. 金额完全匹配剩余净额 -> 强信号
        if (expense.remainingRefundableCents == refund.amountCents) {
            score += 50
        } else if (expense.remainingRefundableCents > refund.amountCents) {
            // 部分退款
            score += 22
        }

        // 2. 商户或平台匹配
        val expText = "${expense.merchant} ${expense.sourceApp} ${expense.itemSummary}".lowercase()
        val refMerchant = refund.merchant.lowercase()
        val refSource = refund.sourceApp.lowercase()
        if (refMerchant.length >= 2 && expText.contains(refMerchant)) {
            score += 35
        } else if (refSource.length >= 2 && refSource !in setOf("微信", "支付宝", "银行通知", "银行公众号") && expText.contains(refSource)) {
            score += 28
        }

        // 3. 同一张信用卡
        if (refundCard != null && expense.creditCardId == refundCard.id) {
            score += 25
        } else if (!refund.cardLast4.isNullOrBlank() && expense.paymentMethodDetail.contains(refund.cardLast4)) {
            score += 25
        }

        // 4. 同支付渠道
        if (expense.paymentChannel == refund.paymentChannel) {
            score += 15
        }

        // 5. 时间接近度（7天内加分）
        val daysDiff = ((refundTimeMillis - expense.timestampMillis).coerceAtLeast(0L)) / (24 * 60 * 60 * 1000L)
        score += when {
            daysDiff <= 1 -> 15
            daysDiff <= 7 -> 10
            daysDiff <= 20 -> 5
            else -> 0
        }
        return score
    }

    private fun mergeTransaction(
        existing: TransactionEntity,
        incoming: ParsedEvent,
        incomingCard: CreditCardEntity?,
        incomingSourceTag: String
    ): TransactionEntity {
        val mergedItem = pickRicherText(existing.itemSummary, incoming.itemSummary, preferIncoming = incoming.isOrderDetailSource)
        val mergedMerchant = pickRicherMerchant(existing.merchant, incoming.merchant)
        val mergedCardId = if (incoming.isBankNoticeSource && incomingCard != null) {
            incomingCard.id
        } else {
            existing.creditCardId ?: incomingCard?.id
        }
        val mergedMethod = when {
            incoming.isBankNoticeSource && incoming.paymentMethodDetail.contains("(") -> incoming.paymentMethodDetail
            incoming.isBankNoticeSource && incomingCard != null -> incomingCard.displayLabel
            existing.paymentMethodDetail.contains("(") -> existing.paymentMethodDetail
            incoming.paymentMethodDetail.contains("(") -> incoming.paymentMethodDetail
            existing.paymentMethodDetail.isNotBlank() -> existing.paymentMethodDetail
            incoming.paymentMethodDetail.isNotBlank() -> incoming.paymentMethodDetail
            incomingCard != null -> incomingCard.displayLabel
            else -> ""
        }
        val mergedPaymentChannel = when {
            existing.paymentChannel in setOf("微信支付", "支付宝", "云闪付") -> existing.paymentChannel
            incoming.paymentChannel in setOf("微信支付", "支付宝", "云闪付") -> incoming.paymentChannel
            else -> existing.paymentChannel
        }
        val mergedSourceApp = when {
            incoming.isOrderDetailSource -> incoming.sourceApp
            existing.sourceApp in setOf("京东", "淘宝", "美团", "拼多多", "山姆", "抖音") -> existing.sourceApp
            else -> existing.sourceApp.ifBlank { incoming.sourceApp }
        }
        val combinedSources = if (existing.mergedSources.isBlank()) {
            incomingSourceTag
        } else if (existing.mergedSources.contains(incomingSourceTag)) {
            existing.mergedSources
        } else {
            "${existing.mergedSources} + $incomingSourceTag"
        }

        return existing.copy(
            itemSummary = mergedItem,
            merchant = mergedMerchant,
            creditCardId = mergedCardId,
            paymentMethodDetail = mergedMethod,
            paymentChannel = mergedPaymentChannel,
            sourceApp = mergedSourceApp,
            mergedSources = combinedSources,
            updatedAtMillis = System.currentTimeMillis()
        )
    }

    private fun pickRicherText(current: String, incoming: String, preferIncoming: Boolean): String {
        val genericWords = setOf("", "消费", "支出", "付款", "微信支付", "支付宝", "购物")
        val curGeneric = current.trim() in genericWords
        val incGeneric = incoming.trim() in genericWords
        return when {
            !incGeneric && curGeneric -> incoming
            incGeneric && !curGeneric -> current
            preferIncoming && !incGeneric -> incoming
            incoming.length > current.length + 2 -> incoming
            else -> current
        }
    }

    private fun pickRicherMerchant(current: String, incoming: String): String {
        val genericMerchants = setOf("", "京东", "淘宝", "美团", "拼多多", "微信", "支付宝", "银行通知", "银行公众号")
        val curGeneric = current.trim() in genericMerchants
        val incGeneric = incoming.trim() in genericMerchants
        return when {
            !incGeneric && curGeneric -> incoming
            incGeneric && !curGeneric -> current
            incoming.length > current.length -> incoming
            else -> current
        }
    }

    fun matchCreditCard(parsed: ParsedEvent, cards: List<CreditCardEntity>): CreditCardEntity? {
        if (cards.isEmpty()) return null
        val last4 = parsed.cardLast4
        val bank = parsed.bankHint

        // 1. 银行 + 尾号精确命中
        if (!last4.isNullOrBlank() && !bank.isNullOrBlank()) {
            cards.firstOrNull {
                it.last4 == last4 && (it.bankName.contains(bank.take(2)) || bank.contains(it.bankName.take(2)))
            }?.let { return it }
        }
        // 2. 尾号精确命中
        if (!last4.isNullOrBlank()) {
            cards.firstOrNull { it.last4 == last4 }?.let { return it }
        }
        // 3. 银行名唯一命中
        if (!bank.isNullOrBlank()) {
            val bankMatches = cards.filter {
                it.bankName.contains(bank.take(2)) || bank.contains(it.bankName.take(2))
            }
            if (bankMatches.size == 1) return bankMatches.first()
        }
        return null
    }

    /**
     * 匹配已有信用卡；若捕获到带「明确银行名 + 4 位尾号」的信用卡交易且尚未登记，则自动登记进信用卡列表，
     * 省去用户手动逐张录卡的麻烦（后续可按需在信用卡页微调账单日与还款日）。
     */
    private suspend fun resolveOrAutoRegisterCreditCard(
        parsed: ParsedEvent,
        cards: List<CreditCardEntity>
    ): CreditCardEntity? {
        matchCreditCard(parsed, cards)?.let { return it }

        val bank = parsed.bankHint?.trim().orEmpty()
        val last4 = parsed.cardLast4?.filter(Char::isDigit).orEmpty()
        if (bank.length < 2 || last4.length != 4) return null

        val detail = parsed.paymentMethodDetail
        val isExplicitDebit = detail.contains("储蓄卡") || detail.contains("借记卡")
        val looksLikeCreditCard = !isExplicitDebit && (
            detail.contains("信用卡") ||
                parsed.isBankNoticeSource ||
                parsed.type == TransactionType.REPAYMENT
            )
        if (!looksLikeCreditCard) return null

        val newCard = CreditCardEntity(
            bankName = bank,
            cardName = "${bank}信用卡",
            last4 = last4,
            billingDay = 10,
            repaymentDay = 28,
            isDefault = cards.isEmpty(),
            isArchived = false
        )
        val newId = storage.insertCreditCard(newCard)
        return if (newId > 0L) newCard.copy(id = newId) else null
    }

    suspend fun linkRefundManually(refundTxId: Long, originalExpenseId: Long): Boolean = mutex.withLock {
        val refundTx = storage.getTransactionById(refundTxId) ?: return@withLock false
        val orig = storage.getTransactionById(originalExpenseId) ?: return@withLock false
        if (refundTx.type != TransactionType.REFUND.name || orig.type != TransactionType.EXPENSE.name) {
            return@withLock false
        }
        // 如果之前关联过其他原单，先回退原单退款额
        if (refundTx.linkedTransactionId != null && refundTx.linkedTransactionId != originalExpenseId) {
            val prevOrig = storage.getTransactionById(refundTx.linkedTransactionId)
            if (prevOrig != null) {
                storage.updateTransaction(applyRefundDeltaToExpense(prevOrig, -refundTx.amountCents))
            }
        }
        if (refundTx.linkedTransactionId == originalExpenseId) return@withLock true

        storage.updateTransaction(applyRefundDeltaToExpense(orig, refundTx.amountCents))
        storage.updateTransaction(
            refundTx.copy(
                linkedTransactionId = orig.id,
                categoryId = orig.categoryId,
                needsReview = false,
                updatedAtMillis = System.currentTimeMillis()
            )
        )
        true
    }

    suspend fun recordManualRefundOnExpense(originalExpenseId: Long, refundAmountCents: Long, note: String = "手动登记退款"): Boolean = mutex.withLock {
        val orig = storage.getTransactionById(originalExpenseId) ?: return@withLock false
        if (orig.type != TransactionType.EXPENSE.name || refundAmountCents <= 0L) return@withLock false

        val applied = refundAmountCents.coerceAtMost(orig.remainingRefundableCents)
        if (applied <= 0L) return@withLock false

        storage.updateTransaction(applyRefundDeltaToExpense(orig, applied))
        storage.insertTransaction(
            TransactionEntity(
                type = TransactionType.REFUND.name,
                status = TransactionStatus.NORMAL.name,
                amountCents = applied,
                linkedTransactionId = orig.id,
                categoryId = orig.categoryId,
                creditCardId = orig.creditCardId,
                paymentChannel = orig.paymentChannel,
                paymentMethodDetail = orig.paymentMethodDetail,
                sourceApp = "手动",
                merchant = orig.merchant,
                itemSummary = "退款冲抵：${orig.displayTitle}",
                note = note,
                needsReview = false,
                classificationSource = ClassificationSource.MANUAL.name
            )
        )
        true
    }

    /**
     * 退款增减时同步更新原单状态，并按剩余净额动态重算按比例报销金额（全额退则报销清零）。
     */
    fun applyRefundDeltaToExpense(orig: TransactionEntity, deltaCents: Long): TransactionEntity {
        val newRefunded = (orig.refundedCents + deltaCents).coerceIn(0L, orig.amountCents)
        val newStatus = when {
            orig.status == TransactionStatus.EXCLUDED.name -> TransactionStatus.EXCLUDED.name
            newRefunded >= orig.amountCents && orig.amountCents > 0L -> TransactionStatus.FULLY_REFUNDED.name
            newRefunded > 0L -> TransactionStatus.PARTIALLY_REFUNDED.name
            else -> TransactionStatus.NORMAL.name
        }
        val remainingBase = maxOf(0L, orig.amountCents - newRefunded)
        val (nextReimbCents, nextReimbStatus) = when {
            remainingBase == 0L -> 0L to ReimburseStatus.NONE.name
            orig.reimburseStatus == ReimburseStatus.NONE.name -> 0L to ReimburseStatus.NONE.name
            orig.reimbursePercent > 0 -> TagAndReimburseHelper.calcReimburseAmountCents(remainingBase, orig.reimbursePercent) to orig.reimburseStatus
            else -> orig.reimburseAmountCents.coerceAtMost(remainingBase) to orig.reimburseStatus
        }
        return orig.copy(
            refundedCents = newRefunded,
            status = newStatus,
            reimburseAmountCents = nextReimbCents,
            reimburseStatus = nextReimbStatus,
            updatedAtMillis = System.currentTimeMillis()
        )
    }

    suspend fun revertLinkedRefundBeforeDelete(tx: TransactionEntity) = mutex.withLock {
        if (tx.type != TransactionType.REFUND.name || tx.linkedTransactionId == null) return@withLock
        val orig = storage.getTransactionById(tx.linkedTransactionId) ?: return@withLock
        storage.updateTransaction(applyRefundDeltaToExpense(orig, -tx.amountCents))
    }

    suspend fun reapplyLinkedRefundOnRestore(tx: TransactionEntity) = mutex.withLock {
        if (tx.type != TransactionType.REFUND.name || tx.linkedTransactionId == null) return@withLock
        val orig = storage.getTransactionById(tx.linkedTransactionId) ?: return@withLock
        storage.updateTransaction(applyRefundDeltaToExpense(orig, tx.amountCents))
    }

    suspend fun learnRuleFromUserEdit(tx: TransactionEntity, newCategoryId: Long, creditCardId: Long? = tx.creditCardId) {
        val generic = setOf("消费", "支出", "付款", "京东", "淘宝", "美团", "拼多多", "微信支付", "支付宝", "手动记账", "银行通知", "银行公众号")
        val promoNoise = listOf("券", "红包", "补贴", "优惠", "抽抽乐", "抽奖", "奖励", "奖品", "满减", "活动")
        val pattern = when {
            tx.merchant.isNotBlank() && tx.merchant !in generic && promoNoise.none { tx.merchant.contains(it) } -> tx.merchant.trim()
            tx.itemSummary.isNotBlank() && tx.itemSummary !in generic && promoNoise.none { tx.itemSummary.contains(it) } -> tx.itemSummary.trim().take(16)
            else -> return
        }
        if (pattern.length < 2) return
        storage.upsertRule(pattern = pattern, categoryId = newCategoryId, creditCardId = creditCardId)
    }

    data class SplitPart(
        val amountCents: Long,
        val categoryId: Long?,
        val itemSummary: String,
        val tags: String = ""
    )

    suspend fun splitExpense(originalId: Long, parts: List<SplitPart>): Boolean = mutex.withLock {
        val orig = storage.getTransactionById(originalId) ?: return@withLock false
        if (orig.type != TransactionType.EXPENSE.name || parts.size < 2) return@withLock false
        if (parts.any { it.amountCents <= 0L }) return@withLock false
        val sum = parts.sumOf { it.amountCents }
        if (sum != orig.amountCents) return@withLock false

        val groupId = orig.splitGroupId.ifBlank { "split_${UUID.randomUUID().toString().take(8)}" }
        val now = System.currentTimeMillis()
        val first = parts.first()
        val firstReimb = if (orig.reimbursePercent > 0 && orig.reimburseStatus != ReimburseStatus.NONE.name) {
            TagAndReimburseHelper.calcReimburseAmountCents(first.amountCents, orig.reimbursePercent)
        } else {
            0L
        }

        storage.updateTransaction(
            orig.copy(
                amountCents = first.amountCents,
                categoryId = first.categoryId ?: orig.categoryId,
                itemSummary = first.itemSummary.ifBlank { orig.itemSummary },
                tags = first.tags.ifBlank { orig.tags },
                reimburseAmountCents = firstReimb,
                splitGroupId = groupId,
                needsReview = false,
                updatedAtMillis = now
            )
        )

        for (part in parts.drop(1)) {
            val partReimb = if (orig.reimbursePercent > 0 && orig.reimburseStatus != ReimburseStatus.NONE.name) {
                TagAndReimburseHelper.calcReimburseAmountCents(part.amountCents, orig.reimbursePercent)
            } else {
                0L
            }
            storage.insertTransaction(
                orig.copy(
                    id = 0L,
                    amountCents = part.amountCents,
                    refundedCents = 0L,
                    status = TransactionStatus.NORMAL.name,
                    categoryId = part.categoryId ?: orig.categoryId,
                    itemSummary = part.itemSummary.ifBlank { orig.itemSummary },
                    tags = part.tags.ifBlank { orig.tags },
                    reimburseAmountCents = partReimb,
                    splitGroupId = groupId,
                    needsReview = false,
                    createdAtMillis = now,
                    updatedAtMillis = now
                )
            )
        }
        true
    }
}
