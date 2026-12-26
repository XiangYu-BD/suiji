package com.autoledger.suiji.domain

import com.autoledger.suiji.capture.EventParser
import com.autoledger.suiji.data.db.CategoryEntity
import com.autoledger.suiji.data.db.CreditCardEntity
import com.autoledger.suiji.data.db.TransactionEntity
import com.autoledger.suiji.data.model.AiSettings
import com.autoledger.suiji.data.model.ClassificationSource
import com.autoledger.suiji.data.model.ParsedEvent
import com.autoledger.suiji.data.model.TransactionStatus
import com.autoledger.suiji.data.model.TransactionType
import com.autoledger.suiji.data.model.parseYuanToCents
import java.nio.charset.Charset
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

enum class CsvBillSource {
    WECHAT,
    ALIPAY,
    GENERIC
}

data class CsvRowRecord(
    val source: CsvBillSource,
    val timestampMillis: Long,
    val type: TransactionType,
    val amountCents: Long,
    val merchant: String,
    val itemSummary: String,
    val paymentMethod: String,
    val statusText: String,
    val orderId: String,
    val note: String
)

data class CsvImportSummary(
    val source: CsvBillSource,
    val totalParsed: Int,
    val insertedCount: Int,
    val mergedCount: Int,
    val refundMatchedCount: Int,
    val skippedDuplicateCount: Int,
    val skippedClosedCount: Int
)

object BillCsvParser {

    private val dateFormats = listOf(
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"),
        DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm:ss"),
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"),
        DateTimeFormatter.ofPattern("yyyy/M/d H:mm:ss"),
        DateTimeFormatter.ofPattern("yyyy/M/d H:mm")
    )

    fun decodeBytes(bytes: ByteArray): String {
        val utf8 = String(bytes, Charsets.UTF_8).removePrefix("\uFEFF")
        // 微信 CSV 多为 UTF-8，支付宝 CSV 常见 GB18030/GBK；如果 UTF-8 解出典型乱码且不含中文表头，则切 GB18030
        val hasKnownHeader = utf8.contains("交易时间") || utf8.contains("交易对方") || utf8.contains("金额")
        if (hasKnownHeader && !utf8.contains('\uFFFD')) {
            return utf8
        }
        val gb = runCatching { String(bytes, Charset.forName("GB18030")) }.getOrElse { utf8 }
        return if (gb.contains("交易时间") || gb.contains("交易对方") || gb.contains("金额")) gb else utf8
    }

