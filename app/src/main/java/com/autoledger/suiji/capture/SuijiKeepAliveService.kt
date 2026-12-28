package com.autoledger.suiji.capture

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.autoledger.suiji.MainActivity
import com.autoledger.suiji.R
import com.autoledger.suiji.ui.PermissionUtils

/**
 * 轻量前台守护服务：
 * 1. 以低打扰静默常驻通知（IMPORTANCE_MIN）提升进程优先级，降低澎湃OS/国产 ROM 后台查杀导致无障碍断连的概率；
 * 2. 实时反映「无障碍 + 通知读取」双引擎在线状态，异常时点通知即可直达随记。
 */
class SuijiKeepAliveService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        ensureChannel(this)
        val notification = buildNotification(this)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        }.onFailure {
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        // 若用户在随记前台直接上滑进最近任务并划掉卡片，尽量保持前台守护通知存活并巡检无障碍状态
        refreshNotificationIfRunning(applicationContext)
    }

    companion object {
        const val CHANNEL_ID = "suiji_keep_alive"
        const val NOTIFICATION_ID = 10086
        private const val ACTION_START_OR_REFRESH = "com.autoledger.suiji.action.KEEP_ALIVE_START"
        private const val ACTION_STOP = "com.autoledger.suiji.action.KEEP_ALIVE_STOP"

        fun syncState(context: Context, enabled: Boolean) {
            if (!enabled) {
                stop(context)
                return
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val granted = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED
                if (!granted) return
            }
            val intent = Intent(context, SuijiKeepAliveService::class.java).apply {
                action = ACTION_START_OR_REFRESH
            }
            runCatching {
                ContextCompat.startForegroundService(context, intent)
            }
        }

        fun refreshNotificationIfRunning(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val granted = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED
                if (!granted) return
            }
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val hasActive = nm.activeNotifications.any { it.id == NOTIFICATION_ID }
            if (hasActive) {
                ensureChannel(context)
                runCatching { nm.notify(NOTIFICATION_ID, buildNotification(context)) }
            }
        }

        fun stop(context: Context) {
            runCatching {
                context.stopService(Intent(context, SuijiKeepAliveService::class.java))
            }
        }

        private fun ensureChannel(context: Context) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (manager.getNotificationChannel(CHANNEL_ID) != null) return
            val channel = NotificationChannel(
                CHANNEL_ID,
                "自动记账后台守护",
                NotificationManager.IMPORTANCE_MIN
            ).apply {
                description = "保持随记自动记账后台存活，降低系统清理导致无障碍断开的风险（静默无打扰）"
                setShowBadge(false)
                enableVibration(false)
                setSound(null, null)
            }
            manager.createNotificationChannel(channel)
        }

        private fun buildNotification(context: Context): Notification {
            val health = PermissionUtils.checkHealth(context)
            val title = when {
                health.accessibilityRunning && health.notificationListenerEnabled ->
                    "随记 · 自动记账守护中"
                !health.accessibilityRunning ->
                    "随记 · 无障碍已掉线，点此恢复"
                else ->
                    "随记 · 自动记账后台运行中"
            }
            val body = when {
                !health.accessibilityRunning ->
                    "无障碍页面识别当前未运行，微信/京东/支付宝页面可能漏记"
                !health.notificationListenerEnabled ->
                    "通知读取未开启，银行与支付推送无法自动补全"
                else ->
                    "无障碍与通知双引擎在线 · 本地离线零上传"
            }

            val openIntent = PendingIntent.getActivity(
                context,
                NOTIFICATION_ID,
                Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            return NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(title)
                .setContentText(body)
                .setOngoing(true)
                .setSilent(true)
                .setPriority(NotificationCompat.PRIORITY_MIN)
                .setCategory(NotificationCompat.CATEGORY_SERVICE)
                .setContentIntent(openIntent)
                .build()
        }
    }
}
