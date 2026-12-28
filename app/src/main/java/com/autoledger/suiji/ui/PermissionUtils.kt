package com.autoledger.suiji.ui

import android.Manifest
import android.app.Activity
import android.app.ActivityManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.autoledger.suiji.capture.SuijiAccessibilityService

data class PermissionHealth(
    val notificationListenerEnabled: Boolean,
    val accessibilityEnabled: Boolean,
    val accessibilityRunning: Boolean,
    val overlayEnabled: Boolean,
    val batteryOptimizationIgnored: Boolean,
    val postNotificationsGranted: Boolean = true
) {
    /** 系统设置里开关开着，但进程已被系统清理导致无障碍实际未绑定运行 */
    val accessibilityZombie: Boolean
        get() = accessibilityEnabled && !accessibilityRunning

    val allReady: Boolean
        get() = notificationListenerEnabled &&
            accessibilityEnabled &&
            accessibilityRunning &&
            overlayEnabled &&
            batteryOptimizationIgnored &&
            postNotificationsGranted
}

object PermissionUtils {

    fun checkHealth(context: Context): PermissionHealth {
        val notifOk = NotificationManagerCompat.getEnabledListenerPackages(context)
            .contains(context.packageName)

        val expectedService = ComponentName(context, SuijiAccessibilityService::class.java).flattenToString()
        val enabledServices = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ).orEmpty()
        val a11yOk = enabledServices.split(':').any {
            it.equals(expectedService, ignoreCase = true) ||
                it.contains("${context.packageName}/${SuijiAccessibilityService::class.java.name}", ignoreCase = true) ||
                it.contains("${context.packageName}/.capture.SuijiAccessibilityService", ignoreCase = true)
        }

        val overlayOk = Settings.canDrawOverlays(context)
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val batteryOk = pm.isIgnoringBatteryOptimizations(context.packageName)
        val postNotifOk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            NotificationManagerCompat.from(context).areNotificationsEnabled()
        }

        val a11yRunning = a11yOk && SuijiAccessibilityService.isConnected

        return PermissionHealth(
            notificationListenerEnabled = notifOk,
            accessibilityEnabled = a11yOk,
            accessibilityRunning = a11yRunning,
            overlayEnabled = overlayOk,
            batteryOptimizationIgnored = batteryOk,
            postNotificationsGranted = postNotifOk
        )
    }

    /**
     * 动态设置是否在最近任务栏隐藏随记卡片：
     * 开启后在澎湃OS/国产 ROM 一键清理或上滑清后台时不易被误杀触发 FORCE STOP 丢无障碍。
     */
    fun applyExcludeFromRecents(activity: Activity, exclude: Boolean) {
        runCatching {
            val am = activity.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return
            am.appTasks?.forEach { task ->
                task.setExcludeFromRecents(exclude)
            }
        }
    }

    fun openNotificationListenerSettings(context: Context) {
        val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
    }

    fun openAccessibilitySettings(context: Context) {
        val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
    }

    fun openOverlaySettings(context: Context) {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:${context.packageName}")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
    }

    fun openBatteryOptimizationSettings(context: Context) {
        val intent = Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:${context.packageName}")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }.onFailure {
            val fallback = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(fallback) }
        }
    }

    fun openAppDetailsSettings(context: Context) {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:${context.packageName}")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
    }

    fun openAppNotificationSettings(context: Context) {
        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }.onFailure {
            openAppDetailsSettings(context)
        }
    }

    /**
     * 按当前手机品牌动态返回保活与受限设置提示，适配全品牌安卓机型。
     */
    fun deviceBrandGuide(): Pair<String, String> {
        val brand = "${Build.MANUFACTURER} ${Build.BRAND}".lowercase()
        return when {
            brand.contains("xiaomi") || brand.contains("redmi") || brand.contains("poco") ->
                "小米 / 澎湃OS 提示" to "如无障碍或通知开关呈灰色，请先点下方「应用详情」→ 右上角「允许受限设置」，并顺手开启「自启动」与最近任务锁卡。"
            brand.contains("huawei") || brand.contains("honor") ->
                "华为 / 荣耀 提示" to "请在「应用启动管理」中将随记改为手动管理（允许自启动与后台活动），如开关受限请先在应用详情右上角允许受限设置。"
            brand.contains("oppo") || brand.contains("oneplus") || brand.contains("realme") ->
                "OPPO / 一加 / 真我 提示" to "请在「应用详情 → 耗电管理」开启「允许完全后台行为」与「允许自启动」，并在最近任务界面锁定随记。"
            brand.contains("vivo") || brand.contains("iqoo") ->
                "vivo / iQOO 提示" to "请在「应用详情 → 电池」选择「高耗电时允许后台运行」，并在「权限管理」中开启自启动与悬浮窗。"
            brand.contains("samsung") ->
                "三星 One UI 提示" to "请在「应用详情 → 电池」选择「不受限制」，避免系统深度休眠中断自动记账监听。"
            else ->
                "Android 保活提示" to "如 Android 13+ 出现无障碍/通知开关置灰，请点下方「应用详情」→ 右上角「允许受限设置」即可开启；建议同时开启桌面小组件快速记账。"
        }
    }
}
