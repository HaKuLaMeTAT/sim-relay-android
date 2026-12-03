package io.github.sparkcyf.voicesipagent.app

import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val Pine = Color(0xFF126653)
private val Ink = Color(0xFF152F29)
private val Paper = Color(0xFFF5F4EF)

@Composable
internal fun GatewayTheme(content: @Composable () -> Unit) {
    val colors = if (isSystemInDarkTheme()) darkColorScheme(
        primary = Color(0xFF8BD4BA), onPrimary = Ink,
        primaryContainer = Color(0xFF224B40), onPrimaryContainer = Color(0xFFC5F1DF),
        background = Color(0xFF101C18), surface = Color(0xFF192822),
        onBackground = Color(0xFFE6EEE8), secondaryContainer = Color(0xFF224B40), onSecondaryContainer = Color(0xFFC5F1DF),
        surfaceVariant = Color(0xFF253930), onSurface = Color(0xFFE6EEE8),
        surfaceContainerHighest = Color(0xFF253930),
        onSurfaceVariant = Color(0xFFAABEB2), outline = Color(0xFF566C60),
    ) else lightColorScheme(
        primary = Pine, onPrimary = Color.White,
        primaryContainer = Color(0xFFD9EDE1), onPrimaryContainer = Ink,
        background = Paper, surface = Color(0xFFFFFEFA),
        onBackground = Ink, secondaryContainer = Color(0xFFD9EDE1), onSecondaryContainer = Ink,
        surfaceVariant = Color(0xFFEBEEE6), onSurface = Ink,
        surfaceContainerHighest = Color(0xFFEBEEE6),
        onSurfaceVariant = Color(0xFF627269), outline = Color(0xFF96A69A),
        secondary = Color(0xFF906D30),
    )
    MaterialTheme(colorScheme = colors, shapes = Shapes(
        small = RoundedCornerShape(12.dp), medium = RoundedCornerShape(20.dp), large = RoundedCornerShape(28.dp)
    ), content = content)
}

@Composable
internal fun GatewayNavigation(selected: Int, onSelect: (Int) -> Unit) {
    val names = listOf("总览", "连接", "设备", "日志")
    val icons = listOf(R.drawable.ic_nav_home, R.drawable.ic_nav_link, R.drawable.ic_nav_device, R.drawable.ic_nav_log)
    NavigationBar(containerColor = MaterialTheme.colorScheme.surface, tonalElevation = 0.dp) {
        names.forEachIndexed { index, label ->
            NavigationBarItem(selected = selected == index, onClick = { onSelect(index) },
                icon = { Icon(painterResource(icons[index]), contentDescription = null, modifier = Modifier.size(22.dp)) },
                label = { Text(label, fontWeight = if (selected == index) FontWeight.Bold else FontWeight.Normal) })
        }
    }
}

@Composable
internal fun GatewayHeading(page: Int) {
    val title = listOf("SIM 中继", "连接设置", "设备与音频", "运行日志")[page]
    val detail = listOf("让家中的号码，随身同行", "管理 SIP 账号与服务器", "保持通话路径清晰、可控", "查看连接事件与排障信息")[page]
    Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("VSA  /  MATE 40", color = MaterialTheme.colorScheme.primary,
                fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
            Spacer(Modifier.height(7.dp))
            Text(title, style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
            Text(detail, color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 6.dp))
        }
        Box(Modifier.size(54.dp).background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(18.dp)),
            contentAlignment = Alignment.Center) {
            Icon(painterResource(R.drawable.ic_gateway), null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(32.dp))
        }
    }
}