    fun parseCsv(text: String, zoneId: ZoneId = ZoneId.systemDefault()): Pair<CsvBillSource, List<CsvRowRecord>> {
        val lines = text.replace("\r\n", "\n").replace("\r", "\n").split("\n")
        val headerIdx = lines.indexOfFirst { line ->
            line.contains("交易时间") && (line.contains("金额") || line.contains("收/支"))
        }
        if (headerIdx < 0) return CsvBillSource.GENERIC to emptyList()

        val headerCols = splitCsvLine(lines[headerIdx]).map { it.trim() }
        val source = when {
            headerCols.any { it.contains("商品说明") || it.contains("交易分类") || it.contains("收/付款方式") } -> CsvBillSource.ALIPAY
            headerCols.any { it.contains("当前状态") || it.contains("交易类型") } -> CsvBillSource.WECHAT
            else -> CsvBillSource.GENERIC
        }

        val colTime = findCol(headerCols, "交易时间")
        val colDirection = findCol(headerCols, "收/支")
        val colAmount = findCol(headerCols, "金额(元)", "金额")
        val colMerchant = findCol(headerCols, "交易对方", "商户")
        val colItem = findCol(headerCols, "商品说明", "商品", "商品摘要")
        val colMethod = findCol(headerCols, "支付方式", "收/付款方式", "信用卡")
        val colStatus = findCol(headerCols, "当前状态", "交易状态", "状态")
        val colType = findCol(headerCols, "交易类型", "交易分类")
        val colOrderId = findCol(headerCols, "交易单号", "交易订单号")
        val colNote = findCol(headerCols, "备注")

        val out = mutableListOf<CsvRowRecord>()
        for (i in (headerIdx + 1) until lines.size) {
            val rawLine = lines[i].trim()
            if (rawLine.isBlank() || rawLine.startsWith("----")) continue
            val cols = splitCsvLine(rawLine)
            if (cols.size < 4) continue

            val timeStr = cols.getOrNull(colTime)?.trim().orEmpty()
            val ts = parseTimestamp(timeStr, zoneId) ?: continue
            val amountStr = cols.getOrNull(colAmount)?.trim().orEmpty()
            val amountCents = parseYuanToCents(amountStr) ?: continue

            val dir = cols.getOrNull(colDirection)?.trim().orEmpty()
            val status = cols.getOrNull(colStatus)?.trim().orEmpty()
            val txTypeLabel = cols.getOrNull(colType)?.trim().orEmpty()
            val merchant = cols.getOrNull(colMerchant)?.trim().orEmpty().takeIf { it != "/" }.orEmpty()
            val item = cols.getOrNull(colItem)?.trim().orEmpty().takeIf { it != "/" }.orEmpty()
            val method = cols.getOrNull(colMethod)?.trim().orEmpty().takeIf { it != "/" }.orEmpty()
            val orderId = cols.getOrNull(colOrderId)?.trim().orEmpty()
            val note = cols.getOrNull(colNote)?.trim().orEmpty().takeIf { it != "/" }.orEmpty()

            // 过滤明确未成交/已关闭记录
            if (status.contains("交易关闭") || status.contains("已关闭") || status.contains("支付失败")) {
                continue
            }

            val combinedHints = "$txTypeLabel $merchant $item $status $note"
            val txType = when {
                combinedHints.contains("信用卡还款") || combinedHints.contains("花呗还款") || combinedHints.contains("白条还款") ->
                    TransactionType.REPAYMENT
                combinedHints.contains("退款") || status.contains("已全额退款") || status.contains("已部分退款") && dir == "收入" ->
                    TransactionType.REFUND
                dir.contains("不计收支") || dir == "/" || combinedHints.contains("零钱提现") || combinedHints.contains("余额宝") ->
                    TransactionType.TRANSFER
                dir.contains("支出") -> TransactionType.EXPENSE
                dir.contains("收入") -> TransactionType.INCOME
                else -> TransactionType.EXPENSE
            }

            out.add(
                CsvRowRecord(
                    source = source,
                    timestampMillis = ts,
                    type = txType,
                    amountCents = amountCents,
                    merchant = merchant,
                    itemSummary = item,
                    paymentMethod = method,
                    statusText = status,
                    orderId = orderId,
                    note = note
                )
            )
        }
        return source to out
    }

    private fun findCol(headers: List<String>, vararg names: String): Int {
        for (name in names) {
            val idx = headers.indexOfFirst { it.equals(name, ignoreCase = true) || it.contains(name) }
            if (idx >= 0) return idx
        }
        return -1
    }

    private fun parseTimestamp(raw: String, zoneId: ZoneId): Long? {
        val cleaned = raw.trim().removePrefix("\t")
        for (fmt in dateFormats) {
            val parsed = runCatching { LocalDateTime.parse(cleaned, fmt) }.getOrNull()
            if (parsed != null) {
                return parsed.atZone(zoneId).toInstant().toEpochMilli()
            }
        }
        return null
    }

    internal fun splitCsvLine(line: String): List<String> {
        val result = ArrayList<String>()
        val cur = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val ch = line[i]
            when {
                ch == '"' -> {
                    if (inQuotes && i + 1 < line.length && line[i + 1] == '"') {
                        cur.append('"')
                        i++
                    } else {
                        inQuotes = !inQuotes
                    }
                }
                ch == ',' && !inQuotes -> {
                    result.add(cur.toString().trim())
                    cur.setLength(0)
                }
                else -> cur.append(ch)
            }
            i++
        }
        result.add(cur.toString().trim())
        return result
    }
}

