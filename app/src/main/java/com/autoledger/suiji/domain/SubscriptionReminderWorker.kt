package com.autoledger.suiji.domain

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
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.autoledger.suiji.MainActivity
import com.autoledger.suiji.R
import com.autoledger.suiji.data.db.AppDatabase
import com.autoledger.suiji.data.model.SubscriptionCycle
import com.autoledger.suiji.data.model.formatYuan
import java.time.LocalDate
import java.util.concurrent.TimeUnit

/**
 * 每日轻量巡检：提前 3 天提醒即将扣费的月付/年付固定订阅（100% 本地，无网络依赖）。
 */
class SubscriptionReminderWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                applicationContext,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return Result.success()
        }

        val db = AppDatabase.getInstance(applicationContext)
        val subs = db.subscriptionDao().getAll().filter { it.isActive }
        if (subs.isEmpty()) return Result.success()

        val today = LocalDate.now()
        val upcoming = subs.mapNotNull { sub ->
            val (nextDate, daysLeft) = TagAndReimburseHelper.nextChargeDate(sub, today)
            if (daysLeft in 0L..3L) Triple(sub, nextDate, daysLeft) else null
        }
        if (upcoming.isEmpty()) return Result.success()

        ensureChannel(applicationContext)
        val openIntent = PendingIntent.getActivity(
            applicationContext,
            30001,
            Intent(applicationContext, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        upcoming.forEach { (sub, nextDate, daysLeft) ->
            val cycleLabel = if (sub.billingCycle == SubscriptionCycle.YEARLY.name) "年付" else "月付"
            val whenText = when (daysLeft) {
                0L -> "今天"
                1L -> "明天"
                else -> "${daysLeft}天后（${nextDate.monthValue}月${nextDate.dayOfMonth}日）"
            }
            val notif = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle("订阅扣费提醒：${sub.name}")
                .setContentText("预计 $whenText 扣费 ${formatYuan(sub.amountCents)}（$cycleLabel），如需取消续费请提前处理。")
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setAutoCancel(true)
                .setContentIntent(openIntent)
                .build()
            runCatching {
                NotificationManagerCompat.from(applicationContext).notify(30100 + (sub.id % 1000).toInt(), notif)
            }
        }
        return Result.success()
    }

    companion object {
        private const val CHANNEL_ID = "suiji_subscription_reminder"
        private const val WORK_NAME = "suiji_daily_subscription_reminder"

        fun scheduleDaily(context: Context) {
            val req = PeriodicWorkRequestBuilder<SubscriptionReminderWorker>(24, TimeUnit.HOURS)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                req
            )
        }

        private fun ensureChannel(context: Context) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (manager.getNotificationChannel(CHANNEL_ID) != null) return
            val channel = NotificationChannel(
                CHANNEL_ID,
                "固定订阅到期提醒",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "在月付/年付订阅即将扣费前 3 天发出本地提醒"
            }
            manager.createNotificationChannel(channel)
        }
    }
}