@Composable
internal fun GatewayOverview(h: HealthState, enabled: Boolean, onToggle: (Boolean) -> Unit) {
    val connected = enabled && h.cellularReady && h.sip.ready && !h.loopbackTest
    Card(colors = CardDefaults.cardColors(containerColor = Ink, contentColor = Color(0xFFF2F7F0)),
        shape = RoundedCornerShape(28.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("电话网关", color = Color(0xFFADD1BC), modifier = Modifier.weight(1f))
                Text(if (connected) "● 已就绪" else if (enabled) "● 待连接" else "○ 已暂停",
                    color = if (connected) Color(0xFFA9E0BF) else Color(0xFFEAD4A3), fontSize = 12.sp)
            }
            Text(if (h.session != null) "通话进行中" else if (connected) "备用号码，已连接" else if (enabled) "正在准备通话" else "随时连接你的号码",
                fontSize = 25.sp, lineHeight = 33.sp, fontWeight = FontWeight.Bold)
            Text(if (enabled) "蜂窝电话  ⇄  SIP 网络" else "开启接管后，将备用卡电话接入 SIP 网络。",
                color = Color(0xFFBDD0C3), style = MaterialTheme.typography.bodyMedium)
            HorizontalDivider(color = Color(0xFF3A5348))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("接管备用卡通话", fontWeight = FontWeight.SemiBold)
                    Text(when {
                        h.takeoverOffPending || h.takeoverOnPending -> "当前通话结束后生效"
                        h.loopbackTest -> "当前为回声测试模式"
                        enabled -> "由网关处理来电与去电"
                        else -> "由手机原有电话应用处理"
                    }, fontSize = 12.sp, color = Color(0xFFBDD0C3))
                }
                Switch(checked = enabled, onCheckedChange = onToggle,
                    colors = SwitchDefaults.colors(checkedTrackColor = Color(0xFFA9E0BF), checkedThumbColor = Ink))
            }
        }
    }
}

/** Keep protocol/log text intact; translate common runtime states only at the UI boundary. */
internal fun uiStatus(value: String): String = when {
    value == "Enter a port number from 1 to 65535." -> "请输入 1 到 65535 之间的端口号。"
    value == "Checking gateway setup" -> "正在检查网关配置"
    value == "Changing the default dialer" -> "正在切换默认电话应用"
    value == "Enabling gateway after current calls end" -> "当前通话结束后开启接管"
    value == "Turning gateway off after current calls end" -> "当前通话结束后关闭接管"
    value == "Waiting to become the default dialer" -> "等待设为默认电话应用"
    value == "Waiting to restore the previous dialer" -> "等待恢复原电话应用"
    value == "Gateway off; this app still holds the dialer role" -> "网关已暂停，仍是默认电话应用"
    value == "Gateway service not running" -> "网关服务尚未运行"
    value == "Call takeover off" -> "通话接管已关闭"
    value == "Loopback test mode" -> "回声测试模式"
    value == "Takeover off. Still your default phone app; change it in Settings." -> "接管已关闭；仍是默认电话应用，可在设置中更改。"
    value.startsWith("Shizuku not running.") || value.startsWith("Shizuku is not running.") -> "Shizuku 未运行。启动 Shizuku 后，请打开此应用重新连接。"
    value.startsWith("Setup needed · Shizuku ") -> "需要完成 Shizuku 授权与连接"
    value.startsWith("In call · ") -> "通话中 · " + value.removePrefix("In call · ")
    value.startsWith("Ready · ") -> "已就绪 · " + uiStatus(value.removePrefix("Ready · "))
    value.startsWith("SIP: ") -> "SIP：" + uiStatus(value.removePrefix("SIP: "))
    value.startsWith("SIP unavailable: ") -> "SIP 暂不可用：" + uiStatus(value.removePrefix("SIP unavailable: "))
    value.startsWith("Selected call audio unavailable: ") -> "所选音频方式不可用：" + value.removePrefix("Selected call audio unavailable: ")
    value == "Gateway ready" -> "网关已就绪"
    value == "Gateway off" || value == "takeover off" -> "网关已暂停"
    value == "No cellular call" -> "暂无蜂窝通话"
    value == "Shizuku not connected" -> "Shizuku 尚未连接"
    value == "not configured" -> "尚未配置"
    value == "registering" -> "正在注册"
    value.startsWith("registered") -> "已注册"
    value.startsWith("held unregistered:") -> "暂缓注册：" + uiStatus(value.substringAfter(":").trim())
    else -> value
}
