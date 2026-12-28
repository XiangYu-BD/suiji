package com.autoledger.suiji.capture

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.autoledger.suiji.SuijiApplication
import com.autoledger.suiji.data.model.CaptureChannel
import com.autoledger.suiji.data.model.RawCaptureEvent
import com.autoledger.suiji.overlay.CaptureNotificationHelper

class SuijiNotificationListenerService : NotificationListenerService() {

    private val watchedPackages = setOf(
        EventParser.PKG_WECHAT,
        EventParser.PKG_ALIPAY,
        EventParser.PKG_JD,
        EventParser.PKG_JD_FINANCE,
        EventParser.PKG_TAOBAO,
        EventParser.PKG_MEITUAN,
        EventParser.PKG_MEITUAN_WAIMAI,
        EventParser.PKG_PDD,
        EventParser.PKG_SAMS,
        EventParser.PKG_DOUYIN,
        EventParser.PKG_UNIONPAY,
        "com.android.mms",
        "com.miui.mms",
        "com.google.android.apps.messaging",
        "cmb.pb",
        "com.cmbchina.ccd.pluto.cmbActivity",
        "com.icbc",
        "com.icbc.elife",
        "com.chinamworld.main",
        "com.chinamworld.bocmbci",
        "com.android.bankabc",
        "com.bankcomm.Bankcomm",
        "com.bankcomm.maidanba",
        "com.cgbchina.xpt",
        "com.ecitic.bank.mobile",
        "com.pingan.paces.ccms",
        "com.pingan.lifeinsurance",
        "com.cib.cibmb",
        "com.spdbccc.app",
        "com.cebbank.mobile.cemb",
        "cn.com.cmbc.newmbank"
    )

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val notification = sbn?.notification ?: return
        val pkg = sbn.packageName ?: return
        if (pkg == packageName) return
        if ((notification.flags and Notification.FLAG_ONGOING_EVENT) != 0) return
        if ((notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return
        if (pkg !in watchedPackages) return

        val extras = notification.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        val subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString().orEmpty()

        val body = listOf(bigText.ifBlank { text }, subText)
            .filter { it.isNotBlank() }
            .distinct()
            .joinToString("\n")

        if (title.isBlank() && body.isBlank()) return
        // 过滤系统前台服务常驻提示（如「“短信”正在运行 / 点按即可了解详情或停止应用」），避免刷爆采集日志
        if (title.contains("正在运行") || body.contains("点按即可了解详情或停止应用")) return

        // 借助通知监听顺手巡检无障碍服务是否掉线（带 30 分钟冷却，不刷屏）
        CaptureNotificationHelper.notifyAccessibilityOfflineIfNeeded(applicationContext)

        val appName = resolveAppName(pkg)
        val event = RawCaptureEvent(
            channel = CaptureChannel.NOTIFICATION,
            packageName = pkg,
            appName = appName,
            title = title,
            content = body,
            timestampMillis = sbn.postTime.takeIf { it > 0L } ?: System.currentTimeMillis()
        )

        (application as? SuijiApplication)?.appGraph?.submitCaptureEvent(event)
    }

    private fun resolveAppName(pkg: String): String {
        return runCatching {
            val info = packageManager.getApplicationInfo(pkg, 0)
            packageManager.getApplicationLabel(info).toString()
        }.getOrElse { pkg }
    }
}
