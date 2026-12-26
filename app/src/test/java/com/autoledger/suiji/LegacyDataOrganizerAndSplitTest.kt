package com.autoledger.suiji

import com.autoledger.suiji.data.db.AppDatabase
import com.autoledger.suiji.data.db.CaptureLogEntity
import com.autoledger.suiji.data.db.CategoryEntity
import com.autoledger.suiji.data.db.CategoryRuleEntity
import com.autoledger.suiji.data.db.CreditCardEntity
import com.autoledger.suiji.data.db.SubscriptionEntity
import com.autoledger.suiji.data.db.TransactionEntity
import com.autoledger.suiji.data.model.AiSettings
import com.autoledger.suiji.data.model.ReimburseStatus
import com.autoledger.suiji.data.model.SubscriptionCycle
import com.autoledger.suiji.data.model.TransactionType
import com.autoledger.suiji.domain.LedgerStorage
import com.autoledger.suiji.domain.LegacyDataOrganizer
import com.autoledger.suiji.domain.LlmClassificationReply
import com.autoledger.suiji.domain.LlmClassifierClient
import com.autoledger.suiji.domain.OrganizerStorage
import com.autoledger.suiji.domain.SmartClassifier
import com.autoledger.suiji.domain.TagAndReimburseHelper
import com.autoledger.suiji.domain.TransactionIngestionEngine
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

private class OrganizerTestStorage : LedgerStorage, OrganizerStorage {
    val categories = mutableListOf(
        CategoryEntity(id = 1L, name = "山姆", type = TransactionType.EXPENSE.name),
        CategoryEntity(id = 2L, name = "api", type = TransactionType.EXPENSE.name),
        CategoryEntity(id = 3L, name = "日常家居", type = TransactionType.EXPENSE.name),
        CategoryEntity(id = 4L, name = "骑行费", type = TransactionType.EXPENSE.name)
    )
    val transactions = mutableListOf(
        TransactionEntity(id = 10L, amountCents = 10760L, categoryId = 1L, merchant = "山姆会员商店", itemSummary = "消费", note = "小米原分类：购物/山姆"),
        TransactionEntity(id = 11L, amountCents = 8800L, categoryId = 3L, merchant = "盒马鲜生", itemSummary = "盒马生鲜", note = "小米原分类：购物/日常家居"),
        TransactionEntity(id = 12L, amountCents = 300000L, categoryId = 2L, merchant = "deepseek", itemSummary = "deepseek", note = "小米原分类：AI 费用/api"),
        TransactionEntity(id = 13L, amountCents = 250L, categoryId = 4L, merchant = "", itemSummary = "骑行费", note = "小米原分类：交通/骑行费")
    )
    private var nextCatId = 50L
    private var nextTxId = 100L

    override suspend fun getAllCategories(): List<CategoryEntity> = categories.toList()
    override suspend fun getActiveCategories(): List<CategoryEntity> = categories.filter { !it.isArchived }
    override suspend fun insertCategory(category: CategoryEntity): Long {
        val id = nextCatId++
        categories.add(category.copy(id = id))
        return id
    }

    override suspend fun updateCategory(category: CategoryEntity) {
        val i = categories.indexOfFirst { it.id == category.id }
        if (i >= 0) categories[i] = category
    }

    override suspend fun archiveCategory(id: Long) {
        val i = categories.indexOfFirst { it.id == id }
        if (i >= 0) categories[i] = categories[i].copy(isArchived = true)
    }

    override suspend fun getAllTransactions(): List<TransactionEntity> = transactions.toList()
    override suspend fun updateTransaction(tx: TransactionEntity) {
        val i = transactions.indexOfFirst { it.id == tx.id }
        if (i >= 0) transactions[i] = tx
    }

    override suspend fun remapRules(oldCategoryId: Long, newCategoryId: Long) {}
    override suspend fun getActiveCreditCards(): List<CreditCardEntity> = emptyList()
    override suspend fun getCategoryRules(): List<CategoryRuleEntity> = emptyList()
    override suspend fun incrementRuleHit(rule: CategoryRuleEntity) {}
    override suspend fun upsertRule(pattern: String, categoryId: Long, creditCardId: Long?) {}
    override suspend fun findRecentSameAmount(amountCents: Long, type: String, minTime: Long, maxTime: Long): List<TransactionEntity> = emptyList()
    override suspend fun findRefundCandidates(sinceMillis: Long, minRemainingCents: Long): List<TransactionEntity> = emptyList()
    override suspend fun getTransactionById(id: Long): TransactionEntity? = transactions.find { it.id == id }
    override suspend fun insertTransaction(entity: TransactionEntity): Long {
        val id = nextTxId++
        transactions.add(entity.copy(id = id))
        return id
    }

