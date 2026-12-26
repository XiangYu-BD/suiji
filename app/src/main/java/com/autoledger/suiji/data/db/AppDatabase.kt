package com.autoledger.suiji.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.autoledger.suiji.data.model.TransactionType

@Database(
    entities = [
        CategoryEntity::class,
        CreditCardEntity::class,
        TransactionEntity::class,
        SubscriptionEntity::class,
        CategoryRuleEntity::class,
        CaptureLogEntity::class
    ],
    version = 2,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun categoryDao(): CategoryDao
    abstract fun creditCardDao(): CreditCardDao
    abstract fun transactionDao(): TransactionDao
    abstract fun subscriptionDao(): SubscriptionDao
    abstract fun categoryRuleDao(): CategoryRuleDao
    abstract fun captureLogDao(): CaptureLogDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE categories ADD COLUMN parentId INTEGER DEFAULT NULL")
                db.execSQL("ALTER TABLE categories ADD COLUMN defaultReimbursePercent INTEGER NOT NULL DEFAULT 0")

                db.execSQL("ALTER TABLE transactions ADD COLUMN tags TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE transactions ADD COLUMN reimbursePercent INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE transactions ADD COLUMN reimburseAmountCents INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE transactions ADD COLUMN reimburseStatus TEXT NOT NULL DEFAULT 'NONE'")
                db.execSQL("ALTER TABLE transactions ADD COLUMN splitGroupId TEXT NOT NULL DEFAULT ''")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `subscriptions` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `name` TEXT NOT NULL,
                        `amountCents` INTEGER NOT NULL,
                        `billingCycle` TEXT NOT NULL,
                        `billingDay` INTEGER NOT NULL,
                        `billingMonth` INTEGER NOT NULL,
                        `categoryId` INTEGER,
                        `creditCardId` INTEGER,
                        `reimbursePercent` INTEGER NOT NULL,
                        `note` TEXT NOT NULL,
                        `isActive` INTEGER NOT NULL,
                        `updatedAtMillis` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "suiji_ledger.db"
                )
                    .addMigrations(MIGRATION_1_2)
                    .build()
                    .also { INSTANCE = it }
            }
        }

        suspend fun seedDefaultsIfNeeded(db: AppDatabase) {
            if (db.categoryDao().count() > 0) return
            val dao = db.categoryDao()
            for (spec in standardTaxonomy()) {
                val parentId = dao.insert(
                    CategoryEntity(
                        name = spec.name,
                        type = spec.type.name,
                        colorHex = spec.colorHex,
                        aiDescription = spec.aiDescription,
                        sortOrder = spec.sortOrder,
                        parentId = null,
                        defaultReimbursePercent = spec.defaultReimbursePercent
                    )
                )
                spec.children.forEachIndexed { idx, child ->
                    dao.insert(
                        CategoryEntity(
                            name = child.name,
                            type = spec.type.name,
                            colorHex = spec.colorHex,
                            aiDescription = child.aiDescription,
                            sortOrder = spec.sortOrder * 10 + idx + 1,
                            parentId = parentId,
                            defaultReimbursePercent = child.defaultReimbursePercent
                        )
                    )
                }
            }
        }

        /**
         * 保留此方法兼容单元测试（提供标准二级分类平铺初始集合，含 parentId）。
         */
        fun defaultCategories(): List<CategoryEntity> {
            val out = mutableListOf<CategoryEntity>()
            var nextId = 1L
            for (spec in standardTaxonomy()) {
                val pid = nextId++
                out.add(
                    CategoryEntity(
                        id = pid,
                        name = spec.name,
                        type = spec.type.name,
                        colorHex = spec.colorHex,
                        aiDescription = spec.aiDescription,
                        sortOrder = spec.sortOrder,
                        parentId = null,
                        defaultReimbursePercent = spec.defaultReimbursePercent
                    )
                )
                spec.children.forEachIndexed { idx, child ->
                    out.add(
                        CategoryEntity(
                            id = nextId++,
                            name = child.name,
                            type = spec.type.name,
                            colorHex = spec.colorHex,
                            aiDescription = child.aiDescription,
                            sortOrder = spec.sortOrder * 10 + idx + 1,
                            parentId = pid,
                            defaultReimbursePercent = child.defaultReimbursePercent
                        )
                    )
                }
            }
            return out
        }

        data class SubCategorySpec(
            val name: String,
            val aiDescription: String,
            val defaultReimbursePercent: Int = 0
        )

        data class MajorCategorySpec(
            val name: String,
            val type: TransactionType,
            val colorHex: String,
            val aiDescription: String,
            val sortOrder: Int,
            val defaultReimbursePercent: Int = 0,
            val children: List<SubCategorySpec> = emptyList()
        )

        fun standardTaxonomy(): List<MajorCategorySpec> = listOf(
            MajorCategorySpec(
                name = "餐饮",
                type = TransactionType.EXPENSE,
                colorHex = "#FF7043",
                aiDescription = "外卖、堂食、早午晚餐、咖啡奶茶、零食水果、聚餐",
                sortOrder = 1,
                children = listOf(
                    SubCategorySpec("正餐外卖", "早午晚餐、外卖、快餐、饭店、食堂、面馆"),
                    SubCategorySpec("咖啡奶茶", "咖啡、瑞幸、星巴克、奶茶、茶饮、饮品"),
                    SubCategorySpec("零食水果", "水果店、百果园、零食、烘焙面包、甜品"),
                    SubCategorySpec("聚餐请客", "火锅、烧烤、聚会请客、餐厅大餐")
                )
            ),
            MajorCategorySpec(
                name = "日用生鲜",
                type = TransactionType.EXPENSE,
                colorHex = "#43A047",
                aiDescription = "超市生鲜买菜、山姆/盒马/永辉/1号会员店采购、家居清洁耗材、个护日化",
                sortOrder = 2,
                children = listOf(
                    SubCategorySpec("超市生鲜", "山姆、盒马、永辉、1号会员店、叮咚买菜、菜市场、生鲜牛奶超市日百"),
                    SubCategorySpec("家居耗材", "纸巾、清洁剂、扫地机器人耗材配件、收纳、五金杂货"),
                    SubCategorySpec("个护日化", "洗发水、沐浴露、护肤日化、理发、洗衣")
                )
            ),
            MajorCategorySpec(
                name = "交通养车",
                type = TransactionType.EXPENSE,
                colorHex = "#039BE5",
                aiDescription = "加油充电、停车费、保养修车、过路费、打车、公交地铁、骑行费",
                sortOrder = 3,
                children = listOf(
                    SubCategorySpec("加油充电", "中石化、中石油、汽车加油、新能源充电"),
                    SubCategorySpec("停车费", "商场停车、小区停车、路边停车、广场停车费"),
                    SubCategorySpec("保养修车", "汽车保养、洗车、维修、车险、车品"),
                    SubCategorySpec("打车租车", "滴滴、高德打车、网约车、出租车、租车"),
                    SubCategorySpec("公交地铁", "地铁、公交、刷卡乘车"),
                    SubCategorySpec("骑行费", "共享单车、哈啰、青桔、美团单车骑行费")
                )
            ),
            MajorCategorySpec(
                name = "AI与效率工具",
                type = TransactionType.EXPENSE,
                colorHex = "#00897B",
                aiDescription = "AI API充值、AI对话编程订阅、智能硬件、云服务器域名、效率软件与会员",
                sortOrder = 4,
                defaultReimbursePercent = 0,
                children = listOf(
                    SubCategorySpec("API充值", "大模型 API 额度充值与调用费用", defaultReimbursePercent = 0),
                    SubCategorySpec("AI订阅", "AI 对话、编程与效率工具订阅服务", defaultReimbursePercent = 0),
                    SubCategorySpec("AI硬件", "智能硬件、开发板、外设与智能设备", defaultReimbursePercent = 0),
                    SubCategorySpec("云服务域名", "域名注册续费、VPS、云主机与存储服务", defaultReimbursePercent = 0),
                    SubCategorySpec("软件会员", "效率软件、云盘、影音剪辑与应用商店会员", defaultReimbursePercent = 0)
                )
            ),
            MajorCategorySpec(
                name = "购物家电",
                type = TransactionType.EXPENSE,
                colorHex = "#5C6BC0",
                aiDescription = "生活家电、数码产品与配件、服饰鞋包、美妆及其他网购消费",
                sortOrder = 5,
                children = listOf(
                    SubCategorySpec("生活家电", "扫地机器人整机、大小家电、厨电、家居设备"),
                    SubCategorySpec("数码配件", "手机电脑、耳机、充电器、路由器、数据线、数码外设"),
                    SubCategorySpec("服饰鞋包", "衣服、裤子、鞋帽、箱包、配饰"),
                    SubCategorySpec("其他网购", "京东、淘宝、拼多多、抖音其他通用网购")
                )
            ),
            MajorCategorySpec(
                name = "亲子教育",
                type = TransactionType.EXPENSE,
                colorHex = "#EC407A",
                aiDescription = "亲子用品、玩具、兴趣班、学费课程、书籍资料",
                sortOrder = 6,
                children = listOf(
                    SubCategorySpec("亲子开销", "孩子玩具、游乐、母婴儿童用品、亲子活动"),
                    SubCategorySpec("学费课程", "学费、培训班、网课、学习订阅"),
                    SubCategorySpec("书籍资料", "买书、电子书、学习资料")
                )
            ),
            MajorCategorySpec(
                name = "医疗健康",
                type = TransactionType.EXPENSE,
                colorHex = "#E53935",
                aiDescription = "医院挂号看病、药店买药、体检、牙科眼科、健身运动",
                sortOrder = 7,
                children = listOf(
                    SubCategorySpec("医院挂号", "医院挂号、诊疗、住院、检查、牙科眼科"),
                    SubCategorySpec("买药保健", "药店买药、保健品、医疗器械"),
                    SubCategorySpec("运动健身", "健身房、球馆、游泳、运动装备")
                )
            ),
            MajorCategorySpec(
                name = "住房通讯",
                type = TransactionType.EXPENSE,
                colorHex = "#8D6E63",
                aiDescription = "房租房贷、物业水电燃气、话费流量、家庭宽带、维修装修",
                sortOrder = 8,
                children = listOf(
                    SubCategorySpec("水电物业", "电费、水费、燃气费、物业费、房租房贷"),
                    SubCategorySpec("话费宽带", "手机话费、流量包、宽带费"),
                    SubCategorySpec("维修装修", "家装维修、换锁、家电安装维修")
                )
            ),
            MajorCategorySpec(
                name = "旅行娱乐",
                type = TransactionType.EXPENSE,
                colorHex = "#AB47BC",
                aiDescription = "机票高铁旅行交通、酒店住宿、景区门票、电影游戏、视频音乐会员",
                sortOrder = 9,
                children = listOf(
                    SubCategorySpec("旅行交通", "火车票、12306、机票、旅行打车、小火车"),
                    SubCategorySpec("酒店门票", "酒店住宿、民宿、景区门票、乐园"),
                    SubCategorySpec("影音游戏", "电影票、游戏、视频音乐会员、KTV")
                )
            ),
            MajorCategorySpec(
                name = "人情往来",
                type = TransactionType.EXPENSE,
                colorHex = "#FB8C00",
                aiDescription = "微信红包、婚礼礼金、送礼、孝敬长辈、代付",
                sortOrder = 10,
                children = listOf(
                    SubCategorySpec("红包礼金", "红包、礼金、份子钱"),
                    SubCategorySpec("送礼代付", "送礼、亲友往来、代付")
                )
            ),
            MajorCategorySpec(
                name = "其他支出",
                type = TransactionType.EXPENSE,
                colorHex = "#78909C",
                aiDescription = "无法归入上述类别的零散支出",
                sortOrder = 99
            ),
            MajorCategorySpec(
                name = "工资奖金",
                type = TransactionType.INCOME,
                colorHex = "#2E7D32",
                aiDescription = "工资、奖金、补贴入账",
                sortOrder = 101
            ),
            MajorCategorySpec(
                name = "其他收入",
                type = TransactionType.INCOME,
                colorHex = "#00ACC1",
                aiDescription = "理财收益、二手转卖、其他收入",
                sortOrder = 102
            )
        )
    }
}
