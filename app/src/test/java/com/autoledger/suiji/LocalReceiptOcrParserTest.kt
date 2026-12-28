package com.autoledger.suiji

import com.autoledger.suiji.data.model.TransactionType
import com.autoledger.suiji.domain.LocalReceiptOcrParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class LocalReceiptOcrParserTest {

    private val refDate = LocalDate.of(2026, 12, 26)

    @Test
    fun parseChatGptPlusUsdReceiptWithEnglishDate() {
        val ocr = """
            Receipt from OpenAI
            ChatGPT Plus Subscription
            Date paid Dec 19, 2026
            Amount paid $20.00
            Payment method Mastercard ···· 4821
        """.trimIndent()

        val list = LocalReceiptOcrParser.parseReceipts(ocr, refDate)
        assertEquals(1, list.size)
        val item = list.first()
        assertEquals(TransactionType.EXPENSE, item.type)
        assertEquals("OpenAI", item.merchant)
        assertEquals("ChatGPT Plus 订阅", item.itemSummary)
        assertEquals(LocalDate.of(2026, 12, 19), item.transactionDate)
        assertEquals("4821", item.cardLast4)
        assertEquals(14500L, item.amountCents) // $20 * 7.25 = ¥145.00
        assertTrue(item.note.contains("USD 20.00"))
    }

    @Test
    fun parseGoogleAiUltraSubscriptionScreenshot() {
        val ocr = """
            Google Play
            Google AI Ultra (Monthly)
            Dec 24, 2026
            Total US$99.99
        """.trimIndent()

        val list = LocalReceiptOcrParser.parseReceipts(ocr, refDate)
        assertEquals(1, list.size)
        val item = list.first()
        assertEquals("Google", item.merchant)
        assertEquals("Google AI Ultra 订阅", item.itemSummary)
        assertEquals(LocalDate.of(2026, 12, 24), item.transactionDate)
        assertTrue(item.amountCents in 72400L..72600L)
        assertTrue(item.note.contains("USD 99.99"))
    }

    @Test
    fun dualCurrencyCreditCardReceiptPrefersActualCnyAmount() {
        val ocr = """
            交易详情
            商户名称：GOOGLE *Google One
            交易时间：2026-12-24 14:32:10
            原始金额：USD 99.99
            入账金额：¥728.40
            支付方式：招商银行信用卡(尾号5678)
        """.trimIndent()

        val list = LocalReceiptOcrParser.parseReceipts(ocr, refDate)
        assertEquals(1, list.size)
        val item = list.first()
        assertEquals(72840L, item.amountCents)
        assertEquals(LocalDate.of(2026, 12, 24), item.transactionDate)
        assertEquals("5678", item.cardLast4)
        assertTrue(item.note.contains("USD 99.99"))
    }

    @Test
    fun parseMultiRowBankCardStatementScreenshot() {
        val ocr = """
            信用卡账单明细 尾号1234
            12月24日
            GOOGLE AI ULTRA -¥724.50
            瑞幸咖啡 -¥23.80
            12月19日
            OPENAI CHATGPT PLUS -¥145.20
        """.trimIndent()

        val list = LocalReceiptOcrParser.parseReceipts(ocr, refDate)
        assertEquals(3, list.size)

        assertEquals("Google", list[0].merchant)
        assertEquals(72450L, list[0].amountCents)
        assertEquals(LocalDate.of(2026, 12, 24), list[0].transactionDate)
        assertEquals("1234", list[0].cardLast4)

        assertEquals("瑞幸咖啡", list[1].merchant)
        assertEquals(2380L, list[1].amountCents)
        assertEquals(LocalDate.of(2026, 12, 24), list[1].transactionDate)

        assertEquals("OpenAI", list[2].merchant)
        assertEquals(14520L, list[2].amountCents)
        assertEquals(LocalDate.of(2026, 12, 19), list[2].transactionDate)
    }

    @Test
    fun parseDomesticPaymentSuccessScreenshotAsSingleItem() {
        val ocr = """
            支付成功
            山姆会员商店
            实付款 ¥107.60
            支付时间 2026-12-24 19:14:22
            订单编号 2026122400019922
        """.trimIndent()

        val list = LocalReceiptOcrParser.parseReceipts(ocr, refDate)
        assertEquals(1, list.size)
        val item = list.first()
        assertNotNull(item)
        assertEquals(10760L, item.amountCents)
        assertEquals(LocalDate.of(2026, 12, 24), item.transactionDate)
    }

    @Test
    fun parseJdWalletBillDetailScreenshotIgnoringStatusBarAndPromo() {
        val ocr = """
            17:01 65.2 KB/s 5G 5G 73
            账单详情
            京东平台商户
            -197.77
            交易成功
            支付方式 农业银行信用卡 (1234) >
            创建时间 2026-12-28 16:59:07
            总订单编号 3726438012340001
            商户单号 14083512612281659060210233000
            服务详情 共1笔订单
            意尔康爸爸鞋冬季加绒保暖男士棉鞋户... >
            共1件 | 正在出库 | 订单编号：3726438012340001
            体验福有余 领¥10补贴 >
            其他服务
            账单分类 鞋服箱包
            收支统计 了解本月收支情况 >
        """.trimIndent()

        val list = LocalReceiptOcrParser.parseReceipts(ocr, LocalDate.of(2026, 12, 28))
        assertEquals(1, list.size)
        val item = list.first()
        assertEquals(TransactionType.EXPENSE, item.type)
        assertEquals(19777L, item.amountCents)
        assertEquals("京东", item.merchant)
        assertEquals("意尔康爸爸鞋冬季加绒保暖男士棉鞋户...", item.itemSummary)
        assertEquals("1234", item.cardLast4)
        assertEquals("农业银行信用卡(1234)", item.paymentMethodDetail)
        assertEquals(LocalDate.of(2026, 12, 28), item.transactionDate)
        assertEquals(java.time.LocalTime.of(16, 59, 7), item.transactionTime)
        assertEquals("鞋服箱包", item.categoryHint)
    }

    @Test
    fun ignoreStatusBarClockAndSpeedAsMerchantFallback() {
        val ocr = """
            23:49 13.8
            账单详情
            山姆会员商店
            -134.05
            交易时间 2026-12-19 18:50:49
            支付方式 农业银行储蓄卡 (4321)
        """.trimIndent()

        val list = LocalReceiptOcrParser.parseReceipts(ocr, LocalDate.of(2026, 12, 28))
        assertEquals(1, list.size)
        val item = list.first()
        assertEquals("山姆会员商店", item.merchant)
        assertEquals("4321", item.cardLast4)
        assertEquals("农业银行储蓄卡(4321)", item.paymentMethodDetail)
        assertEquals(java.time.LocalTime.of(18, 50, 49), item.transactionTime)
    }
}
