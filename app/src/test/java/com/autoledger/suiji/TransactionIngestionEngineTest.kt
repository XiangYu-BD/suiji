package com.autoledger.suiji

import com.autoledger.suiji.capture.EventParser
import com.autoledger.suiji.data.db.AppDatabase
import com.autoledger.suiji.data.db.CaptureLogEntity
import com.autoledger.suiji.data.db.CategoryEntity
import com.autoledger.suiji.data.db.CategoryRuleEntity
import com.autoledger.suiji.data.db.CreditCardEntity
import com.autoledger.suiji.data.db.TransactionEntity
import com.autoledger.suiji.data.model.AiSettings
import com.autoledger.suiji.data.model.CaptureChannel
import com.autoledger.suiji.data.model.CaptureOutcome
import com.autoledger.suiji.data.model.ClassificationSource
import com.autoledger.suiji.data.model.RawCaptureEvent
import com.autoledger.suiji.data.model.TransactionStatus
import com.autoledger.suiji.data.model.TransactionType
import com.autoledger.suiji.domain.LedgerStorage
import com.autoledger.suiji.domain.LlmClassificationReply
import com.autoledger.suiji.domain.LlmClassifierClient
import com.autoledger.suiji.domain.SmartClassifier
import com.autoledger.suiji.domain.TransactionIngestionEngine
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

private class InMemoryLedgerStorage : LedgerStorage {
    val categories = AppDatabase.defaultCategories().mapIndexed { idx, c -> c.copy(id = idx + 1L) }.toMutableList()
    val cards = mutableListOf(
        CreditCardEntity(id = 1L, bankName = "招商银行", cardName = "招行信用卡", last4 = "1234", billingDay = 10, repaymentDay = 28)
    )
    val rules = mutableListOf<CategoryRuleEntity>()
    val transactions = mutableListOf<TransactionEntity>()
    val logs = mutableListOf<CaptureLogEntity>()
    private var nextTxId = 1L
    private var nextRuleId = 1L
    private var nextCardId = 2L

    override suspend fun getActiveCategories(): List<CategoryEntity> = categories
    override suspend fun getActiveCreditCards(): List<CreditCardEntity> = cards
    override suspend fun insertCreditCard(card: CreditCardEntity): Long {
        val id = nextCardId++
        cards.add(card.copy(id = id))
        return id
    }
    override suspend fun getCategoryRules(): List<CategoryRuleEntity> = rules.toList()
    override suspend fun incrementRuleHit(rule: CategoryRuleEntity) {
        val i = rules.indexOfFirst { it.id == rule.id }
        if (i >= 0) rules[i] = rules[i].copy(hitCount = rules[i].hitCount + 1)
    }

    override suspend fun upsertRule(pattern: String, categoryId: Long, creditCardId: Long?) {
        val i = rules.indexOfFirst { it.pattern == pattern }
        if (i >= 0) {
            rules[i] = rules[i].copy(categoryId = categoryId, hitCount = rules[i].hitCount + 1)
        } else {
            rules.add(CategoryRuleEntity(id = nextRuleId++, pattern = pattern, categoryId = categoryId, creditCardId = creditCardId))
        }
    }

    override suspend fun findRecentSameAmount(amountCents: Long, type: String, minTime: Long, maxTime: Long): List<TransactionEntity> {
        return transactions.filter {
            it.amountCents == amountCents && it.type == type && it.timestampMillis in minTime..maxTime
        }.sortedByDescending { it.timestampMillis }
    }

    override suspend fun findRefundCandidates(sinceMillis: Long, minRemainingCents: Long): List<TransactionEntity> {
        return transactions.filter {
            it.type == TransactionType.EXPENSE.name &&
                it.status in setOf(TransactionStatus.NORMAL.name, TransactionStatus.PARTIALLY_REFUNDED.name) &&
                it.timestampMillis >= sinceMillis &&
                it.remainingRefundableCents >= minRemainingCents
        }.sortedByDescending { it.timestampMillis }
    }

    override suspend fun getTransactionById(id: Long): TransactionEntity? = transactions.find { it.id == id }
    override suspend fun insertTransaction(entity: TransactionEntity): Long {
        val id = nextTxId++
        transactions.add(entity.copy(id = id))
        return id
    }

