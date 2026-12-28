package com.autoledger.suiji.domain

import com.autoledger.suiji.data.model.TransactionType
import com.autoledger.suiji.data.model.parseYuanToCents
import java.time.LocalDate
import java.time.LocalTime
import java.time.Year
import java.util.Locale
import kotlin.math.roundToLong

data class ParsedOcrReceipt(
    val type: TransactionType,
    val amountCents: Long,
    val merchant: String,
    val itemSummary: String,
    val cardLast4: String?,
    val transactionDate: LocalDate?,
    val note: String,
    val paymentMethodDetail: String = "",
    val transactionTime: LocalTime? = null,
    val categoryHint: String? = null
)

/**
 * 纯本地账单 / 订阅收据 / 银行卡明细截图解析器（100% 离线，无需任何云端 AI API Key）。
 * 支持：
 * 1. 单笔支付/订阅截图（微信/支付宝/Apple/Google Play/OpenAI/银行通知等），支持人民币与 USD/HKD/EUR/GBP 外币自动识别；
 * 2. 银行 App 多笔账单流水截图，自动拆出多条候选记录供一键批量勾选入账；
 * 3. 中英文交易日期自动提取（2026-12-19 / 12月19日 / Dec 19, 2026 / 12/19）。
 */
object LocalReceiptOcrParser {

    // 外币参考汇率（当截图中无人民币实付金额时用于自动预填，用户可在核对框微调为银行实际入账金额）
    private val fxRateToCny = mapOf(
        "USD" to 7.25,
        "EUR" to 7.80,
        "GBP" to 9.20,
        "HKD" to 0.93,
        "JPY" to 0.048
    )

    private val cnyAmountRegex = Regex(
        """(?i)([+-]?)\s*(?:[¥￥]|RMB|CNY)\s*([+-]?\d{1,3}(?:,\d{3})*(?:\.\d{1,2})?|\d+(?:\.\d{1,2})?)"""
    )
    private val labeledAmountRegex = Regex(
        """(?i)(?:实付(?:款|金额)?|应付金额|支付金额|付款金额|交易金额|消费金额|扣款金额|入账金额|总计|合计|金额|Total|Amount(?:\s+paid)?|Charged)\s*[:：]?\s*(?:[¥￥]|RMB|CNY|US\$|USD|\$|HK\$|€|£)?\s*([+-]?\d{1,3}(?:,\d{3})*(?:\.\d{1,2})?|\d+(?:\.\d{1,2})?)"""
    )
    private val fxAmountRegex = Regex(
        """(?i)(US\$|USD|\$|HK\$|HKD|EUR|€|GBP|£|JPY)\s*([+-]?\d{1,3}(?:,\d{3})*(?:\.\d{1,2})?|\d+(?:\.\d{1,2})?)|([+-]?\d{1,3}(?:,\d{3})*(?:\.\d{1,2})?|\d+(?:\.\d{1,2})?)\s*(USD|HKD|EUR|GBP|美元|美金|刀)"""
    )
    private val signedLineAmountRegex = Regex(
        """(?<![\dA-Za-z])([+-])\s*(?:[¥￥]|RMB|CNY)?\s*(\d{1,3}(?:,\d{3})*\.\d{2}|\d+\.\d{2})(?!\d)"""
    )
    private val prominentSignedAmountRegex = Regex(
        """^\s*([+-])\s*(?:[¥￥]|RMB|CNY)?\s*(\d{1,3}(?:,\d{3})*\.\d{2}|\d+\.\d{2})\s*$"""
    )
    private val plainDecimalAmountRegex = Regex(
        """(?<![\d.:/-])(\d{1,3}(?:,\d{3})*\.\d{2}|\d+\.\d{2})(?![\d.:/-])"""
    )