    override suspend fun insertCaptureLog(log: CaptureLogEntity) {}
}

class LegacyDataOrganizerAndSplitTest {

    @Test
    fun organizeLegacyXiaomiDataIntoTwoLevelTaxonomyWithChannelTagsAndAiReimburse() = runTest {
        val storage = OrganizerTestStorage()
        val organizer = LegacyDataOrganizer(storage)

        val summary = organizer.organizeAll()
        assertTrue(summary.createdStandardCategories > 10)
        assertEquals(2, summary.channelTaggedTransactions) // 山姆 + 盒马
        assertEquals(0, summary.reimbursedHistoryAiCount) // 通用版默认不强制打报销

        val catMap = storage.categories.associateBy { it.id }
        val samsTx = storage.transactions.first { it.id == 10L }
        val hemaTx = storage.transactions.first { it.id == 11L }
        val aiTx = storage.transactions.first { it.id == 12L }
        val bikeTx = storage.transactions.first { it.id == 13L }

        assertEquals("超市生鲜", catMap[samsTx.categoryId]?.name)
        assertTrue("#山姆" in samsTx.tagList)

        assertEquals("超市生鲜", catMap[hemaTx.categoryId]?.name)
        assertTrue("#盒马" in hemaTx.tagList)

        assertEquals("API充值", catMap[aiTx.categoryId]?.name)
        assertEquals(ReimburseStatus.NONE.name, aiTx.reimburseStatus)
        assertEquals(0, aiTx.reimbursePercent)
        assertEquals(300000L, aiTx.netExpenseCents)
        assertEquals(300000L, aiTx.personalNetExpenseCents)

        assertEquals("骑行费", catMap[bikeTx.categoryId]?.name)
        assertEquals("交通养车", catMap[catMap[bikeTx.categoryId]?.parentId]?.name)

        // 幂等性验证：再执行一次不会重复改动
        val second = organizer.organizeAll()
        assertEquals(0, second.reimbursedHistoryAiCount)
        assertEquals(0, second.reorganizedTransactions)
    }

