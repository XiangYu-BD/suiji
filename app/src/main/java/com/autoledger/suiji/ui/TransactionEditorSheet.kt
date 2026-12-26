package com.autoledger.suiji.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.CallSplit
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Autorenew
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.autoledger.suiji.data.db.CategoryEntity
import com.autoledger.suiji.data.db.CreditCardEntity
import com.autoledger.suiji.data.db.TransactionEntity
import com.autoledger.suiji.data.model.ReimburseStatus
import com.autoledger.suiji.data.model.SubscriptionCycle
import com.autoledger.suiji.data.model.TransactionStatus
import com.autoledger.suiji.data.model.TransactionType
import com.autoledger.suiji.data.model.formatYuan
import com.autoledger.suiji.data.model.parseYuanToCents
import com.autoledger.suiji.domain.TagAndReimburseHelper
import com.autoledger.suiji.domain.TransactionIngestionEngine
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FullScreenTransactionEditorDialog(
    tx: TransactionEntity,
    allTransactions: List<TransactionEntity>,
    categories: List<CategoryEntity>,
    cards: List<CreditCardEntity>,
    onDismiss: () -> Unit,
    onCreateCategory: (CategoryEntity) -> Unit,
    onSave: (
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
        timestampMillis: Long,
        paymentMethodDetail: String
    ) -> Unit,
    onRecordRefund: (Long, String) -> Unit,
    onLinkRefundToExpense: (Long) -> Unit,
    onSplit: (List<TransactionIngestionEngine.SplitPart>) -> Unit,
    onAddSubscription: (SubscriptionCycle) -> Unit,
    onMarkReviewed: () -> Unit,
    onDelete: () -> Unit
) {
    val zone = remember { ZoneId.systemDefault() }
    val origZoned = remember(tx.timestampMillis) {
        Instant.ofEpochMilli(tx.timestampMillis).atZone(zone)
    }
    var amountText by remember { mutableStateOf(formatYuan(tx.amountCents, false)) }
    var dateText by remember { mutableStateOf(origZoned.toLocalDate().toString()) }
    var merchant by remember { mutableStateOf(tx.merchant) }
    var itemSummary by remember { mutableStateOf(tx.itemSummary) }
    var note by remember { mutableStateOf(tx.note) }
    var selectedCatId by remember { mutableStateOf(tx.categoryId) }
    var selectedCardId by remember { mutableStateOf(tx.creditCardId) }
    var paymentMethodDetail by remember { mutableStateOf(tx.paymentMethodDetail) }
    var excluded by remember { mutableStateOf(tx.status == TransactionStatus.EXCLUDED.name) }
    var tagsText by remember { mutableStateOf(tx.tags) }

    var reimbursePct by remember { mutableIntStateOf(tx.reimbursePercent) }
    var reimburseCustomPctText by remember {
        mutableStateOf(if (tx.reimbursePercent !in setOf(0, 50, 100)) tx.reimbursePercent.toString() else "")
    }
    var reimburseStatus by remember {
        mutableStateOf(runCatching { ReimburseStatus.valueOf(tx.reimburseStatus) }.getOrDefault(ReimburseStatus.NONE))
    }

    var showManualRefundBox by remember { mutableStateOf(false) }
    var refundInput by remember { mutableStateOf(formatYuan(tx.remainingRefundableCents, false)) }
    var showSplitDialog by remember { mutableStateOf(false) }

    val parsedAmountCents = parseYuanToCents(amountText) ?: tx.amountCents
    val netBaseCents = maxOf(0L, parsedAmountCents - tx.refundedCents)
    val computedReimbCents = if (reimburseStatus == ReimburseStatus.NONE || reimbursePct <= 0) {
        0L
    } else {
        TagAndReimburseHelper.calcReimburseAmountCents(netBaseCents, reimbursePct)
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Scaffold(
            containerColor = SuijiBg,
            topBar = {
                Surface(color = SuijiColors.card, shadowElevation = 2.dp) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .statusBarsPadding()
                            .padding(horizontal = 8.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Rounded.Close, contentDescription = "关闭")
                        }
                        Text(
                            "账单详情与编辑",
                            fontWeight = FontWeight.Bold,
                            fontSize = 17.sp,
                            modifier = Modifier.weight(1f)
                        )
                        if (tx.needsReview) {
                            TextButton(onClick = onMarkReviewed) {
                                Icon(Icons.Rounded.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("确认无误")
                            }
                        }
                        Button(
                            onClick = {
                                val parsedDate = runCatching { LocalDate.parse(dateText.trim()) }.getOrNull()
                                val nextTs = if (parsedDate != null && parsedDate != origZoned.toLocalDate()) {
                                    parsedDate.atTime(origZoned.toLocalTime()).atZone(zone).toInstant().toEpochMilli()
                                } else {
                                    tx.timestampMillis
                                }
                                onSave(
                                    selectedCatId,
                                    selectedCardId,
                                    merchant,
                                    itemSummary,
                                    note,
                                    parsedAmountCents,
                                    excluded,
                                    tagsText,
                                    reimbursePct,
                                    computedReimbCents,
                                    reimburseStatus,
                                    nextTs,
                                    paymentMethodDetail
                                )
                            }
                        ) {
                            Text("保存")
                        }
                    }
                }
            }
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // 1. 基础信息卡
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = SuijiColors.card),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (tx.mergedSources.isNotBlank()) {
                            Text("来源：${tx.mergedSources}", fontSize = 12.sp, color = SuijiBlue)
                        }
                        OutlinedTextField(
                            value = amountText,
                            onValueChange = { amountText = it },
                            label = { Text("实付金额（元）") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = dateText,
                            onValueChange = { dateText = it.trim() },
                            label = { Text("消费日期 (yyyy-MM-dd)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = itemSummary,
                            onValueChange = { itemSummary = it },
                            label = { Text("商品 / 消费内容") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = merchant,
                            onValueChange = { merchant = it },
                            label = { Text("商户名称") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = note,
                            onValueChange = { note = it },
                            label = { Text("备注") },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                // 2. 二级分类选择器（支持直接随手新增一级/二级目录）
                if (tx.type == TransactionType.EXPENSE.name || tx.type == TransactionType.INCOME.name) {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = SuijiColors.card),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("分类（修改后自动记住商户规则）", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            TwoLevelCategoryPicker(
                                categories = categories,
                                targetType = if (tx.type == TransactionType.INCOME.name) TransactionType.INCOME else TransactionType.EXPENSE,
                                selectedCategoryId = selectedCatId,
                                onSelectCategory = { picked ->
                                    selectedCatId = picked.id
                                    if (picked.defaultReimbursePercent > 0 && reimburseStatus == ReimburseStatus.NONE) {
                                        reimbursePct = picked.defaultReimbursePercent
                                        reimburseStatus = ReimburseStatus.PENDING
                                    }
                                },
                                onCreateCategory = onCreateCategory
                            )
                        }
                    }
                }

                // 3. 存量标签直接点选，新建才输入
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = SuijiColors.card),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("标签（存量直接点选，新的再建）", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        val existingTags = remember(allTransactions) { collectExistingTags(allTransactions) }
                        TagSelectorBlock(
                            selectedTagsCsv = tagsText,
                            existingTags = existingTags,
                            onTagsChanged = { tagsText = it }
                        )
                    }
                }

                // 4. 公司报销 / 分摊（不影响信用卡账面应还，仅抵扣个人净支出）
                if (tx.type == TransactionType.EXPENSE.name) {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = SuijiColors.card),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("公司报销 / 分摊比例", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            Text(
                                "信用卡账单仍按实付 ${formatYuan(netBaseCents)} 汇总，个人消费报表将按扣除报销后的净额统计。",
                                fontSize = 12.sp,
                                color = SuijiMuted
                            )
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                FilterChip(
                                    selected = reimburseStatus == ReimburseStatus.NONE || reimbursePct == 0,
                                    onClick = {
                                        reimbursePct = 0
                                        reimburseStatus = ReimburseStatus.NONE
                                        reimburseCustomPctText = ""
                                    },
                                    label = { Text("不报销", fontSize = 12.sp) }
                                )
                                FilterChip(
                                    selected = reimburseStatus != ReimburseStatus.NONE && reimbursePct == 50,
                                    onClick = {
                                        reimbursePct = 50
                                        reimburseCustomPctText = ""
                                        if (reimburseStatus == ReimburseStatus.NONE) reimburseStatus = ReimburseStatus.PENDING
                                    },
                                    label = { Text("报销 50%", fontSize = 12.sp) }
                                )
                                FilterChip(
                                    selected = reimburseStatus != ReimburseStatus.NONE && reimbursePct == 100,
                                    onClick = {
                                        reimbursePct = 100
                                        reimburseCustomPctText = ""
                                        if (reimburseStatus == ReimburseStatus.NONE) reimburseStatus = ReimburseStatus.PENDING
                                    },
                                    label = { Text("全额 100%", fontSize = 12.sp) }
                                )
                            }
                            OutlinedTextField(
                                value = reimburseCustomPctText,
                                onValueChange = { input ->
                                    val digits = input.filter(Char::isDigit).take(3)
                                    reimburseCustomPctText = digits
                                    val v = digits.toIntOrNull()?.coerceIn(0, 100)
                                    if (v != null && v > 0) {
                                        reimbursePct = v
                                        if (reimburseStatus == ReimburseStatus.NONE) reimburseStatus = ReimburseStatus.PENDING
                                    }
                                },
                                label = { Text("自定义报销比例 %（1~100）") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            if (reimbursePct > 0 && reimburseStatus != ReimburseStatus.NONE) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    FilterChip(
                                        selected = reimburseStatus == ReimburseStatus.PENDING,
                                        onClick = { reimburseStatus = ReimburseStatus.PENDING },
                                        label = { Text("待报销", fontSize = 12.sp) }
                                    )
                                    FilterChip(
                                        selected = reimburseStatus == ReimburseStatus.REIMBURSED,
                                        onClick = { reimburseStatus = ReimburseStatus.REIMBURSED },
                                        label = { Text("已报销", fontSize = 12.sp) }
                                    )
                                }
                                Surface(color = SuijiColors.greenSoft, shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
                                    Text(
                                        "报销/分摊 ${formatYuan(computedReimbCents)} · 个人真实承担 ${formatYuan(maxOf(0L, netBaseCents - computedReimbCents))}",
                                        color = SuijiColors.greenText,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(10.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                // 5. 信用卡、退款冲抵、拆单、订阅与删除
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = SuijiColors.card),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("支付方式 / 归属信用卡", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        OutlinedTextField(
                            value = paymentMethodDetail,
                            onValueChange = { paymentMethodDetail = it },
                            label = { Text("支付方式或卡信息（如：农业银行信用卡(1234)）") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (cards.isNotEmpty()) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                FilterChip(
                                    selected = selectedCardId == null,
                                    onClick = { selectedCardId = null },
                                    label = { Text("不指定卡片", fontSize = 12.sp) }
                                )
                                cards.forEach { card ->
                                    FilterChip(
                                        selected = selectedCardId == card.id,
                                        onClick = {
                                            selectedCardId = card.id
                                            paymentMethodDetail = card.displayLabel
                                        },
                                        label = { Text(card.displayLabel, fontSize = 12.sp) }
                                    )
                                }
                            }
                        } else {
                            Text(
                                "收到银行信用卡扣款通知时会自动登记卡片，也可在底部「信用卡」页手动管理账单日。",
                                fontSize = 12.sp,
                                color = SuijiMuted
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("不计入支出统计（如代付/还款）", fontSize = 13.sp)
                            Switch(checked = excluded, onCheckedChange = { excluded = it })
                        }

                        if (tx.type == TransactionType.EXPENSE.name && tx.remainingRefundableCents > 0L) {
                            HorizontalDivider(color = SuijiColors.divider)
                            if (!showManualRefundBox) {
                                OutlinedButton(
                                    onClick = { showManualRefundBox = true },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Icon(Icons.Rounded.Replay, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("登记退款冲抵（剩余可退 ${formatYuan(tx.remainingRefundableCents)}）")
                                }
                            } else {
                                OutlinedTextField(
                                    value = refundInput,
                                    onValueChange = { refundInput = it },
                                    label = { Text("退款金额（支持部分退款）") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Button(
                                    onClick = {
                                        val cents = parseYuanToCents(refundInput) ?: return@Button
                                        onRecordRefund(cents, "详情页手动登记退款")
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("确认冲抵原支出")
                                }
                            }
                        }

                        if (tx.type == TransactionType.EXPENSE.name && tx.refundedCents == 0L && tx.amountCents >= 200L) {
                            OutlinedButton(
                                onClick = { showSplitDialog = true },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.AutoMirrored.Rounded.CallSplit, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("单笔拆单（拆进不同分类）")
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = { onAddSubscription(SubscriptionCycle.MONTHLY) },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Rounded.Autorenew, contentDescription = null, modifier = Modifier.size(15.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("设为月付订阅", fontSize = 12.sp)
                                }
                                OutlinedButton(
                                    onClick = { onAddSubscription(SubscriptionCycle.YEARLY) },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Rounded.Autorenew, contentDescription = null, modifier = Modifier.size(15.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("设为年付订阅", fontSize = 12.sp)
                                }
                            }
                        }

                        if (tx.type == TransactionType.REFUND.name && tx.linkedTransactionId == null) {
                            HorizontalDivider()
                            Text("选择要冲抵的原消费单：", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = SuijiOrange)
                            val candidates = allTransactions.filter {
                                it.type == TransactionType.EXPENSE.name && it.remainingRefundableCents >= tx.amountCents
                            }.take(6)
                            if (candidates.isEmpty()) {
                                Text("暂无金额足够的近期未退消费单", fontSize = 12.sp, color = SuijiMuted)
                            } else {
                                candidates.forEach { cand ->
                                    OutlinedButton(
                                        onClick = { onLinkRefundToExpense(cand.id) },
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(
                                            "${cand.displayTitle} · 剩余 ${formatYuan(cand.remainingRefundableCents)}",
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }

                        HorizontalDivider(color = SuijiColors.divider)
                        TextButton(onClick = onDelete, modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Rounded.Delete, contentDescription = null, tint = SuijiRed, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("删除这条账单", color = SuijiRed)
                        }
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }

    if (showSplitDialog) {
        SplitExpenseDialog(
            tx = tx,
            categories = categories,
            onDismiss = { showSplitDialog = false },
            onConfirm = { parts ->
                showSplitDialog = false
                onSplit(parts)
            }
        )
    }
}

private data class SplitRowDraft(
    val amountText: String,
    val itemSummary: String,
    val categoryId: Long?
)

@Composable
private fun SplitExpenseDialog(
    tx: TransactionEntity,
    categories: List<CategoryEntity>,
    onDismiss: () -> Unit,
    onConfirm: (List<TransactionIngestionEngine.SplitPart>) -> Unit
) {
    val expenseCats = remember(categories) {
        categories.filter { !it.isArchived && it.type == TransactionType.EXPENSE.name }
    }
    val parentIds = remember(expenseCats) { expenseCats.mapNotNull { it.parentId }.toSet() }
    val leafExpenseCats = remember(expenseCats, parentIds) {
        expenseCats.filter { it.parentId != null || it.id !in parentIds }
    }
    val catMap = remember(expenseCats) { expenseCats.associateBy { it.id } }
    val halfCents = tx.amountCents / 2L
    val restCents = tx.amountCents - halfCents

    val rows = remember {
        mutableStateListOf(
            SplitRowDraft(formatYuan(halfCents, false), "${tx.displayTitle}-部分1", tx.categoryId),
            SplitRowDraft(
                formatYuan(restCents, false),
                "${tx.displayTitle}-部分2",
                leafExpenseCats.firstOrNull { it.id != tx.categoryId }?.id ?: tx.categoryId
            )
        )
    }
    var pickingCategoryForIndex by remember { mutableStateOf<Int?>(null) }

    val allocatedCents = rows.sumOf { parseYuanToCents(it.amountText) ?: 0L }
    val diffCents = tx.amountCents - allocatedCents

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("单笔拆单（原额 ${formatYuan(tx.amountCents)}）", fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    color = if (diffCents == 0L) SuijiColors.greenSoft else SuijiColors.orangeSoft,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = if (diffCents == 0L) {
                            "✓ 金额已完全分配（${formatYuan(allocatedCents)}）"
                        } else {
                            "待分配差额：${formatYuan(diffCents)}（拆分总和须等于原额）"
                        },
                        color = if (diffCents == 0L) SuijiGreen else SuijiOrange,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(10.dp)
                    )
                }

                rows.forEachIndexed { idx, row ->
                    Card(colors = CardDefaults.cardColors(containerColor = SuijiColors.subtleCard)) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("第 ${idx + 1} 笔", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                OutlinedButton(onClick = { pickingCategoryForIndex = idx }) {
                                    Text(
                                        row.categoryId?.let { catMap[it]?.fullDisplayName(catMap) } ?: "选分类",
                                        fontSize = 11.sp
                                    )
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                OutlinedTextField(
                                    value = row.amountText,
                                    onValueChange = { rows[idx] = row.copy(amountText = it) },
                                    label = { Text("金额") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f)
                                )
                                OutlinedTextField(
                                    value = row.itemSummary,
                                    onValueChange = { rows[idx] = row.copy(itemSummary = it) },
                                    label = { Text("摘要") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1.4f)
                                )
                            }
                        }
                    }
                }

                if (rows.size < 4) {
                    TextButton(
                        onClick = {
                            rows.add(SplitRowDraft("0.00", "${tx.displayTitle}-部分${rows.size + 1}", tx.categoryId))
                        }
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Text("再拆一笔")
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = diffCents == 0L && rows.all { (parseYuanToCents(it.amountText) ?: 0L) > 0L },
                onClick = {
                    val parts = rows.map {
                        TransactionIngestionEngine.SplitPart(
                            amountCents = parseYuanToCents(it.amountText) ?: 0L,
                            categoryId = it.categoryId,
                            itemSummary = it.itemSummary,
                            tags = tx.tags
                        )
                    }
                    onConfirm(parts)
                }
            ) { Text("确认拆单") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )

    pickingCategoryForIndex?.let { rowIdx ->
        AlertDialog(
            onDismissRequest = { pickingCategoryForIndex = null },
            title = { Text("选择第 ${rowIdx + 1} 笔分类") },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    TwoLevelCategoryPicker(
                        categories = categories,
                        targetType = TransactionType.EXPENSE,
                        selectedCategoryId = rows[rowIdx].categoryId,
                        onSelectCategory = { picked ->
                            rows[rowIdx] = rows[rowIdx].copy(categoryId = picked.id)
                            pickingCategoryForIndex = null
                        }
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { pickingCategoryForIndex = null }) { Text("关闭") }
            }
        )
    }
}
