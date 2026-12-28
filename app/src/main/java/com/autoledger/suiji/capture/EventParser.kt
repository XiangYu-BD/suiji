package com.autoledger.suiji.capture

import com.autoledger.suiji.data.model.CaptureChannel
import com.autoledger.suiji.data.model.ParsedEvent
import com.autoledger.suiji.data.model.RawCaptureEvent
import com.autoledger.suiji.data.model.TransactionType
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.math.roundToLong

object EventParser {

    const val PKG_WECHAT = "com.tencent.mm"
    const val PKG_ALIPAY = "com.eg.android.AlipayGphone"
    const val PKG_JD = "com.jingdong.app.mall"
    const val PKG_JD_FINANCE = "com.jd.jrapp"
    const val PKG_TAOBAO = "com.taobao.taobao"
    const val PKG_MEITUAN = "com.sankuai.meituan"
    const val PKG_MEITUAN_WAIMAI = "com.sankuai.meituan.takeoutnew"
    const val PKG_PDD = "com.xunmeng.pinduoduo"
    const val PKG_SAMS = "cn.samsclub.app"
    const val PKG_DOUYIN = "com.ss.android.ugc.aweme"
    const val PKG_UNIONPAY = "com.unionpay"

    private val smsPackages = setOf(
        "com.android.mms",
        "com.google.android.apps.messaging",
        "com.miui.mms"
    )

    private val bankPackages = mapOf(
        "cmb.pb" to "招商银行",
        "com.cmbchina.ccd.pluto.cmbActivity" to "招商银行",
        "com.icbc" to "工商银行",
        "com.icbc.elife" to "工商银行",
        "com.chinamworld.main" to "建设银行",
        "com.chinamworld.bocmbci" to "中国银行",
        "com.android.bankabc" to "农业银行",
        "com.bankcomm.Bankcomm" to "交通银行",
        "com.bankcomm.maidanba" to "交通银行",
        "com.cgbchina.xpt" to "广发银行",
        "com.ecitic.bank.mobile" to "中信银行",
        "com.pingan.paces.ccms" to "平安银行",
        "com.pingan.lifeinsurance" to "平安银行",
        "com.cib.cibmb" to "兴业银行",
        "com.spdbccc.app" to "浦发银行",
        "com.cebbank.mobile.cemb" to "光大银行",
        "cn.com.cmbc.newmbank" to "民生银行"
    )

    private val bankAliasMap = listOf(
        "招商" to "招商银行", "招行" to "招商银行", "掌上生活" to "招商银行",
        "工商" to "工商银行", "工行" to "工商银行",
        "建设" to "建设银行", "建行" to "建设银行",
        "农业" to "农业银行", "农行" to "农业银行",
        "中国银行" to "中国银行", "中行" to "中国银行",
        "交通" to "交通银行", "交行" to "交通银行", "买单吧" to "交通银行",
        "广发" to "广发银行",
        "中信" to "中信银行",
        "平安" to "平安银行",
        "兴业" to "兴业银行",
        "浦发" to "浦发银行",
        "民生" to "民生银行",
        "光大" to "光大银行",
        "华夏" to "华夏银行",
        "邮储" to "邮储银行", "邮政" to "邮储银行",
        "宁波银行" to "宁波银行",
        "北京银行" to "北京银行",
        "上海银行" to "上海银行"
    )

    private val hardNoiseKeywords = listOf(
        "验证码", "校验码", "动态码", "登录确认", "密码重置",
        "已发货", "已签收", "派送中", "快递", "物流", "包裹",
        "优惠券即将过期", "领券", "立减金即将", "签到", "抽奖",
        "待支付", "待付款", "去付款", "立即支付", "立即付款", "确认付款", "确认交易",
        "使用密码", "输入密码", "输入支付密码", "指纹支付", "刷脸支付", "开通免密",
        "本期账单已出", "账单日提醒", "最后还款日提醒", "最低还款", "分期推荐", "额度提升", "临时额度"
    )

    private val promoPaymentPhraseRegex = Regex("""(?:支付成功|付款成功|下单成功)[得领可后享送返]""")

    private val accessibilityBrowseOrHistoryKeywords = listOf(
        "再买一单", "删除订单", "申请开票", "闲鱼转卖", "申请售后", "查看物流",
        "跳往搜索页", "我的订单", "全部订单", "待收货", "待评价", "追加评价",
        "加入购物车", "立即购买", "店铺推荐", "猜你喜欢",
        "历史账单", "全部账单", "按月查看",
        "松开刷新", "搜索框", "扫一扫", "生活频道",
        "按住 说话", "按住说话", "切换到按住说话", "更多功能按钮"
    )

