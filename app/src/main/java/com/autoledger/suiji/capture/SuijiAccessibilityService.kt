package com.autoledger.suiji.capture

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.autoledger.suiji.SuijiApplication
import com.autoledger.suiji.data.model.CaptureChannel
import com.autoledger.suiji.data.model.RawCaptureEvent

class SuijiAccessibilityService : AccessibilityService() {

    private var lastProcessedTime = 0L
    private var lastContentHash = 0

    // 仅认真正的「即时付款/退款完成页」强信号；坚决不认历史订单页常见的「交易成功 / 实付款 / 已支付」
    private val triggerKeywords = listOf(
        "支付成功", "付款成功", "下单成功", "微信支付凭证",
        "退款成功", "退款到账", "还款成功", "信用卡还款成功"
    )

    // 浏览商品页、购物车、历史订单列表/详情页、微信聊天框特征词：出现即一票否决，严防误弹
    private val rejectPageKeywords = listOf(
        "再买一单", "删除订单", "申请开票", "闲鱼转卖", "申请售后", "查看物流",
        "跳往搜索页", "我的订单", "全部订单", "待收货", "待评价", "追加评价",
        "加入购物车", "立即购买", "领券购买", "店铺推荐", "猜你喜欢",
        "账单详情", "历史账单", "全部账单", "按月查看",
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

        // 闸门 1：必须包含即时付款/退款完成强信号
        if (triggerKeywords.none { mergedText.contains(it) }) return

        // 闸门 2：命中商品详情/历史订单/搜索页特征词 -> 一票否决
        if (rejectPageKeywords.any { mergedText.contains(it) }) return

        val hash = "$pkg:${mergedText.take(240)}".hashCode()
        if (hash == lastContentHash && now - lastProcessedTime < 8_000L) return

        lastProcessedTime = now
        lastContentHash = hash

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
