package com.autoledger.suiji.domain

import com.autoledger.suiji.data.db.AppDatabase
import com.autoledger.suiji.data.db.CategoryEntity
import com.autoledger.suiji.data.db.TransactionEntity
import com.autoledger.suiji.data.model.ReimburseStatus
import com.autoledger.suiji.data.model.TransactionType

data class OrganizeSummary(
    val createdStandardCategories: Int,
    val archivedOldCategories: Int,
    val reorganizedTransactions: Int,
    val channelTaggedTransactions: Int,
    val reimbursedHistoryAiCount: Int
)

interface OrganizerStorage {
    suspend fun getAllCategories(): List<CategoryEntity>
    suspend fun insertCategory(category: CategoryEntity): Long
    suspend fun updateCategory(category: CategoryEntity)
    suspend fun archiveCategory(id: Long)
    suspend fun getAllTransactions(): List<TransactionEntity>
    suspend fun updateTransaction(tx: TransactionEntity)
    suspend fun remapRules(oldCategoryId: Long, newCategoryId: Long)
}

/**
 * 存量历史数据通用整理引擎（幂等、可重复执行）：
 * 1. 构建标准一级大类 + 二级子类树；
 * 2. 常见生鲜商超渠道自动归入「日用生鲜 -> 超市生鲜」并补打渠道标签；
 * 3. 旧扁平分类平滑映射到标准两级分类树并归档空旧分类；
 * 4. 严格尊重用户已有的报销状态，不强制改写个人报销配置。
 */
class LegacyDataOrganizer(private val storage: OrganizerStorage) {