    private val ymdRegex = Regex("""(20\d{2})\s*[-/.年]\s*(\d{1,2})\s*[-/.月]\s*(\d{1,2})\s*日?""")
    private val mdCnRegex = Regex("""(?<!\d)(\d{1,2})\s*月\s*(\d{1,2})\s*日""")
    private val mdSlashRegex = Regex("""(?<![\d.])(\d{1,2})[-/](\d{1,2})(?!\d)""")
    private val engMonthFirstRegex = Regex(
        """(?i)\b(Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Sept|Oct|Nov|Dec)[a-z]*\.?\s+(\d{1,2})(?:st|nd|rd|th)?(?:,?\s*(20\d{2}))?\b"""
    )
    private val engDayFirstRegex = Regex(
        """(?i)\b(\d{1,2})\s+(Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Sept|Oct|Nov|Dec)[a-z]*\.?(?:,?\s*(20\d{2}))?\b"""
    )

    private val timeInTextRegex = Regex("""(?<!\d)([01]?\d|2[0-3]):([0-5]\d)(?::([0-5]\d))?(?!\d)""")

    private val cardLast4Regex = Regex(
        """(?:尾号|卡号|\*{2,4}|信用卡\s*[（(]?\s*|储蓄卡\s*[（(]?\s*|借记卡\s*[（(]?\s*|银行\s*[（(]\s*|ending\s+in\s+|····\s*|••\s*)(\d{4})(?!\d)"""
    )

    private val knownSubscriptionHints: List<Pair<Regex, Pair<String, String>>> = listOf(
        Regex("(?i)chatgpt\\s*plus|openai") to ("OpenAI" to "ChatGPT Plus 订阅"),
        Regex("(?i)google\\s*ai\\s*ultra|ai\\s*ultra") to ("Google" to "Google AI Ultra 订阅"),
        Regex("(?i)google\\s*ai\\s*pro|gemini\\s*advanced") to ("Google" to "Google AI Pro 订阅"),
        Regex("(?i)google\\s*one") to ("Google One" to "Google One 会员订阅"),
        Regex("(?i)claude\\s*(?:pro|max)?|anthropic") to ("Anthropic" to "Claude 订阅"),
        Regex("(?i)cursor\\s*(?:pro)?") to ("Cursor" to "Cursor 会员订阅"),
        Regex("(?i)github\\s*copilot") to ("GitHub" to "GitHub Copilot 订阅"),
        Regex("(?i)midjourney") to ("Midjourney" to "Midjourney 订阅"),
        Regex("(?i)apple\\s*(?:icloud|one|music)|icloud\\+") to ("Apple" to "Apple 订阅服务")
    )

    private val noiseLinePatterns = listOf(
        "余额", "可用额度", "信用额度", "本期应还", "最低还款", "账单日", "还款日",
        "总支出", "总收入", "本月支出", "本月消费", "累计", "合计", "账单明细", "交易明细",
        "账单详情", "交易详情", "订单详情", "服务详情", "其他服务", "账单分类", "收支统计",
        "了解本月收支情况", "查看常见问题", "对此账单有疑问", "体验福有余", "调研问卷",
        "总订单编号", "正在出库", "已发货", "已签收", "京豆", "共1笔订单",
        "筛选", "全部", "已出账单", "未出账单", "分期", "立即还款", "返回", "完成", "查看详情",
        "服务费", "手续费", "订单编号", "交易单号", "商户单号", "当前状态", "交易状态",
        "支付方式", "付款方式", "支付时间", "创建时间", "交易时间",
        "5g", "4g", "wifi", "kb/s", "mb/s", "中国移动", "中国联通", "中国电信"
    )

    private val statusBarLineRegex = Regex("""(?i)^\s*\d{1,2}:\d{2}\b.*(?:\d+(?:\.\d+)?\s*(?:kb/s|mb/s|b/s)?|5g|4g|wifi|\d{2,3}\s*$)|^\s*\d+(?:\.\d+)?\s*(?:kb/s|mb/s|b/s)\b""")

    fun parseReceipts(rawText: String, referenceDate: LocalDate = LocalDate.now()): List<ParsedOcrReceipt> {
        val lines = rawText
            .lines()
            .map { it.trim().replace(Regex("\\s+"), " ") }
            .filter { it.isNotBlank() && !isStatusBarNoiseLine(it) }
        if (lines.isEmpty()) return emptyList()

        // 先尝试识别「银行/支付多笔账单流水列表」截图
        val multiRows = tryParseBankStatementList(lines, referenceDate)
        if (multiRows.size >= 2) {
            return multiRows
        }

        // 否则按单笔小票 / 订阅收据 / 交易详情页解析
        val single = parseSingleReceipt(lines, rawText, referenceDate)
        return listOfNotNull(single)
    }

