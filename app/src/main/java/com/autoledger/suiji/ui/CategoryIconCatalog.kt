package com.autoledger.suiji.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.CardGiftcard
import androidx.compose.material.icons.rounded.Category
import androidx.compose.material.icons.rounded.Checkroom
import androidx.compose.material.icons.rounded.ChildCare
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.CreditScore
import androidx.compose.material.icons.rounded.DevicesOther
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.DirectionsSubway
import androidx.compose.material.icons.rounded.FitnessCenter
import androidx.compose.material.icons.rounded.Flight
import androidx.compose.material.icons.rounded.Handyman
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Hotel
import androidx.compose.material.icons.rounded.Icecream
import androidx.compose.material.icons.rounded.LocalCafe
import androidx.compose.material.icons.rounded.LocalGasStation
import androidx.compose.material.icons.rounded.LocalHospital
import androidx.compose.material.icons.rounded.LocalParking
import androidx.compose.material.icons.rounded.LocalTaxi
import androidx.compose.material.icons.rounded.Medication
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Payments
import androidx.compose.material.icons.rounded.PedalBike
import androidx.compose.material.icons.rounded.Pets
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.Restaurant
import androidx.compose.material.icons.rounded.Savings
import androidx.compose.material.icons.rounded.School
import androidx.compose.material.icons.rounded.ShoppingBag
import androidx.compose.material.icons.rounded.ShoppingCart
import androidx.compose.material.icons.rounded.Spa
import androidx.compose.material.icons.rounded.Storefront
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.WaterDrop
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.ui.graphics.vector.ImageVector
import com.autoledger.suiji.data.db.CategoryEntity
import com.autoledger.suiji.data.model.TransactionType

data class IconOption(
    val key: String,
    val label: String,
    val icon: ImageVector
)

object CategoryIconCatalog {

    val selectableIcons: List<IconOption> = listOf(
        IconOption("restaurant", "餐饮", Icons.Rounded.Restaurant),
        IconOption("cafe", "咖啡", Icons.Rounded.LocalCafe),
        IconOption("snack", "零食", Icons.Rounded.Icecream),
        IconOption("grocery", "生鲜", Icons.Rounded.Storefront),
        IconOption("cart", "日用", Icons.Rounded.ShoppingCart),
        IconOption("cleaning", "家居", Icons.Rounded.CleaningServices),
        IconOption("spa", "个护", Icons.Rounded.Spa),
        IconOption("car", "养车", Icons.Rounded.DirectionsCar),
        IconOption("gas", "加油", Icons.Rounded.LocalGasStation),
        IconOption("parking", "停车", Icons.Rounded.LocalParking),
        IconOption("repair", "保养", Icons.Rounded.Build),
        IconOption("taxi", "打车", Icons.Rounded.LocalTaxi),
        IconOption("subway", "地铁", Icons.Rounded.DirectionsSubway),
        IconOption("bike", "骑行", Icons.Rounded.PedalBike),
        IconOption("ai", "AI", Icons.Rounded.AutoAwesome),
        IconOption("terminal", "API", Icons.Rounded.Terminal),
        IconOption("hardware", "硬件", Icons.Rounded.Memory),
        IconOption("cloud", "云服务", Icons.Rounded.Cloud),
        IconOption("apps", "软件", Icons.Rounded.Apps),
        IconOption("devices", "家电", Icons.Rounded.DevicesOther),
        IconOption("digital", "数码", Icons.Rounded.Headphones),
        IconOption("apparel", "服饰", Icons.Rounded.Checkroom),
        IconOption("bag", "网购", Icons.Rounded.ShoppingBag),
        IconOption("child", "亲子", Icons.Rounded.ChildCare),
        IconOption("school", "教育", Icons.Rounded.School),
        IconOption("book", "书籍", Icons.AutoMirrored.Rounded.MenuBook),
        IconOption("hospital", "医疗", Icons.Rounded.LocalHospital),
        IconOption("medicine", "买药", Icons.Rounded.Medication),
        IconOption("fitness", "健身", Icons.Rounded.FitnessCenter),
        IconOption("home", "住房", Icons.Rounded.Home),
        IconOption("utility", "水电", Icons.Rounded.WaterDrop),
        IconOption("wifi", "通讯", Icons.Rounded.Wifi),
        IconOption("handyman", "维修", Icons.Rounded.Handyman),
        IconOption("flight", "旅行", Icons.Rounded.Flight),
        IconOption("hotel", "酒店", Icons.Rounded.Hotel),
        IconOption("movie", "娱乐", Icons.Rounded.Movie),
        IconOption("gift", "人情", Icons.Rounded.CardGiftcard),
        IconOption("pets", "宠物", Icons.Rounded.Pets),
        IconOption("salary", "收入", Icons.Rounded.Payments),
        IconOption("savings", "理财", Icons.Rounded.Savings),
        IconOption("other", "其他", Icons.Rounded.Category)
    )