    private val billDetailRejectKeywords = listOf(
        "跳往搜索页", "我的订单", "全部订单", "待收货", "待评价", "追加评价",
        "加入购物车", "立即购买", "店铺推荐", "猜你喜欢",
        "历史账单", "全部账单", "按月查看",
        "按住 说话", "按住说话", "切换到按住说话", "更多功能按钮"
    )

    private val dateInTextRegex = Regex("""(20\d{2})[.\-/年](\d{1,2})[.\-/月](\d{1,2})""")
    private val dateTimeInTextRegex = Regex("""(20\d{2})[.\-/年](\d{1,2})[.\-/月](\d{1,2})[日\sT]+(\d{1,2}):(\d{2})(?::(\d{2}))?""")
    private val signedDecimalAmountRegex = Regex("""(?<![\dA-Za-z])([+-])\s*[¥￥]?\s*(\d{1,7}(?:,\d{3})*\.\d{2})(?!\d)""")
    private val currencyPriceRegex = Regex("""[¥￥]\s*\d{1,7}(?:,\d{3})*(?:\.\d{1,2})?""")

    private val refundKeywords = listOf(
        "退款成功", "退款到账", "已退款", "退回", "退款通知", "退款金额", "冲正", "撤销消费", "退货退款", "原路退回"
    )

    private val repaymentKeywords = listOf(
        "信用卡还款", "还款成功", "还款入账", "自动还款", "花呗还款", "白条还款", "还信用卡", "已还清", "账单还款"
    )

    private val transferKeywords = listOf(
        "零钱提现", "提现到账", "余额宝转入", "余额宝转出", "零钱通转入", "零钱通转出", "转入零钱通", "转出到银行卡"
    )

    private val expenseSignalKeywords = listOf(
        "支付成功", "付款成功", "交易成功", "消费", "支出", "实付", "已支付", "扣款", "付款金额",
        "微信支付凭证", "收款方", "账单支出", "成功向", "已付款", "下单成功"
    )

    private val incomeSignalKeywords = listOf(
        "收款到账", "收款成功", "收入", "工资", "奖金", "转入人民币", "向你转账", "收到了你的红包"
    )

    private val amountPatterns = listOf(
        Regex("""(?:实付|实付款|合计|支付金额|付款金额|消费金额|退款金额|还款金额|金额|支出|消费|退款|还款|扣款|RMB|CNY|人民币)[：:\s]*[¥￥]?\s*(\d{1,7}(?:,\d{3})*(?:\.\d{1,2})?)\s*元?""", RegexOption.IGNORE_CASE),
        Regex("""[¥￥]\s*(\d{1,7}(?:,\d{3})*(?:\.\d{1,2})?)"""),
        Regex("""(\d{1,7}(?:,\d{3})*(?:\.\d{1,2}))\s*元"""),
        Regex("""(?:人民币|RMB|CNY)\s*(\d{1,7}(?:,\d{3})*(?:\.\d{1,2})?)""", RegexOption.IGNORE_CASE)
    )

    private val cardLast4Patterns = listOf(
        Regex("""尾号(?:为|是)?\s*[*＊]?\s*(\d{4})"""),
        Regex("""(?:信用卡|储蓄卡|借记卡|银行卡|银行|卡)[^0-9\n]{0,8}[(（*＊]\s*(\d{4})\s*[)）]?"""),
        Regex("""[(（]\s*(\d{4})\s*[)）]\s*(?:信用卡|储蓄卡|借记卡|消费|支出|退款|还款|交易)"""),
        Regex("""[（(]\s*(\d{4})\s*[）)]""")
    )

