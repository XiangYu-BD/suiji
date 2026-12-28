package com.autoledger.suiji.overlay

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import android.provider.Settings
import com.autoledger.suiji.MainActivity
import com.autoledger.suiji.R
import com.autoledger.suiji.data.db.CategoryEntity
import com.autoledger.suiji.data.db.TransactionEntity
import com.autoledger.suiji.data.model.TransactionType
import com.autoledger.suiji.data.model.formatYuan
import com.autoledger.suiji.ui.PermissionUtils

/**
 * 通知栏快捷横幅兜底（免悬浮窗权限即可开箱使用，支持直接点「确认」或「取消撤回」）。
 */
object CaptureNotificationHelper {

    const val CHANNEL_ID = "suiji_capture_confirm"
    const val HEALTH_ALERT_CHANNEL_ID = "suiji_health_alert"
    private const val ACCESSIBILITY_OFFLINE_NOTIF_ID = 19001
    private const val ALERT_COOLDOWN_MS = 30L * 60L * 1000L
    @Volatile
    private var lastOfflineAlertMillis = 0L

    const val ACTION_CONFIRM = "com.autoledger.suiji.ACTION_CONFIRM_TX"
    const val ACTION_CANCEL_DELETE = "com.autoledger.suiji.ACTION_CANCEL_DELETE_TX"
    const val EXTRA_TX_ID = "extra_tx_id"
    const val EXTRA_NOTIF_ID = "extra_notif_id"

    private fun ensureChannel(context: Context) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val existing = manager.getNotificationChannel(CHANNEL_ID)
        if (existing != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "自动记账快捷确认",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "识别到收支后在通知栏顶部弹出快捷确认与撤回按钮"
            enableVibration(false)
            setSound(null, null)
        }
        manager.createNotificationChannel(channel)
    }

    fun showCaptureBanner(
        context: Context,
        tx: TransactionEntity,
        category: CategoryEntity?,
        headerBadge: String? = null,
        timeoutSeconds: Int = 8
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }

        ensureChannel(context)
        val notifId = (20000 + (tx.id % 10000)).toInt()
        val isRefund = tx.type == TransactionType.REFUND.name
        val sign = when (tx.type) {
            TransactionType.EXPENSE.name -> "-"
            TransactionType.REFUND.name, TransactionType.INCOME.name -> "+"
            else -> ""
        }
        val titlePrefix = headerBadge ?: if (isRefund) "退款冲抵" else (category?.name ?: "随记入账")
        val title = "$titlePrefix  $sign${formatYuan(tx.amountCents)}"
        val body = buildString {
            append(tx.displayTitle)
            if (tx.paymentMethodDetail.isNotBlank()) {
                append(" · ")
                append(tx.paymentMethodDetail)
            }
            if (tx.needsReview) {
                append("（建议核对分类）")
            }
        }

        val openAppIntent = PendingIntent.getActivity(
            context,
            notifId,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val confirmIntent = PendingIntent.getBroadcast(
            context,
            notifId * 2,
            Intent(context, CaptureNotificationActionReceiver::class.java).apply {
                action = ACTION_CONFIRM
                putExtra(EXTRA_TX_ID, tx.id)
                putExtra(EXTRA_NOTIF_ID, notifId)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val cancelIntent = PendingIntent.getBroadcast(
            context,
            notifId * 2 + 1,
            Intent(context, CaptureNotificationActionReceiver::class.java).apply {
                action = ACTION_CANCEL_DELETE
                putExtra(EXTRA_TX_ID, tx.id)
                putExtra(EXTRA_NOTIF_ID, notifId)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notif = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(body)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setAutoCancel(true)
            .setTimeoutAfter(timeoutSeconds.coerceIn(5, 30) * 1000L)
            .setContentIntent(openAppIntent)
            .addAction(0, "取消撤回", cancelIntent)
            .addAction(0, "确认入库", confirmIntent)
            .build()

        runCatching {
            NotificationManagerCompat.from(context).notify(notifId, notif)
        }
    }

    private fun ensureHealthAlertChannel(context: Context) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (manager.getNotificationChannel(HEALTH_ALERT_CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            HEALTH_ALERT_CHANNEL_ID,
            "自动记账掉线提醒",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "当系统后台清理导致随记无障碍服务掉线时，第一时间提醒一键恢复"
            enableVibration(true)
        }
        manager.createNotificationChannel(channel)
    }

    /**
     * 巡检无障碍服务存活状态：若已关闭或被系统清理导致进程解绑，发送一条可一键跳转系统无障碍设置的提醒通知。
     */
    fun notifyAccessibilityOfflineIfNeeded(context: Context, force: Boolean = false) {
        val health = PermissionUtils.checkHealth(context)
        if (health.accessibilityRunning) {
            clearAccessibilityOfflineAlert(context)
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }
        val now = System.currentTimeMillis()
        if (!force && now - lastOfflineAlertMillis < ALERT_COOLDOWN_MS) return
        lastOfflineAlertMillis = now

        ensureHealthAlertChannel(context)
        val jumpAccessibility = PendingIntent.getActivity(
            context,
            ACCESSIBILITY_OFFLINE_NOTIF_ID,
            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val detailText = if (health.accessibilityZombie) {
            "系统开关仍开着，但服务进程已被后台清理断开。点此去无障碍页重新开关一次即可恢复。"
        } else {
            "自动记账无障碍权限已关闭，微信/京东/支付宝支付页可能漏记。点此一键去开启。"
        }

        val notif = NotificationCompat.Builder(context, HEALTH_ALERT_CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("随记无障碍已掉线，点此一键恢复")
            .setContentText(detailText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(detailText))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ERROR)
            .setAutoCancel(true)
            .setContentIntent(jumpAccessibility)
            .addAction(0, "去开启无障碍", jumpAccessibility)
            .build()

        runCatching {
            NotificationManagerCompat.from(context).notify(ACCESSIBILITY_OFFLINE_NOTIF_ID, notif)
        }
    }

    fun clearAccessibilityOfflineAlert(context: Context) {
        runCatching {
            NotificationManagerCompat.from(context).cancel(ACCESSIBILITY_OFFLINE_NOTIF_ID)
        }
    }
}