class BillCsvImporter(
    private val storage: LedgerStorage,
    private val engine: TransactionIngestionEngine,
    private val classifier: SmartClassifier
) {
    /**
     * 导入微信/支付宝官方账单 CSV：
     * 1. 先按时间先后排序，确保支出在前、退款在后；
     * 2. 与已有记录按 ±3 分钟 + 同金额 + 同类型去重或补全商品详情；
     * 3. 退款行自动匹配原单冲抵净支出；
     * 4. 导入阶段默认只跑本地记忆规则 + 内置词典，避免一次性导入几百条狂烧 AI Token。
     */
    suspend fun importCsvText(csvText: String): CsvImportSummary {
        val (source, rawRows) = BillCsvParser.parseCsv(csvText)
        if (rawRows.isEmpty()) {
            return CsvImportSummary(source, 0, 0, 0, 0, 0, 0)
        }

        val ordered = rawRows.sortedBy { it.timestampMillis }
        val categories = storage.getActiveCategories()
        val cards = storage.getActiveCreditCards()
        val rules = storage.getCategoryRules()

        var inserted = 0
        var merged = 0
        var refundMatched = 0
        var skippedDup = 0
        var skippedClosed = 0

        val channelName = when (source) {
            CsvBillSource.WECHAT -> "微信支付"
            CsvBillSource.ALIPAY -> "支付宝"
            CsvBillSource.GENERIC -> "账单导入"
        }
        val importTag = "${channelName}(账单CSV)"

        for (row in ordered) {
            val bankHint = EventParser.detectBankName(row.paymentMethod)
            val cardLast4 = EventParser.extractCardLast4(row.paymentMethod)
            val parsed = ParsedEvent(
                type = row.type,
                amountCents = row.amountCents,
                paymentChannel = channelName,
                sourceApp = channelName,
                merchant = row.merchant,
                itemSummary = row.itemSummary,
                paymentMethodDetail = row.paymentMethod,
                bankHint = bankHint,
                cardLast4 = cardLast4
            )
            val matchedCard = engine.matchCreditCard(parsed, cards)

            // 1. 去重 / 补全检查（±3 分钟内同金额同类型）
            val existing = storage.findRecentSameAmount(
                amountCents = row.amountCents,
                type = row.type.name,
                minTime = row.timestampMillis - 180_000L,
                maxTime = row.timestampMillis + 180_000L
            ).firstOrNull()

            if (existing != null) {
                val alreadyHasOrderId = row.orderId.isNotBlank() && existing.dedupFingerprint.contains(row.orderId)
                val needsEnrich = (existing.itemSummary.isBlank() && row.itemSummary.isNotBlank()) ||
                    (existing.merchant.isBlank() && row.merchant.isNotBlank()) ||
                    (existing.creditCardId == null && matchedCard != null)

                if (!alreadyHasOrderId && needsEnrich) {
                    val enriched = existing.copy(
                        itemSummary = existing.itemSummary.ifBlank { row.itemSummary },
                        merchant = existing.merchant.ifBlank { row.merchant },
                        creditCardId = existing.creditCardId ?: matchedCard?.id,
                        paymentMethodDetail = existing.paymentMethodDetail.ifBlank { row.paymentMethod },
                        dedupFingerprint = if (row.orderId.isNotBlank()) row.orderId else existing.dedupFingerprint,
                        mergedSources = if (existing.mergedSources.contains(importTag)) {
                            existing.mergedSources
                        } else {
                            listOf(existing.mergedSources, importTag).filter { it.isNotBlank() }.joinToString(" + ")
                        },
                        updatedAtMillis = System.currentTimeMillis()
                    )
                    storage.updateTransaction(enriched)
                    merged++
                } else {
                    skippedDup++
                }
                continue
            }

            // 2. 退款行：尝试自动关联原单冲抵
            if (row.type == TransactionType.REFUND) {
                val candidates = storage.findRefundCandidates(
                    sinceMillis = row.timestampMillis - TransactionIngestionEngine.REFUND_LOOKBACK_DAYS_MS,
                    minRemainingCents = row.amountCents
                )
                val best = candidates.firstOrNull { cand ->
                    val sameMerchant = row.merchant.length >= 2 &&
                        (cand.merchant.contains(row.merchant, true) || row.merchant.contains(cand.merchant, true))
                    cand.remainingRefundableCents == row.amountCents && (sameMerchant || cand.paymentChannel == channelName)
                } ?: candidates.firstOrNull { cand ->
                    row.merchant.length >= 2 && cand.merchant.contains(row.merchant, true)
                }

                if (best != null) {
                    val newRefunded = (best.refundedCents + row.amountCents).coerceAtMost(best.amountCents)
                    val nextStatus = if (newRefunded >= best.amountCents) {
                        TransactionStatus.FULLY_REFUNDED.name
                    } else {
                        TransactionStatus.PARTIALLY_REFUNDED.name
                    }
                    storage.updateTransaction(
                        best.copy(
                            refundedCents = newRefunded,
                            status = nextStatus,
                            updatedAtMillis = System.currentTimeMillis()
                        )
                    )
                    storage.insertTransaction(
                        TransactionEntity(
                            type = TransactionType.REFUND.name,
                            status = TransactionStatus.NORMAL.name,
                            amountCents = row.amountCents,
                            linkedTransactionId = best.id,
                            categoryId = best.categoryId,
                            creditCardId = matchedCard?.id ?: best.creditCardId,
                            paymentChannel = channelName,
                            paymentMethodDetail = row.paymentMethod.ifBlank { best.paymentMethodDetail },
                            sourceApp = channelName,
                            merchant = row.merchant.ifBlank { best.merchant },
                            itemSummary = row.itemSummary.ifBlank { "退款冲抵：${best.displayTitle}" },
                            note = row.note,
                            timestampMillis = row.timestampMillis,
                            needsReview = false,
                            classificationSource = ClassificationSource.BUILTIN.name,
                            dedupFingerprint = row.orderId,
                            mergedSources = importTag
                        )
                    )
                    refundMatched++
                } else {
                    storage.insertTransaction(
                        TransactionEntity(
                            type = TransactionType.REFUND.name,
                            status = TransactionStatus.NORMAL.name,
                            amountCents = row.amountCents,
                            creditCardId = matchedCard?.id,
                            paymentChannel = channelName,
                            paymentMethodDetail = row.paymentMethod,
                            sourceApp = channelName,
                            merchant = row.merchant.ifBlank { "导入退款" },
                            itemSummary = row.itemSummary.ifBlank { "待手动关联原单" },
                            note = row.note,
                            timestampMillis = row.timestampMillis,
                            needsReview = true,
                            classificationSource = ClassificationSource.DEFAULT.name,
                            dedupFingerprint = row.orderId,
                            mergedSources = importTag
                        )
                    )
                    inserted++
                }
                continue
            }

            // 3. 还款 / 内部转账 -> 自动标记不计入
            if (row.type == TransactionType.REPAYMENT || row.type == TransactionType.TRANSFER) {
                storage.insertTransaction(
                    TransactionEntity(
                        type = row.type.name,
                        status = TransactionStatus.EXCLUDED.name,
                        amountCents = row.amountCents,
                        creditCardId = matchedCard?.id,
                        paymentChannel = channelName,
                        paymentMethodDetail = row.paymentMethod,
                        sourceApp = channelName,
                        merchant = row.merchant,
                        itemSummary = row.itemSummary.ifBlank { if (row.type == TransactionType.REPAYMENT) "信用卡还款" else "内部转账" },
                        note = row.note,
                        timestampMillis = row.timestampMillis,
                        needsReview = false,
                        classificationSource = ClassificationSource.BUILTIN.name,
                        dedupFingerprint = row.orderId,
                        mergedSources = importTag
                    )
                )
                inserted++
                continue
            }

            // 4. 正常支出 / 收入 -> 走本地规则记忆 + 内置词典（不烧批量 AI Token）
            val classification = classifier.classify(
                parsed = parsed,
                categories = categories,
                rules = rules,
                aiSettings = AiSettings(enabled = false)
            )
            val initStatus = if (row.statusText.contains("已全额退款")) {
                TransactionStatus.FULLY_REFUNDED.name
            } else {
                TransactionStatus.NORMAL.name
            }
            val initRefunded = if (initStatus == TransactionStatus.FULLY_REFUNDED.name) row.amountCents else 0L

            storage.insertTransaction(
                TransactionEntity(
                    type = row.type.name,
                    status = initStatus,
                    amountCents = row.amountCents,
                    refundedCents = initRefunded,
                    categoryId = classification.categoryId,
                    creditCardId = matchedCard?.id,
                    paymentChannel = channelName,
                    paymentMethodDetail = row.paymentMethod.ifBlank { matchedCard?.displayLabel.orEmpty() },
                    sourceApp = channelName,
                    merchant = row.merchant,
                    itemSummary = row.itemSummary,
                    note = row.note,
                    timestampMillis = row.timestampMillis,
                    needsReview = classification.needsReview,
                    aiConfidence = classification.confidence,
                    classificationSource = classification.source.name,
                    dedupFingerprint = row.orderId,
                    mergedSources = importTag
                )
            )
            inserted++
        }

        return CsvImportSummary(
            source = source,
            totalParsed = rawRows.size,
            insertedCount = inserted,
            mergedCount = merged,
            refundMatchedCount = refundMatched,
            skippedDuplicateCount = skippedDup,
            skippedClosedCount = skippedClosed
        )
    }
}