    private fun tryParseBankStatementList(
        lines: List<String>,
        referenceDate: LocalDate
    ): List<ParsedOcrReceipt> {
        val fullText = lines.joinToString("\n")
        val looksLikeSingleReceipt =
            fullText.contains("支付成功") ||
                fullText.contains("付款成功") ||
                fullText.contains("交易详情") ||
                fullText.contains("账单详情") ||
                fullText.contains("消费详情") ||
                fullText.contains("原始金额") ||
                fullText.contains("入账金额") ||
                fullText.contains("商户全称") ||
                fullText.contains("商户名称") ||
                fullText.contains("订单编号") ||
                fullText.contains("交易单号") ||
                fullText.contains("收据") ||
                fullText.contains("Receipt", ignoreCase = true) ||
                fullText.contains("Invoice", ignoreCase = true)
        if (looksLikeSingleReceipt) return emptyList()

        val globalCardLast4 = extractCardLast4(fullText)
        val results = mutableListOf<ParsedOcrReceipt>()
        var currentSectionDate: LocalDate? = null

        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            val lineDate = extractDate(line, referenceDate)
            // 纯日期分组标题行（如 "12月19日"、"2026-12-19"）
            if (lineDate != null && !containsMoneyLike(line) && line.length <= 22) {
                currentSectionDate = lineDate
                i++
                continue
            }

            // 尝试从当前行找金额（带 +/- 或币种）
            val money = extractLineMoneyForList(line)
            if (money != null && !isSummaryNoiseLine(line)) {
                val (type, amountCents, fxNote) = money
                val prevLine = lines.getOrNull(i - 1)?.takeIf { !containsMoneyLike(it) && !isSummaryNoiseLine(it) && !isPureTimeOrStatus(it) }
                val nextLine = lines.getOrNull(i + 1)?.takeIf { !containsMoneyLike(it) && !isSummaryNoiseLine(it) }

                val nextLineDate = lines.getOrNull(i + 1)?.let { nl ->
                    // 若已有顶部日期分组，仅当下一行是“带具体时刻的子行”(如 12-24 14:30)才作为本行日期，避免错拿下一组日期标题
                    if (currentSectionDate == null || Regex("""\d{1,2}:\d{2}""").containsMatchIn(nl)) {
                        extractDate(nl, referenceDate)
                    } else null
                }
                val rowDate = lineDate
                    ?: nextLineDate
                    ?: currentSectionDate
                    ?: lines.getOrNull(i - 1)?.let { extractDate(it, referenceDate) }

                val cleanedMerchantFromCurrent = stripAmountAndDate(line)
                val merchant = when {
                    cleanedMerchantFromCurrent.length >= 2 && !isPureTimeOrStatus(cleanedMerchantFromCurrent) -> cleanedMerchantFromCurrent
                    !prevLine.isNullOrBlank() && extractDate(prevLine, referenceDate) == null -> stripDateOnly(prevLine)
                    !nextLine.isNullOrBlank() && extractDate(nextLine, referenceDate) == null -> stripDateOnly(nextLine)
                    else -> "银行账单消费"
                }.take(32)

                val subHint = matchSubscriptionHint("$merchant ${prevLine.orEmpty()} ${nextLine.orEmpty()}")
                val finalMerchant = subHint?.first ?: merchant
                val finalItem = subHint?.second ?: merchant
                val cardLast4 = extractCardLast4("$line ${nextLine.orEmpty()}") ?: globalCardLast4

                if (amountCents in 1L..500_000_000L) {
                    results.add(
                        ParsedOcrReceipt(
                            type = type,
                            amountCents = amountCents,
                            merchant = finalMerchant,
                            itemSummary = finalItem,
                            cardLast4 = cardLast4,
                            transactionDate = rowDate,
                            note = fxNote
                        )
                    )
                }
            }
            i++
        }