    fun parse(event: RawCaptureEvent): ParsedEvent? {
        val combined = "${event.title}\n${event.content}".trim()
        if (combined.isBlank()) return null

        // 针对无障碍页面的防误触硬闸门：
        // 例外：微信 / 支付宝 / 京东 / 京东金融单笔「账单详情」页走专用「防重补漏」通道（带精确消费时间、限近 90 天、查重后已记静默补全、漏记弹胶囊手动确认）
        if (event.channel == CaptureChannel.ACCESSIBILITY) {
            val isBillDetailPkg = event.packageName in setOf(PKG_ALIPAY, PKG_WECHAT, PKG_JD, PKG_JD_FINANCE)
            val isBillDetailText = combined.contains("账单详情") ||
                (event.packageName in setOf(PKG_JD, PKG_JD_FINANCE) && combined.contains("交易详情"))
            if (isBillDetailPkg && isBillDetailText) {
                if (billDetailRejectKeywords.any { combined.contains(it) }) return null
                return parseBillDetailBackfill(event, combined)
            }
            if (accessibilityBrowseOrHistoryKeywords.any { combined.contains(it) }) {
                return null
            }
            if (combined.contains("账单详情")) {
                return null
            }
            if (containsHistoricalDate(combined, event.timestampMillis)) {
                return null
            }
            val isCommercePkg = event.packageName in setOf(
                PKG_JD, PKG_JD_FINANCE, PKG_TAOBAO, PKG_MEITUAN, PKG_MEITUAN_WAIMAI, PKG_PDD, PKG_SAMS, PKG_DOUYIN
            )
            if (isCommercePkg) {
                val distinctPrices = currencyPriceRegex.findAll(combined).map { it.value.replace(" ", "") }.toSet()
                if (distinctPrices.size >= 3) {
                    return null
                }
            }
        }

        // 强过滤明显噪音（验证码、待支付页、快递物流、账单催还提醒等）
        if (hardNoiseKeywords.any { combined.contains(it) }) {
            // 特例：银行动账通知有时末尾附带“分期推荐”广告词，如果前文明确有消费/退款金额则不误杀
            val hasStrongTxnSignal = combined.contains("消费") || combined.contains("支出") ||
                combined.contains("退款") || combined.contains("支付成功") || combined.contains("付款成功")
            val isPureNonFinal = combined.contains("验证码") || combined.contains("校验码") ||
                combined.contains("待支付") || combined.contains("待付款") ||
                combined.contains("确认付款") || combined.contains("立即支付") ||
                combined.contains("立即付款") || combined.contains("确认交易") ||
                combined.contains("使用密码") || combined.contains("输入密码") ||
                combined.contains("刷脸支付") || combined.contains("本期账单已出")
            if (isPureNonFinal || !hasStrongTxnSignal) {
                return null
            }
        }

        return when {
            event.packageName == PKG_WECHAT -> parseWeChat(event, combined)
            event.packageName == PKG_ALIPAY -> parseAlipay(event, combined)
            event.packageName in setOf(PKG_JD, PKG_JD_FINANCE, PKG_TAOBAO, PKG_MEITUAN, PKG_MEITUAN_WAIMAI, PKG_PDD, PKG_SAMS, PKG_DOUYIN) ->
                parseCommerceApp(event, combined)
            event.packageName == PKG_UNIONPAY || bankPackages.containsKey(event.packageName) ->
                parseBankOrUnionPay(event, combined)
            event.packageName in smsPackages ->
                parseBankSmsNotification(event, combined)
            else -> null
        }
    }

    private fun parseWeChat(event: RawCaptureEvent, combined: String): ParsedEvent? {
        // 1. 优先识别微信内的【银行信用卡公众号推送】
        val bankFromTitle = detectBankName(event.title)
        val bankFromAll = bankFromTitle ?: detectBankName(combined)
        val looksLikeBankOfficialAccount =
            (bankFromTitle != null || event.title.contains("信用卡") || event.title.contains("银行")) &&
                (combined.contains("尾号") || combined.contains("信用卡") || combined.contains("消费") ||
                    combined.contains("退款") || combined.contains("还款") || combined.contains("支出"))

        if (looksLikeBankOfficialAccount) {
            return buildBankStyleEvent(
                combined = combined,
                title = event.title,
                bankName = bankFromAll ?: "银行公众号",
                paymentChannel = "银行公众号",
                sourceApp = event.title.ifBlank { bankFromAll ?: "微信银行公众号" },
                channel = event.channel
            )
        }

        // 2. 微信支付通知 / 微信支付成功无障碍页
        val isWeChatPayRelated = event.title.contains("微信支付") ||
            combined.contains("微信支付") ||
            combined.contains("支付成功") ||
            combined.contains("付款成功") ||
            combined.contains("已支付") ||
            combined.contains("退款") ||
            combined.contains("微信转账") ||
            combined.contains("信用卡还款") ||
            combined.contains("零钱提现")

        if (!isWeChatPayRelated) return null

        val type = detectTransactionType(combined) ?: return null
        val amountCents = extractAmountCents(combined) ?: return null
        val last4 = extractCardLast4(combined)
        val paymentMethod = buildPaymentMethod(combined, bankFromAll, last4)

        val merchant = extractLabeledField(
            combined,
            listOf("收款方", "商户全称", "商户", "商家", "向", "退款商户", "交易商户")
        ).ifBlank { extractWeChatMerchantFallback(combined) }

        val itemSummary = extractLabeledField(
            combined,
            listOf("商品", "商品名称", "商品说明", "消费说明", "交易说明", "备注")
        ).ifBlank {
            if (type == TransactionType.REFUND) "微信支付退款" else ""
        }

        val isPersonalTransfer = combined.contains("转账") &&
            !combined.contains("商户") &&
            itemSummary.isBlank()

        return ParsedEvent(
            type = type,
            amountCents = amountCents,
            paymentChannel = "微信支付",
            sourceApp = "微信",
            merchant = cleanEntityText(merchant),
            itemSummary = cleanEntityText(itemSummary),
            paymentMethodDetail = paymentMethod,
            bankHint = bankFromAll,
            cardLast4 = last4,
            isOrderDetailSource = false,
            isBankNoticeSource = false,
            isLowInfoPersonalTransfer = isPersonalTransfer || (merchant.isBlank() && itemSummary.isBlank()),
            dedupKey = "${event.packageName}:${event.channel.name}:$type:$amountCents"
        )
    }

