package com.autoledger.suiji.capture

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.autoledger.suiji.SuijiApplication
import com.autoledger.suiji.overlay.CaptureNotificationHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * 手机重启或覆盖升级后自动恢复后台守护服务，并巡检无障碍服务是否掉线。
 */
class SuijiBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) return

        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val app = context.applicationContext as? SuijiApplication
                val settings = app?.appGraph?.settingsRepository?.current()
                val autoEnabled = settings?.autoCaptureEnabled ?: true
                val keepAlive = settings?.keepAliveServiceEnabled ?: true
                if (autoEnabled && keepAlive) {
                    SuijiKeepAliveService.syncState(context.applicationContext, true)
                }
                if (autoEnabled) {
                    CaptureNotificationHelper.notifyAccessibilityOfflineIfNeeded(
                        context = context.applicationContext,
                        force = action == Intent.ACTION_MY_PACKAGE_REPLACED
                    )
                }
            } finally {
                pendingResult.finish()
            }
        }
    }
}
