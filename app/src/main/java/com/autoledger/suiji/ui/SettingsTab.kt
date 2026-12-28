package com.autoledger.suiji.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.FilterChip
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autoledger.suiji.data.db.CategoryEntity
import com.autoledger.suiji.data.model.AiSettings
import com.autoledger.suiji.data.model.ThemeMode
import com.autoledger.suiji.data.model.TransactionType
import com.autoledger.suiji.data.model.WebDavSettings
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
fun SettingsTab(
    state: MainUiState,
    viewModel: MainViewModel,
    permissionHealth: PermissionHealth,
    onRefreshPermissions: () -> Unit,
    onRequestPostNotifications: () -> Unit,
    onLaunchCsvPicker: () -> Unit,
    onLaunchXiaomiPicker: () -> Unit,
    onLaunchJsonImportPicker: () -> Unit
) {
    val context = LocalContext.current
    val aiFeedback by viewModel.aiTestFeedback.collectAsState()
    val webDavFeedback by viewModel.webDavTestFeedback.collectAsState()
    val csvReport by viewModel.csvImportReport.collectAsState()
    val pendingXiaomiZip by viewModel.pendingXiaomiZipUri.collectAsState()

    var showAiDialog by remember { mutableStateOf(false) }
    var showWebDavDialog by remember { mutableStateOf(false) }
    var showCategoriesDialog by remember { mutableStateOf(false) }
    var showRulesDialog by remember { mutableStateOf(false) }
    var showLogsDialog by remember { mutableStateOf(false) }
    var showRestoreConfirm by remember { mutableStateOf(false) }
    var showJsonImportConfirm by remember { mutableStateOf(false) }
    var showLabsSection by remember { mutableStateOf(false) }
    var showPrivacyDialog by remember { mutableStateOf(false) }
    val brandGuide = remember { PermissionUtils.deviceBrandGuide() }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(SuijiBg),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 0. 外观主题（跟随系统 / 浅色 / 深色）
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = SuijiColors.card),
                shape = RoundedCornerShape(18.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("外观主题", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(
                            ThemeMode.SYSTEM to "跟随系统",
                            ThemeMode.LIGHT to "浅色",
                            ThemeMode.DARK to "深色"
                        ).forEach { (mode, label) ->
                            FilterChip(
                                selected = state.settings.themeMode == mode,
                                onClick = { viewModel.saveThemeMode(mode) },
                                label = { Text(label, fontSize = 12.sp) }
                            )
                        }
                    }
                }
            }
        }

        // 1. 通用自动记账权限与保活自检（自动适配当前手机品牌）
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
                        Text("自动记账权限与保活自检", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        TextButton(onClick = onRefreshPermissions) { Text("刷新状态") }
                    }
                    PermissionRow("通知读取（微信/支付宝/银行推送）", permissionHealth.notificationListenerEnabled) {
                        PermissionUtils.openNotificationListenerSettings(context)
                    }
                    PermissionRow(
                        if (permissionHealth.accessibilityZombie) {
                            "无障碍识别（进程已断开，请重开一次开关）"
                        } else {
                            "无障碍识别（主流支付完成页与账单补漏）"
                        },
                        permissionHealth.accessibilityRunning
                    ) {
                        PermissionUtils.openAccessibilitySettings(context)
                    }
                    PermissionRow("悬浮窗权限（顶部类灵动岛确认胶囊）", permissionHealth.overlayEnabled) {
                        PermissionUtils.openOverlaySettings(context)
                    }
                    PermissionRow("电池优化白名单（防止后台被杀）", permissionHealth.batteryOptimizationIgnored) {
                        PermissionUtils.openBatteryOptimizationSettings(context)
                    }
                    PermissionRow("通知发送（订阅到期提醒与通知栏横幅）", permissionHealth.postNotificationsGranted) {
                        onRequestPostNotifications()
                    }
                    HorizontalDivider(color = SuijiColors.divider)
                    Text(
                        "${brandGuide.first}：${brandGuide.second}",
                        fontSize = 12.sp,
                        color = SuijiMuted
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text("后台静默守护通知（防掉无障碍）", fontSize = 14.sp)
                            Text("挂一条最低打扰常驻通知提升进程优先级，防系统后台查杀", fontSize = 11.sp, color = SuijiMuted)
                        }
                        Switch(
                            checked = state.settings.keepAliveServiceEnabled,
                            onCheckedChange = {
                                viewModel.saveCaptureSettings(
                                    autoCapture = state.settings.autoCaptureEnabled,
                                    bubbleEnabled = state.settings.bubbleEnabled,
                                    durationSec = state.settings.bubbleDurationSeconds,
                                    keepAliveServiceEnabled = it
                                )
                            }
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text("最近任务隐藏卡片（防一键清理误杀）", fontSize = 14.sp)
                            Text("退出后不在多任务列表显示，清理后台时不易触发强制停止丢无障碍", fontSize = 11.sp, color = SuijiMuted)
                        }
                        Switch(
                            checked = state.settings.excludeFromRecentsEnabled,
                            onCheckedChange = {
                                viewModel.saveCaptureSettings(
                                    autoCapture = state.settings.autoCaptureEnabled,
                                    bubbleEnabled = state.settings.bubbleEnabled,
                                    durationSec = state.settings.bubbleDurationSeconds,
                                    excludeFromRecentsEnabled = it
                                )
                            }
                        )
                    }
                    OutlinedButton(
                        onClick = { PermissionUtils.openAppDetailsSettings(context) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("打开应用详情页（允许受限设置 / 自启动）")
                    }
                }
            }
        }

        // 2. 自动采集与类灵动岛确认提示
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = SuijiColors.card),
                shape = RoundedCornerShape(18.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("自动采集与顶部确认提示", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("开启自动识别记账", fontSize = 14.sp)
                        Switch(
                            checked = state.settings.autoCaptureEnabled,
                            onCheckedChange = {
                                viewModel.saveCaptureSettings(
                                    autoCapture = it,
                                    bubbleEnabled = state.settings.bubbleEnabled,
                                    durationSec = state.settings.bubbleDurationSeconds
                                )
                            }
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text("顶部胶囊确认提示", fontSize = 14.sp)
                            Text("支持点「取消」直接撤回，按住胶囊可上下拖动记住位置", fontSize = 11.sp, color = SuijiMuted)
                        }
                        Switch(
                            checked = state.settings.bubbleEnabled,
                            onCheckedChange = {
                                viewModel.saveCaptureSettings(
                                    autoCapture = state.settings.autoCaptureEnabled,
                                    bubbleEnabled = it,
                                    durationSec = state.settings.bubbleDurationSeconds
                                )
                            }
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("倒计时时长", fontSize = 13.sp, color = SuijiMuted)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(3, 5, 8).forEach { sec ->
                                FilterChip(
                                    selected = state.settings.bubbleDurationSeconds == sec,
                                    onClick = {
                                        viewModel.saveCaptureSettings(
                                            autoCapture = state.settings.autoCaptureEnabled,
                                            bubbleEnabled = state.settings.bubbleEnabled,
                                            durationSec = sec
                                        )
                                    },
                                    label = { Text("${sec}秒", fontSize = 12.sp) }
                                )
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            if (state.settings.bubbleOffsetYDp < 0) {
                                "胶囊高度：自动贴合屏幕挖孔下方"
                            } else {
                                "胶囊高度：已记住自定义位置 (${state.settings.bubbleOffsetYDp}dp)"
                            },
                            fontSize = 12.sp,
                            color = SuijiMuted,
                            modifier = Modifier.weight(1f)
                        )
                        if (state.settings.bubbleOffsetYDp >= 0) {
                            TextButton(onClick = { viewModel.saveBubbleOffsetYDp(-1) }) {
                                Text("恢复默认", fontSize = 12.sp)
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text("倒计时结束自动入库", fontSize = 14.sp)
                            Text(
                                if (state.settings.autoConfirmOnTimeout) {
                                    "当前：未点取消则自动保留（零打扰）"
                                } else {
                                    "当前：必须手点「确认」才入库，超时自动撤回"
                                },
                                fontSize = 11.sp,
                                color = SuijiMuted
                            )
                        }
                        Switch(
                            checked = state.settings.autoConfirmOnTimeout,
                            onCheckedChange = {
                                viewModel.saveCaptureSettings(
                                    autoCapture = state.settings.autoCaptureEnabled,
                                    bubbleEnabled = state.settings.bubbleEnabled,
                                    durationSec = state.settings.bubbleDurationSeconds,
                                    autoConfirmOnTimeout = it
                                )
                            }
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text("无悬浮窗权限时用通知栏横幅", fontSize = 14.sp)
                            Text("免悬浮窗权限也能收到带「确认 / 取消撤回」的通知", fontSize = 11.sp, color = SuijiMuted)
                        }
                        Switch(
                            checked = state.settings.notificationFallbackEnabled,
                            onCheckedChange = {
                                viewModel.saveCaptureSettings(
                                    autoCapture = state.settings.autoCaptureEnabled,
                                    bubbleEnabled = state.settings.bubbleEnabled,
                                    durationSec = state.settings.bubbleDurationSeconds,
                                    notificationFallbackEnabled = it
                                )
                            }
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text("自动补打常见商超标签", fontSize = 14.sp)
                            Text("记账时自动识别常见商超名称并附加对应标签（可选）", fontSize = 11.sp, color = SuijiMuted)
                        }
                        Switch(
                            checked = state.settings.autoChannelTagsEnabled,
                            onCheckedChange = {
                                viewModel.saveCaptureSettings(
                                    autoCapture = state.settings.autoCaptureEnabled,
                                    bubbleEnabled = state.settings.bubbleEnabled,
                                    durationSec = state.settings.bubbleDurationSeconds,
                                    autoChannelTagsEnabled = it
                                )
                            }
                        )
                    }
                    OutlinedButton(
                        onClick = { viewModel.testBubbleOverlay() },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("立即预览顶部胶囊（可上下拖动调整位置）")
                    }
                }
            }
        }

        // 3. 本地端侧智能分类、规则记忆与可选云端 AI
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = SuijiColors.card),
                shape = RoundedCornerShape(18.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("端侧智能分类与记忆规则", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Text(
                        text = if (!state.settings.ai.enabled || state.settings.ai.apiKey.isBlank()) {
                            "当前模式：纯手机端侧分类（个人记忆规则 + 离线中文语义词典，数据 100% 留本地）"
                        } else {
                            "当前模式：端侧优先 + 云端 ${state.settings.ai.model} 兜底生僻商品"
                        },
                        fontSize = 12.sp,
                        color = SuijiMuted
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { showCategoriesDialog = true },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("管理分类 (${state.categories.size})")
                        }
                        OutlinedButton(
                            onClick = {
                                viewModel.clearAiTestFeedback()
                                showAiDialog = true
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("云端 AI (可选)")
                        }
                    }
                    OutlinedButton(onClick = { showRulesDialog = true }, modifier = Modifier.fillMaxWidth()) {
                        Text("查看本地已学规则 (${state.rules.size} 条)")
                    }
                    OutlinedButton(
                        onClick = { viewModel.organizeLegacyData() },
                        enabled = !state.isBusy,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(if (state.isBusy) "整理中..." else "按标准两级目录归整历史账单")
                    }
                }
            }
        }

        // 4. NAS WebDAV 备份与账单导入导出
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = SuijiColors.card),
                shape = RoundedCornerShape(18.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("NAS 备份与官方账单对账导入", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Text(
                        text = "同步状态：${state.settings.webDav.lastSyncMessage}",
                        fontSize = 12.sp,
                        color = SuijiMuted
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                viewModel.clearWebDavTestFeedback()
                                showWebDavDialog = true
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("NAS WebDAV 设置")
                        }
                        OutlinedButton(
                            onClick = { viewModel.syncWebDavNow() },
                            enabled = !state.isBusy,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("立即同步 NAS")
                        }
                    }
                    OutlinedButton(
                        onClick = onLaunchXiaomiPicker,
                        enabled = !state.isBusy,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(if (state.isBusy) "处理中..." else "导入小米记账历史账单（.xlsx / 加密 .zip）")
                    }
                    OutlinedButton(
                        onClick = onLaunchCsvPicker,
                        enabled = !state.isBusy,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(if (state.isBusy) "处理中..." else "导入微信 / 支付宝官方账单 CSV（去重对账）")
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { viewModel.exportAndShareJsonBackup() },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("导出完整备份 JSON", fontSize = 12.sp)
                        }
                        OutlinedButton(
                            onClick = { showJsonImportConfirm = true },
                            enabled = !state.isBusy,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("导入本地 JSON 恢复", fontSize = 12.sp)
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { showRestoreConfirm = true },
                            enabled = !state.isBusy && state.settings.webDav.url.isNotBlank(),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("从 NAS 恢复备份", fontSize = 12.sp)
                        }
                        OutlinedButton(
                            onClick = { viewModel.exportAndShareCsv() },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("导出账单 CSV", fontSize = 12.sp)
                        }
                    }
                }
            }
        }

        // 5. 实验室与采集调试（默认折叠，保持普通用户界面清爽）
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
                        Column(modifier = Modifier.weight(1f)) {
                            Text("实验室与采集调试", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                            Text(
                                "查看脱敏采集日志或运行模拟账单测试",
                                fontSize = 12.sp,
                                color = SuijiMuted
                            )
                        }
                        TextButton(onClick = { showLabsSection = !showLabsSection }) {
                            Text(if (showLabsSection) "收起" else "展开")
                        }
                    }
                    if (showLabsSection) {
                        OutlinedButton(onClick = { showLogsDialog = true }, modifier = Modifier.fillMaxWidth()) {
                            Text("查看脱敏采集日志 (${state.captureLogs.size} 条)")
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = { viewModel.simulateSampleFlow(isRefundDemo = false) },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("模拟消费合并", fontSize = 12.sp)
                            }
                            OutlinedButton(
                                onClick = { viewModel.simulateSampleFlow(isRefundDemo = true) },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("模拟退款冲抵", fontSize = 12.sp)
                            }
                        }
                    }
                    HorizontalDivider(color = SuijiColors.divider)
                    TextButton(
                        onClick = { showPrivacyDialog = true },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("关于「随记」与本地隐私声明")
                    }
                }
            }
        }

        item { Spacer(Modifier.height(72.dp)) }
    }

    if (showAiDialog) {
        AiConfigDialog(
            initial = state.settings.ai,
            isBusy = state.isBusy,
            feedback = aiFeedback,
            onDismiss = {
                viewModel.clearAiTestFeedback()
                showAiDialog = false
            },
            onSave = {
                viewModel.saveAiSettings(it)
                viewModel.clearAiTestFeedback()
                showAiDialog = false
            },
            onTest = { viewModel.testAiConnection(it) }
        )
    }

    if (showWebDavDialog) {
        WebDavConfigDialog(
            initial = state.settings.webDav,
            isBusy = state.isBusy,
            feedback = webDavFeedback,
            onDismiss = {
                viewModel.clearWebDavTestFeedback()
                showWebDavDialog = false
            },
            onSave = {
                viewModel.saveWebDavSettings(it)
                viewModel.clearWebDavTestFeedback()
                showWebDavDialog = false
            },
            onTest = { viewModel.testWebDavConnection(it) }
        )
    }

    pendingXiaomiZip?.let { zipUri ->
        var zipPass by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { viewModel.dismissPendingXiaomiZip() },
            title = { Text("输入小米账单解压码", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "请输入小米钱包「设置 → 导出数据 → 导出记录」中显示的 6 位解压密码，随记会自动解密并导入里面的 .xlsx 账单。",
                        fontSize = 13.sp,
                        color = SuijiMuted
                    )
                    OutlinedTextField(
                        value = zipPass,
                        onValueChange = { zipPass = it.trim() },
                        label = { Text("6 位解压密码") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = { viewModel.importXiaomiBillFromUri(zipUri, zipPass) },
                    enabled = zipPass.isNotBlank()
                ) { Text("解密并导入") }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.dismissPendingXiaomiZip() }) { Text("取消") }
            }
        )
    }

    csvReport?.let { report ->
        AlertDialog(
            onDismissRequest = { viewModel.dismissCsvImportReport() },
            title = {
                Text(
                    if (report.startsWith("历史账单")) "历史账单整理结果" else "账单导入结果",
                    fontWeight = FontWeight.Bold
                )
            },
            text = { Text(report, fontSize = 14.sp) },
            confirmButton = {
                Button(onClick = { viewModel.dismissCsvImportReport() }) { Text("知道了") }
            }
        )
    }

    if (showRestoreConfirm) {
        AlertDialog(
            onDismissRequest = { showRestoreConfirm = false },
            title = { Text("确认从 NAS 恢复最新备份？", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "将会拉取 NAS 上的 suiji_latest.json 并覆盖当前手机上的本地账单、分类、信用卡与订阅记录（换新机或数据还原时使用）。确认继续吗？",
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                Button(onClick = {
                    showRestoreConfirm = false
                    viewModel.restoreFromWebDav()
                }) { Text("确认恢复") }
            },
            dismissButton = {
                TextButton(onClick = { showRestoreConfirm = false }) { Text("取消") }
            }
        )
    }

    if (showJsonImportConfirm) {
        AlertDialog(
            onDismissRequest = { showJsonImportConfirm = false },
            title = { Text("确认从本地 JSON 恢复？", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "将读取你选择的 suiji_backup.json（完整备份），并覆盖当前手机上的本地账单、分类、信用卡与订阅记录。建议先导出当前备份留底。",
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                Button(onClick = {
                    showJsonImportConfirm = false
                    onLaunchJsonImportPicker()
                }) { Text("选择 JSON 文件") }
            },
            dismissButton = {
                TextButton(onClick = { showJsonImportConfirm = false }) { Text("取消") }
            }
        )
    }

    if (showCategoriesDialog) {
        CategoriesManageDialog(
            categories = state.categories,
            onDismiss = { showCategoriesDialog = false },
            onSave = { viewModel.saveCategory(it) },
            onArchive = { viewModel.archiveCategory(it) }
        )
    }

    if (showRulesDialog) {
        RulesManageDialog(
            state = state,
            onDismiss = { showRulesDialog = false },
            onDeleteRule = { viewModel.deleteRule(it) }
        )
    }

    if (showPrivacyDialog) {
        PrivacyOnboardingDialog(
            onDismiss = { showPrivacyDialog = false },
            onGoSettings = { showPrivacyDialog = false }
        )
    }

    if (showLogsDialog) {
        CaptureLogsDialog(
            state = state,
            onDismiss = { showLogsDialog = false },
            onCopyAll = { text ->
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("suiji_logs", text))
                Toast.makeText(context, "已复制脱敏采集日志到剪贴板", Toast.LENGTH_SHORT).show()
            },
            onClear = { viewModel.clearCaptureLogs() }
        )
    }
}