    private fun parseAlipay(event: RawCaptureEvent, combined: String): ParsedEvent? {
        val cleanedSignalText = promoPaymentPhraseRegex.replace(combined, "")
        val isAlipayFinancial = if (event.channel == CaptureChannel.ACCESSIBILITY) {
            cleanedSignalText.contains("支付成功") ||
                cleanedSignalText.contains("付款成功") ||
                cleanedSignalText.contains("退款成功") ||
                cleanedSignalText.contains("还款成功")
        } else {
            cleanedSignalText.contains("支付成功") ||
                cleanedSignalText.contains("付款成功") ||
                cleanedSignalText.contains("支出") ||
                cleanedSignalText.contains("付款") ||
                cleanedSignalText.contains("消费") ||
                cleanedSignalText.contains("退款") ||
                cleanedSignalText.contains("还款") ||
                cleanedSignalText.contains("转入") ||
                cleanedSignalText.contains("转出") ||
                cleanedSignalText.contains("收款") ||
                cleanedSignalText.contains("余额宝")
        }

        if (!isAlipayFinancial) return null

        val type = detectTransactionType(combined) ?: return null
        val amountCents = extractAmountCents(combined) ?: return null
        val bank = detectBankName(combined)
        val last4 = extractCardLast4(combined)
        val paymentMethod = buildPaymentMethod(combined, bank, last4)

        val merchant = extractLabeledField(
            combined,
            listOf("收款方", "商户", "商家", "交易对象", "付款给", "向")
        ).ifBlank { extractAlipayMerchantFallback(combined) }

        val itemSummary = extractLabeledField(
            combined,
            listOf("商品说明", "商品", "订单信息", "购物-", "消费-")
        )

        return ParsedEvent(
            type = type,
            amountCents = amountCents,
            paymentChannel = "支付宝",
            sourceApp = "支付宝",
            merchant = cleanEntityText(merchant),
            itemSummary = cleanEntityText(itemSummary),
            paymentMethodDetail = paymentMethod,
            bankHint = bank,
            cardLast4 = last4,
            isOrderDetailSource = false,
            isBankNoticeSource = false,
            isLowInfoPersonalTransfer = merchant.isBlank() && itemSummary.isBlank(),
            dedupKey = "${event.packageName}:${event.channel.name}:$type:$amountCents"
        )
    }