    suspend fun organizeAll(): OrganizeSummary {
        val allCats = storage.getAllCategories().toMutableList()
        var createdCats = 0

        // Step 1: 确保所有标准一级大类与二级子类就位
        val majorByName = HashMap<String, CategoryEntity>()
        val subByName = HashMap<String, CategoryEntity>()
        val standardIds = HashSet<Long>()

        for (spec in AppDatabase.standardTaxonomy()) {
            val existingMajor = allCats.firstOrNull {
                !it.isArchived && it.parentId == null && it.type == spec.type.name && it.name == spec.name
            }
            val majorEntity = if (existingMajor != null) {
                val updated = existingMajor.copy(
                    colorHex = spec.colorHex,
                    aiDescription = spec.aiDescription,
                    sortOrder = spec.sortOrder,
                    defaultReimbursePercent = spec.defaultReimbursePercent
                )
                if (updated != existingMajor) storage.updateCategory(updated)
                updated
            } else {
                val toInsert = CategoryEntity(
                    name = spec.name,
                    type = spec.type.name,
                    colorHex = spec.colorHex,
                    aiDescription = spec.aiDescription,
                    sortOrder = spec.sortOrder,
                    parentId = null,
                    defaultReimbursePercent = spec.defaultReimbursePercent
                )
                val id = storage.insertCategory(toInsert)
                createdCats++
                toInsert.copy(id = id).also { allCats.add(it) }
            }
            majorByName[spec.name] = majorEntity
            standardIds.add(majorEntity.id)

            spec.children.forEachIndexed { idx, childSpec ->
                val existingSub = allCats.firstOrNull {
                    !it.isArchived && it.type == spec.type.name && it.name == childSpec.name
                }
                val subEntity = if (existingSub != null) {
                    val updated = existingSub.copy(
                        parentId = majorEntity.id,
                        colorHex = spec.colorHex,
                        aiDescription = childSpec.aiDescription,
                        sortOrder = spec.sortOrder * 10 + idx + 1,
                        defaultReimbursePercent = maxOf(existingSub.defaultReimbursePercent, childSpec.defaultReimbursePercent)
                    )
                    if (updated != existingSub) storage.updateCategory(updated)
                    updated
                } else {
                    val toInsert = CategoryEntity(
                        name = childSpec.name,
                        type = spec.type.name,
                        colorHex = spec.colorHex,
                        aiDescription = childSpec.aiDescription,
                        sortOrder = spec.sortOrder * 10 + idx + 1,
                        parentId = majorEntity.id,
                        defaultReimbursePercent = childSpec.defaultReimbursePercent
                    )
                    val id = storage.insertCategory(toInsert)
                    createdCats++
                    toInsert.copy(id = id).also { allCats.add(it) }
                }
                subByName[childSpec.name] = subEntity
                standardIds.add(subEntity.id)
            }
        }

        val catMap = allCats.associateBy { it.id }

        fun targetId(subName: String, fallbackMajor: String = "其他支出"): Long {
            return subByName[subName]?.id
                ?: majorByName[fallbackMajor]?.id
                ?: majorByName["其他支出"]!!.id
        }

        // Step 2: 逐笔整理历史交易
        val transactions = storage.getAllTransactions()
        var reorganized = 0
        var channelTagged = 0
        var reimbursedAi = 0
        val categoryRemapHistory = HashMap<Long, Long>()

        val aiApiKeywords = listOf("deepseek", "深度求索", "openai", "anthropic", "openrouter", "siliconflow")
        val aiSubKeywords = listOf("chatgpt", "gpt", "claude", "cursor", "gemini", "google ai", "copilot", "perplexity", "poe")
        val hardwareKeywords = listOf("遥控器", "音箱", "硬件", "传感器", "路由器", "摄像头", "开发板", "插座", "灯泡", "米家", "esp32")
        val nonReimburseSoftwareKeywords = listOf("剪映", "capcut", "app store", "itunes", "icloud", "wps", "夸克", "百度网盘", "会员费")

        for (tx in transactions) {
            if (tx.type != TransactionType.EXPENSE.name) continue

            val oldCat = tx.categoryId?.let { catMap[it] }
            val oldCatName = oldCat?.name.orEmpty()
            val cleanUserNote = tx.note.replace(Regex("""小米原分类：[^\s,;，；]+"""), "").trim()
            val detailOnly = "${tx.merchant} ${tx.itemSummary} $cleanUserNote".lowercase()
            val combined = "$oldCatName ${tx.note} ${tx.merchant} ${tx.itemSummary}".lowercase()

            // A. 检测商超渠道标签
            val detectedTags = TagAndReimburseHelper.detectChannelTags(oldCatName, tx.note, tx.merchant, tx.itemSummary)
            var nextTags = TagAndReimburseHelper.mergeTags(tx.tags, detectedTags)
            val addedChannelTag = nextTags != tx.tags && detectedTags.isNotEmpty()

            // B. 确定目标标准二级分类
            val isExplicitHardware = hardwareKeywords.any { detailOnly.contains(it) } ||
                combined.contains("小米原分类：ai 费用/硬件")
            val isExplicitDomain = oldCatName == "域名" ||
                combined.contains("小米原分类：ai 费用/域名") ||
                detailOnly.contains("域名") ||
                detailOnly.contains("cloudflare") ||
                detailOnly.contains("阿里云") ||
                detailOnly.contains("腾讯云") ||
                detailOnly.contains("vps")
            val isExplicitNonReimbSoftware = nonReimburseSoftwareKeywords.any { detailOnly.contains(it) }
            val isExactApiSub = oldCatName.equals("api", true) ||
                oldCatName == "API充值" ||
                combined.contains("小米原分类：ai 费用/api")
            val hitsStrictAiApi = !isExplicitHardware && !isExplicitDomain && !isExplicitNonReimbSoftware &&
                (aiApiKeywords.any { detailOnly.contains(it) } || isExactApiSub)
            val hitsStrictAiSub = !isExplicitHardware && !isExplicitDomain && !isExplicitNonReimbSoftware &&
                aiSubKeywords.any { detailOnly.contains(it) }

            val newCatId: Long = when {
                // 超市生鲜渠道
                detectedTags.isNotEmpty() || oldCatName in setOf("买菜", "超市生鲜", "山姆") -> {
                    targetId("超市生鲜", "日用生鲜")
                }

                // AI 硬件
                isExplicitHardware && (oldCatName.contains("AI", true) || oldCatName.equals("api", true) || combined.contains("小米原分类：ai 费用/")) -> {
                    targetId("AI硬件", "AI与效率工具")
                }

                // 云服务与域名
                isExplicitDomain -> {
                    targetId("云服务域名", "AI与效率工具")
                }

                // 普通软件会员
                isExplicitNonReimbSoftware -> {
                    targetId("软件会员", "AI与效率工具")
                }

                // AI API 充值
                hitsStrictAiApi -> {
                    targetId("API充值", "AI与效率工具")
                }

                // AI 订阅
                hitsStrictAiSub -> {
                    targetId("AI订阅", "AI与效率工具")
                }

                // 原先落在 AI 费用 / 泛软件会员
                oldCatName in setOf("会员费", "软件会员", "API与软件", "AI 费用", "AI与效率工具") -> {
                    targetId("软件会员", "AI与效率工具")
                }

                // 交通养车细分
                oldCatName == "骑行费" || combined.contains("骑行") || combined.contains("哈啰") || combined.contains("青桔") ->
                    targetId("骑行费", "交通养车")
                oldCatName == "停车费" || combined.contains("停车") || combined.contains("广场") && oldCatName == "交通" ->
                    targetId("停车费", "交通养车")
                oldCatName == "加油充电" || combined.contains("加油") || combined.contains("充电") || combined.contains("中石化") ->
                    targetId("加油充电", "交通养车")
                oldCatName == "保养修车" || combined.contains("保养") || combined.contains("修车") || combined.contains("洗车") ->
                    targetId("保养修车", "交通养车")
                oldCatName == "打车租车" || combined.contains("滴滴") || combined.contains("打车") ->
                    targetId("打车租车", "交通养车")
                oldCatName == "公交地铁" || combined.contains("地铁") || combined.contains("公交") ->
                    targetId("公交地铁", "交通养车")

                // 餐饮细分
                oldCatName == "咖啡奶茶" || combined.contains("咖啡") || combined.contains("奶茶") || combined.contains("瑞幸") || combined.contains("星巴克") ->
                    targetId("咖啡奶茶", "餐饮")
                oldCatName in setOf("餐饮", "餐饮美食", "正餐外卖") || combined.contains("kfc") || combined.contains("外卖") ->
                    targetId("正餐外卖", "餐饮")

                // 日用家居 / 家电数码 / 服饰
                oldCatName in setOf("日常家居", "家居耗材") || combined.contains("配件") || combined.contains("耗材") ->
                    targetId("家居耗材", "日用生鲜")
                oldCatName == "个护美妆" -> targetId("个护日化", "日用生鲜")
                oldCatName == "生活家电" || combined.contains("扫地机器人") -> targetId("生活家电", "购物家电")
                oldCatName == "数码配件" -> targetId("数码配件", "购物家电")
                oldCatName in setOf("服饰鞋包", "服饰美妆") -> targetId("服饰鞋包", "购物家电")

                // 亲子教育
                oldCatName in setOf("亲子", "亲子开销") -> targetId("亲子开销", "亲子教育")
                oldCatName in setOf("学费", "教育", "学费课程") -> targetId("学费课程", "亲子教育")

                // 医疗健康
                oldCatName in setOf("医院", "挂号", "医院挂号") -> targetId("医院挂号", "医疗健康")
                oldCatName in setOf("买药", "医疗", "医疗健康", "买药保健") -> targetId("买药保健", "医疗健康")

                // 住房通讯
                oldCatName == "住房" -> targetId("水电物业", "住房通讯")
                oldCatName == "通讯" -> targetId("话费宽带", "住房通讯")

                // 旅行娱乐
                oldCatName in setOf("旅行交通", "小火车", "旅行") -> targetId("旅行交通", "旅行娱乐")
                oldCatName in setOf("娱乐", "娱乐休闲", "影音游戏") -> targetId("影音游戏", "旅行娱乐")

                // 人情往来
                oldCatName in setOf("红包", "人情往来", "红包礼金") -> targetId("红包礼金", "人情往来")
                oldCatName == "代付" -> targetId("送礼代付", "人情往来")

                // 如果本来就属于某个标准分类，保持不动
                tx.categoryId != null && tx.categoryId in standardIds -> tx.categoryId

                // 根据小米原一级分类兜底
                combined.contains("小米原分类：餐饮/") -> targetId("正餐外卖", "餐饮")
                combined.contains("小米原分类：交通/") -> targetId("打车租车", "交通养车")
                combined.contains("小米原分类：医疗/") -> targetId("买药保健", "医疗健康")
                combined.contains("小米原分类：亲子/") -> targetId("亲子开销", "亲子教育")
                combined.contains("小米原分类：教育/") -> targetId("学费课程", "亲子教育")
                combined.contains("小米原分类：旅行/") -> targetId("旅行交通", "旅行娱乐")
                combined.contains("小米原分类：娱乐/") -> targetId("影音游戏", "旅行娱乐")
                combined.contains("小米原分类：住房/") -> targetId("水电物业", "住房通讯")
                combined.contains("小米原分类：通讯/") -> targetId("话费宽带", "住房通讯")
                combined.contains("小米原分类：购物/") -> targetId("其他网购", "购物家电")
                else -> majorByName["其他支出"]!!.id
            }

            // C. 仅按目标分类的默认报销配置（用户自行设定的 >0 比例）补充，绝不硬编码个人规则或覆盖已有报销
            val targetCat = catMap[newCatId]
            val targetParent = targetCat?.parentId?.let { catMap[it] }
            val configuredDefaultPct = maxOf(targetCat?.defaultReimbursePercent ?: 0, targetParent?.defaultReimbursePercent ?: 0)
            var nextReimbPercent = tx.reimbursePercent
            var nextReimbCents = tx.reimburseAmountCents
            var nextReimbStatus = tx.reimburseStatus
            var didReimburse = false

            if (configuredDefaultPct > 0 && tx.reimburseStatus == ReimburseStatus.NONE.name && tx.netExpenseCents > 0L) {
                nextReimbPercent = configuredDefaultPct
                nextReimbCents = TagAndReimburseHelper.calcReimburseAmountCents(tx.netExpenseCents, configuredDefaultPct)
                nextReimbStatus = ReimburseStatus.PENDING.name
                nextTags = TagAndReimburseHelper.mergeTags(nextTags, listOf("#公司报销"))
                didReimburse = true
            }

            val changed = newCatId != tx.categoryId ||
                nextTags != tx.tags ||
                nextReimbStatus != tx.reimburseStatus ||
                nextReimbCents != tx.reimburseAmountCents

            if (changed) {
                if (tx.categoryId != null && tx.categoryId != newCatId) {
                    categoryRemapHistory[tx.categoryId] = newCatId
                }
                storage.updateTransaction(
                    tx.copy(
                        categoryId = newCatId,
                        tags = nextTags,
                        reimbursePercent = nextReimbPercent,
                        reimburseAmountCents = nextReimbCents,
                        reimburseStatus = nextReimbStatus,
                        updatedAtMillis = System.currentTimeMillis()
                    )
                )
                reorganized++
                if (addedChannelTag) channelTagged++
                if (didReimburse) reimbursedAi++
            }
        }

        // Step 3: 同步更新本地规则映射，并归档不再被任何账单引用的旧扁平非标准分类
        categoryRemapHistory.forEach { (oldId, newId) ->
            storage.remapRules(oldId, newId)
        }

        val usedIdsAfter = storage.getAllTransactions().mapNotNull { it.categoryId }.toSet()
        var archivedOld = 0
        for (cat in allCats) {
            if (!cat.isArchived && cat.id !in standardIds && cat.id !in usedIdsAfter && cat.type == TransactionType.EXPENSE.name) {
                storage.archiveCategory(cat.id)
                archivedOld++
            }
        }

        return OrganizeSummary(
            createdStandardCategories = createdCats,
            archivedOldCategories = archivedOld,
            reorganizedTransactions = reorganized,
            channelTaggedTransactions = channelTagged,
            reimbursedHistoryAiCount = reimbursedAi
        )
    }
}
