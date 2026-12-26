package com.autoledger.suiji.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.autoledger.suiji.MainActivity
import com.autoledger.suiji.R
import com.autoledger.suiji.data.db.AppDatabase
import com.autoledger.suiji.data.model.TransactionType
import com.autoledger.suiji.data.model.formatYuan
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

class SuijiSummaryWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                updateWidgetsNow(context, appWidgetManager, appWidgetIds)
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val EXTRA_OPEN_ADD_DIALOG = "extra_open_add_dialog"

        fun requestUpdate(context: Context) {
            val appCtx = context.applicationContext
            val manager = AppWidgetManager.getInstance(appCtx)
            val ids = manager.getAppWidgetIds(ComponentName(appCtx, SuijiSummaryWidgetProvider::class.java))
            if (ids.isEmpty()) return
            CoroutineScope(Dispatchers.IO).launch {
                runCatching { updateWidgetsNow(appCtx, manager, ids) }
            }
        }

        private suspend fun updateWidgetsNow(
            context: Context,
            manager: AppWidgetManager,
            widgetIds: IntArray
        ) {
            val db = AppDatabase.getInstance(context)
            val allTx = db.transactionDao().getAll()
            val zone = ZoneId.systemDefault()
            val today = LocalDate.now(zone)
            val thisMonth = YearMonth.from(today)

            val todayNet = allTx
                .filter { Instant.ofEpochMilli(it.timestampMillis).atZone(zone).toLocalDate() == today }
                .sumOf { it.personalNetExpenseCents }
            val monthList = allTx.filter {
                YearMonth.from(Instant.ofEpochMilli(it.timestampMillis).atZone(zone)) == thisMonth
            }
            val monthNet = monthList.sumOf { it.personalNetExpenseCents }
            val monthRefunded = monthList
                .filter { it.type == TransactionType.EXPENSE.name }
                .sumOf { it.refundedCents }

            val openAppIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val openAppPending = PendingIntent.getActivity(
                context,
                1001,
                openAppIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val addIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(EXTRA_OPEN_ADD_DIALOG, true)
            }
            val addPending = PendingIntent.getActivity(
                context,
                1002,
                addIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            for (id in widgetIds) {
                val views = RemoteViews(context.packageName, R.layout.widget_suiji_summary).apply {
                    setTextViewText(R.id.widget_title, "随记 · ${thisMonth.monthValue}月净支出")
                    setTextViewText(R.id.widget_month_amount, formatYuan(monthNet))
                    setTextViewText(
                        R.id.widget_sub_info,
                        "今日 ${formatYuan(todayNet)} · 已退 ${formatYuan(monthRefunded)}"
                    )
                    setOnClickPendingIntent(R.id.widget_root, openAppPending)
                    setOnClickPendingIntent(R.id.widget_add_btn, addPending)
                }
                manager.updateAppWidget(id, views)
            }
        }
    }
}