    /**
     * 微信 / 支付宝单笔「账单详情」页专用解析（用于防重补漏 & 补全准确银行卡/商品信息）：
     * 1. 必须包含精确到分钟的交易时间，且限定在最近 90 天内（避免翻几年前旧账误触发）；
     * 2. 自动抽取真实消费时间戳，供入库与 ±12 小时同金额防重比对；
     * 3. 绝不处理多条交易列表页。
     */
    private fun parseBillDetailBackfill(event: RawCaptureEvent, combined: String): ParsedEvent? {
        if (combined.contains("待付款") || combined.contains("待支付") || combined.contains("交易关闭")) return null
        val dtMatch = dateTimeInTextRegex.find(combined) ?: return null
        val y = dtMatch.groupValues[1].toIntOrNull() ?: return null
        val mo = dtMatch.groupValues[2].toIntOrNull() ?: return null
        val d = dtMatch.groupValues[3].toIntOrNull() ?: return null
        val hh = dtMatch.groupValues[4].toIntOrNull() ?: return null
        val mm = dtMatch.groupValues[5].toIntOrNull() ?: return null
        val ss = dtMatch.groupValues[6].toIntOrNull() ?: 0
        val zone = ZoneId.systemDefault()
        val billDateTime = runCatching { LocalDateTime.of(y, mo, d, hh, mm, ss) }.getOrNull() ?: return null
        val billDate = billDateTime.toLocalDate()
        val nowDate = Instant.ofEpochMilli(event.timestampMillis).atZone(zone).toLocalDate()
        if (billDate.isBefore(nowDate.minusDays(90)) || billDate.isAfter(nowDate.plusDays(1))) {
            return null
        }
        val billTsMillis = billDateTime.atZone(zone).toInstant().toEpochMilli()

        // 优先抓账单详情顶部显著的带符号金额（如 -13.90 / +100.00），否则走通用金额提取
        val signedMatch = signedDecimalAmountRegex.find(combined)
        val (amountCents, signHint) = if (signedMatch != null) {
            val sign = signedMatch.groupValues[1]
            val num = signedMatch.groupValues[2].replace(",", "").toDoubleOrNull()
            val cents = num?.let { (it * 100.0).roundToLong() }
            if (cents != null && cents in 1L..500_000_000L) cents to sign else return null
        } else {
            val cents = extractAmountCents(combined) ?: return null
            cents to ""
        }

        val type = when {
            repaymentKeywords.any { combined.contains(it) } -> TransactionType.REPAYMENT
            transferKeywords.any { combined.contains(it) } -> TransactionType.TRANSFER
            refundKeywords.any { combined.contains(it) } -> TransactionType.REFUND
            signHint == "+" -> TransactionType.INCOME
            signHint == "-" -> TransactionType.EXPENSE
            else -> detectTransactionType(combined) ?: TransactionType.EXPENSE
        }

        val bank = detectBankName(combined)
        val last4 = extractCardLast4(combined)
        val paymentMethod = buildPaymentMethod(combined, bank, last4)

        val (channelName, appLabel) = when (event.packageName) {
            PKG_ALIPAY -> "支付宝" to "支付宝"
            PKG_WECHAT -> "微信支付" to "微信"
            PKG_JD -> "京东支付" to "京东"
            PKG_JD_FINANCE -> "京东金融" to "京东金融"
            else -> event.appName to event.appName
        }
        val isJd = event.packageName in setOf(PKG_JD, PKG_JD_FINANCE)

        val rawMerchant = extractLabeledField(
            combined,
            listOf("商户全称", "商户名称", "收款方", "对方账户", "交易对方", "商户", "商家", "交易对象")
        ).ifBlank {
            extractBillDetailTopTitle(combined)
        }
        val merchant = if (isJd && (rawMerchant.isBlank() || rawMerchant == "京东平台商户" || rawMerchant == "京东商城")) {
            "京东"
        } else {
            rawMerchant
        }

        val jdServiceItem = if (isJd) extractJdServiceDetailItem(combined) else ""
        val itemSummary = extractLabeledField(
            combined,
            listOf("商品说明", "商品名称", "商品", "交易说明", "备注")
        ).ifBlank {
            jdServiceItem
        }.ifBlank { merchant }

        return ParsedEvent(
            type = type,
            amountCents = amountCents,
            paymentChannel = channelName,
            sourceApp = appLabel,
            merchant = cleanEntityText(merchant).ifBlank { appLabel },
            itemSummary = cleanEntityText(itemSummary),
            paymentMethodDetail = paymentMethod,
            bankHint = bank,
            cardLast4 = last4,
            isOrderDetailSource = itemSummary.isNotBlank() && itemSummary != merchant,
            isBankNoticeSource = !bank.isNullOrBlank() && !last4.isNullOrBlank(),
            isLowInfoPersonalTransfer = false,
            dedupKey = "${event.packageName}:BILL_DETAIL:$type:$amountCents:$billDate",
            eventTimestampMillis = billTsMillis,
            isBillDetailBackfill = true
        )
    }

    private fun extractJdServiceDetailItem(combined: String): String {
        val lines = combined.lines().map { it.trim() }.filter { it.isNotBlank() }
        val anchorIdx = lines.indexOfFirst { it == "服务详情" || it.startsWith("服务详情") || Regex("""^共\d+笔订单$""").matches(it) }
        if (anchorIdx < 0) return ""
        val skipPrefixes = listOf(
            "服务详情", "共", "正在出库", "已发货", "已签收", "已完成", "订单编号", "总订单编号",
            "商户单号", "体验福有余", "领", "其他服务", "账单分类", "收支统计", "查看常见问题",
            "对此账单有疑问", "调研问卷"
        )
        for (i in (anchorIdx + 1) until minOf(lines.size, anchorIdx + 7)) {
            val line = lines[i]
            if (line == "其他服务" || line.startsWith("体验福有余") || line.startsWith("账单分类")) break
            if (line.length < 3) continue
            if (skipPrefixes.any { line.startsWith(it) }) continue
            if (line.contains("订单编号") || line.contains("京豆")) continue
            if (Regex("""^[\d\s\-:+¥￥.,]+$""").matches(line)) continue
            return line.removeSuffix(">").trim()
        }
        return ""
    }

