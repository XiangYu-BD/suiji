package com.autoledger.suiji.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.autoledger.suiji.SuijiApplication
import com.autoledger.suiji.capture.EventParser
import com.autoledger.suiji.data.db.CaptureLogEntity
import com.autoledger.suiji.data.db.CategoryEntity
import com.autoledger.suiji.data.db.CategoryRuleEntity
import com.autoledger.suiji.data.db.CreditCardEntity
import com.autoledger.suiji.data.db.SubscriptionEntity
import com.autoledger.suiji.data.db.TransactionEntity
import com.autoledger.suiji.data.model.AiSettings
import com.autoledger.suiji.data.model.AppSettings
import com.autoledger.suiji.data.model.CaptureChannel
import com.autoledger.suiji.data.model.ClassificationSource
import com.autoledger.suiji.data.model.RawCaptureEvent
import com.autoledger.suiji.data.model.ReimburseStatus
import com.autoledger.suiji.data.model.SubscriptionCycle
import com.autoledger.suiji.data.model.TransactionStatus
import com.autoledger.suiji.data.model.TransactionType
import com.autoledger.suiji.data.model.WebDavSettings
import com.autoledger.suiji.domain.BillCsvParser
import com.autoledger.suiji.domain.CsvBillSource
import com.autoledger.suiji.domain.TagAndReimburseHelper
import com.autoledger.suiji.domain.TransactionIngestionEngine
import com.autoledger.suiji.domain.VisionReceiptDraft
import com.autoledger.suiji.domain.XiaomiXlsxParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.zip.ZipInputStream

data class DialogStatusFeedback(
    val isSuccess: Boolean,
    val message: String
)

data class ToastEvent(
    val message: String,
    val undoTransaction: TransactionEntity? = null
)

