package com.autoledger.suiji.capture

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.autoledger.suiji.SuijiApplication
import com.autoledger.suiji.data.model.CaptureChannel
import com.autoledger.suiji.data.model.RawCaptureEvent

class SuijiAccessibilityService : AccessibilityService() {

    private var lastProcessedTime = 0L
    // 记录最近已处理过的「支付完成页」页面内容指纹 -> 时间戳（6 小时内切回停留在后台的同一张支付成功页绝不重复触发）
    private val recentProcessedPageHashes = LinkedHashMap<Int, Long>()

    // 仅认真正的「即时付款/退款完成页」强信号；坚决不认历史订单页常见的「交易成功 / 实付款 / 已支付」
    private val triggerKeywords = listOf(
        "支付成功", "付款成功", "下单成功", "微信支付凭证",
        "退款成功", "退款到账", "还款成功", "信用卡还款成功"
    )

    // 浏览商品页、购物车、历史订单列表页、微信聊天框特征词：出现即一票否决，严防误弹
    private val rejectPageKeywords = listOf(
        "再买一单", "删除订单", "申请开票", "闲鱼转卖", "申请售后", "查看物流",
        "跳往搜索页", "我的订单", "全部订单", "待收货", "待评价", "追加评价",
        "加入购物车", "立即购买", "领券购买", "店铺推荐", "猜你喜欢",
        "历史账单", "全部账单", "按月查看",
        "按住 说话", "按住说话", "切换到按住说话", "更多功能按钮", "表情"
    )

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val pkg = event.packageName?.toString() ?: return
        if (pkg == packageName) return

        val now = System.currentTimeMillis()
        if (now - lastProcessedTime < 500L) return

        val root = rootInActiveWindow ?: return
        val rootPkg = root.packageName?.toString() ?: return
        // 严防跨窗串读：事件包名必须与当前前台活动窗口一致（避免微信后台事件误抓前台 T3/聊天软件内容）
        if (rootPkg == packageName || rootPkg != pkg) return
        val texts = ArrayList<String>(120)
        collectTexts(root, texts, depth = 0, maxDepth = 18, maxNodes = 120)

        if (texts.isEmpty()) return
        val mergedText = texts.distinct().joinToString("\n")

        val isWeChatOrAlipayBillDetail =
            pkg in setOf(EventParser.PKG_ALIPAY, EventParser.PKG_WECHAT) &&
                mergedText.contains("账单详情")

        // 闸门 1：必须包含即时付款/退款完成强信号（或微信/支付宝单笔账单详情补漏）
        if (!isWeChatOrAlipayBillDetail && triggerKeywords.none { mergedText.contains(it) }) return

        // 闸门 2：命中商品详情/历史订单/搜索页特征词 -> 一票否决
        if (rejectPageKeywords.any { mergedText.contains(it) }) return
        if (!isWeChatOrAlipayBillDetail && mergedText.contains("账单详情")) return

        // 闸门 3：页面指纹长窗防重（停留在后台的支付成功页，切出去再回来 6 小时内绝不重复抓）
        val pageFingerprint = "$pkg:${mergedText.take(260)}".hashCode()
        val dedupWindowMs = if (isWeChatOrAlipayBillDetail) 12_000L else 6L * 3600 * 1000L
        val prevTs = recentProcessedPageHashes[pageFingerprint]
        if (prevTs != null && now - prevTs < dedupWindowMs) return

        lastProcessedTime = now
        recentProcessedPageHashes[pageFingerprint] = now
        if (recentProcessedPageHashes.size > 60) {
            val oldestKey = recentProcessedPageHashes.keys.firstOrNull()
            if (oldestKey != null) recentProcessedPageHashes.remove(oldestKey)
        }

        val title = texts.firstOrNull().orEmpty()
        val appName = resolveAppName(pkg)
        val rawEvent = RawCaptureEvent(
            channel = CaptureChannel.ACCESSIBILITY,
            packageName = pkg,
            appName = appName,
            title = title,
            content = mergedText,
            timestampMillis = now
        )
        (application as? SuijiApplication)?.appGraph?.submitCaptureEvent(rawEvent)
    }

    override fun onInterrupt() {
        // No-op
    }

    private fun collectTexts(
        node: AccessibilityNodeInfo?,
        out: MutableList<String>,
        depth: Int,
        maxDepth: Int,
        maxNodes: Int
    ) {
        if (node == null || depth > maxDepth || out.size >= maxNodes) return
        val text = node.text?.toString()?.trim()
        if (!text.isNullOrBlank()) {
            out.add(text)
        } else {
            val desc = node.contentDescription?.toString()?.trim()
            if (!desc.isNullOrBlank() && desc.length <= 80) {
                out.add(desc)
            }
        }
        val childCount = node.childCount
        for (i in 0 until childCount) {
            if (out.size >= maxNodes) break
            val child = node.getChild(i)
            if (child != null) {
                collectTexts(child, out, depth + 1, maxDepth, maxNodes)
            }
        }
    }

    private fun resolveAppName(pkg: String): String {
        return runCatching {
            val info = packageManager.getApplicationInfo(pkg, 0)
            packageManager.getApplicationLabel(info).toString()
        }.getOrElse { pkg }
    }
}
