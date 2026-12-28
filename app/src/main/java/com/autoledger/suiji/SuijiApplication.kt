package com.autoledger.suiji

import android.app.Application
import com.autoledger.suiji.backup.WebDavBackupManager
import com.autoledger.suiji.capture.SuijiKeepAliveService
import com.autoledger.suiji.data.RoomLedgerStorage
import com.autoledger.suiji.data.db.AppDatabase
import com.autoledger.suiji.data.model.CaptureOutcome
import com.autoledger.suiji.data.model.ClassificationSource
import com.autoledger.suiji.data.model.RawCaptureEvent
import com.autoledger.suiji.data.model.ReimburseStatus
import com.autoledger.suiji.data.model.TransactionStatus
import com.autoledger.suiji.domain.TagAndReimburseHelper
import com.autoledger.suiji.data.prefs.SettingsRepository
import com.autoledger.suiji.domain.BillCsvImporter
import com.autoledger.suiji.domain.LegacyDataOrganizer
import com.autoledger.suiji.domain.OpenAiCompatibleLlmClient
import com.autoledger.suiji.domain.ReceiptVisionClient
import com.autoledger.suiji.domain.SmartClassifier
import com.autoledger.suiji.domain.SubscriptionReminderWorker
import com.autoledger.suiji.domain.TransactionIngestionEngine
import com.autoledger.suiji.domain.XiaomiBillImporter
import com.autoledger.suiji.overlay.CaptureNotificationHelper
import com.autoledger.suiji.overlay.QuickBubbleOverlayManager
import com.autoledger.suiji.widget.SuijiSummaryWidgetProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class AppGraph(private val application: Application) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val database = AppDatabase.getInstance(application)
    val storage = RoomLedgerStorage(database)
    val settingsRepository = SettingsRepository(application)
    val llmClient = OpenAiCompatibleLlmClient()
    val receiptVisionClient = ReceiptVisionClient()
    val classifier = SmartClassifier(llmClient)
    val ingestionEngine = TransactionIngestionEngine(
        storage = storage,
        classifier = classifier,
        aiSettingsProvider = { settingsRepository.current().ai }
    )
    val billCsvImporter = BillCsvImporter(storage, ingestionEngine, classifier)
    val xiaomiBillImporter = XiaomiBillImporter(storage) { storage.insertCategory(it) }
    val legacyDataOrganizer = LegacyDataOrganizer(storage)
    val bubbleOverlay = QuickBubbleOverlayManager(application)
    val webDavBackupManager = WebDavBackupManager(application, storage, settingsRepository)

    init {
        scope.launch {
            AppDatabase.seedDefaultsIfNeeded(database)
            val s = settingsRepository.current()
            if (s.autoCaptureEnabled && s.keepAliveServiceEnabled) {
                SuijiKeepAliveService.syncState(application, true)
            }
        }
        runCatching { SubscriptionReminderWorker.scheduleDaily(application) }
    }

    fun submitCaptureEvent(event: RawCaptureEvent) {
        scope.launch {
            val settings = settingsRepository.current()
            if (!settings.autoCaptureEnabled) return@launch

            val result = ingestionEngine.ingest(event)
            val tx = result.transaction ?: return@launch

            val shouldNotifyBubble = settings.bubbleEnabled && result.outcome in setOf(
                CaptureOutcome.CREATED,
                CaptureOutcome.REFUND_MATCHED,
                CaptureOutcome.REFUND_UNMATCHED
            )

            if (shouldNotifyBubble) {
                val categories = storage.getActiveCategories()
                val cards = storage.getActiveCreditCards()
                val curCat = categories.find { it.id == tx.categoryId }
                val curCard = cards.find { it.id == tx.creditCardId }
                val isBillBackfill = tx.mergedSources.contains("(账单详情)")
                val dateLabel = java.time.Instant.ofEpochMilli(tx.timestampMillis)
                    .atZone(java.time.ZoneId.systemDefault())
                    .toLocalDate()
                    .let { "${it.monthValue}月${it.dayOfMonth}日" }
                val badge = when {
                    result.outcome == CaptureOutcome.REFUND_MATCHED -> "退款已自动冲抵"
                    result.outcome == CaptureOutcome.REFUND_UNMATCHED -> "退款待关联原单"
                    isBillBackfill -> "漏记补录 · $dateLabel · 点确认入库"
                    else -> null
                }
                // 账单详情补漏强制走「手动点确认才入库」，随便翻旧账单绝不误记
                val effectiveAutoConfirm = if (isBillBackfill) false else settings.autoConfirmOnTimeout

                if (bubbleOverlay.canDrawOverlay()) {
                    bubbleOverlay.showTransactionBubble(
                        transaction = tx,
                        currentCategory = curCat,
                        categories = categories,
                        currentCard = curCard,
                        cards = cards,
                        durationSeconds = if (isBillBackfill) maxOf(6, settings.bubbleDurationSeconds) else settings.bubbleDurationSeconds,
                        customOffsetYDp = settings.bubbleOffsetYDp,
                        autoConfirmOnTimeout = effectiveAutoConfirm,
                        headerBadge = badge,
                        onOffsetYChanged = { newYDp ->
                            scope.launch { settingsRepository.updateBubbleOffsetYDp(newYDp) }
                        },
                        onSelectCategory = { pickedCat ->
                            scope.launch {
                                val latest = storage.getTransactionById(tx.id) ?: return@launch
                                val parentCat = pickedCat.parentId?.let { pid -> categories.find { it.id == pid } }
                                val defaultPct = maxOf(pickedCat.defaultReimbursePercent, parentCat?.defaultReimbursePercent ?: 0)
                                val applyReimb = defaultPct > 0 && latest.reimburseStatus == ReimburseStatus.NONE.name && latest.netExpenseCents > 0L
                                val updated = latest.copy(
                                    categoryId = pickedCat.id,
                                    needsReview = false,
                                    classificationSource = ClassificationSource.MANUAL.name,
                                    reimbursePercent = if (applyReimb) defaultPct else latest.reimbursePercent,
                                    reimburseAmountCents = if (applyReimb) TagAndReimburseHelper.calcReimburseAmountCents(latest.netExpenseCents, defaultPct) else latest.reimburseAmountCents,
                                    reimburseStatus = if (applyReimb) ReimburseStatus.PENDING.name else latest.reimburseStatus,
                                    tags = if (applyReimb) TagAndReimburseHelper.mergeTags(latest.tags, listOf("#公司报销")) else latest.tags,
                                    updatedAtMillis = System.currentTimeMillis()
                                )
                                storage.updateTransaction(updated)
                                ingestionEngine.learnRuleFromUserEdit(updated, pickedCat.id)
                                triggerAutoBackupIfEnabled()
                            }
                        },
                        onSelectCard = { pickedCard ->
                            scope.launch {
                                val latest = storage.getTransactionById(tx.id) ?: return@launch
                                storage.updateTransaction(
                                    latest.copy(
                                        creditCardId = pickedCard?.id,
                                        paymentMethodDetail = pickedCard?.displayLabel ?: latest.paymentMethodDetail,
                                        updatedAtMillis = System.currentTimeMillis()
                                    )
                                )
                                triggerAutoBackupIfEnabled()
                            }
                        },
                        onConfirm = {
                            confirmCapturedTransaction(tx.id)
                        },
                        onCancelDelete = {
                            cancelAndDeleteCapturedTransaction(tx.id)
                        }
                    )
                } else if (settings.notificationFallbackEnabled) {
                    CaptureNotificationHelper.showCaptureBanner(
                        context = application,
                        tx = tx,
                        category = curCat,
                        headerBadge = badge,
                        timeoutSeconds = maxOf(8, settings.bubbleDurationSeconds)
                    )
                }
            }

            if (result.outcome != CaptureOutcome.IGNORED && result.outcome != CaptureOutcome.ERROR) {
                triggerAutoBackupIfEnabled()
            }
        }
    }

    fun confirmCapturedTransaction(txId: Long) {
        scope.launch {
            val latest = storage.getTransactionById(txId) ?: return@launch
            if (latest.needsReview) {
                storage.updateTransaction(
                    latest.copy(needsReview = false, updatedAtMillis = System.currentTimeMillis())
                )
            }
            triggerAutoBackupIfEnabled()
        }
    }

    fun cancelAndDeleteCapturedTransaction(txId: Long) {
        scope.launch {
            val latest = storage.getTransactionById(txId) ?: return@launch
            ingestionEngine.revertLinkedRefundBeforeDelete(latest)
            storage.deleteTransactionById(latest.id)
            triggerAutoBackupIfEnabled()
        }
    }

    suspend fun triggerAutoBackupIfEnabled() {
        SuijiSummaryWidgetProvider.requestUpdate(application)
        val webDav = settingsRepository.current().webDav
        if (webDav.enabled && webDav.url.isBlank().not()) {
            webDavBackupManager.scheduleAutoBackup(webDav.wifiOnly)
        }
    }
}

class SuijiApplication : Application() {
    lateinit var appGraph: AppGraph
        private set

    override fun onCreate() {
        super.onCreate()
        appGraph = AppGraph(this)
    }
}
