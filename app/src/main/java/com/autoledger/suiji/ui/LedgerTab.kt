package com.autoledger.suiji.ui

import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autoledger.suiji.data.db.CategoryEntity
import com.autoledger.suiji.data.db.CreditCardEntity
import com.autoledger.suiji.data.db.TransactionEntity
import com.autoledger.suiji.data.model.ReimburseStatus
import com.autoledger.suiji.data.model.TransactionStatus
import com.autoledger.suiji.data.model.TransactionType
import com.autoledger.suiji.data.model.formatYuan
import com.autoledger.suiji.data.model.parseYuanToCents
import com.autoledger.suiji.domain.VisionReceiptDraft
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private enum class LedgerFilter(val label: String) {
    ALL("全部"),
    NEEDS_REVIEW("待确认"),
    PENDING_REIMBURSE("待报销"),
    REFUND_RELATED("含退款"),
    EXCLUDED("不计入/还款")
}

private data class CategoryFilterSpec(
    val majorId: Long? = null,
    val subId: Long? = null
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LedgerTab(
    state: MainUiState,
    viewModel: MainViewModel,
    permissionHealth: PermissionHealth,
    isVisionLoading: Boolean,
    onLaunchVisionPicker: () -> Unit,
    onJumpSettings: () -> Unit
) {
    var showSearchBar by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(LedgerFilter.ALL) }
    var categoryFilter by remember { mutableStateOf(CategoryFilterSpec()) }
    var activeTagFilter by remember { mutableStateOf<String?>(null) }
    var activeCardFilterId by remember { mutableStateOf<Long?>(null) }

    var showCategoryFilterDialog by remember { mutableStateOf(false) }
    var showTagFilterDialog by remember { mutableStateOf(false) }
    var showCardFilterDialog by remember { mutableStateOf(false) }

    var selectedTx by remember { mutableStateOf<TransactionEntity?>(null) }
    var pendingDeleteTx by remember { mutableStateOf<TransactionEntity?>(null) }
    var revealedTxId by remember { mutableStateOf<Long?>(null) }

    // 长按进入批量多选模式
    var multiSelectIds by remember { mutableStateOf<Set<Long>>(emptySet()) }
    val inSelectionMode = multiSelectIds.isNotEmpty()
    var showBatchCategoryDialog by remember { mutableStateOf(false) }
    var showBatchTagDialog by remember { mutableStateOf(false) }
    var showBatchDeleteConfirm by remember { mutableStateOf(false) }

    val zone = ZoneId.systemDefault()
    val today = LocalDate.now(zone)
    val thisMonth = YearMonth.from(today)
    var viewingMonth by remember { mutableStateOf<YearMonth?>(thisMonth) }

    val catMap = remember(state.categories) { state.categories.associateBy { it.id } }
    val cardMap = remember(state.creditCards) { state.creditCards.associateBy { it.id } }
    val allExistingTags = remember(state.transactions) { collectExistingTags(state.transactions) }

    val todayPersonalNet = remember(state.transactions, today) {
        state.transactions
            .filter { Instant.ofEpochMilli(it.timestampMillis).atZone(zone).toLocalDate() == today }
            .sumOf { it.personalNetExpenseCents }
    }

    val summaryTx = remember(state.transactions, viewingMonth) {
        val targetYm = viewingMonth
        if (targetYm == null) {
            state.transactions
        } else {
            state.transactions.filter {
                YearMonth.from(Instant.ofEpochMilli(it.timestampMillis).atZone(zone)) == targetYm
            }
        }
    }
    val monthPersonalNet = remember(summaryTx) { summaryTx.sumOf { it.personalNetExpenseCents } }
    val monthBookNet = remember(summaryTx) { summaryTx.sumOf { it.netExpenseCents } }
    val monthReimbursed = remember(summaryTx) { summaryTx.sumOf { it.effectiveReimburseCents } }
    val monthRefunded = remember(summaryTx) {
        summaryTx.filter { it.type == TransactionType.EXPENSE.name }.sumOf { it.refundedCents }
    }
    val totalPendingReimburse = remember(state.transactions) {
        state.transactions.sumOf { it.pendingReimburseCents }
    }
    val reviewCount = remember(state.transactions) { state.transactions.count { it.needsReview } }

    val filtered = remember(
        state.transactions,
        viewingMonth,
        searchQuery,
        filter,
        categoryFilter,
        activeTagFilter,
        activeCardFilterId,
        catMap,
        cardMap
    ) {
        state.transactions.filter { tx ->
            // 搜索时自动跨全历史检索；否则按当前选择的月份（或全部）展示
            if (searchQuery.isBlank() && viewingMonth != null) {
                val txYm = YearMonth.from(Instant.ofEpochMilli(tx.timestampMillis).atZone(zone))
                if (txYm != viewingMonth) return@filter false
            }
            val matchFilter = when (filter) {
                LedgerFilter.ALL -> true
                LedgerFilter.NEEDS_REVIEW -> tx.needsReview
                LedgerFilter.PENDING_REIMBURSE -> tx.pendingReimburseCents > 0L
                LedgerFilter.REFUND_RELATED -> tx.type == TransactionType.REFUND.name || tx.refundedCents > 0L
                LedgerFilter.EXCLUDED -> tx.status == TransactionStatus.EXCLUDED.name ||
                    tx.type == TransactionType.REPAYMENT.name ||
                    tx.type == TransactionType.TRANSFER.name
            }
            if (!matchFilter) return@filter false

            // 一级目录 / 二级目录筛选
            if (categoryFilter.subId != null) {
                if (tx.categoryId != categoryFilter.subId) return@filter false
            } else if (categoryFilter.majorId != null) {
                val txCat = tx.categoryId?.let { catMap[it] }
                val rootId = txCat?.parentId ?: txCat?.id
                if (rootId != categoryFilter.majorId) return@filter false
            }

            if (activeTagFilter != null && activeTagFilter !in tx.tagList) return@filter false
            if (activeCardFilterId != null && tx.creditCardId != activeCardFilterId) return@filter false

            if (searchQuery.isBlank()) return@filter true
            val q = searchQuery.trim().lowercase()
            val catName = catMap[tx.categoryId]?.fullDisplayName(catMap).orEmpty().lowercase()
            val cardName = cardMap[tx.creditCardId]?.displayLabel.orEmpty().lowercase()
            tx.merchant.lowercase().contains(q) ||
                tx.itemSummary.lowercase().contains(q) ||
                tx.note.lowercase().contains(q) ||
                tx.tags.lowercase().contains(q) ||
                tx.paymentChannel.lowercase().contains(q) ||
                catName.contains(q) ||
                cardName.contains(q)
        }
    }

    val hasAnyFilterActive = filter != LedgerFilter.ALL ||
        categoryFilter.majorId != null ||
        categoryFilter.subId != null ||
        activeTagFilter != null ||
        activeCardFilterId != null ||
        searchQuery.isNotBlank()

    val catFilterLabel = remember(categoryFilter, catMap) {
        when {
            categoryFilter.subId != null -> "目录:${catMap[categoryFilter.subId]?.name ?: "子类"}"
            categoryFilter.majorId != null -> "目录:${catMap[categoryFilter.majorId]?.name ?: "大类"}"
            else -> "目录"
        }
    }
    val cardFilterLabel = remember(activeCardFilterId, cardMap) {
        activeCardFilterId?.let { cardMap[it]?.displayLabel } ?: "信用卡"
    }

    val groupedByDay = remember(filtered) {
        filtered.groupBy {
            Instant.ofEpochMilli(it.timestampMillis).atZone(zone).toLocalDate()
        }.toList().sortedByDescending { it.first }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(SuijiBg),
        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 14.dp, bottom = 88.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // 批量多选操作工具栏
        if (inSelectionMode) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF0F172A)),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                "已选 ${multiSelectIds.size} 笔账单",
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp
                            )
                            TextButton(onClick = { multiSelectIds = emptySet() }) {
                                Icon(Icons.Rounded.Close, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                                Text("取消", color = Color.White)
                            }
                        }
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            item {
                                Surface(
                                    color = SuijiBlue,
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.clickable { showBatchCategoryDialog = true }
                                ) {
                                    Text("批量改分类", color = Color.White, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
                                }
                            }
                            item {
                                Surface(
                                    color = Color(0xFF0284C7),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.clickable { showBatchTagDialog = true }
                                ) {
                                    Text("批量打标签", color = Color.White, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
                                }
                            }
                            item {
                                Surface(
                                    color = SuijiGreen,
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.clickable {
                                        viewModel.batchMarkReimbursed(multiSelectIds)
                                        multiSelectIds = emptySet()
                                    }
                                ) {
                                    Text("标已报销", color = Color.White, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
                                }
                            }
                            item {
                                Surface(
                                    color = SuijiRed,
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.clickable {
                                        showBatchDeleteConfirm = true
                                    }
                                ) {
                                    Text("批量删除", color = Color.White, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
                                }
                            }
                        }
                    }
                }
            }
        }

        // 顶部紧凑蓝色汇总卡片
        item {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(Brush.linearGradient(listOf(SuijiBlue, SuijiBlueDark)))
                    .padding(horizontal = 18.dp, vertical = 15.dp)
            ) {
                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Surface(
                                color = Color(0x2EFFFFFF),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                                ) {
                                    if (viewingMonth != null) {
                                        Icon(
                                            Icons.Rounded.ChevronLeft,
                                            contentDescription = "上个月",
                                            tint = Color.White,
                                            modifier = Modifier
                                                .size(18.dp)
                                                .clickable { viewingMonth = viewingMonth?.minusMonths(1) }
                                        )
                                    }
                                    Text(
                                        text = viewingMonth?.let { "${it.year}年${it.monthValue}月" } ?: "全部历史",
                                        color = Color.White,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(horizontal = 4.dp)
                                    )
                                    if (viewingMonth != null) {
                                        Icon(
                                            Icons.Rounded.ChevronRight,
                                            contentDescription = "下个月",
                                            tint = Color.White,
                                            modifier = Modifier
                                                .size(18.dp)
                                                .clickable { viewingMonth = viewingMonth?.plusMonths(1) }
                                        )
                                    }
                                }
                            }
                            Surface(
                                color = if (viewingMonth == null) Color.White else Color(0x24FFFFFF),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.clickable {
                                    viewingMonth = if (viewingMonth == null) thisMonth else null
                                }
                            ) {
                                Text(
                                    text = if (viewingMonth == null) "回本月" else "全部",
                                    color = if (viewingMonth == null) SuijiBlue else Color(0xFFE0ECFF),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                        }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Surface(
                                color = Color(0x38FFFFFF),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.clickable(enabled = !isVisionLoading) {
                                    onLaunchVisionPicker()
                                }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        Icons.Rounded.AutoAwesome,
                                        contentDescription = "AI 识图记账",
                                        tint = Color.White,
                                        modifier = Modifier.size(13.dp)
                                    )
                                    Spacer(Modifier.width(3.dp))
                                    Text(
                                        text = if (isVisionLoading) "识图中" else "识图",
                                        color = Color.White,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                            }
                            Surface(
                                color = if (showSearchBar) Color.White else Color(0x2EFFFFFF),
                                shape = CircleShape,
                                modifier = Modifier.clickable {
                                    showSearchBar = !showSearchBar
                                    if (!showSearchBar) searchQuery = ""
                                }
                            ) {
                                Icon(
                                    Icons.Rounded.Search,
                                    contentDescription = "搜索",
                                    tint = if (showSearchBar) SuijiBlue else Color.White,
                                    modifier = Modifier
                                        .padding(6.dp)
                                        .size(16.dp)
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = formatYuan(monthPersonalNet),
                        color = Color.White,
                        fontSize = 29.sp,
                        fontWeight = FontWeight.Bold
                    )
                    if (monthReimbursed > 0L) {
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = "报销前总花 ${formatYuan(monthBookNet)} · 公司报销 ${formatYuan(monthReimbursed)} · 剩余自付 ${formatYuan(monthPersonalNet)}",
                            color = Color(0xFFE0ECFF),
                            fontSize = 11.sp
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("今日 ${formatYuan(todayPersonalNet)}", color = Color(0xFFDCEBFF), fontSize = 12.sp)
                        Text("已退 ${formatYuan(monthRefunded)}", color = Color(0xFF86EFAC), fontSize = 12.sp)
                        if (totalPendingReimburse > 0L) {
                            Surface(
                                color = Color(0x38FDE047),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.clickable { filter = LedgerFilter.PENDING_REIMBURSE }
                            ) {
                                Text(
                                    "待报销 ${formatYuan(totalPendingReimburse)}",
                                    color = Color(0xFFFEF08A),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        if (showSearchBar) {
            item {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("搜商品、商户、分类或 #标签") },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { searchQuery = "" }) {
                                Icon(Icons.Rounded.Close, contentDescription = "清除")
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        if (!permissionHealth.allReady) {
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onJumpSettings() },
                    colors = CardDefaults.cardColors(containerColor = SuijiColors.orangeSoft),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Rounded.WarningAmber, contentDescription = null, tint = SuijiOrange, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            when {
                                permissionHealth.accessibilityZombie -> "无障碍服务已断开（僵尸态），点此去设置页重开"
                                !permissionHealth.accessibilityRunning -> "无障碍自动记账未开启，点此去设置页开启"
                                else -> "自动记账权限未齐全，点此去设置页补齐"
                            },
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (SuijiColors.isDark) Color(0xFFFDBA74) else Color(0xFF9A3412)
                        )
                    }
                }
            }
        }

        // 一级/二级目录、全量标签、信用卡 + 状态筛选条
        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                item {
                    FilterChip(
                        selected = categoryFilter.majorId != null || categoryFilter.subId != null,
                        onClick = { showCategoryFilterDialog = true },
                        trailingIcon = { Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        label = { Text(catFilterLabel, fontSize = 12.sp) }
                    )
                }
                item {
                    FilterChip(
                        selected = activeTagFilter != null,
                        onClick = { showTagFilterDialog = true },
                        trailingIcon = { Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        label = { Text(activeTagFilter ?: "标签", fontSize = 12.sp) }
                    )
                }
                if (state.creditCards.isNotEmpty()) {
                    item {
                        FilterChip(
                            selected = activeCardFilterId != null,
                            onClick = { showCardFilterDialog = true },
                            trailingIcon = { Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = null, modifier = Modifier.size(16.dp)) },
                            label = { Text(cardFilterLabel, fontSize = 12.sp) }
                        )
                    }
                }
                items(LedgerFilter.entries) { itemFilter ->
                    val label = if (itemFilter == LedgerFilter.NEEDS_REVIEW && reviewCount > 0) {
                        "${itemFilter.label}($reviewCount)"
                    } else {
                        itemFilter.label
                    }
                    FilterChip(
                        selected = filter == itemFilter,
                        onClick = { filter = itemFilter },
                        label = { Text(label, fontSize = 12.sp) }
                    )
                }
            }
        }

        // 激活任意筛选条件时展示实时小计汇总条（总花 / 报销 / 剩余自付）
        if (hasAnyFilterActive) {
            item {
                val filteredBook = filtered.sumOf { it.netExpenseCents }
                val filteredReimb = filtered.sumOf { it.effectiveReimburseCents }
                val filteredPersonal = filtered.sumOf { it.personalNetExpenseCents }
                Surface(
                    color = SuijiColors.blueSoft,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (filteredReimb > 0L) {
                                    "当前筛选 ${filtered.size} 笔 · 总花 ${formatYuan(filteredBook)} · 报销 ${formatYuan(filteredReimb)} · 剩 ${formatYuan(filteredPersonal)}"
                                } else {
                                    "当前筛选 ${filtered.size} 笔 · 净支出合计 ${formatYuan(filteredPersonal)}"
                                },
                                fontSize = 12.sp,
                                color = SuijiColors.accentBlue,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        TextButton(
                            onClick = {
                                filter = LedgerFilter.ALL
                                categoryFilter = CategoryFilterSpec()
                                activeTagFilter = null
                                activeCardFilterId = null
                                searchQuery = ""
                            }
                        ) { Text("重置", fontSize = 12.sp) }
                    }
                }
            }
        }

        if (groupedByDay.isEmpty()) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = SuijiColors.card),
                    shape = RoundedCornerShape(18.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            Icons.Rounded.AccountBalanceWallet,
                            contentDescription = null,
                            tint = SuijiMuted,
                            modifier = Modifier.size(38.dp)
                        )
                        Spacer(Modifier.height(8.dp))
                        Text("暂无符合条件的账单", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                    }
                }
            }
        }

        items(groupedByDay, key = { it.first.toString() }) { (day, dayTxs) ->
            DayGroupCard(
                day = day,
                transactions = dayTxs,
                catMap = catMap,
                cardMap = cardMap,
                inSelectionMode = inSelectionMode,
                selectedIds = multiSelectIds,
                revealedTxId = revealedTxId,
                onRevealChange = { id -> revealedTxId = id },
                onClickTx = { tx ->
                    if (revealedTxId != null) {
                        revealedTxId = null
                    } else if (inSelectionMode) {
                        multiSelectIds = if (tx.id in multiSelectIds) multiSelectIds - tx.id else multiSelectIds + tx.id
                    } else {
                        selectedTx = tx
                    }
                },
                onLongClickTx = { tx ->
                    revealedTxId = null
                    multiSelectIds = if (tx.id in multiSelectIds) multiSelectIds - tx.id else multiSelectIds + tx.id
                },
                onRequestDeleteTx = {
                    revealedTxId = null
                    pendingDeleteTx = it
                }
            )
        }

        item { Spacer(Modifier.height(72.dp)) }
    }

    // 左滑防误触二次确认弹窗
    pendingDeleteTx?.let { tx ->
        AlertDialog(
            onDismissRequest = { pendingDeleteTx = null },
            title = { Text("确认删除这笔账单？", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "${tx.displayTitle}（${formatYuan(tx.amountCents)}）删除后可在底部 5 秒内点击「撤销」恢复。",
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.deleteTransaction(tx.id)
                        pendingDeleteTx = null
                    }
                ) { Text("确认删除") }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteTx = null }) { Text("取消") }
            }
        )
    }

    // 一级/二级目录筛选弹窗
    if (showCategoryFilterDialog) {
        val expenseCats = remember(state.categories) {
            state.categories.filter { !it.isArchived && it.type == TransactionType.EXPENSE.name }
        }
        val majors = remember(expenseCats) { expenseCats.filter { it.parentId == null }.sortedBy { it.sortOrder } }
        val childrenByParent = remember(expenseCats) { expenseCats.filter { it.parentId != null }.groupBy { it.parentId!! } }
        var pickedMajorId by remember { mutableStateOf(categoryFilter.majorId) }
        var pickedSubId by remember { mutableStateOf(categoryFilter.subId) }

        AlertDialog(
            onDismissRequest = { showCategoryFilterDialog = false },
            title = { Text("按一级 / 二级目录筛选", fontWeight = FontWeight.Bold) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("一级目录", fontSize = 12.sp, color = SuijiMuted)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        FilterChip(
                            selected = pickedMajorId == null && pickedSubId == null,
                            onClick = {
                                pickedMajorId = null
                                pickedSubId = null
                            },
                            label = { Text("全部目录", fontSize = 12.sp) }
                        )
                        majors.forEach { m ->
                            val tint = runCatching { Color(android.graphics.Color.parseColor(m.colorHex)) }.getOrDefault(SuijiBlue)
                            FilterChip(
                                selected = pickedMajorId == m.id,
                                onClick = {
                                    pickedMajorId = m.id
                                    pickedSubId = null
                                },
                                leadingIcon = {
                                    Icon(CategoryIconCatalog.iconForCategory(m), contentDescription = null, tint = tint, modifier = Modifier.size(15.dp))
                                },
                                label = { Text(m.name, fontSize = 12.sp) }
                            )
                        }
                    }

                    val subs = pickedMajorId?.let { childrenByParent[it].orEmpty() }.orEmpty()
                    if (pickedMajorId != null && subs.isNotEmpty()) {
                        Text("二级目录（不选则看该一级目录全部）", fontSize = 12.sp, color = SuijiMuted)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            FilterChip(
                                selected = pickedSubId == null,
                                onClick = { pickedSubId = null },
                                label = { Text("该大类全部", fontSize = 12.sp) }
                            )
                            subs.forEach { s ->
                                val tint = runCatching { Color(android.graphics.Color.parseColor(s.colorHex)) }.getOrDefault(SuijiBlue)
                                FilterChip(
                                    selected = pickedSubId == s.id,
                                    onClick = { pickedSubId = s.id },
                                    leadingIcon = {
                                        Icon(CategoryIconCatalog.iconForCategory(s, catMap[s.parentId]), contentDescription = null, tint = tint, modifier = Modifier.size(14.dp))
                                    },
                                    label = { Text(s.name, fontSize = 12.sp) }
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    categoryFilter = CategoryFilterSpec(pickedMajorId, pickedSubId)
                    showCategoryFilterDialog = false
                }) { Text("确定筛选") }
            },
            dismissButton = {
                TextButton(onClick = {
                    categoryFilter = CategoryFilterSpec()
                    showCategoryFilterDialog = false
                }) { Text("清除") }
            }
        )
    }

    // 全量存量标签筛选弹窗
    if (showBatchDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showBatchDeleteConfirm = false },
            title = { Text("确认批量删除？", fontWeight = FontWeight.Bold) },
            text = { Text("将删除已选中的 ${multiSelectIds.size} 笔账单，确认继续吗？") },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.batchDeleteTransactions(multiSelectIds)
                        multiSelectIds = emptySet()
                        showBatchDeleteConfirm = false
                    }
                ) { Text("确认删除") }
            },
            dismissButton = {
                TextButton(onClick = { showBatchDeleteConfirm = false }) { Text("取消") }
            }
        )
    }

    if (showTagFilterDialog) {
        AlertDialog(
            onDismissRequest = { showTagFilterDialog = false },
            title = { Text("按存量标签筛选", fontWeight = FontWeight.Bold) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        FilterChip(
                            selected = activeTagFilter == null,
                            onClick = {
                                activeTagFilter = null
                                showTagFilterDialog = false
                            },
                            label = { Text("全部标签", fontSize = 12.sp) }
                        )
                        allExistingTags.forEach { (tag, count) ->
                            FilterChip(
                                selected = activeTagFilter == tag,
                                onClick = {
                                    activeTagFilter = tag
                                    showTagFilterDialog = false
                                },
                                label = { Text(if (count > 0) "$tag ($count)" else tag, fontSize = 12.sp) }
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showTagFilterDialog = false }) { Text("关闭") }
            }
        )
    }

    // 信用卡筛选弹窗
    if (showCardFilterDialog) {
        AlertDialog(
            onDismissRequest = { showCardFilterDialog = false },
            title = { Text("按信用卡筛选", fontWeight = FontWeight.Bold) },
            text = {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    FilterChip(
                        selected = activeCardFilterId == null,
                        onClick = {
                            activeCardFilterId = null
                            showCardFilterDialog = false
                        },
                        label = { Text("全部卡片", fontSize = 12.sp) }
                    )
                    state.creditCards.forEach { card ->
                        FilterChip(
                            selected = activeCardFilterId == card.id,
                            onClick = {
                                activeCardFilterId = card.id
                                showCardFilterDialog = false
                            },
                            label = { Text(card.displayLabel, fontSize = 12.sp) }
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showCardFilterDialog = false }) { Text("关闭") }
            }
        )
    }

    selectedTx?.let { tx ->
        FullScreenTransactionEditorDialog(
            tx = tx,
            allTransactions = state.transactions,
            categories = state.categories,
            cards = state.creditCards,
            onDismiss = { selectedTx = null },
            onCreateCategory = { viewModel.saveCategory(it) },
            onSave = { catId, cardId, merchant, item, note, cents, excluded, tags, rPct, rCents, rStatus, tsMillis, methodDetail ->
                viewModel.updateTransaction(tx, catId, cardId, merchant, item, note, cents, excluded, tags, rPct, rCents, rStatus, tsMillis, methodDetail)
                selectedTx = null
            },
            onRecordRefund = { refundCents, note ->
                viewModel.recordManualRefund(tx.id, refundCents, note)
                selectedTx = null
            },
            onLinkRefundToExpense = { origId ->
                viewModel.linkRefundToExpense(tx.id, origId)
                selectedTx = null
            },
            onSplit = { parts ->
                viewModel.splitTransaction(tx.id, parts)
                selectedTx = null
            },
            onAddSubscription = { cycle ->
                viewModel.addSubscriptionFromTransaction(tx, cycle)
            },
            onMarkReviewed = {
                viewModel.markReviewed(tx)
                selectedTx = null
            },
            onDelete = {
                viewModel.deleteTransaction(tx.id)
                selectedTx = null
            }
        )
    }

    if (showBatchCategoryDialog) {
        var pickedCatId by remember { mutableStateOf<Long?>(null) }
        AlertDialog(
            onDismissRequest = { showBatchCategoryDialog = false },
            title = { Text("批量修改 ${multiSelectIds.size} 笔分类") },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    TwoLevelCategoryPicker(
                        categories = state.categories,
                        targetType = TransactionType.EXPENSE,
                        selectedCategoryId = pickedCatId,
                        onSelectCategory = { pickedCatId = it.id },
                        onCreateCategory = { viewModel.saveCategory(it) }
                    )
                }
            },
            confirmButton = {
                Button(
                    enabled = pickedCatId != null,
                    onClick = {
                        pickedCatId?.let { viewModel.batchUpdateCategory(multiSelectIds, it) }
                        multiSelectIds = emptySet()
                        showBatchCategoryDialog = false
                    }
                ) { Text("应用") }
            },
            dismissButton = {
                TextButton(onClick = { showBatchCategoryDialog = false }) { Text("取消") }
            }
        )
    }

    if (showBatchTagDialog) {
        var selectedBatchTags by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showBatchTagDialog = false },
            title = { Text("批量添加标签（存量直接选）") },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    TagSelectorBlock(
                        selectedTagsCsv = selectedBatchTags,
                        existingTags = allExistingTags,
                        onTagsChanged = { selectedBatchTags = it }
                    )
                }
            },
            confirmButton = {
                Button(
                    enabled = selectedBatchTags.isNotBlank(),
                    onClick = {
                        selectedBatchTags.split(",").filter { it.isNotBlank() }.forEach { tag ->
                            viewModel.batchAddTag(multiSelectIds, tag)
                        }
                        multiSelectIds = emptySet()
                        showBatchTagDialog = false
                    }
                ) { Text("应用") }
            },
            dismissButton = {
                TextButton(onClick = { showBatchTagDialog = false }) { Text("取消") }
            }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DayGroupCard(
    day: LocalDate,
    transactions: List<TransactionEntity>,
    catMap: Map<Long, CategoryEntity>,
    cardMap: Map<Long, CreditCardEntity>,
    inSelectionMode: Boolean,
    selectedIds: Set<Long>,
    revealedTxId: Long?,
    onRevealChange: (Long?) -> Unit,
    onClickTx: (TransactionEntity) -> Unit,
    onLongClickTx: (TransactionEntity) -> Unit,
    onRequestDeleteTx: (TransactionEntity) -> Unit
) {
    val dayPersonalNet = transactions.sumOf { it.personalNetExpenseCents }
    val dayFmt = remember { DateTimeFormatter.ofPattern("yyyy.MM.dd E") }
    val timeFmt = remember { DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault()) }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = SuijiColors.card),
        shape = RoundedCornerShape(16.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(day.format(dayFmt), fontWeight = FontWeight.SemiBold, fontSize = 12.sp, color = SuijiMuted)
                Text("个人净支出 ${formatYuan(dayPersonalNet)}", fontSize = 12.sp, color = SuijiMuted)
            }
            Spacer(Modifier.height(6.dp))
            transactions.forEachIndexed { idx, tx ->
                key(tx.id) {
                    if (idx > 0) HorizontalDivider(color = SuijiColors.divider, modifier = Modifier.padding(vertical = 7.dp))
                    val cat = catMap[tx.categoryId]
                    val parentCat = cat?.parentId?.let { catMap[it] }
                    val card = cardMap[tx.creditCardId]
                    val isRevealed = !inSelectionMode && revealedTxId == tx.id

                    // 微信同款「严苛纯水平左滑露出删除按钮」：水平位移必须 > 纵向位移 2.4 倍才接管手势，
                    // 下拉刷新与上下滚动 100% 零误触；露出后再点红色「删除」按钮才触发确认弹窗。
                    val density = LocalDensity.current
                    val revealPx = remember(density) { with(density) { 78.dp.toPx() } }
                    var dragging by remember { mutableStateOf(false) }
                    var rawOffset by remember { mutableFloatStateOf(if (isRevealed) -revealPx else 0f) }

                    LaunchedEffect(isRevealed, dragging) {
                        if (!dragging) {
                            rawOffset = if (isRevealed) -revealPx else 0f
                        }
                    }

                    val animatedOffset by animateFloatAsState(
                        targetValue = if (dragging) rawOffset else if (isRevealed) -revealPx else 0f,
                        label = "swipeRevealOffset"
                    )
                    val displayOffset = if (dragging) rawOffset else animatedOffset

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(IntrinsicSize.Min)
                            .clip(RoundedCornerShape(10.dp))
                    ) {
                        if (displayOffset < -2f) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.CenterEnd)
                                    .width(74.dp)
                                    .fillMaxHeight()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(SuijiRed)
                                    .clickable { onRequestDeleteTx(tx) },
                                contentAlignment = Alignment.Center
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Icon(
                                        Icons.Rounded.Delete,
                                        contentDescription = "删除",
                                        tint = Color.White,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text("删除", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                                }
                            }
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .offset { IntOffset(displayOffset.roundToInt(), 0) }
                                .background(if (tx.id in selectedIds) SuijiColors.selectedRowBg else SuijiColors.card)
                                .pointerInput(tx.id, inSelectionMode, isRevealed) {
                                    if (inSelectionMode) return@pointerInput
                                    val slop = viewConfiguration.touchSlop * 1.4f
                                    awaitEachGesture {
                                        val down = awaitFirstDown(requireUnconsumed = false)
                                        var totalDx = 0f
                                        var totalDy = 0f
                                        var lockedHorizontal = false
                                        val startOffset = if (isRevealed) -revealPx else 0f

                                        while (true) {
                                            val event = awaitPointerEvent()
                                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                            if (!change.pressed) {
                                                if (lockedHorizontal) {
                                                    val shouldReveal = rawOffset < -revealPx * 0.45f
                                                    onRevealChange(if (shouldReveal) tx.id else null)
                                                    dragging = false
                                                }
                                                break
                                            }
                                            val delta = change.positionChange()
                                            totalDx += delta.x
                                            totalDy += delta.y

                                            if (!lockedHorizontal) {
                                                val dist = hypot(totalDx, totalDy)
                                                if (dist > slop) {
                                                    // 严苛角度门控：非纯水平手势（或未展开时向右滑）立刻放弃，交还给列表上下滚动
                                                    if (abs(totalDx) <= abs(totalDy) * 2.4f || (!isRevealed && totalDx > 0f)) {
                                                        break
                                                    }
                                                    lockedHorizontal = true
                                                    dragging = true
                                                    if (revealedTxId != null && revealedTxId != tx.id) {
                                                        onRevealChange(null)
                                                    }
                                                }
                                            }

                                            if (lockedHorizontal) {
                                                change.consume()
                                                rawOffset = (startOffset + totalDx).coerceIn(-revealPx, 0f)
                                            }
                                        }
                                        if (lockedHorizontal && dragging) {
                                            val shouldReveal = rawOffset < -revealPx * 0.45f
                                            onRevealChange(if (shouldReveal) tx.id else null)
                                            dragging = false
                                        }
                                    }
                                }
                                .combinedClickable(
                                    onClick = { onClickTx(tx) },
                                    onLongClick = { onLongClickTx(tx) }
                                )
                                .padding(vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (inSelectionMode) {
                                Checkbox(
                                    checked = tx.id in selectedIds,
                                    onCheckedChange = { onClickTx(tx) }
                                )
                            } else {
                                CategoryIconBadge(
                                    category = cat,
                                    parent = parentCat,
                                    txType = tx.type,
                                    sizeDp = 40
                                )
                                Spacer(Modifier.width(10.dp))
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = cat?.name ?: when (tx.type) {
                                            TransactionType.REFUND.name -> "退款记录"
                                            TransactionType.REPAYMENT.name -> "信用卡还款"
                                            TransactionType.TRANSFER.name -> "内部转账"
                                            else -> "未分类"
                                        },
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 14.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    tx.tagList.take(2).forEach { tag ->
                                        Spacer(Modifier.width(4.dp))
                                        Surface(color = SuijiColors.chipBg, shape = RoundedCornerShape(6.dp)) {
                                            Text(
                                                tag,
                                                color = SuijiColors.textSecondary,
                                                fontSize = 10.sp,
                                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                            )
                                        }
                                    }
                                    if (tx.needsReview) {
                                        Spacer(Modifier.width(4.dp))
                                        Surface(color = SuijiColors.orangeSoft, shape = RoundedCornerShape(6.dp)) {
                                            Text(
                                                "待确认",
                                                color = SuijiOrange,
                                                fontSize = 10.sp,
                                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                            )
                                        }
                                    }
                                }
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = buildString {
                                        append(timeFmt.format(Instant.ofEpochMilli(tx.timestampMillis)))
                                        append(" | ")
                                        append(tx.displayTitle)
                                        val cardText = card?.displayLabel ?: tx.paymentMethodDetail
                                        if (cardText.isNotBlank()) append(" · $cardText")
                                    },
                                    color = SuijiMuted,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (tx.reimburseStatus != ReimburseStatus.NONE.name && tx.effectiveReimburseCents > 0L) {
                                    val statusLabel = if (tx.reimburseStatus == ReimburseStatus.REIMBURSED.name) "已报销" else "待报销"
                                    Text(
                                        text = "总 ${formatYuan(tx.netExpenseCents)} · $statusLabel ${formatYuan(tx.effectiveReimburseCents)} · 剩 ${formatYuan(tx.personalNetExpenseCents)}",
                                        color = if (tx.reimburseStatus == ReimburseStatus.REIMBURSED.name) SuijiGreen else SuijiOrange,
                                        fontSize = 11.sp
                                    )
                                } else if (tx.status == TransactionStatus.PARTIALLY_REFUNDED.name) {
                                    Text(
                                        text = "原付 ${formatYuan(tx.amountCents)} · 已退 ${formatYuan(tx.refundedCents)}",
                                        color = SuijiGreen,
                                        fontSize = 11.sp
                                    )
                                } else if (tx.status == TransactionStatus.FULLY_REFUNDED.name) {
                                    Text("已全额退款冲抵（净支出 ¥0.00）", color = SuijiGreen, fontSize = 11.sp)
                                } else if (tx.status == TransactionStatus.EXCLUDED.name) {
                                    Text("不计入支出统计", color = SuijiMuted, fontSize = 11.sp)
                                }
                            }
                            Spacer(Modifier.width(8.dp))
                            Column(horizontalAlignment = Alignment.End) {
                                val isStruck = tx.status == TransactionStatus.FULLY_REFUNDED.name ||
                                    tx.status == TransactionStatus.EXCLUDED.name
                                val amountLabel = when (tx.type) {
                                    TransactionType.EXPENSE.name -> {
                                        if (tx.status == TransactionStatus.FULLY_REFUNDED.name || tx.status == TransactionStatus.EXCLUDED.name) {
                                            "-${formatYuan(tx.amountCents)}"
                                        } else {
                                            "-${formatYuan(tx.personalNetExpenseCents)}"
                                        }
                                    }
                                    TransactionType.REFUND.name, TransactionType.INCOME.name -> "+${formatYuan(tx.amountCents)}"
                                    else -> formatYuan(tx.amountCents)
                                }
                                Text(
                                    text = amountLabel,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 15.sp,
                                    color = when {
                                        isStruck -> SuijiMuted
                                        tx.type == TransactionType.REFUND.name || tx.type == TransactionType.INCOME.name -> SuijiGreen
                                        else -> MaterialTheme.colorScheme.onSurface
                                    },
                                    textDecoration = if (isStruck) TextDecoration.LineThrough else TextDecoration.None
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AddManualTransactionDialog(
    categories: List<CategoryEntity>,
    cards: List<CreditCardEntity>,
    allTransactions: List<TransactionEntity>,
    initialDraft: VisionReceiptDraft? = null,
    onCreateCategory: (CategoryEntity) -> Unit,
    onDismiss: () -> Unit,
    onMergeIntoExisting: ((existingTxId: Long, categoryId: Long?, creditCardId: Long?, merchant: String, itemSummary: String, note: String) -> Unit)? = null,
    onConfirm: (TransactionType, Long, Long?, Long?, String, String, String, String, Int, ReimburseStatus, Long) -> Unit
) {
    val zone = remember { ZoneId.systemDefault() }
    val today = remember { LocalDate.now(zone) }
    var type by remember(initialDraft) { mutableStateOf(initialDraft?.type ?: TransactionType.EXPENSE) }
    var amountText by remember(initialDraft) {
        mutableStateOf(initialDraft?.let { formatYuan(it.amountCents, false) }.orEmpty())
    }
    var itemSummary by remember(initialDraft) { mutableStateOf(initialDraft?.itemSummary.orEmpty()) }
    var merchant by remember(initialDraft) { mutableStateOf(initialDraft?.merchant.orEmpty()) }
    var dateText by remember(initialDraft) {
        mutableStateOf(initialDraft?.transactionDate?.toString() ?: today.toString())
    }
    var note by remember(initialDraft) { mutableStateOf(initialDraft?.note.orEmpty()) }
    var tags by remember { mutableStateOf("") }

    val existingTags = remember(allTransactions) { collectExistingTags(allTransactions) }
    val filteredCats = categories.filter { !it.isArchived && it.type == type.name }
    val initialMatchedCat = remember(type, filteredCats, initialDraft) {
        val suggested = initialDraft?.suggestedCategoryName?.let { name ->
            filteredCats.firstOrNull { it.name.equals(name, ignoreCase = true) }
        }
        suggested ?: filteredCats.firstOrNull { it.parentId != null } ?: filteredCats.firstOrNull()
    }
    var selectedCatId by remember(type, filteredCats, initialDraft) {
        mutableStateOf(initialMatchedCat?.id)
    }
    var reimbursePct by remember(initialDraft, initialMatchedCat) {
        val parentCat = initialMatchedCat?.parentId?.let { pid -> categories.find { it.id == pid } }
        val pct = if (type == TransactionType.EXPENSE && initialDraft != null) {
            maxOf(initialMatchedCat?.defaultReimbursePercent ?: 0, parentCat?.defaultReimbursePercent ?: 0)
        } else 0
        mutableIntStateOf(pct)
    }
    var selectedCardId by remember(initialDraft, cards) {
        val byLast4 = initialDraft?.cardLast4?.let { last4 ->
            cards.firstOrNull { it.last4 == last4 }?.id
        }
        val resolved = if (initialDraft != null) {
            // 识图场景下仅精确匹配尾号或明确为信用卡的唯一银行，避免把储蓄卡/微信零钱/白条错归到默认信用卡
            byLast4 ?: run {
                val method = initialDraft.paymentMethodDetail
                val isNonCredit = listOf("储蓄卡", "借记卡", "零钱", "余额", "白条", "花呗").any { method.contains(it) }
                val bank = initialDraft.bankHint
                if (!isNonCredit && !bank.isNullOrBlank() && initialDraft.cardLast4.isNullOrBlank()) {
                    val matches = cards.filter { it.bankName.contains(bank.take(2)) || bank.contains(it.bankName.take(2)) }
                    if (matches.size == 1) matches.first().id else null
                } else {
                    null
                }
            }
        } else {
            cards.firstOrNull { it.isDefault }?.id ?: cards.firstOrNull()?.id
        }
        mutableStateOf(resolved)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                if (initialDraft != null) "${initialDraft.sourceLabel}核对入账" else "记一笔",
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                initialDraft?.sourceImageUri?.let { imgUri ->
                    OcrSourceThumbnailStrip(imageUriStr = imgUri)
                }
                val dupId = initialDraft?.duplicateTxId
                if (dupId != null && !initialDraft.duplicateSummary.isNullOrBlank()) {
                    Surface(
                        color = SuijiColors.orangeSoft,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                "防重提醒：账本中已有疑似同笔账单",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = SuijiOrange
                            )
                            Text(
                                initialDraft.duplicateSummary,
                                fontSize = 11.5.sp,
                                color = SuijiColors.textPrimary
                            )
                            if (onMergeIntoExisting != null) {
                                Button(
                                    onClick = {
                                        onMergeIntoExisting(
                                            dupId,
                                            selectedCatId,
                                            selectedCardId,
                                            merchant,
                                            itemSummary,
                                            note
                                        )
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("合并补全原单（不记重）", fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = type == TransactionType.EXPENSE, onClick = { type = TransactionType.EXPENSE }, label = { Text("支出") })
                    FilterChip(selected = type == TransactionType.INCOME, onClick = { type = TransactionType.INCOME }, label = { Text("收入") })
                    FilterChip(selected = type == TransactionType.REPAYMENT, onClick = { type = TransactionType.REPAYMENT }, label = { Text("还信用卡") })
                }
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { amountText = it },
                    label = { Text("金额（元）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = itemSummary,
                    onValueChange = { itemSummary = it },
                    label = { Text("买了什么（如：骑行费、咖啡）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = merchant,
                    onValueChange = { merchant = it },
                    label = { Text("商户（可选）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Text("消费日期", fontSize = 12.sp, color = SuijiMuted)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(
                        selected = dateText == today.toString(),
                        onClick = { dateText = today.toString() },
                        label = { Text("今天", fontSize = 12.sp) }
                    )
                    FilterChip(
                        selected = dateText == today.minusDays(1).toString(),
                        onClick = { dateText = today.minusDays(1).toString() },
                        label = { Text("昨天", fontSize = 12.sp) }
                    )
                    FilterChip(
                        selected = dateText == today.minusDays(2).toString(),
                        onClick = { dateText = today.minusDays(2).toString() },
                        label = { Text("前天", fontSize = 12.sp) }
                    )
                }
                OutlinedTextField(
                    value = dateText,
                    onValueChange = { dateText = it.trim() },
                    label = { Text("自定义日期 (yyyy-MM-dd)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (type == TransactionType.EXPENSE || type == TransactionType.INCOME) {
                    TwoLevelCategoryPicker(
                        categories = categories,
                        targetType = type,
                        selectedCategoryId = selectedCatId,
                        onSelectCategory = { picked ->
                            selectedCatId = picked.id
                            reimbursePct = picked.defaultReimbursePercent
                        },
                        onCreateCategory = onCreateCategory
                    )
                }
                if (type == TransactionType.EXPENSE) {
                    Text("公司报销比例", fontSize = 12.sp, color = SuijiMuted)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = reimbursePct == 0, onClick = { reimbursePct = 0 }, label = { Text("不报销", fontSize = 12.sp) })
                        FilterChip(selected = reimbursePct == 50, onClick = { reimbursePct = 50 }, label = { Text("50%", fontSize = 12.sp) })
                        FilterChip(selected = reimbursePct == 100, onClick = { reimbursePct = 100 }, label = { Text("100%", fontSize = 12.sp) })
                    }
                    Text("标签（存量直接选，新的再建）", fontSize = 12.sp, color = SuijiMuted)
                    TagSelectorBlock(
                        selectedTagsCsv = tags,
                        existingTags = existingTags,
                        onTagsChanged = { tags = it }
                    )
                }
                if (cards.isNotEmpty() || !initialDraft?.paymentMethodDetail.isNullOrBlank()) {
                    Text(
                        if (!initialDraft?.paymentMethodDetail.isNullOrBlank()) {
                            "支付方式（识别到：${initialDraft?.paymentMethodDetail}）"
                        } else {
                            "信用卡"
                        },
                        fontSize = 12.sp,
                        color = SuijiMuted
                    )
                    if (cards.isNotEmpty()) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChip(selected = selectedCardId == null, onClick = { selectedCardId = null }, label = { Text("无", fontSize = 12.sp) })
                            cards.forEach { card ->
                                FilterChip(selected = selectedCardId == card.id, onClick = { selectedCardId = card.id }, label = { Text(card.displayLabel, fontSize = 12.sp) })
                            }
                        }
                    }
                }
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text("备注（可选）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val cents = parseYuanToCents(amountText) ?: return@Button
                    val rStatus = if (reimbursePct > 0) ReimburseStatus.PENDING else ReimburseStatus.NONE
                    val nowTime = java.time.LocalTime.now(zone)
                    val pickedDate = runCatching { LocalDate.parse(dateText.trim()) }.getOrDefault(today)
                    val draftTime = initialDraft?.transactionTime
                    val tsMillis = if (draftTime != null) {
                        pickedDate.atTime(draftTime).atZone(zone).toInstant().toEpochMilli()
                    } else if (pickedDate == today) {
                        System.currentTimeMillis()
                    } else {
                        pickedDate.atTime(nowTime).atZone(zone).toInstant().toEpochMilli()
                    }
                    onConfirm(type, cents, selectedCatId, selectedCardId, merchant, itemSummary, note, tags, reimbursePct, rStatus, tsMillis)
                }
            ) { Text("保存") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

@Composable
fun BatchOcrImportDialog(
    drafts: List<VisionReceiptDraft>,
    onEditSingle: (VisionReceiptDraft) -> Unit,
    onImportSelected: (List<VisionReceiptDraft>) -> Unit,
    onDismiss: () -> Unit
) {
    var selectedIndices by remember(drafts) {
        mutableStateOf(
            drafts.indices.filter { drafts[it].duplicateTxId == null }.toSet()
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text("离线识图 · 发现 ${drafts.size} 笔账单", fontWeight = FontWeight.Bold)
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    "已通过手机端侧离线 OCR 识别出多条记录。可勾选批量入账，或点单条右侧「改」进入精细编辑。",
                    fontSize = 12.sp,
                    color = SuijiMuted
                )
                drafts.forEachIndexed { idx, draft ->
                    val checked = idx in selectedIndices
                    Card(
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(containerColor = SuijiColors.chipBg)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    selectedIndices = if (checked) selectedIndices - idx else selectedIndices + idx
                                }
                                .padding(horizontal = 8.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = { isChecked ->
                                    selectedIndices = if (isChecked) selectedIndices + idx else selectedIndices - idx
                                }
                            )
                            draft.sourceImageUri?.let { uriStr ->
                                OcrMiniThumb(imageUriStr = uriStr)
                                Spacer(Modifier.width(6.dp))
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    draft.merchant.ifBlank { draft.itemSummary },
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 13.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val meta = buildList {
                                    draft.transactionDate?.let { add(it.toString()) }
                                    if (draft.suggestedCategoryName.isNotBlank()) add(draft.suggestedCategoryName)
                                    if (draft.note.isNotBlank()) add(draft.note)
                                }.joinToString(" · ")
                                if (draft.duplicateTxId != null) {
                                    Text(
                                        "疑似已记（已取消勾选防重）· ${draft.duplicateSummary.orEmpty()}",
                                        fontSize = 10.5.sp,
                                        color = SuijiOrange,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                } else if (meta.isNotBlank()) {
                                    Text(meta, fontSize = 11.sp, color = SuijiMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            Text(
                                text = (if (draft.type == TransactionType.EXPENSE) "-" else "+") + formatYuan(draft.amountCents),
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                                color = if (draft.type == TransactionType.REFUND || draft.type == TransactionType.INCOME) SuijiGreen else SuijiColors.textPrimary
                            )
                            TextButton(
                                onClick = { onEditSingle(draft) },
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                            ) {
                                Text("改", fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = selectedIndices.isNotEmpty(),
                onClick = {
                    val picked = drafts.filterIndexed { idx, _ -> idx in selectedIndices }
                    onImportSelected(picked)
                }
            ) {
                Text("记入选中 (${selectedIndices.size} 笔)")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

@Composable
private fun rememberOcrThumbnail(imageUriStr: String, maxSide: Int): ImageBitmap? {
    val context = LocalContext.current
    var bitmap by remember(imageUriStr, maxSide) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(imageUriStr, maxSide) {
        bitmap = withContext(Dispatchers.IO) {
            runCatching {
                val uri = Uri.parse(imageUriStr)
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                context.contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it, null, bounds)
                }
                var sample = 1
                val longest = maxOf(bounds.outWidth, bounds.outHeight)
                if (longest > maxSide) {
                    while (longest / sample > maxSide * 2) sample *= 2
                }
                val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                context.contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it, null, opts)
                }?.asImageBitmap()
            }.getOrNull()
        }
    }
    return bitmap
}

@Composable
private fun OcrSourceThumbnailStrip(imageUriStr: String) {
    var expanded by remember { mutableStateOf(false) }
    val thumb = rememberOcrThumbnail(imageUriStr, maxSide = if (expanded) 900 else 280) ?: return
    Surface(
        color = SuijiColors.chipBg,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clickable { expanded = !expanded }
    ) {
        if (expanded) {
            Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("来源截图预览（点图收起 · 仅核对用，不占账本空间）", fontSize = 11.sp, color = SuijiMuted)
                Image(
                    bitmap = thumb,
                    contentDescription = "识别来源截图",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(220.dp)
                        .clip(RoundedCornerShape(8.dp))
                )
            }
        } else {
            Row(
                modifier = Modifier.padding(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Image(
                    bitmap = thumb,
                    contentDescription = "识别来源截图",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(8.dp))
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text("来源截图核对预览", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Text("点击可展开核对原图，不写入数据库", fontSize = 11.sp, color = SuijiMuted)
                }
            }
        }
    }
}

@Composable
private fun OcrMiniThumb(imageUriStr: String) {
    val thumb = rememberOcrThumbnail(imageUriStr, maxSide = 120) ?: return
    Image(
        bitmap = thumb,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = Modifier
            .size(32.dp)
            .clip(RoundedCornerShape(6.dp))
    )
}
