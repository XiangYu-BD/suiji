package com.autoledger.suiji

import com.autoledger.suiji.data.db.AppDatabase
import com.autoledger.suiji.data.db.CaptureLogEntity
import com.autoledger.suiji.data.db.CategoryEntity
import com.autoledger.suiji.data.db.CategoryRuleEntity
import com.autoledger.suiji.data.db.CreditCardEntity
import com.autoledger.suiji.data.db.TransactionEntity
import com.autoledger.suiji.data.model.AiSettings
import com.autoledger.suiji.data.model.TransactionStatus
import com.autoledger.suiji.data.model.TransactionType
import com.autoledger.suiji.domain.BillCsvImporter
import com.autoledger.suiji.domain.BillCsvParser
import com.autoledger.suiji.domain.CsvBillSource
import com.autoledger.suiji.domain.LedgerStorage
import com.autoledger.suiji.domain.LlmClassificationReply
import com.autoledger.suiji.domain.LlmClassifierClient
import com.autoledger.suiji.domain.SmartClassifier
import com.autoledger.suiji.domain.TransactionIngestionEngine
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.charset.Charset

private class CsvTestStorage : LedgerStorage {
    val categories = AppDatabase.defaultCategories().mapIndexed { i, c -> c.copy(id = i + 1L) }.toMutableList()
    val cards = mutableListOf(
        CreditCardEntity(id = 1L, bankName = "招商银行", cardName = "招行信用卡", last4 = "1234", billingDay = 10, repaymentDay = 28)
    )
    val rules = mutableListOf<CategoryRuleEntity>()
    val transactions = mutableListOf<TransactionEntity>()
    private var nextId = 1L

    override suspend fun getActiveCategories(): List<CategoryEntity> = categories
    override suspend fun getActiveCreditCards(): List<CreditCardEntity> = cards
    override suspend fun getCategoryRules(): List<CategoryRuleEntity> = rules
    override suspend fun incrementRuleHit(rule: CategoryRuleEntity) {}
    override suspend fun upsertRule(pattern: String, categoryId: Long, creditCardId: Long?) {}
    override suspend fun findRecentSameAmount(amountCents: Long, type: String, minTime: Long, maxTime: Long): List<TransactionEntity> =
        transactions.filter { it.amountCents == amountCents && it.type == type && it.timestampMillis in minTime..maxTime }

    override suspend fun findRefundCandidates(sinceMillis: Long, minRemainingCents: Long): List<TransactionEntity> =
        transactions.filter {
            it.type == TransactionType.EXPENSE.name &&
                it.status in setOf(TransactionStatus.NORMAL.name, TransactionStatus.PARTIALLY_REFUNDED.name) &&
                it.timestampMillis >= sinceMillis &&
                it.remainingRefundableCents >= minRemainingCents
        }

    override suspend fun getTransactionById(id: Long): TransactionEntity? = transactions.find { it.id == id }
    override suspend fun insertTransaction(entity: TransactionEntity): Long {
        val id = nextId++
        transactions.add(entity.copy(id = id))
        return id
    }

    override suspend fun updateTransaction(entity: TransactionEntity) {
        val i = transactions.indexOfFirst { it.id == entity.id }
        if (i >= 0) transactions[i] = entity
    }

    override suspend fun insertCaptureLog(log: CaptureLogEntity) {}
}

private class NoopLlm : LlmClassifierClient {
    override suspend fun classify(
        settings: AiSettings,
        categories: List<CategoryEntity>,
        merchant: String,
        itemSummary: String,
        sourceApp: String,
        paymentChannel: String,
        amountYuan: String
    ): LlmClassificationReply? = null

    override suspend fun testConnection(settings: AiSettings): Result<String> = Result.success("OK")
}

class BillCsvImporterTest {

    @Test
    fun parseAndImportWeChatCsvWithRefundAndDedup() = runTest {
        val wechatCsv = """
            微信支付账单明细
            微信昵称：[zero]
            ----------------------微信支付账单明细列表--------------------
            交易时间,交易类型,交易对方,商品,收/支,金额(元),支付方式,当前状态,交易单号,商户单号,备注
            2026-12-24 19:14:00,商户消费,山姆会员商店,"山姆采购,牛奶",支出,¥107.60,招商银行信用卡(1234),支付成功,WX001,M001,/
            2026-12-24 20:00:00,商户消费退款,山姆会员商店,退货退款,收入,¥107.60,招商银行信用卡(1234),已全额退款,WX002,M001,/
            2026-12-24 21:00:00,信用卡还款,招商银行信用卡,信用卡还款,/,¥5000.00,零钱,支付成功,WX003,M003,/
        """.trimIndent()

        val storage = CsvTestStorage()
        val classifier = SmartClassifier(NoopLlm())
        val engine = TransactionIngestionEngine(storage, classifier) { AiSettings(enabled = false) }
        val importer = BillCsvImporter(storage, engine, classifier)

        val summary1 = importer.importCsvText(wechatCsv)
        assertEquals(CsvBillSource.WECHAT, summary1.source)
        assertEquals(3, summary1.totalParsed)
        assertEquals(2, summary1.insertedCount) // 1 expense + 1 repayment
        assertEquals(1, summary1.refundMatchedCount)

        val samsExpense = storage.transactions.first { it.type == TransactionType.EXPENSE.name }
        assertEquals(TransactionStatus.FULLY_REFUNDED.name, samsExpense.status)
        assertEquals(0L, samsExpense.netExpenseCents)
        assertEquals(1L, samsExpense.creditCardId)

        val repayment = storage.transactions.first { it.type == TransactionType.REPAYMENT.name }
        assertEquals(TransactionStatus.EXCLUDED.name, repayment.status)
        assertEquals(0L, repayment.netExpenseCents)

        // 重复导入同一个 CSV 应全部跳过，绝不重复记账
        val summary2 = importer.importCsvText(wechatCsv)
        assertEquals(0, summary2.insertedCount)
        assertEquals(3, summary2.skippedDuplicateCount)
    }

    @Test
    fun decodeAlipayGbkBytesAndParse() {
        val alipayCsv = """
            ------------------------------------------------------------------------------------
            支付宝交易记录明细查询
            交易时间,交易分类,交易对方,对方账号,商品说明,收/支,金额,收/付款方式,交易状态,交易订单号,商家订单号,备注
            2026-12-20 18:02:00,数码电器,deepseek,api@deepseek.com,API余额充值,支出,3000.00,招商银行信用卡(1234),交易成功,ALI001,S001,
            2026-12-20 19:00:00,日用百货,淘宝卖家,tb@test,取消订单,支出,99.00,花呗,交易关闭,ALI002,S002,
        """.trimIndent()

        val gbkBytes = alipayCsv.toByteArray(Charset.forName("GB18030"))
        val decoded = BillCsvParser.decodeBytes(gbkBytes)
        val (source, rows) = BillCsvParser.parseCsv(decoded)

        assertEquals(CsvBillSource.ALIPAY, source)
        assertEquals(1, rows.size) // 交易关闭已过滤
        assertEquals(300000L, rows.first().amountCents)
        assertEquals("deepseek", rows.first().merchant)
        assertEquals("API余额充值", rows.first().itemSummary)
    }
}
