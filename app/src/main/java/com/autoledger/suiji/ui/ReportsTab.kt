package com.autoledger.suiji.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Autorenew
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autoledger.suiji.data.db.CategoryEntity
import com.autoledger.suiji.data.db.SubscriptionEntity
import com.autoledger.suiji.data.db.TransactionEntity
import com.autoledger.suiji.data.model.SubscriptionCycle
import com.autoledger.suiji.data.model.TransactionType
import com.autoledger.suiji.data.model.formatYuan
import com.autoledger.suiji.data.model.parseYuanToCents
import com.autoledger.suiji.domain.TagAndReimburseHelper
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters

private enum class ReportPeriod(val label: String) {
    WEEK("周"),
    MONTH("月"),
    YEAR("年"),
    CUSTOM("自定义")
}

private enum class ReportDimension(val label: String) {
    CATEGORY("按分类"),
    MERCHANT("按商户"),
    TAG("按标签"),
    CARD("按信用卡")
}

private data class DrilldownRequest(
    val title: String,
    val transactions: List<TransactionEntity>
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReportsTab(
    state: MainUiState,
    viewModel: MainViewModel
) {
    val zone = ZoneId.systemDefault()
    val today = remember { LocalDate.now(zone) }

    var period by remember { mutableStateOf(ReportPeriod.MONTH) }
    var weekAnchor by remember { mutableStateOf(today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))) }
    var selectedMonth by remember { mutableStateOf(YearMonth.from(today)) }
    var selectedYear by remember { mutableIntStateOf(today.year) }
    var customStart by remember { mutableStateOf(today.minusDays(29)) }
    var customEnd by remember { mutableStateOf(today) }
    var showCustomRangeDialog by remember { mutableStateOf(false) }

    // 口径：true = 个人净支出（扣退款+扣报销），false = 账面总支出（仅扣退款）
    var usePersonalNet by remember { mutableStateOf(true) }
    var dimension by remember { mutableStateOf(ReportDimension.CATEGORY) }
    var expandedMajorId by remember { mutableStateOf<Long?>(null) }

    var drilldown by remember { mutableStateOf<DrilldownRequest?>(null) }
    var editingTx by remember { mutableStateOf<TransactionEntity?>(null) }
    var showBudgetDialog by remember { mutableStateOf(false) }
    var budgetEditingCat by remember { mutableStateOf<CategoryEntity?>(null) }
    var showPendingReimburseDialog by remember { mutableStateOf(false) }
    var editingSub by remember { mutableStateOf<SubscriptionEntity?>(null) }
    var showAddSubDialog by remember { mutableStateOf(false) }

    val catMap = remember(state.categories) { state.categories.associateBy { it.id } }
    val cardMap = remember(state.creditCards) { state.creditCards.associateBy { it.id } }

    fun txValue(tx: TransactionEntity): Long =
        if (usePersonalNet) tx.personalNetExpenseCents else tx.netExpenseCents

    val (rangeStartDate, rangeEndDate, periodTitle) = remember(period, weekAnchor, selectedMonth, selectedYear, customStart, customEnd) {
        val mdFmt = DateTimeFormatter.ofPattern("MM/dd")
        when (period) {
            ReportPeriod.WEEK -> {
                val end = weekAnchor.plusDays(6)
                Triple(weekAnchor, end, "${weekAnchor.format(mdFmt)} - ${end.format(mdFmt)}")
            }
            ReportPeriod.MONTH -> {
                val start = selectedMonth.atDay(1)
                val end = selectedMonth.atEndOfMonth()
                Triple(start, end, "${selectedMonth.year}年 ${selectedMonth.monthValue}月")
            }
            ReportPeriod.YEAR -> {
                val start = LocalDate.of(selectedYear, 1, 1)
                val end = LocalDate.of(selectedYear, 12, 31)
                Triple(start, end, "${selectedYear}年 全年")
            }
            ReportPeriod.CUSTOM -> {
                val s = minOf(customStart, customEnd)
                val e = maxOf(customStart, customEnd)
                Triple(s, e, "${s.format(mdFmt)} ~ ${e.format(mdFmt)}")
            }
        }
    }

    val startMillis = remember(rangeStartDate) { rangeStartDate.atStartOfDay(zone).toInstant().toEpochMilli() }
    val endMillisExclusive = remember(rangeEndDate) { rangeEndDate.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() }

    val periodTxs = remember(state.transactions, startMillis, endMillisExclusive) {
        state.transactions.filter { it.timestampMillis >= startMillis && it.timestampMillis < endMillisExclusive }
    }

    val totalSelectedExpense = remember(periodTxs, usePersonalNet) { periodTxs.sumOf { txValue(it) } }
    val totalBookExpense = remember(periodTxs) { periodTxs.sumOf { it.netExpenseCents } }
    val totalPersonalExpense = remember(periodTxs) { periodTxs.sumOf { it.personalNetExpenseCents } }
    val totalReimbursed = remember(periodTxs) { periodTxs.sumOf { it.effectiveReimburseCents } }
    val periodPendingReimburse = remember(periodTxs) { periodTxs.sumOf { it.pendingReimburseCents } }
    val periodDoneReimburse = remember(totalReimbursed, periodPendingReimburse) {
        maxOf(0L, totalReimbursed - periodPendingReimburse)
    }
    val totalRefunded = remember(periodTxs) {
        periodTxs.filter { it.type == TransactionType.EXPENSE.name }.sumOf { it.refundedCents }
    }
    val totalIncome = remember(periodTxs) {
        periodTxs.filter { it.type == TransactionType.INCOME.name }.sumOf { it.amountCents }
    }

    // 全部未报销账单（跨周期全局视角）
    val allPendingReimburseTxs = remember(state.transactions) {
        state.transactions.filter { it.pendingReimburseCents > 0L }
    }
    val allPendingReimburseCents = remember(allPendingReimburseTxs) {
        allPendingReimburseTxs.sumOf { it.pendingReimburseCents }
    }

    // 趋势柱状图数据
    val trendBars = remember(state.transactions, period, weekAnchor, selectedMonth, selectedYear, usePersonalNet) {
        when (period) {
            ReportPeriod.WEEK -> {
                val labels = listOf("一", "二", "三", "四", "五", "六", "日")
                (0..6).map { offset ->
                    val d = weekAnchor.plusDays(offset.toLong())
                    val s = d.atStartOfDay(zone).toInstant().toEpochMilli()
                    val e = d.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
                    val sum = state.transactions.filter { it.timestampMillis in s until e }.sumOf { txValue(it) }
                    Triple(labels[offset], sum, d == today)
                }
            }
            ReportPeriod.YEAR -> {
                (1..12).map { m ->
                    val ym = YearMonth.of(selectedYear, m)
                    val s = ym.atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()
                    val e = ym.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()
                    val sum = state.transactions.filter { it.timestampMillis in s until e }.sumOf { txValue(it) }
                    Triple("${m}月", sum, ym == YearMonth.from(today))
                }
            }
            else -> {
                val anchor = if (period == ReportPeriod.MONTH) selectedMonth else YearMonth.from(rangeEndDate)
                (5 downTo 0).map { back ->
                    val ym = anchor.minusMonths(back.toLong())
                    val s = ym.atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()
                    val e = ym.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()
                    val sum = state.transactions.filter { it.timestampMillis in s until e }.sumOf { txValue(it) }
                    Triple("${ym.monthValue}月", sum, ym == anchor)
                }
            }
        }
    }

    // 按一级大类分组（只要报销前总花费 > 0 就展示，避免 100% 报销记录在个人净额视角下消失）
    val majorGroups = remember(periodTxs, catMap, usePersonalNet) {
        periodTxs
            .filter { it.netExpenseCents > 0L }
            .groupBy { tx ->
                val cat = tx.categoryId?.let { catMap[it] }
                cat?.rootCategory(catMap)
            }
            .map { (rootCat, list) ->
                val sum = list.sumOf { txValue(it) }
                val subBreakdown = list.groupBy { tx -> tx.categoryId?.let { catMap[it] } }
                    .map { (subCat, subList) ->
                        Triple(subCat, subList.sumOf { txValue(it) }, subList.sortedByDescending { it.netExpenseCents })
                    }
                    .sortedByDescending { it.second }
                Triple(rootCat, sum, list.sortedByDescending { it.netExpenseCents }) to subBreakdown
            }
            .sortedByDescending { it.first.second.takeIf { v -> v > 0L } ?: it.first.third.sumOf { t -> t.netExpenseCents } }
    }

    // 按标签分组
    val tagGroups = remember(periodTxs, usePersonalNet) {
        val map = HashMap<String, MutableList<TransactionEntity>>()
        for (tx in periodTxs) {
            if (tx.netExpenseCents <= 0L) continue
            val tags = tx.tagList.ifEmpty { listOf("无标签") }
            for (tag in tags) {
                map.getOrPut(tag) { mutableListOf() }.add(tx)
            }
        }
        map.entries
            .map { (tag, list) -> Triple(tag, list.sumOf { txValue(it) }, list.sortedByDescending { it.netExpenseCents }) }
            .sortedByDescending { it.second }
    }

    // 按高频商户分组 Top 10
    val merchantGroups = remember(periodTxs, usePersonalNet) {
        periodTxs
            .filter { it.netExpenseCents > 0L }
            .groupBy { tx -> tx.merchant.ifBlank { tx.itemSummary }.ifBlank { "未知商户" } }
            .map { (name, list) -> Triple(name, list.sumOf { txValue(it) }, list.sortedByDescending { it.netExpenseCents }) }
            .sortedByDescending { it.second }
            .take(10)
    }

    // 上一周期对比（周环比 / 月环比）
    val prevPeriodExpense = remember(state.transactions, period, rangeStartDate, rangeEndDate, usePersonalNet) {
        val (prevStart, prevEnd) = when (period) {
            ReportPeriod.MONTH -> {
                val pm = selectedMonth.minusMonths(1)
                pm.atDay(1) to pm.atEndOfMonth()
            }
            ReportPeriod.WEEK -> weekAnchor.minusWeeks(1) to weekAnchor.minusDays(1)
            ReportPeriod.YEAR -> LocalDate.of(selectedYear - 1, 1, 1) to LocalDate.of(selectedYear - 1, 12, 31)
            ReportPeriod.CUSTOM -> return@remember 0L
        }
        val pStartMs = prevStart.atStartOfDay(zone).toInstant().toEpochMilli()
        val pEndMs = prevEnd.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        state.transactions
            .filter { it.timestampMillis in pStartMs until pEndMs && it.netExpenseCents > 0L }
            .sumOf { txValue(it) }
    }

    // 按信用卡分组
    val cardGroups = remember(periodTxs, cardMap, usePersonalNet) {
        periodTxs
            .filter { it.netExpenseCents > 0L }
            .groupBy { tx -> tx.creditCardId?.let { cardMap[it]?.displayLabel } ?: tx.paymentMethodDetail.ifBlank { tx.paymentChannel } }
            .map { (label, list) -> Triple(label, list.sumOf { txValue(it) }, list.sortedByDescending { it.netExpenseCents }) }
            .sortedByDescending { it.second }
    }

    val budgetCents = state.settings.monthlyBudgetCents
    val budgetRatio = if (period == ReportPeriod.MONTH && budgetCents > 0L) {
        totalSelectedExpense.toFloat() / budgetCents.toFloat()
    } else {
        0f
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(SuijiBg),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. 周期选择器（周 / 月 / 年 / 自定义）
        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ReportPeriod.entries.forEach { p ->
                        FilterChip(
                            selected = period == p,
                            onClick = {
                                period = p
                                if (p == ReportPeriod.CUSTOM) showCustomRangeDialog = true
                            },
                            label = { Text(p.label, fontSize = 12.sp) }
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    FilterChip(
                        selected = usePersonalNet,
                        onClick = { usePersonalNet = !usePersonalNet },
                        label = { Text(if (usePersonalNet) "个人净额" else "账面总额", fontSize = 11.sp) }
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        enabled = period != ReportPeriod.CUSTOM,
                        onClick = {
                            when (period) {
                                ReportPeriod.WEEK -> weekAnchor = weekAnchor.minusWeeks(1)
                                ReportPeriod.MONTH -> selectedMonth = selectedMonth.minusMonths(1)
                                ReportPeriod.YEAR -> selectedYear -= 1
                                ReportPeriod.CUSTOM -> {}
                            }
                        }
                    ) {
                        Icon(Icons.Rounded.ChevronLeft, contentDescription = "上一周期")
                    }
                    Text(
                        text = periodTitle,
                        fontWeight = FontWeight.Bold,
                        fontSize = 17.sp,
                        modifier = Modifier.clickable {
                            if (period == ReportPeriod.CUSTOM) showCustomRangeDialog = true
                        }
                    )
                    IconButton(
                        enabled = period != ReportPeriod.CUSTOM,
                        onClick = {
                            when (period) {
                                ReportPeriod.WEEK -> weekAnchor = weekAnchor.plusWeeks(1)
                                ReportPeriod.MONTH -> selectedMonth = selectedMonth.plusMonths(1)
                                ReportPeriod.YEAR -> selectedYear += 1
                                ReportPeriod.CUSTOM -> {}
                            }
                        }
                    ) {
                        Icon(Icons.Rounded.ChevronRight, contentDescription = "下一周期")
                    }
                }
            }
        }

        // 2. 总览与预算进度卡片
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = SuijiColors.card),
                shape = RoundedCornerShape(18.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            if (usePersonalNet) "个人真实净支出（已扣退款与分摊）" else "账面总支出（已扣退款，含报销/分摊）",
                            color = SuijiMuted,
                            fontSize = 12.sp
                        )
                        if (period == ReportPeriod.MONTH) {
                            TextButton(onClick = { showBudgetDialog = true }) {
                                Text(
                                    if (budgetCents > 0L) "总预算 ${formatYuan(budgetCents)}" else "设月预算",
                                    fontSize = 12.sp
                                )
                            }
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.Bottom,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(formatYuan(totalSelectedExpense), fontSize = 28.sp, fontWeight = FontWeight.Bold)
                        if (prevPeriodExpense > 0L && period != ReportPeriod.CUSTOM) {
                            val diff = totalSelectedExpense - prevPeriodExpense
                            val pct = (diff * 100.0 / prevPeriodExpense).toInt()
                            val periodWord = when (period) {
                                ReportPeriod.WEEK -> "较上周"
                                ReportPeriod.MONTH -> "较上月"
                                ReportPeriod.YEAR -> "较上年"
                                ReportPeriod.CUSTOM -> ""
                            }
                            Surface(
                                color = if (diff > 0L) SuijiColors.redSoft else SuijiColors.greenSoft,
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Text(
                                    text = "$periodWord ${if (diff >= 0L) "+$pct%" else "$pct%"}",
                                    color = if (diff > 0L) SuijiRed else SuijiGreen,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    // 永远同屏明确展示三数：报销/分摊前总花费 / 报销分摊 / 剩余自付
                    Surface(
                        color = SuijiColors.subtleCard,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("总花费", fontSize = 11.sp, color = SuijiMuted)
                                Text(formatYuan(totalBookExpense), fontSize = 14.sp, fontWeight = FontWeight.Bold)
                            }
                            Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                                Text("报销 / 分摊", fontSize = 11.sp, color = SuijiMuted)
                                Text(
                                    "-${formatYuan(totalReimbursed)}",
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (totalReimbursed > 0L) SuijiGreen else SuijiMuted
                                )
                                if (totalReimbursed > 0L) {
                                    Text(
                                        "已结${formatYuan(periodDoneReimburse, false)}/待结${formatYuan(periodPendingReimburse, false)}",
                                        fontSize = 9.sp,
                                        color = SuijiMuted,
                                        maxLines = 1
                                    )
                                }
                            }
                            Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                                Text("剩余自付", fontSize = 11.sp, color = SuijiMuted)
                                Text(
                                    formatYuan(totalPersonalExpense),
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = SuijiColors.accentBlue
                                )
                            }
                        }
                    }
                    if (period == ReportPeriod.MONTH && budgetCents > 0L) {
                        Spacer(Modifier.height(8.dp))
                        LinearProgressIndicator(
                            progress = { budgetRatio.coerceIn(0f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp)
                                .clip(RoundedCornerShape(4.dp)),
                            color = when {
                                budgetRatio > 1f -> SuijiRed
                                budgetRatio >= 0.8f -> SuijiOrange
                                else -> SuijiBlue
                            },
                            trackColor = SuijiColors.track
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = if (budgetRatio > 1f) {
                                "已超出月预算 ${formatYuan(totalSelectedExpense - budgetCents)}"
                            } else {
                                "剩余预算 ${formatYuan(budgetCents - totalSelectedExpense)}（已用 ${(budgetRatio * 100).toInt()}%）"
                            },
                            fontSize = 12.sp,
                            color = if (budgetRatio > 1f) SuijiRed else SuijiMuted
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("已冲抵退款 ${formatYuan(totalRefunded)}", fontSize = 12.sp, color = SuijiGreen)
                        if (totalIncome > 0L) {
                            Text("收入 ${formatYuan(totalIncome)}", fontSize = 12.sp, color = SuijiGreen)
                        }
                    }
                }
            }
        }

        // 3. 趋势柱状图
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = SuijiColors.card),
                shape = RoundedCornerShape(18.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        when (period) {
                            ReportPeriod.WEEK -> "本周每日支出趋势"
                            ReportPeriod.YEAR -> "${selectedYear}年各月支出趋势"
                            else -> "近 6 个月支出趋势"
                        },
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp
                    )
                    Spacer(Modifier.height(12.dp))
                    val maxVal = trendBars.maxOfOrNull { it.second }?.coerceAtLeast(100L) ?: 100L
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(132.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.Bottom
                    ) {
                        trendBars.forEach { (label, cents, isHighlight) ->
                            val frac = (cents.toFloat() / maxVal.toFloat()).coerceIn(0f, 1f)
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Bottom,
                                modifier = Modifier.weight(1f)
                            ) {
                                if (cents > 0L && trendBars.size <= 7) {
                                    Text(
                                        "${cents / 100}",
                                        fontSize = 10.sp,
                                        color = if (isHighlight) SuijiBlue else SuijiMuted,
                                        maxLines = 1
                                    )
                                }
                                Spacer(Modifier.height(3.dp))
                                Box(
                                    modifier = Modifier
                                        .width(if (trendBars.size > 8) 12.dp else 22.dp)
                                        .height((68f * frac).dp.coerceAtLeast(if (cents > 0L) 4.dp else 2.dp))
                                        .clip(RoundedCornerShape(topStart = 5.dp, topEnd = 5.dp))
                                        .background(if (isHighlight) SuijiBlue else if (SuijiColors.isDark) Color(0xFF28436E) else Color(0xFFBFDBFE))
                                )
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    label,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    color = if (isHighlight) SuijiColors.accentBlue else SuijiMuted,
                                    fontWeight = if (isHighlight) FontWeight.Bold else FontWeight.Normal
                                )
                            }
                        }
                    }
                }
            }
        }

        // 4. 待报销提醒汇总卡
        if (allPendingReimburseCents > 0L) {
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showPendingReimburseDialog = true },
                    colors = CardDefaults.cardColors(containerColor = SuijiColors.amberSoft),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("待报销 / 待结分摊汇总", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = if (SuijiColors.isDark) Color(0xFFFCD34D) else Color(0xFF92400E))
                            Text(
                                "共 ${allPendingReimburseTxs.size} 笔待报销，点击查看清单并一键核销",
                                fontSize = 12.sp,
                                color = if (SuijiColors.isDark) Color(0xFFFDE68A) else Color(0xFFB45309)
                            )
                        }
                        Text(
                            formatYuan(allPendingReimburseCents),
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            color = SuijiOrange
                        )
                    }
                }
            }
        }

        // 5. 多维可点击下钻统计（按分类 / 按标签 / 按信用卡）
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = SuijiColors.card),
                shape = RoundedCornerShape(18.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("构成占比（点击可下钻明细）", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ReportDimension.entries.forEach { d ->
                            FilterChip(
                                selected = dimension == d,
                                onClick = { dimension = d },
                                label = { Text(d.label, fontSize = 12.sp) }
                            )
                        }
                    }

                    when (dimension) {
                        ReportDimension.CATEGORY -> {
                            if (majorGroups.isEmpty()) {
                                Text("当前周期暂无有效支出", color = SuijiMuted, fontSize = 13.sp)
                            } else {
                                majorGroups.forEach { (majorTuple, subList) ->
                                    val (rootCat, sumCents, txList) = majorTuple
                                    val majorBookCents = txList.sumOf { it.netExpenseCents }
                                    val majorReimbCents = txList.sumOf { it.effectiveReimburseCents }
                                    val majorPersonalCents = txList.sumOf { it.personalNetExpenseCents }
                                    val ratio = if (totalSelectedExpense > 0L) sumCents.toFloat() / totalSelectedExpense.toFloat() else 0f
                                    val barColor = runCatching {
                                        Color(android.graphics.Color.parseColor(rootCat?.colorHex ?: "#1E6BF1"))
                                    }.getOrDefault(SuijiBlue)
                                    val isExpanded = expandedMajorId == (rootCat?.id ?: -1L)
                                    val catBudget = rootCat?.monthlyBudgetCents

                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(if (isExpanded) SuijiColors.subtleCard else Color.Transparent)
                                            .clickable {
                                                val keyId = rootCat?.id ?: -1L
                                                expandedMajorId = if (isExpanded) null else keyId
                                            }
                                            .padding(vertical = 6.dp, horizontal = 4.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            CategoryIconBadge(category = rootCat, sizeDp = 28)
                                            Spacer(Modifier.width(8.dp))
                                            Text(
                                                "${rootCat?.name ?: "未分类"} (${(ratio * 100).toInt()}%) · ${txList.size}笔",
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                modifier = Modifier.weight(1f)
                                            )
                                            Text(formatYuan(sumCents), fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                            Spacer(Modifier.width(4.dp))
                                            Icon(
                                                if (isExpanded) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                                                contentDescription = null,
                                                tint = SuijiMuted,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                        // 凡含报销的大类（如 AI与效率工具），直接明确列出：总花 / 报销 / 剩余自付
                                        if (majorReimbCents > 0L) {
                                            Spacer(Modifier.height(3.dp))
                                            Text(
                                                text = "总花 ${formatYuan(majorBookCents)} · 报销 ${formatYuan(majorReimbCents)} · 剩余自付 ${formatYuan(majorPersonalCents)}",
                                                fontSize = 11.sp,
                                                color = SuijiColors.accentBlue,
                                                fontWeight = FontWeight.Medium
                                            )
                                        }
                                        Spacer(Modifier.height(4.dp))
                                        LinearProgressIndicator(
                                            progress = { ratio.coerceIn(0f, 1f) },
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(6.dp)
                                                .clip(RoundedCornerShape(3.dp)),
                                            color = barColor,
                                            trackColor = SuijiColors.divider
                                        )

                                        // 单分类月预算进度提示
                                        if (period == ReportPeriod.MONTH && catBudget != null && catBudget > 0L) {
                                            val bRatio = sumCents.toFloat() / catBudget.toFloat()
                                            Spacer(Modifier.height(3.dp))
                                            Text(
                                                text = "分类预算：${formatYuan(sumCents)} / ${formatYuan(catBudget)} (${(bRatio * 100).toInt()}%)",
                                                fontSize = 11.sp,
                                                color = when {
                                                    bRatio > 1f -> SuijiRed
                                                    bRatio >= 0.8f -> SuijiOrange
                                                    else -> SuijiMuted
                                                }
                                            )
                                        }

                                        if (isExpanded) {
                                            Spacer(Modifier.height(8.dp))
                                            if (majorReimbCents > 0L) {
                                                val majorPendingReimb = txList.sumOf { it.pendingReimburseCents }
                                                val majorDoneReimb = maxOf(0L, majorReimbCents - majorPendingReimb)
                                                Surface(
                                                    color = SuijiColors.blueSoft,
                                                    shape = RoundedCornerShape(10.dp),
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(horizontal = 4.dp, vertical = 2.dp)
                                                ) {
                                                    Row(
                                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                                        horizontalArrangement = Arrangement.SpaceBetween
                                                    ) {
                                                        Column {
                                                            Text("报销前总花", fontSize = 10.sp, color = SuijiMuted)
                                                            Text(formatYuan(majorBookCents), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                                        }
                                                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                                            Text("报销(已${formatYuan(majorDoneReimb, false)}/待${formatYuan(majorPendingReimb, false)})", fontSize = 10.sp, color = SuijiMuted)
                                                            Text("-${formatYuan(majorReimbCents)}", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = SuijiGreen)
                                                        }
                                                        Column(horizontalAlignment = Alignment.End) {
                                                            Text("剩余自付", fontSize = 10.sp, color = SuijiMuted)
                                                            Text(formatYuan(majorPersonalCents), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = SuijiColors.accentBlue)
                                                        }
                                                    }
                                                }
                                                Spacer(Modifier.height(4.dp))
                                            }
                                            subList.forEach { (subCat, subCents, subTxs) ->
                                                val subBook = subTxs.sumOf { it.netExpenseCents }
                                                val subReimb = subTxs.sumOf { it.effectiveReimburseCents }
                                                val subPersonal = subTxs.sumOf { it.personalNetExpenseCents }
                                                Column(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .clickable {
                                                            drilldown = DrilldownRequest(
                                                                title = "${rootCat?.name ?: "未分类"} · ${subCat?.name ?: "直接归类"}（${subTxs.size}笔）",
                                                                transactions = subTxs
                                                            )
                                                        }
                                                        .padding(vertical = 5.dp, horizontal = 8.dp)
                                                ) {
                                                    Row(
                                                        modifier = Modifier.fillMaxWidth(),
                                                        horizontalArrangement = Arrangement.SpaceBetween,
                                                        verticalAlignment = Alignment.CenterVertically
                                                    ) {
                                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                                            Icon(
                                                                imageVector = CategoryIconCatalog.iconForCategory(subCat, rootCat),
                                                                contentDescription = null,
                                                                tint = barColor,
                                                                modifier = Modifier.size(15.dp)
                                                            )
                                                            Spacer(Modifier.width(6.dp))
                                                            Text(
                                                                "${subCat?.name ?: rootCat?.name ?: "未分类"} (${subTxs.size}笔)",
                                                                fontSize = 12.sp,
                                                                color = SuijiColors.textSecondary
                                                            )
                                                        }
                                                        Text(
                                                            "${formatYuan(subCents)} →",
                                                            fontSize = 12.sp,
                                                            color = SuijiBlue,
                                                            fontWeight = FontWeight.Medium
                                                        )
                                                    }
                                                    if (subReimb > 0L) {
                                                        Text(
                                                            "   总 ${formatYuan(subBook)} · 报销 ${formatYuan(subReimb)} · 剩 ${formatYuan(subPersonal)}",
                                                            fontSize = 10.sp,
                                                            color = SuijiMuted
                                                        )
                                                    }
                                                }
                                            }
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween
                                            ) {
                                                if (rootCat != null) {
                                                    TextButton(onClick = { budgetEditingCat = rootCat }) {
                                                        Text(
                                                            if (catBudget != null && catBudget > 0L) "改分类预算" else "+ 设月预算",
                                                            fontSize = 12.sp
                                                        )
                                                    }
                                                }
                                                TextButton(
                                                    onClick = {
                                                        drilldown = DrilldownRequest(
                                                            title = "${rootCat?.name ?: "未分类"} 全部明细（${txList.size}笔）",
                                                            transactions = txList
                                                        )
                                                    }
                                                ) {
                                                    Text("查看全部 ${txList.size} 笔明细 →", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        ReportDimension.MERCHANT -> {
                            if (merchantGroups.isEmpty()) {
                                Text("当前周期暂无有效支出", color = SuijiMuted, fontSize = 13.sp)
                            } else {
                                merchantGroups.forEachIndexed { rank, (name, sumCents, txList) ->
                                    val ratio = if (totalSelectedExpense > 0L) sumCents.toFloat() / totalSelectedExpense.toFloat() else 0f
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                drilldown = DrilldownRequest("$name 明细（${txList.size}笔）", txList)
                                            }
                                            .padding(vertical = 6.dp)
                                    ) {
                                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                            Text(
                                                "${rank + 1}. $name · ${txList.size}笔",
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.Medium,
                                                modifier = Modifier.weight(1f).padding(end = 8.dp),
                                                maxLines = 1
                                            )
                                            Text("${formatYuan(sumCents)} →", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = SuijiBlue)
                                        }
                                        Spacer(Modifier.height(4.dp))
                                        LinearProgressIndicator(
                                            progress = { ratio.coerceIn(0f, 1f) },
                                            modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                                            color = Color(0xFF6366F1),
                                            trackColor = SuijiColors.divider
                                        )
                                    }
                                }
                            }
                        }

                        ReportDimension.TAG -> {
                            if (tagGroups.isEmpty()) {
                                Text("当前周期暂无带标签消费", color = SuijiMuted, fontSize = 13.sp)
                            } else {
                                tagGroups.forEach { (tag, sumCents, txList) ->
                                    val ratio = if (totalSelectedExpense > 0L) sumCents.toFloat() / totalSelectedExpense.toFloat() else 0f
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                drilldown = DrilldownRequest("$tag 明细（${txList.size}笔）", txList)
                                            }
                                            .padding(vertical = 6.dp)
                                    ) {
                                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                            Text("$tag · ${txList.size}笔 (${(ratio * 100).toInt()}%)", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                            Text("${formatYuan(sumCents)} →", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = SuijiBlue)
                                        }
                                        Spacer(Modifier.height(4.dp))
                                        LinearProgressIndicator(
                                            progress = { ratio.coerceIn(0f, 1f) },
                                            modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                                            color = SuijiBlue,
                                            trackColor = SuijiColors.divider
                                        )
                                    }
                                }
                            }
                        }

                        ReportDimension.CARD -> {
                            if (cardGroups.isEmpty()) {
                                Text("当前周期暂无消费记录", color = SuijiMuted, fontSize = 13.sp)
                            } else {
                                cardGroups.forEach { (label, sumCents, txList) ->
                                    val ratio = if (totalSelectedExpense > 0L) sumCents.toFloat() / totalSelectedExpense.toFloat() else 0f
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                drilldown = DrilldownRequest("$label 明细（${txList.size}笔）", txList)
                                            }
                                            .padding(vertical = 6.dp)
                                    ) {
                                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                            Text("$label · ${txList.size}笔", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                            Text("${formatYuan(sumCents)} →", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = SuijiBlue)
                                        }
                                        Spacer(Modifier.height(4.dp))
                                        LinearProgressIndicator(
                                            progress = { ratio.coerceIn(0f, 1f) },
                                            modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                                            color = Color(0xFF0EA5E9),
                                            trackColor = SuijiColors.divider
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 6. 固定订阅追踪卡（支持月付 / 年付 + 报销折算）
        item {
            val totalMonthlyPersonal = state.subscriptions.sumOf { it.personalMonthlyEquivalentCents }
            val totalMonthlyBook = state.subscriptions.sumOf { it.monthlyEquivalentCents }
            val totalYearlyBook = state.subscriptions.sumOf { it.yearlyEquivalentCents }

            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = SuijiColors.card),
                shape = RoundedCornerShape(18.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Autorenew, contentDescription = null, tint = SuijiBlue, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("固定会员与周期订阅", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        }
                        TextButton(onClick = { showAddSubDialog = true }) {
                            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            Text("添加")
                        }
                    }

                    if (state.subscriptions.isEmpty()) {
                        Text(
                            "暂无订阅追踪。可在此添加月付/年付会员（如 GPT、Google One、山姆会员、域名），或在账单详情页一键加入。",
                            fontSize = 12.sp,
                            color = SuijiMuted
                        )
                    } else {
                        Surface(color = SuijiColors.subtleCard, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column {
                                    Text("月均个人净摊销", fontSize = 11.sp, color = SuijiMuted)
                                    Text(formatYuan(totalMonthlyPersonal), fontSize = 16.sp, fontWeight = FontWeight.Bold, color = SuijiColors.accentBlue)
                                }
                                Column(horizontalAlignment = Alignment.End) {
                                    Text("账面月均 / 年化总计", fontSize = 11.sp, color = SuijiMuted)
                                    Text("${formatYuan(totalMonthlyBook)} / ${formatYuan(totalYearlyBook)}", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }

                        state.subscriptions.forEach { sub ->
                            val (nextDate, daysLeft) = TagAndReimburseHelper.nextChargeDate(sub, today)
                            val cycleText = if (sub.billingCycle == SubscriptionCycle.YEARLY.name) "年付" else "月付"
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { editingSub = sub }
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(sub.name, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                                        Spacer(Modifier.width(6.dp))
                                        Surface(color = SuijiColors.blueSoft, shape = RoundedCornerShape(6.dp)) {
                                            Text(cycleText, color = SuijiBlue, fontSize = 10.sp, modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp))
                                        }
                                        if (sub.reimbursePercent > 0) {
                                            Spacer(Modifier.width(4.dp))
                                            Surface(color = SuijiColors.greenSoft, shape = RoundedCornerShape(6.dp)) {
                                                Text("报销${sub.reimbursePercent}%", color = SuijiGreen, fontSize = 10.sp, modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp))
                                            }
                                        }
                                    }
                                    Text(
                                        "下次扣费 ${nextDate.monthValue}月${nextDate.dayOfMonth}日（${if (daysLeft == 0L) "今天" else "${daysLeft}天后"}）",
                                        fontSize = 11.sp,
                                        color = if (daysLeft <= 3L) SuijiOrange else SuijiMuted
                                    )
                                }
                                Text(formatYuan(sub.amountCents), fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                Spacer(Modifier.width(6.dp))
                                Surface(
                                    color = SuijiColors.blueSoft,
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier.clickable { viewModel.recordSubscriptionNow(sub) }
                                ) {
                                    Text(
                                        "记一笔",
                                        color = SuijiBlue,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        item { Spacer(Modifier.height(72.dp)) }
    }

    // 下钻明细弹窗
    drilldown?.let { req ->
        val timeFmt = remember { DateTimeFormatter.ofPattern("MM-dd HH:mm").withZone(ZoneId.systemDefault()) }
        val drillBook = req.transactions.sumOf { it.netExpenseCents }
        val drillReimb = req.transactions.sumOf { it.effectiveReimburseCents }
        val drillPersonal = req.transactions.sumOf { it.personalNetExpenseCents }
        AlertDialog(
            onDismissRequest = { drilldown = null },
            title = { Text(req.title, fontWeight = FontWeight.Bold, fontSize = 16.sp) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Surface(color = SuijiColors.blueSoft, shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            Text(
                                if (drillReimb > 0L) {
                                    "总花费 ${formatYuan(drillBook)} · 报销 ${formatYuan(drillReimb)} · 剩余自付 ${formatYuan(drillPersonal)}"
                                } else {
                                    "本项合计：${formatYuan(drillBook)}"
                                },
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = SuijiColors.accentBlue
                            )
                        }
                    }
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 380.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(req.transactions, key = { it.id }) { tx ->
                            Surface(
                                color = SuijiColors.subtleCard,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        drilldown = null
                                        editingTx = tx
                                    }
                            ) {
                                Row(
                                    modifier = Modifier.padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(tx.displayTitle, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(
                                            "${timeFmt.format(Instant.ofEpochMilli(tx.timestampMillis))} · ${tx.tags.ifBlank { tx.paymentChannel }}",
                                            fontSize = 11.sp,
                                            color = SuijiMuted
                                        )
                                        if (tx.effectiveReimburseCents > 0L) {
                                            Text(
                                                "总 ${formatYuan(tx.netExpenseCents)} · 报销 ${formatYuan(tx.effectiveReimburseCents)} · 剩 ${formatYuan(tx.personalNetExpenseCents)}",
                                                fontSize = 10.sp,
                                                color = SuijiGreen
                                            )
                                        }
                                    }
                                    Column(horizontalAlignment = Alignment.End) {
                                        Text(formatYuan(txValue(tx)), fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { drilldown = null }) { Text("关闭") }
            }
        )
    }

    // 从报表下钻点击直接打开全屏编辑器
    editingTx?.let { tx ->
        FullScreenTransactionEditorDialog(
            tx = tx,
            allTransactions = state.transactions,
            categories = state.categories,
            cards = state.creditCards,
            onDismiss = { editingTx = null },
            onCreateCategory = { viewModel.saveCategory(it) },
            onSave = { catId, cardId, merchant, item, note, cents, excluded, tags, rPct, rCents, rStatus, tsMillis, methodDetail ->
                viewModel.updateTransaction(tx, catId, cardId, merchant, item, note, cents, excluded, tags, rPct, rCents, rStatus, tsMillis, methodDetail)
                editingTx = null
            },
            onRecordRefund = { refundCents, note ->
                viewModel.recordManualRefund(tx.id, refundCents, note)
                editingTx = null
            },
            onLinkRefundToExpense = { origId ->
                viewModel.linkRefundToExpense(tx.id, origId)
                editingTx = null
            },
            onSplit = { parts ->
                viewModel.splitTransaction(tx.id, parts)
                editingTx = null
            },
            onAddSubscription = { cycle ->
                viewModel.addSubscriptionFromTransaction(tx, cycle)
            },
            onMarkReviewed = {
                viewModel.markReviewed(tx)
                editingTx = null
            },
            onDelete = {
                viewModel.deleteTransaction(tx.id)
                editingTx = null
            }
        )
    }

    // 待报销清单弹窗
    if (showPendingReimburseDialog) {
        AlertDialog(
            onDismissRequest = { showPendingReimburseDialog = false },
            title = { Text("待报销清单（${formatYuan(allPendingReimburseCents)}）", fontWeight = FontWeight.Bold) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    allPendingReimburseTxs.forEach { tx ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(tx.displayTitle, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                Text("实付 ${formatYuan(tx.netExpenseCents)} · 报销 ${tx.reimbursePercent}%", fontSize = 11.sp, color = SuijiMuted)
                            }
                            Text(formatYuan(tx.pendingReimburseCents), fontWeight = FontWeight.Bold, color = SuijiOrange)
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.batchMarkReimbursed(allPendingReimburseTxs.map { it.id }.toSet())
                        showPendingReimburseDialog = false
                    }
                ) { Text("全部标为已报销") }
            },
            dismissButton = {
                TextButton(onClick = { showPendingReimburseDialog = false }) { Text("关闭") }
            }
        )
    }

    // 总预算弹窗
    if (showBudgetDialog) {
        var budgetInput by remember { mutableStateOf(formatYuan(budgetCents, false)) }
        AlertDialog(
            onDismissRequest = { showBudgetDialog = false },
            title = { Text("设置月度总预算") },
            text = {
                OutlinedTextField(
                    value = budgetInput,
                    onValueChange = { budgetInput = it },
                    label = { Text("每月预算金额（元）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(onClick = {
                    viewModel.saveMonthlyBudget(parseYuanToCents(budgetInput) ?: 0L)
                    showBudgetDialog = false
                }) { Text("保存") }
            },
            dismissButton = {
                TextButton(onClick = { showBudgetDialog = false }) { Text("取消") }
            }
        )
    }

    // 单分类月预算弹窗
    budgetEditingCat?.let { cat ->
        var input by remember { mutableStateOf(cat.monthlyBudgetCents?.let { formatYuan(it, false) }.orEmpty()) }
        AlertDialog(
            onDismissRequest = { budgetEditingCat = null },
            title = { Text("设置「${cat.name}」月度预算") },
            text = {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    label = { Text("月度预算（元，留空清除）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(onClick = {
                    val cents = parseYuanToCents(input)
                    viewModel.updateCategoryBudget(cat, cents)
                    budgetEditingCat = null
                }) { Text("保存") }
            },
            dismissButton = {
                TextButton(onClick = { budgetEditingCat = null }) { Text("取消") }
            }
        )
    }

    // 自定义起止日期弹窗
    if (showCustomRangeDialog) {
        var startStr by remember { mutableStateOf(customStart.toString()) }
        var endStr by remember { mutableStateOf(customEnd.toString()) }
        AlertDialog(
            onDismissRequest = { showCustomRangeDialog = false },
            title = { Text("自定义统计区间", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = false, onClick = { startStr = today.minusDays(6).toString(); endStr = today.toString() }, label = { Text("近7天", fontSize = 12.sp) })
                        FilterChip(selected = false, onClick = { startStr = today.minusDays(29).toString(); endStr = today.toString() }, label = { Text("近30天", fontSize = 12.sp) })
                        FilterChip(selected = false, onClick = { startStr = today.minusDays(89).toString(); endStr = today.toString() }, label = { Text("近90天", fontSize = 12.sp) })
                        FilterChip(selected = false, onClick = { startStr = LocalDate.of(today.year, 1, 1).toString(); endStr = today.toString() }, label = { Text("今年至今", fontSize = 12.sp) })
                    }
                    OutlinedTextField(
                        value = startStr,
                        onValueChange = { startStr = it },
                        label = { Text("开始日期 (yyyy-MM-dd)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = endStr,
                        onValueChange = { endStr = it },
                        label = { Text("结束日期 (yyyy-MM-dd)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    val s = runCatching { LocalDate.parse(startStr.trim()) }.getOrNull()
                    val e = runCatching { LocalDate.parse(endStr.trim()) }.getOrNull()
                    if (s != null && e != null) {
                        customStart = s
                        customEnd = e
                        showCustomRangeDialog = false
                    }
                }) { Text("确定") }
            },
            dismissButton = {
                TextButton(onClick = { showCustomRangeDialog = false }) { Text("取消") }
            }
        )
    }

    // 添加 / 编辑订阅弹窗
    if (showAddSubDialog || editingSub != null) {
        SubscriptionEditDialog(
            initial = editingSub,
            onDismiss = {
                showAddSubDialog = false
                editingSub = null
            },
            onSave = { sub ->
                viewModel.saveSubscription(sub)
                showAddSubDialog = false
                editingSub = null
            },
            onDelete = editingSub?.let { sub ->
                {
                    viewModel.deleteSubscription(sub.id)
                    editingSub = null
                }
            }
        )
    }
}

@Composable
private fun SubscriptionEditDialog(
    initial: SubscriptionEntity?,
    onDismiss: () -> Unit,
    onSave: (SubscriptionEntity) -> Unit,
    onDelete: (() -> Unit)? = null
) {
    var name by remember { mutableStateOf(initial?.name.orEmpty()) }
    var amountText by remember { mutableStateOf(initial?.let { formatYuan(it.amountCents, false) }.orEmpty()) }
    var cycle by remember {
        mutableStateOf(
            if (initial?.billingCycle == SubscriptionCycle.YEARLY.name) SubscriptionCycle.YEARLY else SubscriptionCycle.MONTHLY
        )
    }
    var billingMonth by remember { mutableStateOf((initial?.billingMonth ?: 1).toString()) }
    var billingDay by remember { mutableStateOf((initial?.billingDay ?: 1).toString()) }
    var reimbursePct by remember { mutableIntStateOf(initial?.reimbursePercent ?: 0) }
    var note by remember { mutableStateOf(initial?.note.orEmpty()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "添加固定订阅" else "编辑固定订阅", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("订阅名称") },
                    placeholder = { Text("如 GPT、Google One、山姆会员") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { amountText = it },
                    label = { Text("每期金额（元）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = cycle == SubscriptionCycle.MONTHLY, onClick = { cycle = SubscriptionCycle.MONTHLY }, label = { Text("按月付") })
                    FilterChip(selected = cycle == SubscriptionCycle.YEARLY, onClick = { cycle = SubscriptionCycle.YEARLY }, label = { Text("按年付") })
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (cycle == SubscriptionCycle.YEARLY) {
                        OutlinedTextField(
                            value = billingMonth,
                            onValueChange = { billingMonth = it.filter(Char::isDigit).take(2) },
                            label = { Text("扣费月(1-12)") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    OutlinedTextField(
                        value = billingDay,
                        onValueChange = { billingDay = it.filter(Char::isDigit).take(2) },
                        label = { Text("扣费日(1-28)") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                Text("公司报销比例", fontSize = 12.sp, color = SuijiMuted)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = reimbursePct == 0, onClick = { reimbursePct = 0 }, label = { Text("无", fontSize = 12.sp) })
                    FilterChip(selected = reimbursePct == 50, onClick = { reimbursePct = 50 }, label = { Text("50%", fontSize = 12.sp) })
                    FilterChip(selected = reimbursePct == 100, onClick = { reimbursePct = 100 }, label = { Text("100%", fontSize = 12.sp) })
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
                    if (name.isBlank()) return@Button
                    onSave(
                        SubscriptionEntity(
                            id = initial?.id ?: 0L,
                            name = name.trim(),
                            amountCents = cents,
                            billingCycle = cycle.name,
                            billingDay = (billingDay.toIntOrNull() ?: 1).coerceIn(1, 28),
                            billingMonth = (billingMonth.toIntOrNull() ?: 1).coerceIn(1, 12),
                            reimbursePercent = reimbursePct,
                            note = note.trim()
                        )
                    )
                }
            ) { Text("保存") }
        },
        dismissButton = {
            Row {
                if (onDelete != null) {
                    TextButton(onClick = onDelete) { Text("删除", color = SuijiRed) }
                }
                TextButton(onClick = onDismiss) { Text("取消") }
            }
        }
    )
}