    override suspend fun updateTransaction(entity: TransactionEntity) {
        val i = transactions.indexOfFirst { it.id == entity.id }
        if (i >= 0) transactions[i] = entity
    }

    override suspend fun insertCaptureLog(log: CaptureLogEntity) {
        logs.add(log)
    }
}

private class FakeLlmClient(private val reply: LlmClassificationReply? = null) : LlmClassifierClient {
    var calls = 0
    override suspend fun classify(
        settings: AiSettings,
        categories: List<CategoryEntity>,
        merchant: String,
        itemSummary: String,
        sourceApp: String,
        paymentChannel: String,
        amountYuan: String
    ): LlmClassificationReply? {
        calls++
        return reply
    }

    override suspend fun testConnection(settings: AiSettings): Result<String> = Result.success("OK")
}

class TransactionIngestionEngineTest {

    @Test
    fun crossSourceMergeJdAndBankWeChatNoticeIntoSingleTransaction() = runTest {
        val storage = InMemoryLedgerStorage()
        val llm = FakeLlmClient()
        val engine = TransactionIngestionEngine(storage, SmartClassifier(llm)) { AiSettings(enabled = false) }
        val baseTime = 1_760_000_000_000L

        // 1. 京东付款成功页抓到商品名
        val r1 = engine.ingest(
            RawCaptureEvent(
                channel = CaptureChannel.ACCESSIBILITY,
                packageName = EventParser.PKG_JD,
                appName = "京东",
                title = "支付成功",
                content = "支付成功\n商品：扫地机器人配件滤网\n实付：¥116.00",
                timestampMillis = baseTime
            )
        )
        assertEquals(CaptureOutcome.CREATED, r1.outcome)
        assertEquals(1, storage.transactions.size)

        // 2. 2秒后招行公众号推送到达，补全信用卡尾号1234并合并而非重复建账
        val r2 = engine.ingest(
            RawCaptureEvent(
                channel = CaptureChannel.NOTIFICATION,
                packageName = EventParser.PKG_WECHAT,
                appName = "微信",
                title = "招商银行信用卡",
                content = "您尾号1234的招商银行信用卡消费人民币116.00元，交易商户：京东商城。",
                timestampMillis = baseTime + 2_000L
            )
        )
        assertEquals(CaptureOutcome.MERGED, r2.outcome)
        assertEquals(1, storage.transactions.size)

        val merged = storage.transactions.first()
        assertEquals(1L, merged.creditCardId)
        assertEquals("扫地机器人配件滤网", merged.itemSummary)
        assertEquals(11600L, merged.netExpenseCents)
    }

    @Test
    fun fullAndPartialRefundAutomaticallyOffsetsOriginalExpense() = runTest {
        val storage = InMemoryLedgerStorage()
        val engine = TransactionIngestionEngine(storage, SmartClassifier(FakeLlmClient())) { AiSettings(enabled = false) }
        val t0 = 1_760_000_000_000L

        engine.ingest(
            RawCaptureEvent(
                channel = CaptureChannel.NOTIFICATION,
                packageName = EventParser.PKG_WECHAT,
                appName = "微信",
                title = "招商银行信用卡",
                content = "您尾号1234的招商银行信用卡消费人民币100.00元，交易商户：山姆会员商店。",
                timestampMillis = t0
            )
        )
        assertEquals(10000L, storage.transactions.first().netExpenseCents)

        // 部分退款 30 元
        val partial = engine.ingest(
            RawCaptureEvent(
                channel = CaptureChannel.NOTIFICATION,
                packageName = EventParser.PKG_WECHAT,
                appName = "微信",
                title = "微信支付",
                content = "微信支付退款通知\n退款金额：¥30.00\n退款商户：山姆会员商店\n退回招商银行信用卡(1234)",
                timestampMillis = t0 + 3600_000L
            )
        )
        assertEquals(CaptureOutcome.REFUND_MATCHED, partial.outcome)
        val afterPartial = storage.transactions.first()
        assertEquals(TransactionStatus.PARTIALLY_REFUNDED.name, afterPartial.status)
        assertEquals(7000L, afterPartial.netExpenseCents)

        // 再退剩余 70 元 -> 变更为全额退款，净支出为 0
        val rest = engine.ingest(
            RawCaptureEvent(
                channel = CaptureChannel.NOTIFICATION,
                packageName = EventParser.PKG_WECHAT,
                appName = "微信",
                title = "微信支付",
                content = "微信支付退款通知\n退款金额：¥70.00\n退款商户：山姆会员商店\n退回招商银行信用卡(1234)",
                timestampMillis = t0 + 7200_000L
            )
        )
        assertEquals(CaptureOutcome.REFUND_MATCHED, rest.outcome)
        val afterFull = storage.transactions.first()
        assertEquals(TransactionStatus.FULLY_REFUNDED.name, afterFull.status)
        assertEquals(0L, afterFull.netExpenseCents)
    }