    @Test
    fun splitExpensePreservesTotalAndRejectsMismatch() = runTest {
        val storage = OrganizerTestStorage()
        storage.transactions.add(TransactionEntity(id = 20L, amountCents = 35000L, categoryId = 1L, merchant = "山姆会员商店", itemSummary = "大采购", tags = "#山姆"))
        val noopLlm = object : LlmClassifierClient {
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
        val engine = TransactionIngestionEngine(storage, SmartClassifier(noopLlm)) { AiSettings(enabled = false) }

        // 总额不对 -> 拒绝
        assertFalse(
            engine.splitExpense(
                20L,
                listOf(
                    TransactionIngestionEngine.SplitPart(20000L, 1L, "生鲜"),
                    TransactionIngestionEngine.SplitPart(10000L, 3L, "玩具")
                )
            )
        )

        // 总额准确 200 + 150 = 350 -> 成功
        assertTrue(
            engine.splitExpense(
                20L,
                listOf(
                    TransactionIngestionEngine.SplitPart(20000L, 1L, "山姆生鲜"),
                    TransactionIngestionEngine.SplitPart(15000L, 3L, "孩子玩具")
                )
            )
        )

        val splitRows = storage.transactions.filter { it.splitGroupId.isNotBlank() }
        assertEquals(2, splitRows.size)
        assertEquals(35000L, splitRows.sumOf { it.netExpenseCents })
        assertEquals(splitRows[0].splitGroupId, splitRows[1].splitGroupId)
    }

    @Test
    fun subscriptionNextChargeAndMonthlyEquivalent() {
        val yearly = SubscriptionEntity(
            name = "山姆会员",
            amountCents = 26000L,
            billingCycle = SubscriptionCycle.YEARLY.name,
            billingMonth = 6,
            billingDay = 15,
            reimbursePercent = 0
        )
        val (nextDate, days) = TagAndReimburseHelper.nextChargeDate(yearly, LocalDate.of(2026, 12, 25))
        assertEquals(LocalDate.of(2027, 6, 15), nextDate)
        assertEquals(172L, days)
        assertEquals(2166L, yearly.monthlyEquivalentCents)
        assertEquals(26000L, yearly.yearlyEquivalentCents)

        val monthlyAi = SubscriptionEntity(
            name = "ChatGPT Plus",
            amountCents = 14400L,
            billingCycle = SubscriptionCycle.MONTHLY.name,
            billingDay = 28,
            reimbursePercent = 50
        )
        val (aiNext, aiDays) = TagAndReimburseHelper.nextChargeDate(monthlyAi, LocalDate.of(2026, 12, 25))
        assertEquals(LocalDate.of(2026, 12, 28), aiNext)
        assertEquals(3L, aiDays)
        assertEquals(7200L, monthlyAi.personalMonthlyEquivalentCents)
    }

    @Test
    fun partialRefundRecalculatesProportionalReimburseAndDeleteRevertsOriginal() = runTest {
        val storage = OrganizerTestStorage()
        storage.transactions.add(
            TransactionEntity(
                id = 30L,
                type = TransactionType.EXPENSE.name,
                amountCents = 300000L,
                reimbursePercent = 50,
                reimburseAmountCents = 150000L,
                reimburseStatus = ReimburseStatus.PENDING.name
            )
        )
        val noopLlm = object : LlmClassifierClient {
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
        val engine = TransactionIngestionEngine(storage, SmartClassifier(noopLlm)) { AiSettings(enabled = false) }

        // 退 1000 元 -> 剩余账面 2000 元，50% 报销应动态重算为 1000 元，个人自付 1000 元
        assertTrue(engine.recordManualRefundOnExpense(30L, 100000L))
        val afterPartial = storage.transactions.first { it.id == 30L }
        assertEquals(200000L, afterPartial.netExpenseCents)
        assertEquals(100000L, afterPartial.reimburseAmountCents)
        assertEquals(100000L, afterPartial.personalNetExpenseCents)

        // 删除这条退款记录 -> 原单回退至 3000 账面 / 1500 报销 / 1500 自付
        val refundRow = storage.transactions.first { it.linkedTransactionId == 30L }
        engine.revertLinkedRefundBeforeDelete(refundRow)
        val afterRevert = storage.transactions.first { it.id == 30L }
        assertEquals(300000L, afterRevert.netExpenseCents)
        assertEquals(150000L, afterRevert.reimburseAmountCents)
        assertEquals(150000L, afterRevert.personalNetExpenseCents)
    }

    @Test
    fun hardwareAndNonAiMembershipsRouteToDedicatedSubcategoriesWithoutForcingReimburse() = runTest {
        val storage = OrganizerTestStorage()
        storage.transactions.add(
            TransactionEntity(
                id = 40L,
                amountCents = 4900L,
                categoryId = 2L,
                merchant = "智能家居店",
                itemSummary = "蓝牙遥控器",
                note = "小米原分类：AI 费用/硬件"
            )
        )
        storage.transactions.add(
            TransactionEntity(
                id = 41L,
                amountCents = 2500L,
                categoryId = 2L,
                merchant = "剪映",
                itemSummary = "剪映VIP会员",
                note = "小米原分类：AI 费用/会员费"
            )
        )

        val organizer = LegacyDataOrganizer(storage)
        organizer.organizeAll()

        val catMap = storage.categories.associateBy { it.id }
        val remoteTx = storage.transactions.first { it.id == 40L }
        val jianyingTx = storage.transactions.first { it.id == 41L }

        assertEquals("AI硬件", catMap[remoteTx.categoryId]?.name)
        assertEquals(ReimburseStatus.NONE.name, remoteTx.reimburseStatus)
        assertEquals(0L, remoteTx.reimburseAmountCents)

        assertEquals("软件会员", catMap[jianyingTx.categoryId]?.name)
        assertEquals(ReimburseStatus.NONE.name, jianyingTx.reimburseStatus)
        assertEquals(0L, jianyingTx.reimburseAmountCents)
    }
}