data class MainUiState(
    val transactions: List<TransactionEntity> = emptyList(),
    val categories: List<CategoryEntity> = emptyList(),
    val creditCards: List<CreditCardEntity> = emptyList(),
    val subscriptions: List<SubscriptionEntity> = emptyList(),
    val rules: List<CategoryRuleEntity> = emptyList(),
    val captureLogs: List<CaptureLogEntity> = emptyList(),
    val settings: AppSettings = AppSettings(),
    val isBusy: Boolean = false
)

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val graph = (application as SuijiApplication).appGraph
    private val storage = graph.storage
    private val settingsRepo = graph.settingsRepository
    private val engine = graph.ingestionEngine

    private val busyFlow = MutableStateFlow(false)
    private val _toastMessages = MutableSharedFlow<ToastEvent>(extraBufferCapacity = 8)
    val toastMessages = _toastMessages.asSharedFlow()

    private val _aiTestFeedback = MutableStateFlow<DialogStatusFeedback?>(null)
    val aiTestFeedback: StateFlow<DialogStatusFeedback?> = _aiTestFeedback.asStateFlow()

    private val _webDavTestFeedback = MutableStateFlow<DialogStatusFeedback?>(null)
    val webDavTestFeedback: StateFlow<DialogStatusFeedback?> = _webDavTestFeedback.asStateFlow()

    private val _visionDraft = MutableStateFlow<VisionReceiptDraft?>(null)
    val visionDraft: StateFlow<VisionReceiptDraft?> = _visionDraft.asStateFlow()

    private val _visionBatchDrafts = MutableStateFlow<List<VisionReceiptDraft>>(emptyList())
    val visionBatchDrafts: StateFlow<List<VisionReceiptDraft>> = _visionBatchDrafts.asStateFlow()

    private val _isVisionLoading = MutableStateFlow(false)
    val isVisionLoading: StateFlow<Boolean> = _isVisionLoading.asStateFlow()

    private val _csvImportReport = MutableStateFlow<String?>(null)
    val csvImportReport: StateFlow<String?> = _csvImportReport.asStateFlow()

    private val _pendingXiaomiZipUri = MutableStateFlow<Uri?>(null)
    val pendingXiaomiZipUri: StateFlow<Uri?> = _pendingXiaomiZipUri.asStateFlow()

    val uiState: StateFlow<MainUiState> = combine(
        storage.transactionsFlow,
        storage.categoriesFlow,
        storage.creditCardsFlow,
        storage.subscriptionsFlow,
        storage.rulesFlow,
        storage.captureLogsFlow,
        settingsRepo.settingsFlow,
        busyFlow
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        MainUiState(
            transactions = values[0] as List<TransactionEntity>,
            categories = values[1] as List<CategoryEntity>,
            creditCards = values[2] as List<CreditCardEntity>,
            subscriptions = values[3] as List<SubscriptionEntity>,
            rules = values[4] as List<CategoryRuleEntity>,
            captureLogs = values[5] as List<CaptureLogEntity>,
            settings = values[6] as AppSettings,
            isBusy = values[7] as Boolean
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), MainUiState())

    private fun toast(msg: String, undoTx: TransactionEntity? = null) {
        _toastMessages.tryEmit(ToastEvent(msg, undoTx))
    }

    fun clearAiTestFeedback() {
        _aiTestFeedback.value = null
    }

    fun clearWebDavTestFeedback() {
        _webDavTestFeedback.value = null
    }

    fun dismissVisionDraft() {
        _visionDraft.value = null
    }

    fun dismissVisionBatchDrafts() {
        _visionBatchDrafts.value = emptyList()
    }

    fun openSingleVisionDraftFromBatch(draft: VisionReceiptDraft) {
        _visionBatchDrafts.value = _visionBatchDrafts.value.filterNot { it === draft }
        _visionDraft.value = draft
    }

    private suspend fun resolveOrAutoRegisterCardFromOcr(
        existingCardId: Long?,
        bankHint: String?,
        last4: String?
    ): CreditCardEntity? {
        val cards = storage.getActiveCreditCards()
        if (existingCardId != null) {
            cards.find { it.id == existingCardId }?.let { return it }
        }
        val cleanLast4 = last4?.filter(Char::isDigit).orEmpty()
        if (cleanLast4.length == 4) {
            cards.firstOrNull { it.last4 == cleanLast4 }?.let { return it }
        }
        val cleanBank = bankHint?.trim().orEmpty()
        if (cleanBank.length >= 2 && cleanLast4.length == 4) {
            val newCard = CreditCardEntity(
                bankName = cleanBank,
                cardName = "${cleanBank}信用卡",
                last4 = cleanLast4,
                billingDay = 10,
                repaymentDay = 28,
                isDefault = cards.isEmpty(),
                isArchived = false
            )
            val id = storage.insertCreditCard(newCard)
            if (id > 0L) return newCard.copy(id = id)
        }
        return null
    }

    fun mergeVisionDraftIntoExisting(
        existingTxId: Long,
        draft: VisionReceiptDraft,
        categoryId: Long?,
        creditCardId: Long?,
        merchant: String,
        itemSummary: String,
        note: String
    ) {
        viewModelScope.launch {
            val orig = storage.getTransactionById(existingTxId)
            if (orig == null) {
                toast("未找到原账单，请直接保存为新账单")
                return@launch
            }
            val card = resolveOrAutoRegisterCardFromOcr(creditCardId ?: orig.creditCardId, draft.bankHint, draft.cardLast4)
            val nextMethod = when {
                card != null -> card.displayLabel
                draft.paymentMethodDetail.isNotBlank() -> draft.paymentMethodDetail
                !draft.bankHint.isNullOrBlank() && !draft.cardLast4.isNullOrBlank() -> "${draft.bankHint}信用卡(${draft.cardLast4})"
                orig.paymentMethodDetail.isNotBlank() -> orig.paymentMethodDetail
                else -> ""
            }
            val nextSources = if (orig.mergedSources.contains(draft.sourceLabel)) {
                orig.mergedSources
            } else if (orig.mergedSources.isBlank()) {
                draft.sourceLabel
            } else {
                "${orig.mergedSources} + ${draft.sourceLabel}"
            }
            val updated = orig.copy(
                categoryId = categoryId ?: orig.categoryId,
                creditCardId = card?.id ?: orig.creditCardId,
                paymentMethodDetail = nextMethod,
                merchant = merchant.trim().ifBlank { orig.merchant },
                itemSummary = itemSummary.trim().ifBlank { orig.itemSummary },
                note = note.trim().ifBlank { orig.note },
                mergedSources = nextSources,
                needsReview = false,
                updatedAtMillis = System.currentTimeMillis()
            )
            storage.updateTransaction(updated)
            _visionDraft.value = null
            graph.triggerAutoBackupIfEnabled()
            toast("已合并补全原账单（未重复记账）")
        }
    }

    fun importVisionBatchDrafts(drafts: List<VisionReceiptDraft>) {
        if (drafts.isEmpty()) return
        viewModelScope.launch {
            val cats = uiState.value.categories
            val zone = java.time.ZoneId.systemDefault()
            val today = java.time.LocalDate.now(zone)
            val nowTime = java.time.LocalTime.now(zone)
            var count = 0
            for (draft in drafts) {
                val matchedCat = cats.firstOrNull {
                    !it.isArchived && it.type == draft.type.name && it.name.equals(draft.suggestedCategoryName, ignoreCase = true)
                } ?: cats.firstOrNull { !it.isArchived && it.type == draft.type.name && it.parentId != null }
                val parentCat = matchedCat?.parentId?.let { pid -> cats.find { it.id == pid } }
                val defaultPct = if (draft.type == TransactionType.EXPENSE) {
                    maxOf(matchedCat?.defaultReimbursePercent ?: 0, parentCat?.defaultReimbursePercent ?: 0)
                } else 0
                val reimbCents = if (defaultPct > 0) {
                    TagAndReimburseHelper.calcReimburseAmountCents(draft.amountCents, defaultPct)
                } else 0L
                val rStatus = if (reimbCents > 0L) ReimburseStatus.PENDING else ReimburseStatus.NONE
                val matchedCard = resolveOrAutoRegisterCardFromOcr(null, draft.bankHint, draft.cardLast4)
                val pickedDate = draft.transactionDate ?: today
                val pickedTime = draft.transactionTime ?: nowTime
                val tsMillis = if (pickedDate == today && draft.transactionTime == null) {
                    System.currentTimeMillis()
                } else {
                    pickedDate.atTime(pickedTime).atZone(zone).toInstant().toEpochMilli()
                }
                val tags = if (reimbCents > 0L) "#公司报销" else ""
                val tx = TransactionEntity(
                    type = draft.type.name,
                    status = if (draft.type == TransactionType.REPAYMENT || draft.type == TransactionType.TRANSFER) {
                        TransactionStatus.EXCLUDED.name
                    } else {
                        TransactionStatus.NORMAL.name
                    },
                    amountCents = draft.amountCents,
                    categoryId = matchedCat?.id,
                    creditCardId = matchedCard?.id,
                    paymentChannel = draft.sourceLabel,
                    paymentMethodDetail = matchedCard?.displayLabel ?: draft.paymentMethodDetail,
                    sourceApp = draft.sourceLabel,
                    merchant = draft.merchant.trim(),
                    itemSummary = draft.itemSummary.trim(),
                    note = draft.note.trim(),
                    timestampMillis = tsMillis,
                    needsReview = false,
                    classificationSource = ClassificationSource.BUILTIN.name,
                    tags = tags,
                    reimbursePercent = if (reimbCents > 0L) defaultPct else 0,
                    reimburseAmountCents = reimbCents,
                    reimburseStatus = rStatus.name
                )
                storage.insertTransaction(tx)
                count++
            }
            _visionBatchDrafts.value = emptyList()
            graph.triggerAutoBackupIfEnabled()
            toast("已从截图批量记入 $count 笔账单")
        }
    }

    fun dismissCsvImportReport() {
        _csvImportReport.value = null
    }

    fun dismissPendingXiaomiZip() {
        _pendingXiaomiZipUri.value = null
    }

    fun addManualTransaction(
        type: TransactionType,
        amountCents: Long,
        categoryId: Long?,
        creditCardId: Long?,
        merchant: String,
        itemSummary: String,
        note: String,
        tags: String = "",
        reimbursePercent: Int = 0,
        reimburseStatus: ReimburseStatus = ReimburseStatus.NONE,
        sourceLabel: String = "手动",
        timestampMillis: Long = System.currentTimeMillis(),
        ocrBankHint: String? = null,
        ocrCardLast4: String? = null,
        paymentMethodDetailOverride: String = ""
    ) {
        viewModelScope.launch {
            val cats = uiState.value.categories
            val pickedCat = categoryId?.let { id -> cats.find { it.id == id } }
            val parentCat = pickedCat?.parentId?.let { pid -> cats.find { it.id == pid } }
            val effectivePct = if (reimbursePercent > 0) {
                reimbursePercent
            } else if (type == TransactionType.EXPENSE) {
                maxOf(pickedCat?.defaultReimbursePercent ?: 0, parentCat?.defaultReimbursePercent ?: 0)
            } else {
                0
            }
            val effectiveStatus = when {
                effectivePct <= 0 -> ReimburseStatus.NONE
                reimburseStatus == ReimburseStatus.NONE -> ReimburseStatus.PENDING
                else -> reimburseStatus
            }
            val reimbCents = if (effectiveStatus != ReimburseStatus.NONE && type == TransactionType.EXPENSE) {
                TagAndReimburseHelper.calcReimburseAmountCents(amountCents, effectivePct)
            } else {
                0L
            }
            val autoTags = if (uiState.value.settings.autoChannelTagsEnabled) {
                TagAndReimburseHelper.detectChannelTags(merchant, itemSummary, note)
            } else {
                emptyList()
            }
            val allExtra = if (reimbCents > 0L) autoTags + "#公司报销" else autoTags
            val finalTags = TagAndReimburseHelper.mergeTags(tags, allExtra)

            val card = resolveOrAutoRegisterCardFromOcr(creditCardId, ocrBankHint, ocrCardLast4)
            val tx = TransactionEntity(
                type = type.name,
                status = if (type == TransactionType.REPAYMENT || type == TransactionType.TRANSFER) {
                    TransactionStatus.EXCLUDED.name
                } else {
                    TransactionStatus.NORMAL.name
                },
                amountCents = amountCents,
                categoryId = categoryId,
                creditCardId = card?.id ?: creditCardId,
                paymentChannel = if (sourceLabel.contains("识图")) sourceLabel else "手动记账",
                paymentMethodDetail = card?.displayLabel ?: paymentMethodDetailOverride.trim(),
                sourceApp = sourceLabel,
                merchant = merchant.trim(),
                itemSummary = itemSummary.trim(),
                note = note.trim(),
                timestampMillis = timestampMillis,
                needsReview = false,
                classificationSource = ClassificationSource.MANUAL.name,
                tags = finalTags,
                reimbursePercent = if (reimbCents > 0L) effectivePct else 0,
                reimburseAmountCents = reimbCents,
                reimburseStatus = effectiveStatus.name
            )
            storage.insertTransaction(tx)
            if (categoryId != null) {
                engine.learnRuleFromUserEdit(tx, categoryId, creditCardId)
            }
            graph.triggerAutoBackupIfEnabled()
            toast("已记一笔")
        }
    }

    fun updateTransaction(
        original: TransactionEntity,
        categoryId: Long?,
        creditCardId: Long?,
        merchant: String,
        itemSummary: String,
        note: String,
        amountCents: Long,
        excluded: Boolean,
        tags: String,
        reimbursePercent: Int,
        reimburseAmountCents: Long,
        reimburseStatus: ReimburseStatus,
        timestampMillis: Long = original.timestampMillis,
        paymentMethodDetail: String? = null
    ) {
        viewModelScope.launch {
            val card = creditCardId?.let { id -> uiState.value.creditCards.find { it.id == id } }
            val nextStatus = when {
                excluded -> TransactionStatus.EXCLUDED.name
                original.refundedCents >= amountCents && amountCents > 0 -> TransactionStatus.FULLY_REFUNDED.name
                original.refundedCents > 0L -> TransactionStatus.PARTIALLY_REFUNDED.name
                else -> TransactionStatus.NORMAL.name
            }
            val cleanReimbStatus = if (reimburseAmountCents <= 0L) ReimburseStatus.NONE else reimburseStatus
            val normalizedTags = TagAndReimburseHelper.mergeTags(
                tags,
                if (cleanReimbStatus != ReimburseStatus.NONE) listOf("#公司报销") else emptyList()
            )
            val finalMethodDetail = paymentMethodDetail?.trim()
                ?: card?.displayLabel
                ?: original.paymentMethodDetail
            val updated = original.copy(
                amountCents = amountCents,
                categoryId = categoryId,
                creditCardId = creditCardId,
                paymentMethodDetail = finalMethodDetail,
                merchant = merchant.trim(),
                itemSummary = itemSummary.trim(),
                note = note.trim(),
                timestampMillis = timestampMillis,
                status = nextStatus,
                needsReview = false,
                classificationSource = ClassificationSource.MANUAL.name,
                tags = normalizedTags,
                reimbursePercent = if (cleanReimbStatus == ReimburseStatus.NONE) 0 else reimbursePercent.coerceIn(0, 100),
                reimburseAmountCents = if (cleanReimbStatus == ReimburseStatus.NONE) 0L else reimburseAmountCents.coerceAtLeast(0L),
                reimburseStatus = cleanReimbStatus.name,
                updatedAtMillis = System.currentTimeMillis()
            )
            storage.updateTransaction(updated)
            if (categoryId != null && categoryId != original.categoryId) {
                engine.learnRuleFromUserEdit(updated, categoryId, creditCardId)
                toast("已更新并记住该商户分类规则")
            } else {
                toast("账单已更新")
            }
            graph.triggerAutoBackupIfEnabled()
        }
    }

    fun splitTransaction(originalId: Long, parts: List<TransactionIngestionEngine.SplitPart>) {
        viewModelScope.launch {
            val ok = engine.splitExpense(originalId, parts)
            if (ok) {
                graph.triggerAutoBackupIfEnabled()
                toast("已拆分为 ${parts.size} 笔账单")
            } else {
                toast("拆单失败：请确保各拆分金额之和等于原单总额")
            }
        }
    }

    fun batchUpdateCategory(ids: Set<Long>, categoryId: Long) {
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            var count = 0
            for (id in ids) {
                val tx = storage.getTransactionById(id) ?: continue
                storage.updateTransaction(
                    tx.copy(
                        categoryId = categoryId,
                        needsReview = false,
                        classificationSource = ClassificationSource.MANUAL.name,
                        updatedAtMillis = now
                    )
                )
                count++
            }
            graph.triggerAutoBackupIfEnabled()
            toast("已批量修改 $count 笔分类")
        }
    }

    fun batchAddTag(ids: Set<Long>, tag: String) {
        viewModelScope.launch {
            val clean = tag.trim()
            if (clean.isBlank()) return@launch
            val now = System.currentTimeMillis()
            var count = 0
            for (id in ids) {
                val tx = storage.getTransactionById(id) ?: continue
                storage.updateTransaction(
                    tx.copy(
                        tags = TagAndReimburseHelper.mergeTags(tx.tags, listOf(clean)),
                        updatedAtMillis = now
                    )
                )
                count++
            }
            graph.triggerAutoBackupIfEnabled()
            toast("已为 $count 笔账单添加标签")
        }
    }

    fun batchMarkReimbursed(ids: Set<Long>) {
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            var count = 0
            for (id in ids) {
                val tx = storage.getTransactionById(id) ?: continue
                if (tx.type != TransactionType.EXPENSE.name) continue
                val pct = if (tx.reimbursePercent > 0) tx.reimbursePercent else 100
                val cents = if (tx.reimburseAmountCents > 0L) tx.reimburseAmountCents else TagAndReimburseHelper.calcReimburseAmountCents(tx.netExpenseCents, pct)
                storage.updateTransaction(
                    tx.copy(
                        reimbursePercent = pct,
                        reimburseAmountCents = cents,
                        reimburseStatus = ReimburseStatus.REIMBURSED.name,
                        tags = TagAndReimburseHelper.mergeTags(tx.tags, listOf("#公司报销")),
                        updatedAtMillis = now
                    )
                )
                count++
            }
            graph.triggerAutoBackupIfEnabled()
            toast("已将 $count 笔标记为「已报销」")
        }
    }

    fun batchDeleteTransactions(ids: Set<Long>) {
        viewModelScope.launch {
            for (id in ids) {
                storage.getTransactionById(id)?.let { engine.revertLinkedRefundBeforeDelete(it) }
                storage.deleteTransactionById(id)
            }
            graph.triggerAutoBackupIfEnabled()
            toast("已批量删除 ${ids.size} 笔记录")
        }
    }

    fun markReviewed(tx: TransactionEntity) {
        viewModelScope.launch {
            storage.updateTransaction(tx.copy(needsReview = false, updatedAtMillis = System.currentTimeMillis()))
            toast("已确认")
        }
    }

    fun deleteTransaction(id: Long) {
        viewModelScope.launch {
            val existing = storage.getTransactionById(id)
            if (existing != null) {
                engine.revertLinkedRefundBeforeDelete(existing)
            }
            storage.deleteTransactionById(id)
            graph.triggerAutoBackupIfEnabled()
            toast("已删除记录", undoTx = existing)
        }
    }

    fun restoreDeletedTransaction(tx: TransactionEntity) {
        viewModelScope.launch {
            storage.insertTransaction(tx)
            engine.reapplyLinkedRefundOnRestore(tx)
            graph.triggerAutoBackupIfEnabled()
            toast("已恢复记录")
        }
    }

    fun recordManualRefund(originalExpenseId: Long, refundCents: Long, note: String) {
        viewModelScope.launch {
            val ok = engine.recordManualRefundOnExpense(originalExpenseId, refundCents, note)
            if (ok) {
                graph.triggerAutoBackupIfEnabled()
                toast("退款已冲抵原账单净支出")
            } else {
                toast("退款金额无效或原单已全额退款")
            }
        }
    }

    fun linkRefundToExpense(refundTxId: Long, originalExpenseId: Long) {
        viewModelScope.launch {
            val ok = engine.linkRefundManually(refundTxId, originalExpenseId)
            if (ok) {
                graph.triggerAutoBackupIfEnabled()
                toast("已关联冲抵原支出")
            } else {
                toast("关联失败")
            }
        }
    }

    fun organizeLegacyData() {
        viewModelScope.launch {
            busyFlow.value = true
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    // 整理前先落一份本地备份快照
                    runCatching { graph.webDavBackupManager.exportLocalFiles() }
                    graph.legacyDataOrganizer.organizeAll()
                }
            }
            busyFlow.value = false
            res.onSuccess { s ->
                graph.triggerAutoBackupIfEnabled()
                _csvImportReport.value = buildString {
                    appendLine("历史账单已按标准两级分类整理完毕！")
                    appendLine("• 补齐标准一级/二级分类：${s.createdStandardCategories} 个")
                    appendLine("• 归并清理旧扁平分类：${s.archivedOldCategories} 个")
                    appendLine("• 重新规范归类历史账单：${s.reorganizedTransactions} 笔")
                    appendLine("• 自动补打常见商超标签：${s.channelTaggedTransactions} 笔")
                    append("• 按分类默认规则补标报销：${s.reimbursedHistoryAiCount} 笔")
                }
            }.onFailure { err ->
                toast("整理失败：${err.message}")
            }
        }
    }

    fun saveSubscription(sub: SubscriptionEntity) {
        viewModelScope.launch {
            if (sub.id == 0L) {
                storage.insertSubscription(sub)
                toast("已添加固定订阅：${sub.name}")
            } else {
                storage.updateSubscription(sub.copy(updatedAtMillis = System.currentTimeMillis()))
                toast("已更新固定订阅：${sub.name}")
            }
            graph.triggerAutoBackupIfEnabled()
        }
    }

    fun addSubscriptionFromTransaction(tx: TransactionEntity, cycle: SubscriptionCycle = SubscriptionCycle.MONTHLY) {
        viewModelScope.launch {
            val localDate = java.time.Instant.ofEpochMilli(tx.timestampMillis)
                .atZone(java.time.ZoneId.systemDefault())
                .toLocalDate()
            val sub = SubscriptionEntity(
                name = tx.displayTitle.take(24),
                amountCents = tx.amountCents,
                billingCycle = cycle.name,
                billingDay = localDate.dayOfMonth.coerceIn(1, 28),
                billingMonth = localDate.monthValue,
                categoryId = tx.categoryId,
                creditCardId = tx.creditCardId,
                reimbursePercent = tx.reimbursePercent,
                note = tx.merchant
            )
            storage.insertSubscription(sub)
            graph.triggerAutoBackupIfEnabled()
            toast("已将「${sub.name}」加入固定订阅追踪")
        }
    }

    fun deleteSubscription(id: Long) {
        viewModelScope.launch {
            storage.deleteSubscription(id)
            graph.triggerAutoBackupIfEnabled()
            toast("已移除订阅")
        }
    }

    fun recordSubscriptionNow(sub: SubscriptionEntity) {
        addManualTransaction(
            type = TransactionType.EXPENSE,
            amountCents = sub.amountCents,
            categoryId = sub.categoryId,
            creditCardId = sub.creditCardId,
            merchant = sub.note.ifBlank { sub.name },
            itemSummary = sub.name,
            note = "固定订阅一键入账",
            tags = if (sub.reimbursePercent > 0) "#公司报销" else "",
            reimbursePercent = sub.reimbursePercent,
            reimburseStatus = if (sub.reimbursePercent > 0) ReimburseStatus.PENDING else ReimburseStatus.NONE,
            sourceLabel = "订阅入账"
        )
    }

    fun handleXiaomiBillFileSelected(uri: Uri) {
        viewModelScope.launch {
            busyFlow.value = true
            val isDirectXlsx = withContext(Dispatchers.IO) {
                runCatching {
                    val bytes = getApplication<Application>().contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: return@runCatching false
                    var foundWorkbook = false
                    runCatching {
                        ZipInputStream(bytes.inputStream()).use { zis ->
                            while (true) {
                                val e = zis.nextEntry ?: break
                                if (e.name == "xl/workbook.xml") {
                                    foundWorkbook = true
                                    break
                                }
                            }
                        }
                    }
                    foundWorkbook
                }.getOrDefault(false)
            }
            busyFlow.value = false

            if (isDirectXlsx) {
                importXiaomiBillFromUri(uri, zipPassword = null)
            } else {
                _pendingXiaomiZipUri.value = uri
            }
        }
    }

    fun importXiaomiBillFromUri(uri: Uri, zipPassword: String?) {
        _pendingXiaomiZipUri.value = null
        viewModelScope.launch {
            busyFlow.value = true
            val result = withContext(Dispatchers.IO) {
                var tmpZip: File? = null
                try {
                    val ctx = getApplication<Application>()
                    val rawBytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: error("无法读取所选文件")
                    val xlsxBytes = if (zipPassword != null) {
                        tmpZip = File(ctx.cacheDir, "xiaomi_import_${System.currentTimeMillis()}.zip")
                        tmpZip.writeBytes(rawBytes)
                        XiaomiXlsxParser.extractXlsxBytesFromEncryptedZip(tmpZip, zipPassword)
                    } else {
                        rawBytes
                    }
                    val importSummary = graph.xiaomiBillImporter.importXlsxBytes(xlsxBytes)
                    val orgSummary = graph.legacyDataOrganizer.organizeAll()
                    Result.success(importSummary to orgSummary)
                } catch (e: Exception) {
                    Result.failure(e)
                } finally {
                    tmpZip?.delete()
                }
            }
            busyFlow.value = false

            result.onSuccess { (summary, org) ->
                graph.triggerAutoBackupIfEnabled()
                _csvImportReport.value = buildString {
                    appendLine("来源识别：小米记账账单迁移")
                    appendLine("共解析有效记录：${summary.totalParsed} 条")
                    appendLine("• 新增历史账单：${summary.insertedCount} 条")
                    appendLine("• 历史退款自动冲抵原单：${summary.refundMatchedCount} 条")
                    if (org.channelTaggedTransactions > 0) {
                        appendLine("• 自动补打常见商超标签：${org.channelTaggedTransactions} 条")
                    }
                    if (org.reimbursedHistoryAiCount > 0) {
                        appendLine("• 按分类默认规则补标报销：${org.reimbursedHistoryAiCount} 条")
                    }
                    appendLine("• 跳过重复记录：${summary.skippedDuplicateCount} 条")
                    append("• 跳过 0 元或无效行：${summary.skippedZeroOrInvalidCount} 条")
                }
            }.onFailure { err ->
                val msg = err.message.orEmpty()
                val friendly = if (msg.contains("Wrong password", ignoreCase = true) || msg.contains("password", ignoreCase = true)) {
                    "解压密码不正确，请核对小米钱包导出记录中的 6 位解压码后重试。"
                } else {
                    "小米账单导入失败：$msg"
                }
                _csvImportReport.value = friendly
            }
        }
    }

    fun recognizeReceiptImage(uri: Uri) {
        recognizeReceiptImages(listOf(uri))
    }

    fun recognizeReceiptImages(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            _isVisionLoading.value = true
            val settings = settingsRepo.current().ai
            val cats = storage.getActiveCategories()
            val rules = storage.getCategoryRules()
            val collected = mutableListOf<VisionReceiptDraft>()
            var lastError: String? = null
            for (uri in uris) {
                val result = graph.receiptVisionClient.recognizeBatchOfflineFirst(
                    context = getApplication(),
                    imageUri = uri,
                    settings = settings,
                    categories = cats,
                    rules = rules,
                    classifier = graph.classifier
                )
                result.onSuccess { drafts ->
                    collected.addAll(drafts)
                }.onFailure { err ->
                    lastError = err.message
                }
            }
            _isVisionLoading.value = false
            if (collected.isNotEmpty()) {
                val zone = java.time.ZoneId.systemDefault()
                val today = java.time.LocalDate.now(zone)
                val existingTx = storage.getAllTransactions()
                val annotated = collected.map { draft ->
                    val targetDate = draft.transactionDate ?: today
                    val dup = existingTx.firstOrNull { tx ->
                        tx.type == draft.type.name &&
                            tx.amountCents == draft.amountCents &&
                            kotlin.math.abs(
                                java.time.temporal.ChronoUnit.DAYS.between(
                                    java.time.Instant.ofEpochMilli(tx.timestampMillis).atZone(zone).toLocalDate(),
                                    targetDate
                                )
                            ) <= 1L
                    }
                    if (dup != null) {
                        val dDate = java.time.Instant.ofEpochMilli(dup.timestampMillis).atZone(zone).toLocalDate()
                        draft.copy(
                            duplicateTxId = dup.id,
                            duplicateSummary = "$dDate · ${dup.displayTitle} · ${com.autoledger.suiji.data.model.formatYuan(dup.amountCents)}"
                        )
                    } else {
                        draft
                    }
                }
                if (annotated.size == 1) {
                    _visionDraft.value = annotated.first()
                } else {
                    _visionBatchDrafts.value = annotated
                }
            } else {
                toast("识图失败：${lastError ?: "未识别到有效金额"}")
            }
        }
    }

    fun importBillCsvFromUri(uri: Uri) {
        viewModelScope.launch {
            busyFlow.value = true
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val bytes = getApplication<Application>().contentResolver.openInputStream(uri)?.use {
                        it.readBytes()
                    } ?: error("无法读取所选文件")
                    val text = BillCsvParser.decodeBytes(bytes)
                    graph.billCsvImporter.importCsvText(text)
                }
            }
            busyFlow.value = false
            result.onSuccess { summary ->
                if (summary.totalParsed == 0) {
                    _csvImportReport.value = "未在文件中识别到有效的微信/支付宝账单表头（需包含“交易时间”“金额”等列）。请确认导出的是未加密的官方 CSV 文件。"
                } else {
                    graph.triggerAutoBackupIfEnabled()
                    val sourceLabel = when (summary.source) {
                        CsvBillSource.WECHAT -> "微信支付账单"
                        CsvBillSource.ALIPAY -> "支付宝账单"
                        CsvBillSource.GENERIC -> "通用账单 CSV"
                    }
                    _csvImportReport.value = buildString {
                        appendLine("来源识别：$sourceLabel")
                        appendLine("共解析有效记录：${summary.totalParsed} 条")
                        appendLine("• 新增入账：${summary.insertedCount} 条")
                        appendLine("• 与自动记账合并补全：${summary.mergedCount} 条")
                        appendLine("• 退款自动冲抵原单：${summary.refundMatchedCount} 条")
                        append("• 跳过重复记录：${summary.skippedDuplicateCount} 条")
                    }
                }
            }.onFailure { err ->
                _csvImportReport.value = "导入失败：${err.message ?: "文件格式异常"}"
            }
        }
    }

    fun saveCategory(category: CategoryEntity) {
        viewModelScope.launch {
            if (category.id == 0L) {
                storage.insertCategory(category)
                toast("已新增分类：${category.name}")
            } else {
                storage.updateCategory(category)
                toast("已更新分类：${category.name}")
            }
        }
    }

    fun updateCategoryBudget(category: CategoryEntity, monthlyBudgetCents: Long?) {
        viewModelScope.launch {
            storage.updateCategory(category.copy(monthlyBudgetCents = monthlyBudgetCents))
            toast("已更新「${category.name}」月度预算")
        }
    }

    fun archiveCategory(id: Long) {
        viewModelScope.launch {
            storage.archiveCategory(id)
            toast("分类已归档")
        }
    }

    fun deleteRule(id: Long) {
        viewModelScope.launch {
            storage.deleteRule(id)
            toast("已删除记忆规则")
        }
    }

    fun saveCreditCard(card: CreditCardEntity) {
        viewModelScope.launch {
            val savedId = if (card.id == 0L) {
                storage.insertCreditCard(card)
            } else {
                storage.updateCreditCard(card)
                card.id
            }
            var linkedCount = 0
            if (card.last4.length == 4 && savedId > 0L) {
                val allTx = storage.getAllTransactions()
                val now = System.currentTimeMillis()
                for (tx in allTx) {
                    if (tx.creditCardId == null && (
                            tx.paymentMethodDetail.contains(card.last4) ||
                                tx.note.contains(card.last4)
                            )
                    ) {
                        storage.updateTransaction(
                            tx.copy(
                                creditCardId = savedId,
                                updatedAtMillis = now
                            )
                        )
                        linkedCount++
                    }
                }
            }
            val action = if (card.id == 0L) "已添加信用卡" else "已更新信用卡"
            val suffix = if (linkedCount > 0) "（并自动关联 $linkedCount 笔历史同尾号账单）" else ""
            toast("$action：${card.displayLabel}$suffix")
        }
    }

    fun archiveCreditCard(id: Long) {
        viewModelScope.launch {
            storage.archiveCreditCard(id)
            toast("已移除信用卡")
        }
    }

    fun saveCaptureSettings(
        autoCapture: Boolean,
        bubbleEnabled: Boolean,
        durationSec: Int,
        autoConfirmOnTimeout: Boolean = uiState.value.settings.autoConfirmOnTimeout,
        notificationFallbackEnabled: Boolean = uiState.value.settings.notificationFallbackEnabled,
        autoChannelTagsEnabled: Boolean = uiState.value.settings.autoChannelTagsEnabled,
        keepAliveServiceEnabled: Boolean = uiState.value.settings.keepAliveServiceEnabled,
        excludeFromRecentsEnabled: Boolean = uiState.value.settings.excludeFromRecentsEnabled
    ) {
        viewModelScope.launch {
            settingsRepo.updateCapturePrefs(
                autoCapture = autoCapture,
                bubbleEnabled = bubbleEnabled,
                bubbleDurationSec = durationSec,
                autoConfirmOnTimeout = autoConfirmOnTimeout,
                notificationFallbackEnabled = notificationFallbackEnabled,
                autoChannelTagsEnabled = autoChannelTagsEnabled,
                keepAliveServiceEnabled = keepAliveServiceEnabled,
                excludeFromRecentsEnabled = excludeFromRecentsEnabled
            )
            com.autoledger.suiji.capture.SuijiKeepAliveService.syncState(
                getApplication(),
                autoCapture && keepAliveServiceEnabled
            )
            toast("采集与提示设置已保存")
        }
    }

    fun saveBubbleOffsetYDp(offsetYDp: Int) {
        viewModelScope.launch {
            settingsRepo.updateBubbleOffsetYDp(offsetYDp)
            toast(if (offsetYDp < 0) "已恢复胶囊自动避让默认位置" else "已记住胶囊位置")
        }
    }

    fun saveThemeMode(mode: com.autoledger.suiji.data.model.ThemeMode) {
        viewModelScope.launch {
            settingsRepo.updateThemeMode(mode)
        }
    }

    fun dismissOnboarding() {
        viewModelScope.launch {
            settingsRepo.dismissOnboarding()
        }
    }

    fun saveMonthlyBudget(cents: Long) {
        viewModelScope.launch {
            settingsRepo.updateMonthlyBudget(cents)
            toast("月度预算已更新")
        }
    }

    fun saveAiSettings(ai: AiSettings) {
        viewModelScope.launch {
            settingsRepo.updateAiSettings(ai)
            toast("AI 分类配置已保存")
        }
    }

    fun testAiConnection(ai: AiSettings) {
        viewModelScope.launch {
            busyFlow.value = true
            _aiTestFeedback.value = null
            val res = graph.llmClient.testConnection(ai)
            busyFlow.value = false
            res.onSuccess {
                _aiTestFeedback.value = DialogStatusFeedback(true, it)
            }.onFailure {
                _aiTestFeedback.value = DialogStatusFeedback(false, "AI 连接失败：${it.message}")
            }
        }
    }

    fun saveWebDavSettings(webDav: WebDavSettings) {
        viewModelScope.launch {
            settingsRepo.updateWebDavSettings(webDav)
            toast("NAS WebDAV 配置已保存")
        }
    }

    fun testWebDavConnection(webDav: WebDavSettings) {
        viewModelScope.launch {
            busyFlow.value = true
            _webDavTestFeedback.value = null
            val res = graph.webDavBackupManager.testConnection(webDav)
            busyFlow.value = false
            res.onSuccess {
                _webDavTestFeedback.value = DialogStatusFeedback(true, it)
            }.onFailure {
                _webDavTestFeedback.value = DialogStatusFeedback(false, "NAS 连接失败：${it.message}")
            }
        }
    }

    fun syncWebDavNow() {
        viewModelScope.launch {
            busyFlow.value = true
            val res = graph.webDavBackupManager.syncNow()
            busyFlow.value = false
            res.onSuccess { toast(it) }
                .onFailure { toast("同步失败：${it.message}") }
        }
    }

    fun restoreFromWebDav() {
        viewModelScope.launch {
            busyFlow.value = true
            val res = graph.webDavBackupManager.restoreFromNas()
            busyFlow.value = false
            res.onSuccess { msg ->
                graph.triggerAutoBackupIfEnabled()
                _csvImportReport.value = "NAS 恢复成功！\n$msg"
            }.onFailure { err ->
                _csvImportReport.value = "NAS 恢复失败：${err.message}"
            }
        }
    }

    fun exportAndShareCsv() {
        viewModelScope.launch {
            runCatching {
                val (_, csvFile) = graph.webDavBackupManager.exportLocalFiles()
                val ctx = getApplication<Application>()
                val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", csvFile)
                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/csv"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                ctx.startActivity(Intent.createChooser(shareIntent, "导出随记账单 CSV").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }.onFailure {
                toast("导出失败：${it.message}")
            }
        }
    }

    fun exportAndShareJsonBackup() {
        viewModelScope.launch {
            runCatching {
                val (jsonFile, _) = graph.webDavBackupManager.exportLocalFiles()
                val ctx = getApplication<Application>()
                val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", jsonFile)
                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "application/json"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                ctx.startActivity(Intent.createChooser(shareIntent, "导出随记完整备份 JSON").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }.onFailure {
                toast("备份导出失败：${it.message}")
            }
        }
    }

    fun importJsonBackupFromUri(uri: Uri) {
        viewModelScope.launch {
            busyFlow.value = true
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val raw = getApplication<Application>().contentResolver.openInputStream(uri)?.use {
                        it.bufferedReader(Charsets.UTF_8).readText()
                    }.orEmpty()
                    if (raw.isBlank()) error("所选 JSON 文件为空")
                    val parser = kotlinx.serialization.json.Json { ignoreUnknownKeys = true; isLenient = true }
                    val payload = parser.decodeFromString<com.autoledger.suiji.data.BackupPayload>(raw)
                    if (payload.transactions.isEmpty() && payload.categories.isEmpty()) {
                        error("未在 JSON 中找到有效的随记账单或分类数据")
                    }
                    storage.restoreFromBackup(payload)
                    "已从本地 JSON 恢复 ${payload.transactions.size} 笔账单、${payload.categories.size} 个分类、${payload.creditCards.size} 张信用卡、${payload.subscriptions.size} 条订阅"
                }
            }
            busyFlow.value = false
            result.onSuccess { msg ->
                graph.triggerAutoBackupIfEnabled()
                _csvImportReport.value = "本地备份恢复成功！\n$msg"
            }.onFailure { err ->
                _csvImportReport.value = "本地 JSON 恢复失败：${err.message}"
            }
        }
    }

    fun clearCaptureLogs() {
        viewModelScope.launch {
            storage.clearCaptureLogs()
            toast("调试日志已清空")
        }
    }

    fun simulateSampleFlow(isRefundDemo: Boolean) {
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            if (!isRefundDemo) {
                graph.submitCaptureEvent(
                    RawCaptureEvent(
                        channel = CaptureChannel.ACCESSIBILITY,
                        packageName = EventParser.PKG_JD,
                        appName = "京东",
                        title = "支付成功",
                        content = "支付成功\n商品：扫地机器人滚刷滤网耗材配件\n实付：¥116.00",
                        timestampMillis = now
                    )
                )
                graph.submitCaptureEvent(
                    RawCaptureEvent(
                        channel = CaptureChannel.NOTIFICATION,
                        packageName = EventParser.PKG_WECHAT,
                        appName = "微信",
                        title = "招商银行信用卡",
                        content = "您尾号1234的招商银行信用卡于今日消费人民币116.00元，交易商户：京东商城。",
                        timestampMillis = now + 2_000L
                    )
                )
                toast("已模拟：京东购物 + 招行公众号推送合并（¥116.00）")
            } else {
                graph.submitCaptureEvent(
                    RawCaptureEvent(
                        channel = CaptureChannel.NOTIFICATION,
                        packageName = EventParser.PKG_WECHAT,
                        appName = "微信",
                        title = "微信支付",
                        content = "微信支付退款通知\n退款金额：¥116.00\n退款商户：京东商城\n退回招商银行信用卡(1234)",
                        timestampMillis = now + 5_000L
                    )
                )
                toast("已模拟：京东 ¥116.00 退款通知并尝试自动冲抵原单")
            }
        }
    }

    fun testBubbleOverlay() {
        val state = uiState.value
        val sampleTx = state.transactions.firstOrNull() ?: TransactionEntity(
            id = 0L,
            type = TransactionType.EXPENSE.name,
            amountCents = 2850L,
            merchant = "瑞幸咖啡",
            itemSummary = "生椰拿铁",
            paymentMethodDetail = "微信支付"
        )
        val curCat = state.categories.find { it.id == sampleTx.categoryId } ?: state.categories.firstOrNull()
        val curCard = state.creditCards.find { it.id == sampleTx.creditCardId }
        if (graph.bubbleOverlay.canDrawOverlay()) {
            graph.bubbleOverlay.showTransactionBubble(
                transaction = sampleTx,
                currentCategory = curCat,
                categories = state.categories,
                currentCard = curCard,
                cards = state.creditCards,
                durationSeconds = state.settings.bubbleDurationSeconds,
                customOffsetYDp = settingsRepo.let { state.settings.bubbleOffsetYDp },
                autoConfirmOnTimeout = state.settings.autoConfirmOnTimeout,
                headerBadge = "胶囊预览 · ${curCat?.name ?: "咖啡奶茶"}",
                onOffsetYChanged = { newYDp ->
                    viewModelScope.launch { settingsRepo.updateBubbleOffsetYDp(newYDp) }
                    toast("已记住胶囊高度：${newYDp}dp")
                },
                onSelectCategory = { toast("胶囊已切换分类：${it.name}") },
                onSelectCard = { toast("胶囊已切换卡片：${it?.displayLabel ?: "无"}") },
                onConfirm = { toast("胶囊确认入库") },
                onCancelDelete = { toast("胶囊已取消撤回（测试模式不删原单）") }
            )
        } else {
            com.autoledger.suiji.overlay.CaptureNotificationHelper.showCaptureBanner(
                context = getApplication(),
                tx = sampleTx,
                category = curCat,
                headerBadge = "通知横幅预览 · ${curCat?.name ?: "咖啡奶茶"}",
                timeoutSeconds = 8
            )
            toast("未开悬浮窗权限，已发送通知栏快捷横幅预览")
        }
    }
}
