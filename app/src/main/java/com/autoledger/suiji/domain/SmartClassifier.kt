package com.autoledger.suiji.domain

import com.autoledger.suiji.data.db.CategoryEntity
import com.autoledger.suiji.data.db.CategoryRuleEntity
import com.autoledger.suiji.data.model.AiSettings
import com.autoledger.suiji.data.model.ClassificationResult
import com.autoledger.suiji.data.model.ClassificationSource
import com.autoledger.suiji.data.model.ParsedEvent
import com.autoledger.suiji.data.model.TransactionType
import com.autoledger.suiji.data.model.formatYuan

/**
 * 端侧优先的轻量三层智能分类引擎（隐私完全留本地，零云端依赖即可高质量工作）：
 * - Layer 1: 本地用户记忆规则（0 延迟、命中率最高，越用越准）
 * - Layer 2: 轻量端侧语义分类（高覆盖中文商户/品牌/场景词典 + 自定义分类字符 N-gram 语义匹配）
 * - Layer 3: 可选云端 OpenAI 兼容 API（默认关闭，仅当用户主动开启并提供 Key 且端侧置信度不高时兜底）
 */
class SmartClassifier(
    private val llmClient: LlmClassifierClient
) {
    private val expenseLexicon: List<Pair<List<String>, String>> = listOf(
        // 超市生鲜 & 便利店
        listOf(
            "山姆", "sam's", "samsclub", "盒马", "永辉", "1号会员店", "一号会员店", "叮咚买菜",
            "朴朴", "小象超市", "美团买菜", "大润发", "沃尔玛", "开市客", "costco", "胖东来",
            "华润万家", "物美", "联华", "钱大妈", "全家", "familymart", "罗森", "lawson",
            "7-eleven", "711", "美宜佳", "便利店", "生鲜", "菜市场", "菜场", "超市"
        ) to "超市生鲜",

        // 咖啡奶茶
        listOf(
            "星巴克", "starbucks", "瑞幸", "luckin", "库迪", "cotti", "manner", "m stand",
            "霸王茶姬", "喜茶", "奈雪", "蜜雪冰城", "蜜雪", "茶百道", "古茗", "一点点",
            "沪上阿姨", "书亦烧仙草", "CoCo都可", "茶颜悦色", "奶茶", "咖啡", "茶饮", "饮品"
        ) to "咖啡奶茶",

        // 零食水果烘焙
        listOf(
            "百果园", "鲜丰水果", "好利来", "鲍师傅", "泸溪河", "良品铺子", "三只松鼠",
            "绝味", "周黑鸭", "来伊份", "盐津铺子", "零食很忙", "赵一鸣",
            "水果", "烘焙", "面包", "蛋糕", "甜品", "零食", "酸奶", "冰淇淋"
        ) to "零食水果",

        // 聚餐请客
        listOf(
            "海底捞", "巴奴", "呷哺", "太二", "西贝", "外婆家", "绿茶餐厅", "费大厨",
            "烤肉", "火锅", "烧烤", "串串", "酒楼", "宴请", "聚餐", "大排档", "居酒屋", "日料"
        ) to "聚餐请客",

        // 正餐外卖
        listOf(
            "美团外卖", "饿了么", "麦当劳", "肯德基", "kfc", "汉堡王", "必胜客", "塔斯汀",
            "萨莉亚", "老乡鸡", "乡村基", "大米先生", "真功夫", "沙县", "兰州拉面", "和府捞面",
            "遇小面", "杨国福", "张亮麻辣烫", "麻辣烫", "米线", "螺蛳粉", "黄焖鸡", "猪脚饭",
            "外卖", "餐厅", "饭店", "食堂", "面馆", "小吃", "快餐", "早餐", "午餐", "晚餐", "餐饮", "盒饭", "便利蜂"
        ) to "正餐外卖",

        // AI API / 订阅 / 硬件 / 云服务 / 软件会员
        listOf("deepseek", "深度求索", "openai api", "anthropic api", "openrouter", "siliconflow", "api充值") to "API充值",
        listOf(
            "chatgpt", "chatgpt plus", "openai", "claude", "claude pro", "cursor", "gemini",
            "gemini advanced", "google ai", "google ultra", "ai ultra", "ai pro", "copilot",
            "perplexity", "poe", "midjourney", "notion ai", "grok"
        ) to "AI订阅",
        listOf("遥控器", "开发板", "esp32", "树莓派", "智能音箱", "传感器", "智能门锁") to "AI硬件",
        listOf("阿里云", "腾讯云", "华为云", "cloudflare", "aws", "vultr", "bandwagon", "vps", "域名", "服务器") to "云服务域名",
        listOf("剪映", "capcut", "google one", "app store", "itunes", "icloud", "wps", "夸克", "百度网盘", "阿里云盘", "github", "1password", "软件会员") to "软件会员",

        // 日用耗材 & 个护日化
        listOf(
            "扫地机器人配件", "滚刷", "耗材", "滤网", "边刷", "尘袋", "纸巾", "抽纸", "卷纸",
            "洗衣液", "洗洁精", "柔顺剂", "清洁", "垃圾袋", "收纳", "五金", "电池", "家居", "日用"
        ) to "家居耗材",
        listOf(
            "屈臣氏", "丝芙兰", "理发", "美发", "造型", "洗发水", "沐浴露", "牙膏", "牙刷",
            "护肤", "防晒", "面膜", "化妆品", "彩妆", "干洗", "洗衣", "个护"
        ) to "个护日化",

        // 交通养车
        listOf("骑行", "哈啰", "青桔", "美团单车", "共享单车", "电单车") to "骑行费",
        listOf("停车", "泊车", "车场") to "停车费",
        listOf("加油", "中石化", "中石油", "中国石化", "中国石油", "壳牌", "道达尔", "充电桩", "特来电", "星星充电", "国家电网充电", "超充", "换电", "etc", "高速费", "通行费") to "加油充电",
        listOf("保养", "修车", "汽修", "洗车", "4s店", "途虎", "轮胎", "车险", "年检", "违章") to "保养修车",
        listOf("滴滴", "高德打车", "曹操出行", "t3出行", "享道", "首汽", "如祺", "网约车", "打车", "出租车", "租车", "神州租车", "一嗨") to "打车租车",
        listOf("地铁", "公交", "乘车码", "交通卡", "一卡通", "城轨", "轻轨") to "公交地铁",

        // 旅行娱乐
        listOf("12306", "铁路", "高铁", "火车", "机票", "航旅", "航空", "国航", "东航", "南航", "海航", "春秋航空", "吉祥航空") to "旅行交通",
        listOf("酒店", "宾馆", "民宿", "华住", "汉庭", "全季", "亚朵", "如家", "锦江", "维也纳", "希尔顿", "万豪", "洲际", "携程", "飞猪", "去哪儿", "同程", "景区", "门票", "迪士尼", "环球影城") to "酒店门票",
        listOf(
            "电影", "影城", "万达影城", "猫眼", "淘票票", "steam", "任天堂", "playstation", "xbox",
            "腾讯视频", "爱奇艺", "优酷", "芒果tv", "哔哩哔哩", "bilibili", "网易云音乐", "qq音乐",
            "喜马拉雅", "得到", "ktv", "剧本杀", "密室", "桌游", "网吧", "演唱会"
        ) to "影音游戏",

        // 购物家电数码服饰
        listOf("扫地机器人", "洗地机", "洗衣机", "烘干机", "冰箱", "空调", "电视", "微波炉", "空气炸锅", "咖啡机", "电饭煲", "吸尘器", "戴森", "家电") to "生活家电",
        listOf("耳机", "airpods", "手机", "iphone", "ipad", "macbook", "电脑", "显示器", "路由器", "充电器", "充电宝", "数据线", "键盘", "鼠标", "硬盘", "ssd", "内存条", "数码") to "数码配件",
        listOf(
            "优衣库", "uniqlo", "zara", "hm", "无印良品", "muji", "迪卡侬", "耐克", "nike", "阿迪", "adidas",
            "安踏", "李宁", "lululemon", "波司登", "意尔康", "百丽", "奥康", "回力", "斯凯奇", "鸿星尔克", "特步",
            "服装", "服饰", "鞋服", "鞋包", "男装", "女装", "男鞋", "女鞋", "棉鞋", "爸爸鞋", "皮鞋", "运动鞋",
            "跑步鞋", "板鞋", "拖鞋", "凉鞋", "马丁靴", "雪地靴", "卫衣", "外套", "羽绒服", "牛仔裤", "裤子",
            "衬衫", "毛衣", "内衣", "袜子", "箱包"
        ) to "服饰鞋包",

        // 亲子教育
        listOf("孩子王", "母婴", "奶粉", "纸尿裤", "尿不湿", "童装", "玩具", "乐高", "游乐场", "绘本", "亲子") to "亲子开销",
        listOf("学费", "培训", "补习", "兴趣班", "网课", "课程", "考试报名", "驾校", "早教", "幼儿园", "托育") to "学费课程",
        listOf("当当", "新华书店", "书店", "图书", "书籍", "电子书", "微信读书", "kindle", "文具") to "书籍资料",

        // 医疗健康
        listOf("医院", "挂号", "诊所", "门诊", "住院", "牙科", "口腔", "眼科", "体检", "美年大健康", "爱康国宾", "疫苗", "核酸") to "医院挂号",
        listOf("药房", "药店", "大药房", "益丰", "老百姓大药房", "一心堂", "叮当快药", "美团买药", "买药", "药品", "保健品", "维生素", "医疗器械") to "买药保健",
        listOf("健身", "瑜伽", "普拉提", "游泳", "羽毛球", "网球", "篮球", "乒乓球", "滑雪", "攀岩", "乐刻", "超级猩猩", "keep") to "运动健身",

        // 住房通讯
        listOf("房租", "房贷", "自如", "贝壳", "链家", "物业", "电费", "国家电网", "南方电网", "水费", "燃气", "煤气", "暖气", "供暖") to "水电物业",
        listOf("话费", "流量", "宽带", "中国移动", "中国联通", "中国电信", "广电", "充值中心") to "话费宽带",
        listOf("装修", "家装", "开锁", "换锁", "水电维修", "疏通", "安装费", "宜家", "ikea", "林氏家居") to "维修装修",

        // 人情往来
        listOf("红包", "礼金", "份子钱", "压岁钱", "随礼") to "红包礼金",
        listOf("鲜花", "花店", "礼品", "送礼", "代付", "孝敬") to "送礼代付"
    )

    private val incomeLexicon: List<Pair<List<String>, String>> = listOf(
        listOf("工资", "薪资", "发薪", "代发", "奖金", "年终奖", "绩效", "津贴", "补贴") to "工资奖金",
        listOf("理财", "收益", "分红", "利息", "余额宝", "零钱通", "基金", "闲鱼", "转转", "二手", "报销入账") to "其他收入"
    )

    suspend fun classify(
        parsed: ParsedEvent,
        categories: List<CategoryEntity>,
        rules: List<CategoryRuleEntity>,
        aiSettings: AiSettings,
        onRuleHit: (suspend (CategoryRuleEntity) -> Unit)? = null
    ): ClassificationResult {
        val targetType = if (parsed.type == TransactionType.INCOME) {
            TransactionType.INCOME.name
        } else {
            TransactionType.EXPENSE.name
        }
        val candidateCategories = categories.filter { it.type == targetType && !it.isArchived }
        val fallbackCategory = candidateCategories.find { it.name == "其他支出" || it.name == "其他收入" }
            ?: candidateCategories.first()

        val coreText = "${parsed.merchant} ${parsed.itemSummary}".trim()
        val searchHaystack = "$coreText ${parsed.sourceApp}".lowercase()

        // Layer 1: 用户个人记忆规则（0 延迟、0 流量、最高优先级）
        val matchedRule = rules
            .sortedWith(compareByDescending<CategoryRuleEntity> { it.pattern.length }.thenByDescending { it.hitCount })
            .firstOrNull { rule ->
                val p = rule.pattern.trim().lowercase()
                if (p.length < 2) return@firstOrNull false
                when (rule.matchField) {
                    "MERCHANT" -> parsed.merchant.lowercase().contains(p)
                    "ITEM" -> parsed.itemSummary.lowercase().contains(p)
                    else -> searchHaystack.contains(p)
                }
            }

        if (matchedRule != null) {
            val cat = candidateCategories.find { it.id == matchedRule.categoryId }
            if (cat != null) {
                onRuleHit?.invoke(matchedRule)
                return ClassificationResult(
                    categoryId = cat.id,
                    categoryName = cat.name,
                    confidence = 0.96f,
                    source = ClassificationSource.RULE,
                    needsReview = false
                )
            }
        }

        // Layer 2A: 端侧高覆盖中文品牌与场景词典（纯本地、0 流量、毫秒级）
        val lexicon = if (targetType == TransactionType.INCOME.name) incomeLexicon else expenseLexicon
        var bestLexiconCat: CategoryEntity? = null
        var bestLexiconScore = 0
        for ((keywords, catName) in lexicon) {
            var score = 0
            for (kw in keywords) {
                val lowerKw = kw.lowercase()
                if (coreText.lowercase().contains(lowerKw)) {
                    // 长词/精确品牌权重更高（如“扫地机器人配件” > “扫地机器人”）
                    score = maxOf(score, lowerKw.length * 10 + 20)
                }
            }
            if (score > bestLexiconScore) {
                val cat = candidateCategories.find { it.name == catName }
                if (cat != null) {
                    bestLexiconScore = score
                    bestLexiconCat = cat
                }
            }
        }
        if (bestLexiconCat != null) {
            return ClassificationResult(
                categoryId = bestLexiconCat.id,
                categoryName = bestLexiconCat.name,
                confidence = if (bestLexiconScore >= 50) 0.86f else 0.80f,
                source = ClassificationSource.BUILTIN,
                needsReview = parsed.isLowInfoPersonalTransfer
            )
        }

        // Layer 2B: 端侧自定义分类语义相似度匹配（支持用户自建分类名与描述的本地匹配）
        val semanticHit = matchCustomCategoryLocally(coreText, candidateCategories)
        if (semanticHit != null) {
            return ClassificationResult(
                categoryId = semanticHit.first.id,
                categoryName = semanticHit.first.name,
                confidence = semanticHit.second,
                source = ClassificationSource.BUILTIN,
                needsReview = parsed.isLowInfoPersonalTransfer || semanticHit.second < 0.72f
            )
        }

        // Layer 3: 可选云端 AI 兜底（默认关闭；仅当用户主动开启并填写 API Key 且本地未命中时调用）
        val hasEnoughInfoForAi = parsed.merchant.isNotBlank() || parsed.itemSummary.isNotBlank()
        if (aiSettings.enabled && aiSettings.apiKey.isNotBlank() && hasEnoughInfoForAi) {
            val reply = llmClient.classify(
                settings = aiSettings,
                categories = candidateCategories,
                merchant = parsed.merchant,
                itemSummary = parsed.itemSummary,
                sourceApp = parsed.sourceApp,
                paymentChannel = parsed.paymentChannel,
                amountYuan = formatYuan(parsed.amountCents, includeSymbol = false)
            )
            if (reply != null) {
                val matchedCat = candidateCategories.find {
                    it.name.equals(reply.categoryName, ignoreCase = true)
                }
                if (matchedCat != null) {
                    val lowConfidence = reply.confidence < 0.65f || parsed.isLowInfoPersonalTransfer
                    return ClassificationResult(
                        categoryId = matchedCat.id,
                        categoryName = matchedCat.name,
                        confidence = reply.confidence,
                        source = ClassificationSource.AI,
                        normalizedItem = reply.normalizedItem,
                        needsReview = lowConfidence
                    )
                }
            }
        }

        // 最终兜底：标记待确认，避免盲目分类污染报表
        return ClassificationResult(
            categoryId = fallbackCategory.id,
            categoryName = fallbackCategory.name,
            confidence = 0.30f,
            source = ClassificationSource.DEFAULT,
            needsReview = true
        )
    }

    /**
     * 纯端侧字符词元 / Bigram 语义打分：
     * 让用户自建的新分类（例如「宠物猫粮」「摄影器材」「咖啡豆」）无需联网也能自动命中。
     */
    private fun matchCustomCategoryLocally(
        query: String,
        candidates: List<CategoryEntity>
    ): Pair<CategoryEntity, Float>? {
        val cleanQuery = query.lowercase().replace(Regex("[\\s\\p{Punct}，。、；：（）()【】]+"), "")
        if (cleanQuery.length < 2) return null

        val parentIds = candidates.mapNotNull { it.parentId }.toSet()
        val leafCandidates = candidates.filter {
            (it.parentId != null || it.id !in parentIds) &&
                it.name != "其他支出" && it.name != "其他收入"
        }

        val queryBigrams = extractBigrams(cleanQuery)
        var bestCat: CategoryEntity? = null
        var bestScore = 0f

        for (cat in leafCandidates) {
            val cleanName = cat.name.lowercase().replace(Regex("[\\s\\p{Punct}]+"), "")
            if (cleanName.length >= 2 && cleanQuery.contains(cleanName)) {
                return cat to 0.85f
            }

            // 拆分分类描述中的中文词条
            val descTokens = cat.aiDescription
                .lowercase()
                .split("、", "，", ",", "/", " ", "（", "）", "(", ")")
                .map { it.trim() }
                .filter { it.length >= 2 }

            var score = 0f
            for (token in descTokens) {
                if (cleanQuery.contains(token)) {
                    score = maxOf(score, 0.80f)
                }
            }
            if (score < 0.70f && queryBigrams.isNotEmpty()) {
                val catText = (cleanName + descTokens.joinToString(""))
                val catBigrams = extractBigrams(catText)
                if (catBigrams.isNotEmpty()) {
                    val overlap = queryBigrams.count { it in catBigrams }
                    if (overlap >= 2) {
                        val ratio = overlap.toFloat() / minOf(queryBigrams.size, 8).toFloat()
                        score = maxOf(score, (0.58f + ratio * 0.25f).coerceAtMost(0.78f))
                    }
                }
            }
            if (score > bestScore) {
                bestScore = score
                bestCat = cat
            }
        }

        return if (bestCat != null && bestScore >= 0.68f) bestCat to bestScore else null
    }

    private fun extractBigrams(text: String): Set<String> {
        if (text.length < 2) return emptySet()
        val out = HashSet<String>(text.length)
        for (i in 0 until text.length - 1) {
            out.add(text.substring(i, i + 2))
        }
        return out
    }
}