        // 去重（避免 OCR 重复行导致重复记录）
        return results.distinctBy { "${it.transactionDate}_${it.amountCents}_${it.merchant}" }
    }

    private fun parseSingleReceipt(
        lines: List<String>,
        rawText: String,
        referenceDate: LocalDate
    ): ParsedOcrReceipt? {
        val type = when {
            rawText.contains("退款") || rawText.contains("已退回") || rawText.contains("Refund", ignoreCase = true) ->
                TransactionType.REFUND
            rawText.contains("还款成功") || rawText.contains("信用卡还款") ->
                TransactionType.REPAYMENT
            rawText.contains("收款") || rawText.contains("工资") || rawText.contains("转入") ->
                TransactionType.INCOME
            else -> TransactionType.EXPENSE
        }

        val amountResult = extractPrimaryAmount(lines, rawText) ?: return null
        val (amountCents, fxNote) = amountResult
        val txDate = extractBestDate(lines, referenceDate)
        val txTime = extractBestTime(lines)
        val cardLast4 = extractCardLast4(rawText)
        val paymentMethod = extractLabeledField(
            lines,
            listOf("支付方式", "付款方式", "扣款方式", "Payment Method", "Payment")
        )?.replace(Regex("""\s*[>›》]+$"""), "")
            ?.replace(Regex("""\s+([（(])"""), "$1")
            ?.trim()
            .orEmpty()
        val categoryHint = extractLabeledField(
            lines,
            listOf("账单分类", "交易分类", "消费分类")
        )?.replace(Regex("""\s*[>›》]+$"""), "")?.trim()

        val subHint = matchSubscriptionHint(rawText)
        val extractedMerchant = extractLabeledField(
            lines,
            listOf("商户全称", "商户名称", "收款方", "交易对方", "对方账户", "商家", "商户", "Merchant", "From")
        )
        val extractedItem = extractLabeledField(
            lines,
            listOf("商品", "商品名称", "商品说明", "订单商品", "订阅项目", "套餐", "Plan", "Item", "Description")
        )
        val serviceDetailItem = extractServiceDetailItem(lines)

        val fallbackMerchant = findFallbackMerchant(lines)
        val rawMerchant = (subHint?.first ?: extractedMerchant ?: fallbackMerchant ?: "截图账单").trim()
        val merchant = when {
            rawMerchant == "京东平台商户" || rawMerchant == "京东商城" -> "京东"
            else -> rawMerchant
        }.take(36)
        val itemSummary = (subHint?.second ?: extractedItem ?: serviceDetailItem ?: merchant)
            .replace(Regex("""\s*[>›》]+$"""), "")
            .trim()
            .take(44)

        return ParsedOcrReceipt(
            type = type,
            amountCents = amountCents,
            merchant = merchant,
            itemSummary = itemSummary,
            cardLast4 = cardLast4,
            transactionDate = txDate,
            note = fxNote,
            paymentMethodDetail = paymentMethod,
            transactionTime = txTime,
            categoryHint = categoryHint
        )
    }

    private fun extractPrimaryAmount(lines: List<String>, rawText: String): Pair<Long, String>? {
        val cnyCandidates = mutableListOf<Long>()
        val fxCandidates = mutableListOf<Triple<String, Double, Long>>()

        // 1. 优先找带「实付/支付金额/Total」标签的行
        for (line in lines) {
            if (isSummaryNoiseLine(line) && !line.contains("实付") && !line.contains("Total", ignoreCase = true)) continue
            val m = labeledAmountRegex.find(line)
            if (m != null) {
                val rawNum = m.groupValues[1].replace(",", "").removePrefix("+").removePrefix("-")
                val fxOnLine = findFxAmount(line)
                if (fxOnLine != null && !line.contains("¥") && !line.contains("￥") && !line.contains("RMB", ignoreCase = true) && !line.contains("CNY", ignoreCase = true)) {
                    fxCandidates.add(fxOnLine)
                } else {
                    parseYuanToCents(rawNum)?.takeIf { it > 0L }?.let { cnyCandidates.add(it) }
                }
            }
        }

        // 1.5 优先识别账单详情顶部的独立醒目带符号主金额（如 "-197.77" / "+100.00"），防止底部「领¥10券」等促销标语抢占
        for (line in lines) {
            if (isSummaryNoiseLine(line)) continue
            val m = prominentSignedAmountRegex.find(line)
            if (m != null) {
                val cents = parseYuanToCents(m.groupValues[2].replace(",", ""))
                if (cents != null && cents in 1L..50_000_000L) {
                    val fxNote = lines.firstNotNullOfOrNull { findFxAmount(it) }?.let { (cur, orig, _) ->
                        "原币种 $cur ${formatPlainDecimal(orig)}"
                    }.orEmpty()
                    return cents to fxNote
                }
            }
        }

        // 2. 扫描全文本中的人民币符号金额与外币符号金额（跳过促销领券行）
        val promoAmountHints = listOf("领", "券", "补贴", "红包", "立减", "满", "优惠", "京豆", "返现")
        for (line in lines) {
            if (isSummaryNoiseLine(line)) continue
            val isPromoLine = promoAmountHints.any { line.contains(it) } &&
                !line.contains("实付") && !line.contains("合计") && !line.contains("支付")
            if (isPromoLine) continue
            cnyAmountRegex.findAll(line).forEach { m ->
                val num = m.groupValues[2].replace(",", "").removePrefix("+").removePrefix("-")
                parseYuanToCents(num)?.takeIf { it > 0L }?.let { cnyCandidates.add(it) }
            }
            findFxAmount(line)?.let { fxCandidates.add(it) }
        }

        // 3. 如果人民币和外币同时出现（如信用卡账单同时列出 USD 99.99 与 人民币入账 ¥724.50），优先取人民币，备注保留原外币
        if (cnyCandidates.isNotEmpty()) {
            val bestCny = cnyCandidates.first()
            val fxNote = fxCandidates.firstOrNull()?.let { (cur, orig, _) ->
                "原币种 $cur ${formatPlainDecimal(orig)}"
            }.orEmpty()
            return bestCny to fxNote
        }

        // 4. 纯外币订阅收据（如 ChatGPT Plus $20.00 / Google AI Ultra $99.99 / $199.99）
        if (fxCandidates.isNotEmpty()) {
            // 优先选最大合理金额或首个标价（排除 $0.00 税费）
            val picked = fxCandidates.firstOrNull { it.second > 0.0 } ?: fxCandidates.first()
            val (currency, origAmount, cnyCents) = picked
            val note = "原币种 $currency ${formatPlainDecimal(origAmount)}（按参考汇率折算，可按银行实付微调）"
            return cnyCents to note
        }

        // 5. 兜底：带正负号的两位小数（如 -199.00）
        for (line in lines) {
            if (isSummaryNoiseLine(line)) continue
            val m = signedLineAmountRegex.find(line)
            if (m != null) {
                val cents = parseYuanToCents(m.groupValues[2].replace(",", ""))
                if (cents != null && cents > 0L) return cents to ""
            }
        }

        // 6. 最后兜底：孤立两位小数
        for (line in lines) {
            if (isSummaryNoiseLine(line) || extractDate(line, LocalDate.now()) != null) continue
            val m = plainDecimalAmountRegex.find(line)
            if (m != null) {
                val cents = parseYuanToCents(m.groupValues[1].replace(",", ""))
                if (cents != null && cents in 1L..50_000_000L) return cents to ""
            }
        }

        return null
    }

    private fun extractLineMoneyForList(line: String): Triple<TransactionType, Long, String>? {
        val cnyMatch = cnyAmountRegex.find(line)
        val fxMatch = findFxAmount(line)
        val signedMatch = signedLineAmountRegex.find(line)

        val isRefundOrIncome = line.contains("+") || line.contains("退款") || line.contains("退回") || line.contains("入账")
        val type = when {
            line.contains("退款") || line.contains("退回") -> TransactionType.REFUND
            line.contains("还款") -> TransactionType.REPAYMENT
            isRefundOrIncome && !line.contains("-") -> TransactionType.INCOME
            else -> TransactionType.EXPENSE
        }

        if (cnyMatch != null) {
            val prefixSign = cnyMatch.groupValues[1]
            val raw = cnyMatch.groupValues[2].replace(",", "")
            val isPos = prefixSign == "+" || raw.startsWith("+")
            val isNeg = prefixSign == "-" || raw.startsWith("-")
            val cents = parseYuanToCents(raw.removePrefix("+").removePrefix("-")) ?: return null
            val fxNote = fxMatch?.let { "原币种 ${it.first} ${formatPlainDecimal(it.second)}" }.orEmpty()
            val finalType = when {
                isNeg -> if (type == TransactionType.REFUND) TransactionType.REFUND else TransactionType.EXPENSE
                isPos && type == TransactionType.EXPENSE -> TransactionType.INCOME
                else -> type
            }
            return Triple(finalType, cents, fxNote)
        }
        if (signedMatch != null) {
            val sign = signedMatch.groupValues[1]
            val cents = parseYuanToCents(signedMatch.groupValues[2].replace(",", "")) ?: return null
            val finalType = if (sign == "+" && type == TransactionType.EXPENSE) TransactionType.INCOME else type
            return Triple(finalType, cents, "")
        }
        if (fxMatch != null) {
            val (cur, orig, cnyCents) = fxMatch
            return Triple(type, cnyCents, "原币种 $cur ${formatPlainDecimal(orig)}（参考折算）")
        }
        return null
    }

    private fun findFxAmount(line: String): Triple<String, Double, Long>? {
        val m = fxAmountRegex.find(line) ?: return null
        val (rawCur, rawNum) = if (m.groupValues[1].isNotBlank()) {
            m.groupValues[1] to m.groupValues[2]
        } else {
            m.groupValues[4] to m.groupValues[3]
        }
        val currency = normalizeCurrency(rawCur) ?: return null
        val origAmount = rawNum.replace(",", "").removePrefix("+").removePrefix("-").toDoubleOrNull()
            ?: return null
        if (origAmount <= 0.0) return null
        val rate = fxRateToCny[currency] ?: 7.25
        val cnyCents = (origAmount * rate * 100.0).roundToLong().coerceAtLeast(1L)
        return Triple(currency, origAmount, cnyCents)
    }

    private fun normalizeCurrency(raw: String): String? = when (raw.uppercase(Locale.ROOT).trim()) {
        "$", "US$", "USD", "美元", "美金", "刀" -> "USD"
        "€", "EUR" -> "EUR"
        "£", "GBP" -> "GBP"
        "HK$", "HKD" -> "HKD"
        "JPY" -> "JPY"
        else -> null
    }

    internal fun extractBestDate(lines: List<String>, referenceDate: LocalDate = LocalDate.now()): LocalDate? {
        // 优先找带「时间/日期/Date/Billed」标签的行
        for (line in lines) {
            if (line.contains("时间") || line.contains("日期") || line.contains("Date", ignoreCase = true) || line.contains("Billed", ignoreCase = true)) {
                extractDate(line, referenceDate)?.let { return it }
            }
        }
        for (line in lines) {
            extractDate(line, referenceDate)?.let { return it }
        }
        return null
    }

    internal fun extractDate(text: String, referenceDate: LocalDate = LocalDate.now()): LocalDate? {
        ymdRegex.find(text)?.let { m ->
            val y = m.groupValues[1].toIntOrNull()
            val mo = m.groupValues[2].toIntOrNull()
            val d = m.groupValues[3].toIntOrNull()
            safeDate(y, mo, d)?.let { return it }
        }
        mdCnRegex.find(text)?.let { m ->
            val mo = m.groupValues[1].toIntOrNull()
            val d = m.groupValues[2].toIntOrNull()
            inferYearDate(mo, d, referenceDate)?.let { return it }
        }
        engMonthFirstRegex.find(text)?.let { m ->
            val mo = parseEnglishMonth(m.groupValues[1])
            val d = m.groupValues[2].toIntOrNull()
            val y = m.groupValues[3].toIntOrNull()
            val parsed = if (y != null) safeDate(y, mo, d) else inferYearDate(mo, d, referenceDate)
            if (parsed != null) return parsed
        }
        engDayFirstRegex.find(text)?.let { m ->
            val d = m.groupValues[1].toIntOrNull()
            val mo = parseEnglishMonth(m.groupValues[2])
            val y = m.groupValues[3].toIntOrNull()
            val parsed = if (y != null) safeDate(y, mo, d) else inferYearDate(mo, d, referenceDate)
            if (parsed != null) return parsed
        }
        mdSlashRegex.find(text)?.let { m ->
            val mo = m.groupValues[1].toIntOrNull()
            val d = m.groupValues[2].toIntOrNull()
            if (mo != null && mo in 1..12 && d != null && d in 1..31) {
                inferYearDate(mo, d, referenceDate)?.let { return it }
            }
        }
        return null
    }

    private fun parseEnglishMonth(token: String): Int? = when (token.lowercase(Locale.ROOT).take(3)) {
        "jan" -> 1; "feb" -> 2; "mar" -> 3; "apr" -> 4
        "may" -> 5; "jun" -> 6; "jul" -> 7; "aug" -> 8
        "sep" -> 9; "oct" -> 10; "nov" -> 11; "dec" -> 12
        else -> null
    }

    private fun safeDate(year: Int?, month: Int?, day: Int?): LocalDate? {
        if (year == null || month == null || day == null) return null
        if (year !in 2015..2035 || month !in 1..12 || day !in 1..31) return null
        return runCatching { LocalDate.of(year, month, day) }.getOrNull()
    }

    private fun inferYearDate(month: Int?, day: Int?, referenceDate: LocalDate): LocalDate? {
        if (month == null || day == null || month !in 1..12 || day !in 1..31) return null
        val thisYear = safeDate(referenceDate.year, month, day) ?: return null
        return if (thisYear.isAfter(referenceDate.plusDays(7))) {
            safeDate(referenceDate.year - 1, month, day) ?: thisYear
        } else {
            thisYear
        }
    }

    private fun extractCardLast4(text: String): String? {
        val m = cardLast4Regex.find(text) ?: return null
        val digits = m.groupValues[1]
        // 排除年份误判
        if (digits.startsWith("20") && digits.toIntOrNull() in 2020..2035) return null
        return digits
    }

    private fun matchSubscriptionHint(text: String): Pair<String, String>? {
        return knownSubscriptionHints.firstOrNull { (regex, _) -> regex.containsMatchIn(text) }?.second
    }

    private fun extractLabeledField(lines: List<String>, labels: List<String>): String? {
        for (idx in lines.indices) {
            val line = lines[idx]
            for (label in labels) {
                // 标签后必须跟冒号、空白或行尾，防止「商户」误匹配「商户单号」
                val pattern = Regex("(?i)^$label(?:\\s*[:：]\\s*|\\s+|$)(.*)$")
                val m = pattern.find(line)
                if (m != null) {
                    val inlineVal = m.groupValues[1].trim()
                    if (inlineVal.length >= 2 && !containsMoneyLike(inlineVal)) return inlineVal
                    val next = lines.getOrNull(idx + 1)?.trim()
                    if (!next.isNullOrBlank() && next.length >= 2 && !containsMoneyLike(next) && !isSummaryNoiseLine(next)) {
                        return next
                    }
                }
            }
        }
        return null
    }

    internal fun extractBestTime(lines: List<String>): LocalTime? {
        // 优先从带时间标签且含日期的行里取精确交易时刻，绝不误抓顶部状态栏时钟
        for (line in lines) {
            if (isStatusBarNoiseLine(line)) continue
            if (line.contains("时间") || line.contains("Date", ignoreCase = true)) {
                parseTimeFromLine(line)?.let { return it }
            }
        }
        for (line in lines) {
            if (isStatusBarNoiseLine(line)) continue
            if (ymdRegex.containsMatchIn(line) || mdCnRegex.containsMatchIn(line)) {
                parseTimeFromLine(line)?.let { return it }
            }
        }
        return null
    }

    private fun parseTimeFromLine(line: String): LocalTime? {
        val m = timeInTextRegex.find(line) ?: return null
        val h = m.groupValues[1].toIntOrNull() ?: return null
        val min = m.groupValues[2].toIntOrNull() ?: return null
        val sec = m.groupValues[3].toIntOrNull() ?: 0
        return runCatching { LocalTime.of(h, min, sec) }.getOrNull()
    }

    private fun extractServiceDetailItem(lines: List<String>): String? {
        val anchorIdx = lines.indexOfFirst {
            it.startsWith("服务详情") || Regex("""^共\d+笔订单$""").matches(it)
        }
        if (anchorIdx < 0) return null
        for (i in (anchorIdx + 1) until minOf(lines.size, anchorIdx + 6)) {
            val line = lines[i].replace(Regex("""\s*[>›》]+$"""), "").trim()
            if (line.startsWith("其他服务") || line.startsWith("体验福有余") || line.startsWith("账单分类")) break
            if (line.length < 3) continue
            if (isSummaryNoiseLine(line) || isStatusBarNoiseLine(line) || containsMoneyLike(line)) continue
            if (Regex("""^共\d+(?:件|笔订单)""").containsMatchIn(line)) continue
            if (Regex("""^[\d\s\-:.,]+$""").matches(line)) continue
            return line
        }
        return null
    }

    private fun findFallbackMerchant(lines: List<String>): String? {
        return lines.firstOrNull { line ->
            val cleaned = line.replace(Regex("""\s*[>›》<‹·•]+$"""), "").trim()
            cleaned.length in 2..28 &&
                !isStatusBarNoiseLine(cleaned) &&
                !containsMoneyLike(cleaned) &&
                !isSummaryNoiseLine(cleaned) &&
                !isPureTimeOrStatus(cleaned) &&
                !Regex("""^[\d\s.,:+\-/%]+$""").matches(cleaned) &&
                extractDate(cleaned, LocalDate.now()) == null
        }
    }

    private fun isStatusBarNoiseLine(line: String): Boolean {
        val trimmed = line.trim()
        if (statusBarLineRegex.containsMatchIn(trimmed)) return true
        // 形如 "23:49 13.8"（手机状态栏时间 + 网速数值）
        if (Regex("""^\d{1,2}:\d{2}\s+\d+(?:\.\d+)?(?:\s*\S{0,6})?$""").matches(trimmed)) return true
        return false
    }

    private fun containsMoneyLike(line: String): Boolean {
        return cnyAmountRegex.containsMatchIn(line) ||
            fxAmountRegex.containsMatchIn(line) ||
            signedLineAmountRegex.containsMatchIn(line)
    }

    private fun isSummaryNoiseLine(line: String): Boolean {
        val low = line.lowercase(Locale.ROOT)
        return noiseLinePatterns.any { low.contains(it) }
    }

    private fun isPureTimeOrStatus(line: String): Boolean {
        val cleaned = line.trim()
        return Regex("""^\d{1,2}:\d{2}(?::\d{2})?$""").matches(cleaned) ||
            cleaned in setOf("支付成功", "交易成功", "已完成", "已入账", "消费", "支出", "付款成功", "退款成功", "Success", "Paid")
    }

    private fun stripAmountAndDate(line: String): String {
        return line
            .replace(cnyAmountRegex, " ")
            .replace(fxAmountRegex, " ")
            .replace(signedLineAmountRegex, " ")
            .replace(ymdRegex, " ")
            .replace(mdCnRegex, " ")
            .replace(mdSlashRegex, " ")
            .replace(Regex("""\d{1,2}:\d{2}(?::\d{2})?"""), " ")
            .replace(Regex("""[|·•]+"""), " ")
            .replace(Regex("""[+\-:：]+$"""), "")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun stripDateOnly(line: String): String {
        return line
            .replace(ymdRegex, " ")
            .replace(mdCnRegex, " ")
            .replace(mdSlashRegex, " ")
            .replace(Regex("""\d{1,2}:\d{2}(?::\d{2})?"""), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun formatPlainDecimal(value: Double): String {
        return String.format(Locale.US, "%.2f", value)
    }
}
