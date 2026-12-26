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
import com.autoledger.suiji.MainActivity
import com.autoledger.suiji.R
import com.autoledger.suiji.data.db.CategoryEntity
import com.autoledger.suiji.data.db.TransactionEntity
import com.autoledger.suiji.data.model.TransactionType
import com.autoledger.suiji.data.model.formatYuan

/**
 * 通知栏快捷横幅兜底（免悬浮窗权限即可开箱使用，支持直接点「确认」或「取消撤回」）。
 */
object CaptureNotificationHelper {

    const val CHANNEL_ID = "suiji_capture_confirm"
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
}