    private val byKey: Map<String, ImageVector> = selectableIcons.associate { it.key to it.icon }

    fun iconForKey(key: String?): ImageVector? = key?.let { byKey[it] }

    fun iconForCategory(category: CategoryEntity?, parent: CategoryEntity? = null): ImageVector {
        if (category == null) return Icons.Rounded.Category
        // 优先使用显式 iconKey（排除占位默认值 "category"）
        if (category.iconKey.isNotBlank() && category.iconKey != "category") {
            byKey[category.iconKey]?.let { return it }
        }
        return inferIconByName(category.name)
            ?: parent?.let {
                if (it.iconKey.isNotBlank() && it.iconKey != "category") byKey[it.iconKey] else inferIconByName(it.name)
            }
            ?: Icons.Rounded.Category
    }

    fun iconForTransactionType(type: String, category: CategoryEntity?, parent: CategoryEntity? = null): ImageVector {
        return when (type) {
            TransactionType.REFUND.name -> Icons.Rounded.Replay
            TransactionType.REPAYMENT.name -> Icons.Rounded.CreditScore
            TransactionType.TRANSFER.name -> Icons.Rounded.SwapHoriz
            else -> iconForCategory(category, parent)
        }
    }

    private fun inferIconByName(rawName: String): ImageVector? {
        val n = rawName.lowercase()
        return when {
            n.contains("咖啡") || n.contains("奶茶") -> Icons.Rounded.LocalCafe
            n.contains("零食") || n.contains("水果") -> Icons.Rounded.Icecream
            n.contains("餐饮") || n.contains("外卖") || n.contains("正餐") || n.contains("聚餐") -> Icons.Rounded.Restaurant
            n.contains("超市") || n.contains("生鲜") || n.contains("买菜") || n.contains("山姆") -> Icons.Rounded.Storefront
            n.contains("家居") || n.contains("耗材") -> Icons.Rounded.CleaningServices
            n.contains("个护") || n.contains("美妆") || n.contains("日化") -> Icons.Rounded.Spa
            n.contains("日用") -> Icons.Rounded.ShoppingCart
            n.contains("加油") || n.contains("充电") -> Icons.Rounded.LocalGasStation
            n.contains("停车") -> Icons.Rounded.LocalParking
            n.contains("保养") || n.contains("修车") -> Icons.Rounded.Build
            n.contains("打车") || n.contains("租车") -> Icons.Rounded.LocalTaxi
            n.contains("地铁") || n.contains("公交") -> Icons.Rounded.DirectionsSubway
            n.contains("骑行") -> Icons.Rounded.PedalBike
            n.contains("交通") || n.contains("养车") -> Icons.Rounded.DirectionsCar
            n.contains("硬件") -> Icons.Rounded.Memory
            n.contains("api") -> Icons.Rounded.Terminal
            n.contains("云") || n.contains("域名") -> Icons.Rounded.Cloud
            n.contains("软件") || n.contains("会员") -> Icons.Rounded.Apps
            n.contains("ai") -> Icons.Rounded.AutoAwesome
            n.contains("家电") -> Icons.Rounded.DevicesOther
            n.contains("数码") -> Icons.Rounded.Headphones
            n.contains("服饰") || n.contains("鞋包") -> Icons.Rounded.Checkroom
            n.contains("购物") || n.contains("网购") -> Icons.Rounded.ShoppingBag
            n.contains("亲子") -> Icons.Rounded.ChildCare
            n.contains("学费") || n.contains("教育") || n.contains("课程") -> Icons.Rounded.School
            n.contains("书") -> Icons.AutoMirrored.Rounded.MenuBook
            n.contains("药") || n.contains("保健") -> Icons.Rounded.Medication
            n.contains("健身") || n.contains("运动") -> Icons.Rounded.FitnessCenter
            n.contains("医院") || n.contains("挂号") || n.contains("医疗") -> Icons.Rounded.LocalHospital
            n.contains("水电") || n.contains("物业") -> Icons.Rounded.WaterDrop
            n.contains("话费") || n.contains("宽带") || n.contains("通讯") -> Icons.Rounded.Wifi
            n.contains("维修") || n.contains("装修") -> Icons.Rounded.Handyman
            n.contains("住房") || n.contains("房租") -> Icons.Rounded.Home
            n.contains("酒店") || n.contains("民宿") -> Icons.Rounded.Hotel
            n.contains("旅行") || n.contains("火车") || n.contains("机票") -> Icons.Rounded.Flight
            n.contains("影音") || n.contains("游戏") || n.contains("娱乐") -> Icons.Rounded.Movie
            n.contains("红包") || n.contains("礼") || n.contains("人情") || n.contains("代付") -> Icons.Rounded.CardGiftcard
            n.contains("宠") -> Icons.Rounded.Pets
            n.contains("工资") || n.contains("奖金") || n.contains("收入") -> Icons.Rounded.Payments
            n.contains("其他") -> Icons.Rounded.Category
            else -> null
        }
    }
}
