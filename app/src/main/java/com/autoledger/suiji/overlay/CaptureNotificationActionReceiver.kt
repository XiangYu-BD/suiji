package com.autoledger.suiji.overlay

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationManagerCompat
import com.autoledger.suiji.SuijiApplication

class CaptureNotificationActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent == null) return
        val txId = intent.getLongExtra(CaptureNotificationHelper.EXTRA_TX_ID, -1L)
        val notifId = intent.getIntExtra(CaptureNotificationHelper.EXTRA_NOTIF_ID, -1)
        if (notifId >= 0) {
            runCatching { NotificationManagerCompat.from(context).cancel(notifId) }
        }
        if (txId <= 0L) return

        val appGraph = (context.applicationContext as? SuijiApplication)?.appGraph ?: return
        when (intent.action) {
            CaptureNotificationHelper.ACTION_CONFIRM -> appGraph.confirmCapturedTransaction(txId)
            CaptureNotificationHelper.ACTION_CANCEL_DELETE -> appGraph.cancelAndDeleteCapturedTransaction(txId)
        }
    }
}