    private fun extractBillDetailTopTitle(combined: String): String {
        val skip = setOf(
            "账单详情", "交易详情", "返回", "关闭", "更多", "交易成功", "支付成功",
            "当前状态", "已完成", "付款方式", "支付方式", "创建时间", "支付时间",
            "商品说明", "订单号", "总订单编号", "商户单号", "服务详情", "其他服务",
            "账单分类", "收支统计", "查看常见问题", "对此账单有疑问"
        )
        return combined.lines()
            .map { it.trim() }
            .firstOrNull { line ->
                line.length in 2..28 &&
                    line !in skip &&
                    !line.startsWith("-") &&
                    !line.startsWith("+") &&
                    !line.contains("¥") &&
                    !line.contains("￥") &&
                    !dateInTextRegex.containsMatchIn(line) &&
                    !Regex("""^\d+(?:\.\d+)?$""").matches(line)
            }.orEmpty()
    }

    private fun parseCommerceApp(event: RawCaptureEvent, combined: String): ParsedEvent? {
        val platformName = when (event.packageName) {
            PKG_JD -> "京东"
            PKG_JD_FINANCE -> "京东金融"
            PKG_TAOBAO -> "淘宝"
            PKG_MEITUAN, PKG_MEITUAN_WAIMAI -> "美团"
            PKG_PDD -> "拼多多"
            PKG_SAMS -> "山姆"
            PKG_DOUYIN -> "抖音"
            else -> event.appName
        }

        // 电商/本地生活 APP：
        // 无障碍页面只捕捉明确的「支付成功 / 付款成功 / 下单成功 / 退款成功」（先剔除「支付成功得绿色能量」等促销标语）
        val cleanedSignalText = promoPaymentPhraseRegex.replace(combined, "")
        val isConfirmedPayment = if (event.channel == CaptureChannel.ACCESSIBILITY) {
            cleanedSignalText.contains("支付成功") ||
                cleanedSignalText.contains("付款成功") ||
                cleanedSignalText.contains("下单成功")
        } else {
            cleanedSignalText.contains("支付成功") ||
                cleanedSignalText.contains("付款成功") ||
                cleanedSignalText.contains("下单成功") ||
                cleanedSignalText.contains("已支付") ||
                cleanedSignalText.contains("交易成功")
        }
        val isRefund = refundKeywords.any { combined.contains(it) }

        if (!isConfirmedPayment && !isRefund) return null

        val type = if (isRefund) TransactionType.REFUND else TransactionType.EXPENSE
        val amountCents = extractAmountCents(combined) ?: return null
        val bank = detectBankName(combined)
        val last4 = extractCardLast4(combined)

        val merchant = extractLabeledField(
            combined,
            listOf("店铺", "商家", "门店", "商户")
        ).ifBlank { platformName }

        val itemSummary = extractLabeledField(
            combined,
            listOf("商品", "商品名称", "订单商品", "已购", "购买")
        ).ifBlank { extractCommerceItemFallback(combined, platformName) }

        return ParsedEvent(
            type = type,
            amountCents = amountCents,
            paymentChannel = platformName,
            sourceApp = platformName,
            merchant = cleanEntityText(merchant),
            itemSummary = cleanEntityText(itemSummary),
            paymentMethodDetail = buildPaymentMethod(combined, bank, last4),
            bankHint = bank,
            cardLast4 = last4,
            isOrderDetailSource = true,
            isBankNoticeSource = false,
            isLowInfoPersonalTransfer = false,
            dedupKey = "${event.packageName}:${event.channel.name}:$type:$amountCents"
        )
    }

    private fun parseBankOrUnionPay(event: RawCaptureEvent, combined: String): ParsedEvent? {
        val bankName = bankPackages[event.packageName]
            ?: detectBankName(combined)
            ?: if (event.packageName == PKG_UNIONPAY) "云闪付" else event.appName

        return buildBankStyleEvent(
            combined = combined,
            title = event.title,
            bankName = bankName,
            paymentChannel = if (event.packageName == PKG_UNIONPAY) "云闪付" else "银行通知",
            sourceApp = bankName,
            channel = event.channel
        )
    }

    private fun parseBankSmsNotification(event: RawCaptureEvent, combined: String): ParsedEvent? {
        val bankName = detectBankName(combined) ?: return null
        // 必须是动账类短信，不能是营销短信
        val hasAction = combined.contains("消费") || combined.contains("支出") ||
            combined.contains("退款") || combined.contains("退回") ||
            combined.contains("还款") || combined.contains("入账")
        if (!hasAction) return null

        return buildBankStyleEvent(
            combined = combined,
            title = event.title,
            bankName = bankName,
            paymentChannel = "银行短信",
            sourceApp = bankName,
            channel = event.channel
        )
    }

