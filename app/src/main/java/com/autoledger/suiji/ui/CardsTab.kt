package com.autoledger.suiji.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CreditCard
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autoledger.suiji.data.db.CreditCardEntity
import com.autoledger.suiji.data.model.formatYuan
import com.autoledger.suiji.domain.CreditCardCycleCalculator
import java.time.format.DateTimeFormatter

@Composable
fun CardsTab(
    state: MainUiState,
    viewModel: MainViewModel
) {
    var editingCard by remember { mutableStateOf<CreditCardEntity?>(null) }
    var showAddDialog by remember { mutableStateOf(false) }
    var expandedCardId by remember { mutableStateOf<Long?>(null) }
    val dateFmt = remember { DateTimeFormatter.ofPattern("MM月dd日") }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(SuijiBg),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                    Text("信用卡账单周期", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Text(
                        "自动汇集每张卡净消费（已扣退款），最终应还以银行账单为准",
                        fontSize = 12.sp,
                        color = SuijiMuted
                    )
                }
                OutlinedButton(
                    onClick = { showAddDialog = true },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null)
                    Spacer(Modifier.width(4.dp))
                    Text("添卡", maxLines = 1)
                }
            }
        }

        if (state.creditCards.isEmpty()) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = SuijiColors.card),
                    shape = RoundedCornerShape(18.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(Icons.Rounded.CreditCard, contentDescription = null, tint = SuijiBlue)
                        Spacer(Modifier.height(8.dp))
                        Text("还没有登记信用卡", fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "只需登记银行名 + 尾号 4 位 + 账单日/还款日，微信/支付宝/公众号推送就会自动归集到对应卡片。",
                            color = SuijiMuted,
                            fontSize = 12.sp
                        )
                        Spacer(Modifier.height(12.dp))
                        Button(onClick = { showAddDialog = true }) {
                            Text("添加第一张信用卡")
                        }
                    }
                }
            }
        }

        items(state.creditCards, key = { it.id }) { card ->
            val cycle = remember(card.billingDay, card.repaymentDay) {
                CreditCardCycleCalculator.currentCycle(card.billingDay, card.repaymentDay)
            }
            val cycleTxs = remember(state.transactions, card.id, cycle) {
                state.transactions.filter { tx ->
                    tx.creditCardId == card.id &&
                        tx.timestampMillis >= cycle.startMillis &&
                        tx.timestampMillis < cycle.endMillisExclusive
                }
            }
            val cycleNet = cycleTxs.sumOf { it.netExpenseCents }
            val cycleRefunded = cycleTxs.sumOf { it.refundedCents }
            val isExpanded = expandedCardId == card.id

            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expandedCardId = if (isExpanded) null else card.id },
                colors = CardDefaults.cardColors(containerColor = SuijiColors.card),
                shape = RoundedCornerShape(18.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(card.displayLabel, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            Text(
                                "周期 ${cycle.displayRange} · 还款日 ${cycle.nextRepaymentDate.format(dateFmt)}",
                                color = SuijiMuted,
                                fontSize = 12.sp
                            )
                        }
                        TextButton(onClick = { editingCard = card }) {
                            Text("编辑")
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.Bottom
                    ) {
                        Column {
                            Text("本周期实时净消费（估算）", color = SuijiMuted, fontSize = 12.sp)
                            Text(
                                formatYuan(cycleNet),
                                fontSize = 24.sp,
                                fontWeight = FontWeight.Bold,
                                color = SuijiColors.accentBlue
                            )
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Surface(color = SuijiColors.chipBg, shape = RoundedCornerShape(8.dp)) {
                                Text(
                                    "${cycleTxs.size} 笔",
                                    fontSize = 12.sp,
                                    color = SuijiMuted,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                            if (cycleRefunded > 0L) {
                                Spacer(Modifier.height(4.dp))
                                Text("已扣退 ${formatYuan(cycleRefunded)}", fontSize = 11.sp, color = SuijiGreen)
                            }
                        }
                    }

                    if (isExpanded && cycleTxs.isNotEmpty()) {
                        Spacer(Modifier.height(10.dp))
                        HorizontalDivider(color = SuijiColors.divider)
                        Spacer(Modifier.height(8.dp))
                        cycleTxs.take(10).forEach { tx ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(tx.displayTitle, fontSize = 13.sp, modifier = Modifier.weight(1f))
                                Text(
                                    "-${formatYuan(tx.netExpenseCents)}",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    }
                }
            }
        }

        item { Spacer(Modifier.height(72.dp)) }
    }

    if (showAddDialog) {
        CreditCardEditDialog(
            initial = null,
            onDismiss = { showAddDialog = false },
            onSave = {
                viewModel.saveCreditCard(it)
                showAddDialog = false
            }
        )
    }

    editingCard?.let { card ->
        CreditCardEditDialog(
            initial = card,
            onDismiss = { editingCard = null },
            onSave = {
                viewModel.saveCreditCard(it)
                editingCard = null
            },
            onArchive = {
                viewModel.archiveCreditCard(card.id)
                editingCard = null
            }
        )
    }
}

@Composable
private fun CreditCardEditDialog(
    initial: CreditCardEntity?,
    onDismiss: () -> Unit,
    onSave: (CreditCardEntity) -> Unit,
    onArchive: (() -> Unit)? = null
) {
    var bankName by remember { mutableStateOf(initial?.bankName ?: "") }
    var cardName by remember { mutableStateOf(initial?.cardName ?: "") }
    var last4 by remember { mutableStateOf(initial?.last4 ?: "") }
    var billingDay by remember { mutableStateOf((initial?.billingDay ?: 10).toString()) }
    var repaymentDay by remember { mutableStateOf((initial?.repaymentDay ?: 28).toString()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "添加信用卡" else "编辑信用卡", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = bankName,
                    onValueChange = { bankName = it },
                    label = { Text("发卡银行") },
                    placeholder = { Text("如：招商银行") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = cardName,
                    onValueChange = { cardName = it },
                    label = { Text("卡片简称（可选，如：招行经典白）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = last4,
                    onValueChange = { last4 = it.filter(Char::isDigit).take(4) },
                    label = { Text("卡号尾号 4 位（用于自动匹配公众号/通知）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = billingDay,
                        onValueChange = { billingDay = it.filter(Char::isDigit).take(2) },
                        label = { Text("账单日(1-28)") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = repaymentDay,
                        onValueChange = { repaymentDay = it.filter(Char::isDigit).take(2) },
                        label = { Text("还款日(1-28)") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (bankName.isBlank()) return@Button
                    val bDay = (billingDay.toIntOrNull() ?: 10).coerceIn(1, 28)
                    val rDay = (repaymentDay.toIntOrNull() ?: 28).coerceIn(1, 28)
                    onSave(
                        CreditCardEntity(
                            id = initial?.id ?: 0L,
                            bankName = bankName.trim(),
                            cardName = cardName.trim().ifBlank { bankName.trim() },
                            last4 = last4.trim(),
                            billingDay = bDay,
                            repaymentDay = rDay,
                            isDefault = initial?.isDefault ?: false
                        )
                    )
                }
            ) { Text("保存") }
        },
        dismissButton = {
            Row {
                if (onArchive != null) {
                    TextButton(onClick = onArchive) { Text("移除", color = SuijiRed) }
                }
                TextButton(onClick = onDismiss) { Text("取消") }
            }
        }
    )
}