    @Test
    fun learnedUserRuleSkipsLlmAndClassifiesImmediately() = runTest {
        val storage = InMemoryLedgerStorage()
        val llm = FakeLlmClient(LlmClassificationReply("餐饮美食", 0.9f))
        val engine = TransactionIngestionEngine(storage, SmartClassifier(llm)) {
            AiSettings(enabled = true, apiKey = "sk-test")
        }

        val apiIdx = storage.categories.indexOfFirst { it.name == "API充值" }
        // 通用默认报销为 0%；此处模拟用户自行把「API充值」设为 50% 默认公司报销
        assertEquals(0, storage.categories[apiIdx].defaultReimbursePercent)
        val apiCat = storage.categories[apiIdx].copy(defaultReimbursePercent = 50)
        storage.categories[apiIdx] = apiCat
        storage.upsertRule("deepseek", apiCat.id, null)

        val res = engine.ingest(
            RawCaptureEvent(
                channel = CaptureChannel.NOTIFICATION,
                packageName = EventParser.PKG_ALIPAY,
                appName = "支付宝",
                title = "支付宝通知",
                content = "你有一笔支出3000.00元，收款方：deepseek",
                timestampMillis = 1_760_000_000_000L
            )
        )
        assertNotNull(res.transaction)
        assertEquals(apiCat.id, res.transaction!!.categoryId)
        assertEquals(ClassificationSource.RULE.name, res.transaction!!.classificationSource)
        assertEquals(0, llm.calls) // 0 token!
        // 验证分类默认 50% 待报销生效：账面 3000（信用卡应还），个人净支出 1500
        assertEquals(300000L, res.transaction!!.netExpenseCents)
        assertEquals(150000L, res.transaction!!.personalNetExpenseCents)
        assertEquals(150000L, res.transaction!!.pendingReimburseCents)
    }

    @Test
    fun autoRegistersNewCreditCardFromBankNotice() = runTest {
        val storage = InMemoryLedgerStorage()
        storage.cards.clear() // 模拟用户一张卡都没手动添加过
        val llm = FakeLlmClient(null)
        val engine = TransactionIngestionEngine(storage, SmartClassifier(llm)) { AiSettings(enabled = false) }

        val res = engine.ingest(
            RawCaptureEvent(
                channel = CaptureChannel.NOTIFICATION,
                packageName = EventParser.PKG_WECHAT,
                appName = "微信",
                title = "中国农业银行信用卡",
                content = "您尾号6789的农业银行信用卡于今日消费人民币13.90元，商户：淘宝商城。",
                timestampMillis = 1_760_000_000_000L
            )
        )
        assertEquals(CaptureOutcome.CREATED, res.outcome)
        assertEquals(1, storage.cards.size)
        val autoCard = storage.cards.first()
        assertEquals("农业银行", autoCard.bankName)
        assertEquals("6789", autoCard.last4)
        assertEquals(autoCard.id, res.transaction!!.creditCardId)
    }