    private fun buildBankStyleEvent(
        combined: String,
        title: String,
        bankName: String,
        paymentChannel: String,
        sourceApp: String,
        channel: CaptureChannel
    ): ParsedEvent? {
        val type = detectTransactionType(combined) ?: return null
        val amountCents = extractAmountCents(combined) ?: return null
        val last4 = extractCardLast4(combined)
        val paymentMethod = buildPaymentMethod(combined, bankName, last4)

        val merchant = extractLabeledField(
            combined,
            listOf("交易商户", "商户", "收款方", "摘要", "消费商户", "交易地点")
        ).ifBlank { extractBankMerchantFallback(combined) }

        return ParsedEvent(
            type = type,
            amountCents = amountCents,
            paymentChannel = paymentChannel,
            sourceApp = sourceApp.ifBlank { title.ifBlank { bankName } },
            merchant = cleanEntityText(merchant),
            itemSummary = "",
            paymentMethodDetail = paymentMethod,
            bankHint = bankName,
            cardLast4 = last4,
            isOrderDetailSource = false,
            isBankNoticeSource = true,
            isLowInfoPersonalTransfer = merchant.isBlank(),
            dedupKey = "$paymentChannel:${channel.name}:$type:$amountCents:${last4.orEmpty()}"
        )
    }

    fun detectTransactionType(text: String): TransactionType? {
        if (repaymentKeywords.any { text.contains(it) }) return TransactionType.REPAYMENT
        if (transferKeywords.any { text.contains(it) }) return TransactionType.TRANSFER
        if (refundKeywords.any { text.contains(it) }) return TransactionType.REFUND
        if (expenseSignalKeywords.any { text.contains(it) }) return TransactionType.EXPENSE
        if (incomeSignalKeywords.any { text.contains(it) }) return TransactionType.INCOME
        // 兜底：若出现“转账给”或“付款”
        if (text.contains("转账给") || text.contains("向") && text.contains("付款")) {
            return TransactionType.EXPENSE
        }
        return null
    }

    fun extractAmountCents(text: String): Long? {
        for (regex in amountPatterns) {
            val match = regex.find(text) ?: continue
            val raw = match.groupValues[1].replace(",", "")
            val value = raw.toDoubleOrNull() ?: continue
            if (value > 0.0 && value < 10_000_000.0) {
                return (value * 100.0).roundToLong()
            }
        }
        return null
    }

    fun extractCardLast4(text: String): String? {
        for (regex in cardLast4Patterns) {
            val match = regex.find(text) ?: continue
            val candidate = match.groupValues[1]
            // 排除常见年份（如 2025/2026）
            if (candidate.length == 4 && !candidate.startsWith("202") && !candidate.startsWith("203")) {
                return candidate
            }
        }
        return null
    }

    fun detectBankName(text: String): String? {
        for ((alias, canonical) in bankAliasMap) {
            if (text.contains(alias)) return canonical
        }
        return null
    }

    private fun buildPaymentMethod(text: String, bank: String?, last4: String?): String {
        val cardType = when {
            text.contains("信用卡") || text.contains("贷记卡") -> "信用卡"
            text.contains("储蓄卡") || text.contains("借记卡") -> "储蓄卡"
            text.contains("花呗") -> return "花呗"
            text.contains("白条") -> return "京东白条"
            text.contains("零钱通") -> return "零钱通"
            text.contains("余额宝") -> return "余额宝"
            text.contains("零钱") && bank == null -> return "微信零钱"
            else -> if (bank != null) "信用卡" else ""
        }
        return buildString {
            if (!bank.isNullOrBlank()) append(bank)
            if (cardType.isNotBlank()) append(cardType)
            if (!last4.isNullOrBlank()) append("($last4)")
        }
    }

    private fun extractLabeledField(text: String, labels: List<String>): String {
        val lines = text.split("\n", "｜", "|", "；", ";")
        for (line in lines) {
            val trimmed = line.trim()
            for (label in labels) {
                val pattern = Regex("""$label[：:\s]+([^\n|｜；;]{2,48})""")
                val m = pattern.find(trimmed)
                if (m != null) {
                    val value = m.groupValues[1].trim()
                    if (value.isNotBlank() && !value.startsWith("¥") && !value.startsWith("￥")) {
                        return value
                    }
                }
            }
        }
        return ""
    }

    private fun extractWeChatMerchantFallback(text: String): String {
        val m1 = Regex("""向\s*([^\s，,。！!]{2,24}?)\s*(?:付款|支付|转账)""").find(text)
        if (m1 != null) return m1.groupValues[1]
        val m2 = Regex("""在\s*([^\s，,。！!]{2,24}?)\s*(?:消费|支付)""").find(text)
        if (m2 != null) return m2.groupValues[1]
        return ""
    }