@Composable
private fun InlineFeedbackBanner(feedback: DialogStatusFeedback?) {
    if (feedback == null) return
    val bgColor = if (feedback.isSuccess) SuijiColors.greenSoft else SuijiColors.redSoft
    val textColor = if (feedback.isSuccess) SuijiColors.greenText else SuijiColors.redText
    Surface(
        color = bgColor,
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = if (feedback.isSuccess) "✓ ${feedback.message}" else "✕ ${feedback.message}",
            color = textColor,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
        )
    }
}

@Composable
private fun PermissionRow(label: String, granted: Boolean, onOpen: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, fontSize = 13.sp, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(8.dp))
        if (granted) {
            Surface(color = SuijiColors.greenSoft, shape = RoundedCornerShape(8.dp)) {
                Text(
                    "已开启",
                    color = SuijiGreen,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }
        } else {
            TextButton(onClick = onOpen) {
                Text("去开启", color = SuijiOrange, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun AiConfigDialog(
    initial: AiSettings,
    isBusy: Boolean,
    feedback: DialogStatusFeedback?,
    onDismiss: () -> Unit,
    onSave: (AiSettings) -> Unit,
    onTest: (AiSettings) -> Unit
) {
    var enabled by remember { mutableStateOf(initial.enabled) }
    var baseUrl by remember { mutableStateOf(initial.baseUrl) }
    var model by remember { mutableStateOf(initial.model) }
    var apiKey by remember { mutableStateOf(initial.apiKey) }
    var visionBaseUrl by remember { mutableStateOf(initial.visionBaseUrl) }
    var visionModel by remember { mutableStateOf(initial.visionModel) }
    var visionApiKey by remember { mutableStateOf(initial.visionApiKey) }

    fun current() = AiSettings(
        enabled = enabled,
        baseUrl = baseUrl,
        model = model,
        apiKey = apiKey,
        visionBaseUrl = visionBaseUrl,
        visionModel = visionModel,
        visionApiKey = visionApiKey
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("云端 AI 兼容接口（可选）", fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("启用 AI 语义分类")
                    Switch(checked = enabled, onCheckedChange = { enabled = it })
                }
                OutlinedTextField(
                    value = baseUrl,
                    onValueChange = { baseUrl = it },
                    label = { Text("分类 API Base URL") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = model,
                    onValueChange = { model = it },
                    label = { Text("分类模型（如 deepseek-chat / glm-4-flash）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    label = { Text("API Key（仅存本机）") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedButton(
                    onClick = { onTest(current()) },
                    enabled = !isBusy,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (isBusy) "测试中..." else "测试分类接口连接")
                }
                InlineFeedbackBanner(feedback)

                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                Text("AI 识图多模态配置（选填，留空复用上方）", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = SuijiMuted)
                Text(
                    "DeepSeek 文本模型不支持读图；如需用「识图 AI」，可填支持视觉的接口（如智谱免费 glm-4v-flash / Gemini Flash / Qwen-VL）。",
                    fontSize = 11.sp,
                    color = SuijiMuted
                )
                OutlinedTextField(
                    value = visionBaseUrl,
                    onValueChange = { visionBaseUrl = it },
                    label = { Text("识图 Base URL（可选）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = visionModel,
                    onValueChange = { visionModel = it },
                    label = { Text("识图模型（如 glm-4v-flash）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = visionApiKey,
                    onValueChange = { visionApiKey = it },
                    label = { Text("识图 API Key（可选）") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(onClick = { onSave(current()) }) { Text("保存") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

@Composable
private fun WebDavConfigDialog(
    initial: WebDavSettings,
    isBusy: Boolean,
    feedback: DialogStatusFeedback?,
    onDismiss: () -> Unit,
    onSave: (WebDavSettings) -> Unit,
    onTest: (WebDavSettings) -> Unit
) {
    var enabled by remember { mutableStateOf(initial.enabled) }
    var url by remember { mutableStateOf(initial.url) }
    var username by remember { mutableStateOf(initial.username) }
    var password by remember { mutableStateOf(initial.password) }
    var wifiOnly by remember { mutableStateOf(initial.wifiOnly) }

    fun current() = initial.copy(
        enabled = enabled,
        url = url,
        username = username,
        password = password,
        wifiOnly = wifiOnly
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("NAS WebDAV 同步配置", fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("记账后自动备份至 NAS")
                    Switch(checked = enabled, onCheckedChange = { enabled = it })
                }
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text("WebDAV 目录地址") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it },
                    label = { Text("用户名") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("密码") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("仅在 Wi-Fi 下自动同步")
                    Switch(checked = wifiOnly, onCheckedChange = { wifiOnly = it })
                }
                OutlinedButton(
                    onClick = { onTest(current()) },
                    enabled = !isBusy,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (isBusy) "检测中..." else "测试 NAS 连接")
                }
                InlineFeedbackBanner(feedback)
            }
        },
        confirmButton = {
            Button(onClick = { onSave(current()) }) { Text("保存") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CategoriesManageDialog(
    categories: List<CategoryEntity>,
    onDismiss: () -> Unit,
    onSave: (CategoryEntity) -> Unit,
    onArchive: (Long) -> Unit
) {
    val active = remember(categories) { categories.filter { !it.isArchived } }
    val majors = remember(active) {
        active.filter { it.parentId == null }.sortedWith(compareBy({ it.type }, { it.sortOrder }))
    }
    val childrenByParent = remember(active) {
        active.filter { it.parentId != null }.groupBy { it.parentId!! }
    }
    var createTarget by remember { mutableStateOf<Pair<Boolean, CategoryEntity?>?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("一级 / 二级目录管理", fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = { createTarget = false to null },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("+ 新增一级目录（可自选图标）")
                }
                HorizontalDivider()
                majors.forEach { major ->
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CategoryIconBadge(category = major, sizeDp = 28)
                            Spacer(Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(major.name, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                if (major.defaultReimbursePercent > 0) {
                                    Text("默认报销 ${major.defaultReimbursePercent}%", fontSize = 10.sp, color = SuijiGreen)
                                }
                            }
                            if (major.type == TransactionType.EXPENSE.name) {
                                TextButton(onClick = { createTarget = true to major }) {
                                    Text("+ 子类", fontSize = 12.sp)
                                }
                            }
                            if (major.name != "其他支出" && major.name != "其他收入") {
                                TextButton(onClick = { onArchive(major.id) }) {
                                    Text("删", color = SuijiRed, fontSize = 12.sp)
                                }
                            }
                        }
                        val subs = childrenByParent[major.id].orEmpty()
                        subs.forEach { sub ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 26.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                CategoryIconBadge(category = sub, parent = major, sizeDp = 22)
                                Spacer(Modifier.width(8.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        sub.name + if (sub.defaultReimbursePercent > 0) " (${sub.defaultReimbursePercent}%报销)" else "",
                                        fontSize = 13.sp
                                    )
                                }
                                TextButton(onClick = { onArchive(sub.id) }) {
                                    Text("删", color = SuijiRed, fontSize = 11.sp)
                                }
                            }
                        }
                    }
                    HorizontalDivider(color = SuijiColors.divider)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("完成") }
        }
    )

    createTarget?.let { (isSub, parentCat) ->
        QuickCreateCategoryDialog(
            title = if (isSub && parentCat != null) "在「${parentCat.name}」下新增二级目录" else "新增一级目录",
            parentCat = parentCat,
            targetType = TransactionType.EXPENSE,
            onDismiss = { createTarget = null },
            onConfirm = { newCat ->
                onSave(newCat)
                createTarget = null
            }
        )
    }
}

@Composable
private fun RulesManageDialog(
    state: MainUiState,
    onDismiss: () -> Unit,
    onDeleteRule: (Long) -> Unit
) {
    val catMap = remember(state.categories) { state.categories.associateBy { it.id } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("本地已学记忆规则", fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (state.rules.isEmpty()) {
                    Text("暂未学习规则。只要你在气泡或详情页修改一次分类，就会自动记住该商户。", fontSize = 13.sp, color = SuijiMuted)
                } else {
                    state.rules.forEach { rule ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("「${rule.pattern}」 → ${catMap[rule.categoryId]?.name ?: "未知"}", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                Text("命中 ${rule.hitCount} 次（0 Token 秒分）", fontSize = 11.sp, color = SuijiMuted)
                            }
                            TextButton(onClick = { onDeleteRule(rule.id) }) {
                                Text("删除", color = SuijiRed, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("关闭") }
        }
    )
}

@Composable
private fun CaptureLogsDialog(
    state: MainUiState,
    onDismiss: () -> Unit,
    onCopyAll: (String) -> Unit,
    onClear: () -> Unit
) {
    val fmt = remember { DateTimeFormatter.ofPattern("MM-dd HH:mm:ss").withZone(ZoneId.systemDefault()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("脱敏采集调试日志", fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (state.captureLogs.isEmpty()) {
                    Text("暂无日志。开启通知/无障碍权限后，或点击上方「模拟」按钮即可看到完整解析过程。", fontSize = 13.sp, color = SuijiMuted)
                } else {
                    state.captureLogs.take(40).forEach { log ->
                        Surface(
                            color = SuijiColors.subtleCard,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(10.dp)) {
                                Text(
                                    "${fmt.format(Instant.ofEpochMilli(log.timestampMillis))} · ${log.appName} [${log.channel}] · ${log.outcome}",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = SuijiColors.accentBlue
                                )
                                Text("标题：${log.title}", fontSize = 11.sp)
                                Text("正文：${log.content}", fontSize = 11.sp, color = SuijiMuted)
                                Text("处理：${log.detail}", fontSize = 11.sp, color = SuijiGreen)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val dump = state.captureLogs.take(50).joinToString("\n---\n") { log ->
                        "[${fmt.format(Instant.ofEpochMilli(log.timestampMillis))}] ${log.packageName}(${log.channel}) -> ${log.outcome}\nTitle: ${log.title}\nContent: ${log.content}\nDetail: ${log.detail}"
                    }
                    onCopyAll(dump)
                }
            ) { Text("复制脱敏日志") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onClear) { Text("清空", color = SuijiRed) }
                TextButton(onClick = onDismiss) { Text("关闭") }
            }
        }
    )
}