    @Test
    fun alipayBillDetailBackfillsMissedBillAndDedupsExistingBill() = runTest {
        val storage = InMemoryLedgerStorage()
        storage.cards.clear()
        val llm = FakeLlmClient(null)
        val engine = TransactionIngestionEngine(storage, SmartClassifier(llm)) { AiSettings(enabled = false) }

        val zone = java.time.ZoneId.systemDefault()
        val nowMillis = java.time.LocalDateTime.of(2026, 12, 26, 17, 0, 0).atZone(zone).toInstant().toEpochMilli()
        val dec19Millis = java.time.LocalDateTime.of(2026, 12, 19, 10, 20, 0).atZone(zone).toInstant().toEpochMilli()

        // 1. 漏记场景：账本里还没有 12月19日 145.00，翻看支付宝账单详情 -> 按原消费时间补录并自动登记农行卡
        val missedEvent = RawCaptureEvent(
            channel = CaptureChannel.ACCESSIBILITY,
            packageName = EventParser.PKG_ALIPAY,
            appName = "支付宝",
            title = "账单详情",
            content = "账单详情\nOpenAI\n-145.00\n交易成功\n付款方式：农业银行信用卡(6789)\n商品说明：ChatGPT Plus\n创建时间：2026-12-19 10:20:00",
            timestampMillis = nowMillis
        )
        val firstRes = engine.ingest(missedEvent)
        assertEquals(CaptureOutcome.CREATED, firstRes.outcome)
        assertEquals(1, storage.transactions.size)
        assertEquals(dec19Millis, firstRes.transaction!!.timestampMillis)
        assertEquals(1, storage.cards.size)
        assertEquals("农业银行", storage.cards.first().bankName)

        // 2. 防重场景：再次打开同一张账单详情 -> 绝不记重，直接忽略
        val repeatRes = engine.ingest(missedEvent.copy(timestampMillis = nowMillis + 60_000L))
        assertEquals(CaptureOutcome.IGNORED, repeatRes.outcome)
        assertEquals(1, storage.transactions.size)

        // 3. 已记但信息不全场景：先有一笔当天缺卡信息的 13.90，再打开支付宝账单详情 -> 不记重，而是补全农行卡号
        val txToday = TransactionEntity(
            id = 99L,
            type = TransactionType.EXPENSE.name,
            amountCents = 1390L,
            merchant = "淘宝",
            itemSummary = "耳机海绵",
            paymentMethodDetail = "",
            timestampMillis = nowMillis - 30 * 60_000L
        )
        storage.transactions.add(txToday)

        val enrichEvent = RawCaptureEvent(
            channel = CaptureChannel.ACCESSIBILITY,
            packageName = EventParser.PKG_ALIPAY,
            appName = "支付宝",
            title = "账单详情",
            content = "账单详情\n淘宝\n-13.90\n交易成功\n付款方式：农业银行信用卡(6789)\n商品说明：xm3耳机海绵\n创建时间：2026-12-26 16:30:00",
            timestampMillis = nowMillis
        )
        val enrichRes = engine.ingest(enrichEvent)
        assertEquals(CaptureOutcome.MERGED, enrichRes.outcome)
        assertEquals(2, storage.transactions.size) // 依然只有 2 笔，绝未记重！
        val updatedToday = storage.transactions.first { it.id == 99L }
        assertEquals(storage.cards.first().id, updatedToday.creditCardId)
        assertEquals("农业银行信用卡(6789)", updatedToday.paymentMethodDetail)
    }

    @Test
    fun returningToStaleJdPaySuccessPageAfter22MinutesDoesNotDuplicateOrLearnPromoRule() = runTest {
        val storage = InMemoryLedgerStorage()
        val llm = FakeLlmClient(null)
        val engine = TransactionIngestionEngine(storage, SmartClassifier(llm)) { AiSettings(enabled = false) }

        val t0 = 1_760_000_000_000L
        val jdEvent = RawCaptureEvent(
            channel = CaptureChannel.ACCESSIBILITY,
            packageName = EventParser.PKG_JD,
            appName = "京东",
            title = "支付成功",
            content = "支付成功\n京东支付¥12.5，共优惠¥0.1\n查看订单\n12元宝藏金券",
            timestampMillis = t0
        )

        val first = engine.ingest(jdEvent)
        assertEquals(CaptureOutcome.CREATED, first.outcome)
        assertEquals(1, storage.transactions.size)

        // 22 分钟后切回仍停留在后台的同一张京东「支付成功」页 -> 绝不重复创建！
        val revisit = engine.ingest(jdEvent.copy(timestampMillis = t0 + 22 * 60_000L))
        assertEquals(CaptureOutcome.IGNORED, revisit.outcome)
        assertEquals(1, storage.transactions.size)

        // 确认学习规则会拒绝把含「券/补贴/优惠」的促销文案写入永久分类规则
        val dirtyTx = storage.transactions.first().copy(itemSummary = "12元宝藏金券")
        engine.learnRuleFromUserEdit(dirtyTx, storage.categories.first().id)
        assertEquals(0, storage.rules.size)
    }
}
