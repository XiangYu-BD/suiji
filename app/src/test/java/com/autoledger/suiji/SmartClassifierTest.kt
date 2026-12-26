package com.autoledger.suiji

import com.autoledger.suiji.data.db.AppDatabase
import com.autoledger.suiji.data.db.CategoryEntity
import com.autoledger.suiji.data.db.CategoryRuleEntity
import com.autoledger.suiji.data.model.AiSettings
import com.autoledger.suiji.data.model.ClassificationSource
import com.autoledger.suiji.data.model.ParsedEvent
import com.autoledger.suiji.data.model.TransactionType
import com.autoledger.suiji.domain.LlmClassificationReply
import com.autoledger.suiji.domain.LlmClassifierClient
import com.autoledger.suiji.domain.SmartClassifier
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartClassifierTest {

    private var llmCallCount = 0

    private val countingLlm = object : LlmClassifierClient {
        override suspend fun classify(
            settings: AiSettings,
            categories: List<CategoryEntity>,
            merchant: String,
            itemSummary: String,
            sourceApp: String,
            paymentChannel: String,
            amountYuan: String
        ): LlmClassificationReply? {
            llmCallCount++
            return null
        }

        override suspend fun testConnection(settings: AiSettings): Result<String> = Result.success("OK")
    }

    private val classifier = SmartClassifier(countingLlm)
    private val defaultCats = AppDatabase.defaultCategories()
    private val offlineAiSettings = AiSettings(enabled = false, apiKey = "")

    private fun parsedExpense(merchant: String, item: String) = ParsedEvent(
        type = TransactionType.EXPENSE,
        amountCents = 3500L,
        paymentChannel = "微信支付",
        sourceApp = "微信",
        merchant = merchant,
        itemSummary = item,
        paymentMethodDetail = "微信零钱"
    )

    @Test
    fun offlineLexiconAccuratelyClassifiesCommonChineseMerchantsWithZeroCloudCalls() = runTest {
        llmCallCount = 0
        val cases = listOf(
            ("瑞幸咖啡" to "生椰拿铁") to "咖啡奶茶",
            ("霸王茶姬" to "伯牙绝弦") to "咖啡奶茶",
            ("海底捞火锅" to "门店消费") to "聚餐请客",
            ("盒马鲜生" to "鲜牛奶鸡蛋") to "超市生鲜",
            ("中国石化" to "95号汽油") to "加油充电",
            ("滴滴出行" to "快车车费") to "打车租车",
            ("亚朵酒店" to "大床房") to "酒店门票",
            ("国家电网" to "电费缴纳") to "水电物业",
            ("益丰大药房" to "感冒药") to "买药保健",
            ("扫地机器人官方店" to "扫地机器人配件滚刷滤网") to "家居耗材"
        )

        for ((input, expectedCat) in cases) {
            val res = classifier.classify(
                parsed = parsedExpense(input.first, input.second),
                categories = defaultCats,
                rules = emptyList(),
                aiSettings = offlineAiSettings
            )
            assertEquals("Failed for $input", expectedCat, res.categoryName)
            assertEquals(ClassificationSource.BUILTIN, res.source)
            assertFalse(res.needsReview)
        }
        assertEquals(0, llmCallCount)
    }

    @Test
    fun onDeviceMatcherRecognizesCustomUserCreatedCategoriesWithoutCloud() = runTest {
        llmCallCount = 0
        val customCats = defaultCats + CategoryEntity(
            id = 999L,
            name = "宠物开销",
            type = TransactionType.EXPENSE.name,
            aiDescription = "猫粮、猫砂、宠物医院、狗狗零食",
            parentId = null
        )
        val res = classifier.classify(
            parsed = parsedExpense("皇家旗舰店", "成猫猫粮10kg"),
            categories = customCats,
            rules = emptyList(),
            aiSettings = offlineAiSettings
        )
        assertEquals("宠物开销", res.categoryName)
        assertEquals(ClassificationSource.BUILTIN, res.source)
        assertEquals(0, llmCallCount)
    }

    @Test
    fun learnedRuleOverridesLexiconAndConsumesZeroCloudTokens() = runTest {
        llmCallCount = 0
        val targetCat = defaultCats.first { it.name == "聚餐请客" }
        val rules = listOf(
            CategoryRuleEntity(id = 1L, pattern = "瑞幸咖啡", matchField = "ANY", categoryId = targetCat.id, hitCount = 3)
        )
        val res = classifier.classify(
            parsed = parsedExpense("瑞幸咖啡", "拿铁"),
            categories = defaultCats,
            rules = rules,
            aiSettings = AiSettings(enabled = true, apiKey = "fake-key")
        )
        assertEquals("聚餐请客", res.categoryName)
        assertEquals(ClassificationSource.RULE, res.source)
        assertEquals(0, llmCallCount)
    }

    @Test
    fun unknownMerchantMarksNeedsReviewInsteadOfGuessingBlindly() = runTest {
        val res = classifier.classify(
            parsed = parsedExpense("张三丰个人收款", "转账消费"),
            categories = defaultCats,
            rules = emptyList(),
            aiSettings = offlineAiSettings
        )
        assertEquals("其他支出", res.categoryName)
        assertTrue(res.needsReview)
    }
}
