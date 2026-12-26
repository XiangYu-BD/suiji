package com.autoledger.suiji.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 首次启动极简隐私与使用说明（也可在设置页随时打开查看）。
 */
@Composable
fun PrivacyOnboardingDialog(
    onDismiss: () -> Unit,
    onGoSettings: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("欢迎使用「随记」", fontWeight = FontWeight.Bold, fontSize = 18.sp) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    "一款本地优先、开源透明的安卓自动记账工具，专为减少手动记账负担而设计。",
                    fontSize = 13.sp,
                    color = SuijiMuted
                )
                GuideCard(
                    icon = Icons.Rounded.Lock,
                    tint = SuijiGreen,
                    title = "100% 本地离线存储，无后台服务器",
                    desc = "所有账单与规则均保存在手机本地数据库；端侧词典与记忆规则零流量运行，仅在你主动开启 WebDAV 或自带 AI Key 时才联网。"
                )
                GuideCard(
                    icon = Icons.Rounded.NotificationsActive,
                    tint = SuijiBlue,
                    title = "双通道自动识别 + 顶部倒计时胶囊",
                    desc = "支持通知监听与支付完成页识别，识别后在顶部弹出倒计时胶囊，可一键取消撤回、切换分类或按住上下拖动调整位置。"
                )
                GuideCard(
                    icon = Icons.Rounded.AutoAwesome,
                    tint = SuijiOrange,
                    title = "自动冲抵退款 & 灵活报销分摊",
                    desc = "退款自动扣减原单净支出，支持两级目录、存量标签、报销/AA 分摊、信用卡账单周期与固定订阅到期提醒。"
                )
            }
        },
        confirmButton = {
            Button(onClick = onGoSettings) { Text("去检查权限") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("先逛逛") }
        }
    )
}

@Composable
private fun GuideCard(
    icon: ImageVector,
    tint: Color,
    title: String,
    desc: String
) {
    Surface(
        color = SuijiColors.subtleCard,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(10.dp),
            verticalAlignment = Alignment.Top
        ) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Column {
                Text(title, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                Spacer(Modifier.height(2.dp))
                Text(desc, fontSize = 11.5.sp, color = SuijiMuted)
            }
        }
    }
}