    private fun extractAlipayMerchantFallback(text: String): String {
        val m1 = Regex("""(?:向|在)\s*([^\s，,。！!]{2,28}?)\s*(?:付款|支付|消费)""").find(text)
        if (m1 != null) return m1.groupValues[1]
        val m2 = Regex("""购物-([^\s，,。|｜]{2,32})""").find(text)
        if (m2 != null) return m2.groupValues[1]

        // 兼容支付宝新版「支付成功」无标签页（如：支付成功￥200.00 / 杭州城市通交通卡有限公司 / ￥200.00）
        val lines = text.lines().map { it.trim() }.filter { it.isNotBlank() }
        val successIdx = lines.indexOfFirst { it.contains("支付成功") || it.contains("付款成功") }
        if (successIdx >= 0) {
            val skipWords = listOf(
                "支付成功", "付款成功", "付款方式", "支付方式", "支付金额", "完成", "回首页",
                "查看详情", "信用卡", "储蓄卡", "借记卡", "花呗", "余额宝", "支付宝", "红包",
                "优惠", "立减", "积分", "能量", "券", "推荐"
            )
            for (i in (successIdx + 1) until minOf(lines.size, successIdx + 5)) {
                val line = lines[i]
                if (line.length in 2..32 &&
                    !line.contains("¥") &&
                    !line.contains("￥") &&
                    !Regex("""^[+\-\d.,\s元]+$""").matches(line) &&
                    skipWords.none { line.contains(it) }
                ) {
                    return line
                }
            }
        }
        return ""
    }

    private fun extractBankMerchantFallback(text: String): String {
        val patterns = listOf(
            Regex("""(?:在|于)\s*([^\s，,。！!]{2,28}?)\s*(?:消费|支出|交易)"""),
            Regex("""(?:消费|支出)\s*(?:人民币|RMB|CNY)?\s*[¥￥]?\d+(?:\.\d{1,2})?元?[，,\s]*([^\s，,。！!]{2,28})""")
        )
        for (p in patterns) {
            val m = p.find(text) ?: continue
            val candidate = m.groupValues[1]
            if (!candidate.contains("余额") && !candidate.contains("可用") && !candidate.contains("回复")) {
                return candidate
            }
        }
        return ""
    }

    private fun containsHistoricalDate(text: String, eventTimestampMillis: Long): Boolean {
        val eventDate = Instant.ofEpochMilli(eventTimestampMillis)
            .atZone(ZoneId.systemDefault())
            .toLocalDate()
        for (match in dateInTextRegex.findAll(text)) {
            val y = match.groupValues[1].toIntOrNull() ?: continue
            val m = match.groupValues[2].toIntOrNull() ?: continue
            val d = match.groupValues[3].toIntOrNull() ?: continue
            val parsedDate = runCatching { LocalDate.of(y, m, d) }.getOrNull() ?: continue
            // 若页面上出现早于当天超过 1 天的历史日期（如 2017.06.09 或上周旧订单），直接判定为翻看历史订单/账单
            if (parsedDate.isBefore(eventDate.minusDays(1))) {
                return true
            }
        }
        return false
    }

    private fun extractCommerceItemFallback(text: String, platform: String): String {
        val navAndPromoNoise = listOf(
            "跳往搜索页", "搜索", "全部", "更多", "筛选", "我的订单", "查看订单", "回首页",
            "返回", "完成", "实付", "支付成功", "付款成功", "下单成功",
            "优惠", "金券", "礼券", "代金券", "满减", "神券", "专享", "补贴", "红包",
            "抽抽乐", "抽奖", "抽中", "恭喜你", "奖励", "奖品", "试用领取", "立即使用",
            "立即领取", "立即抢", "京豆", "省钱卡", "能量", "预计", "送达", "点击",
            "可前往", "活动规则", "晒单有礼", "超级补贴", "新年购物季", "自营"
        )
        val promoRegex = Regex("""(?:满\s*\d+(?:\.\d+)?\s*减\s*\d+|^\d+(?:\.\d+)?元.*券|到手\s*\d|^\d+件$)""")
        val lines = text.split("\n")
            .map { it.trim() }
            .filter { line ->
                line.length in 4..44 &&
                    navAndPromoNoise.none { line.contains(it) } &&
                    !promoRegex.containsMatchIn(line) &&
                    !line.contains("¥") &&
                    !line.contains("￥") &&
                    !line.equals(platform, ignoreCase = true)
            }
        return lines.firstOrNull().orEmpty()
    }

    private fun cleanEntityText(input: String): String {
        return input
            .replace(Regex("""^(?:支付宝-|财付通-|微信支付-|美团-|京东-)"""), "")
            .replace(Regex("""[。！!]+$"""), "")
            .trim()
            .take(48)
    }
}
