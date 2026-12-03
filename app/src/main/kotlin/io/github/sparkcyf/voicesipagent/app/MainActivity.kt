package io.github.sparkcyf.voicesipagent.app

import android.os.Bundle
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModelProvider
import io.github.sparkcyf.voicesipagent.pjsua2.SipTransport
import io.github.sparkcyf.voicesipagent.pjsua2.SrtpPolicy
import io.github.sparkcyf.voicesipagent.pjsua2.TlsCertificates
import io.github.sparkcyf.voicesipagent.privileged.HealthKeys
import io.github.sparkcyf.voicesipagent.privileged.AudioMethod
import io.github.sparkcyf.voicesipagent.privileged.CallAccess
import io.github.sparkcyf.voicesipagent.privileged.CallAudioStatus
import io.github.sparkcyf.voicesipagent.privileged.ShizukuConnector
import io.github.sparkcyf.voicesipagent.telephony.DefaultSim
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : DialerRoleActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val runtime = GatewayRuntime.get(this)
        val editor = ViewModelProvider(this)[SipSettingsDraft::class.java]
        editor.syncSaved(runtime.settings, runtime.pendingSettingsFlow.value)
        GatewayService.start(this)
        setContent {
            GatewayTheme {
                val message by roleMessage.collectAsState()
                Screen(runtime, editor, Modifier, ::requestDialer, ::switchDialer,
                    ::chooseDialerInSettings, ::cancelDialerChange, ::setTakeoverFromUi, message)
            }
        }
    }
}

@Composable
private fun Screen(rt: GatewayRuntime, editor: SipSettingsDraft, modifier: Modifier, requestDialer: () -> Unit, switchDialer: () -> Unit,
    chooseDialer: () -> Unit, cancelDialer: () -> Unit, setTakeover: (Boolean) -> Unit, roleMessage: String) {
    val h by rt.health.collectAsState()
    val callAudio by rt.callAudioStatus.collectAsState()
    val directMuteIncompatible by rt.directMuteIncompatible.collectAsState()
    val pendingSettings by rt.pendingSettingsFlow.collectAsState()
    val log by AppLog.tail.collectAsState()
    var page by rememberSaveable { mutableStateOf(GatewayPage.OVERVIEW) }
    Scaffold(bottomBar = { GatewayNavigation(page) { page = it } }) { pagePadding ->
    Column(
        modifier.padding(pagePadding).fillMaxSize()
            .verticalScroll(remember(page) { androidx.compose.foundation.ScrollState(0) }).padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val cur by rt.settingsFlow.collectAsState()
        GatewayHeading(page)
        if (page == GatewayPage.OVERVIEW) {
            GatewayOverview(h, cur.takeover, setTakeover)
            SmsOverview(rt) { page = GatewayPage.MESSAGES }
            if (h.loopbackTest) {
                Text("回声测试已开启，来电不会转到 iPhone。", color = MaterialTheme.colorScheme.error)
                OutlinedButton(onClick = { rt.setLoopbackTest(false) }) { Text("关闭回声测试") }
            }
        }
        if (page == GatewayPage.DEVICE) Section("通话接管") {
            Toggle("运行电话与短信网关", cur.takeover, setTakeover) {
                when {
                    h.takeoverOffPending -> "当前通话结束后关闭"
                    h.takeoverOnPending -> "当前通话结束后开启"
                    h.dialerChangeRunning -> "正在切换默认电话应用"
                    h.dialerChangePending -> if (h.dialerChangeAcquire) "等待设为默认电话应用" else "等待恢复原电话应用"
                    cur.takeover -> if (h.cellularReady && !h.loopbackTest) "已准备好将电话接入 SIP 网络" else uiStatus(h.readinessDetail)
                    h.holdsDialer && cur.keepDefaultDialer -> "网关已暂停；仍保留默认电话应用身份"
                    h.holdsDialer -> "网关已暂停；需要恢复原电话应用"
                    else -> "网关已暂停，电话由原应用处理"
                }
            }
            if (h.takeover || h.holdsDialer) {
                Check("通话权限", h.callAccessReady,
                    if (h.effectiveCallAccess == CallAccess.DIALER) {
                        if (h.holdsDialer) "已设为默认电话应用" else "需要选择默认电话应用"
                    } else if (Build.VERSION.SDK_INT == 30) "Android 11 不支持与原电话应用协同"
                    else "与原电话应用协同工作")
            }
            if (h.holdsDialer || h.effectiveCallAccess == CallAccess.DIALER) {
                Text(when {
                    !h.holdsDialer -> "开启接管后，将此应用设为默认电话应用。"
                    cur.keepDefaultDialer -> "关闭接管后仍保留默认电话应用身份。"
                    else -> "关闭接管时尝试恢复原电话应用。"
                }, style = MaterialTheme.typography.bodySmall)
            }
            if (h.effectiveCallAccess == CallAccess.DIALER && !h.holdsDialer) {
                if (cur.takeover && !h.dialerChangePending) {
                    Button(onClick = { setTakeover(true) }, enabled = h.dialerRoleAvailable && !h.dialerChangeRunning) { Text("开启接管") }
                }
                if (!h.dialerRoleAvailable) Text("此设备无法选择默认电话应用。")
            }
            if (roleMessage.isNotEmpty()) Text(uiStatus(roleMessage))
            if (h.holdsDialer || h.dialerChangeFailed) {
                if (h.holdsDialer && cur.takeover && h.shizuku == ShizukuConnector.State.CONNECTED) {
                    OutlinedButton(onClick = switchDialer, enabled = !h.dialerChangeRunning) { Text("恢复原电话应用") }
                }
                OutlinedButton(onClick = chooseDialer, enabled = !h.dialerChangeRunning) { Text("前往系统选择电话应用") }
            }
            if (h.dialerChangePending) OutlinedButton(onClick = cancelDialer) { Text("取消切换") }
            Text("暂停网关会同时暂停电话和短信转发；已启用的短信仍会暂存，恢复后继续提交。",
                style = MaterialTheme.typography.bodySmall)
            val audioMatches = cur.audioMethod == AudioMethod.LEGACY && !cur.muteMicrophone && !cur.muteEarpiece
            Text("Mate 40 Pro 兼容音频", style = MaterialTheme.typography.titleMedium)
            Text(if (audioMatches) "正在使用已验证的直通音频参数。日常无需修改静音开关。"
                else "音频参数与已验证配置不同，修改后请复测双向声音及环境声隔离。",
                style = MaterialTheme.typography.bodySmall)
            var audioExpanded by rememberSaveable { mutableStateOf(false) }
            TextButton(onClick = { audioExpanded = !audioExpanded }) {
                Text(if (audioExpanded) "收起音频开关" else "高级音频开关")
            }
            if (audioExpanded) {
                Toggle("静音华为本机听筒与扬声器", cur.muteEarpiece, { rt.setMuteEarpiece(it) }) {
                    val unavailable = h.privileged != null &&
                        (h.privileged?.get(HealthKeys.LOCAL_SUPPRESSION) != true || !h.audioReady)
                    if (cur.muteEarpiece && unavailable)
                        "当前环境无法静音本机播放。麦克风由下方开关单独控制；修改在下一通电话生效。"
                    else if (cur.muteEarpiece && directMuteIncompatible)
                        "此前静音导致音频采集停止，直通模式已跳过此操作。关闭后重新开启可再次测试。"
                    else
                        "尝试关闭本机通话播放，不影响下方的麦克风开关。下一通电话生效。"
                }
                Toggle("通话时静音手机麦克风",
                    pendingSettings?.muteMicrophone ?: cur.muteMicrophone,
                    { enabled -> rt.applySettings { it.copy(muteMicrophone = enabled) } }) {
                    "Mate 40 Pro 请保持关闭；开启系统麦克风静音可能同时切断中继语音。环境声隔离由音频路径实现，不能仅凭此开关判断。修改在通话结束后生效。"
                }
            }
            SimInboundToggles(cur.inboundExcludedSlots, h) { slot, on -> rt.setSimInbound(slot, on) }
            DefaultSimChoice(cur.defaultSimSlot, h) { rt.setDefaultSimSlot(it) }
            if (h.settingsPending && pendingSettings?.hasSameSipSettings(cur) != false) {
                Text("配置将在当前通话结束后生效", style = MaterialTheme.typography.bodySmall)
            }
        }
        if (page == GatewayPage.OVERVIEW) Section("连接状态") {
            val p = h.privileged
            val actionsEnabled = h.gatewayRunning && cur.takeover && !h.dialerChangeRunning
            Text(when {
                h.takeover -> uiStatus(h.readinessDetail)
                h.takeoverOnPending -> "当前通话结束后启动状态检查。"
                else -> "接管关闭时，状态检查暂停。"
            }, style = MaterialTheme.typography.bodySmall)
            Check("Shizuku", h.shizuku == ShizukuConnector.State.CONNECTED,
                if (h.takeover) shizukuStatus(h.shizuku) else "接管关闭，服务已暂停")
            Check("通话音频权限", h.audioReady)
            Check("后台电池优化豁免", p?.get(HealthKeys.DOZE_ALLOWLISTED) == true)
            Check("SIP 注册", h.sip.ready,
                if (h.takeover) uiStatus(h.sip.detail) else "接管关闭，服务已暂停")
            Text("备用卡：" + h.sims.joinToString { "卡 ${it.slot + 1} · ${it.carrier}" }.ifEmpty { "无" },
                style = MaterialTheme.typography.bodySmall)
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (h.shizuku == ShizukuConnector.State.PERMISSION_REQUIRED || h.shizuku == ShizukuConnector.State.PERMISSION_DENIED) {
                    Button(onClick = { rt.shizuku.requestPermission() }, enabled = actionsEnabled) { Text("授权 Shizuku") }
                }
                OutlinedButton(onClick = { rt.runSetup() },
                    enabled = actionsEnabled && h.shizuku == ShizukuConnector.State.CONNECTED) { Text("重新检查权限") }
                OutlinedButton(onClick = { rt.restartSip() },
                    enabled = actionsEnabled && cur.sipConfigured) { Text("重新连接 SIP") }
            }
        }
        if (page == GatewayPage.MESSAGES) SmsSection(rt)
        if (page == GatewayPage.OVERVIEW && (h.calls.count > 0 || h.session != null || callAudio.active || callAudio.restorationPending)) Section("当前通话") {
            Text(uiStatus(h.calls.summary))
            Text(h.session ?: "暂无进行中的会话")
            if (callAudio.active) {
                Text("当前音频方式：${if (callAudio.available) callAudio.backendLabel else "状态不可用"}")
                Text("本机音频播放：" + when {
                    !callAudio.available -> "无法获取静音状态"
                    !callAudio.muteRequested -> "未请求静音"
                    callAudio.outputMute == CallAudioStatus.APPLIED -> "已应用静音"
                    callAudio.outputMute == CallAudioStatus.PRESERVED -> "保留原有静音状态"
                    callAudio.outputMute == CallAudioStatus.NOT_APPLIED -> "静音未生效"
                    callAudio.outputMute == CallAudioStatus.UNSUPPORTED -> "当前音频方式不支持静音"
                    else -> "静音状态未知"
                })
                if (callAudio.available && callAudio.recoveryDetail.isNotEmpty()) {
                    Text("音频已恢复：${callAudio.recoveryDetail}", style = MaterialTheme.typography.bodySmall)
                }
                Text("下次通话的播放静音：${if (cur.muteEarpiece) "已请求" else "关闭"}.",
                    style = MaterialTheme.typography.bodySmall)
            } else if (h.calls.owned > 0 || h.session != null) {
                Text("通话音频尚未开启。")
            }
            if (callAudio.restorationPending) {
                Text("尚未确认本机声音恢复，可能仍处于静音状态。",
                    color = MaterialTheme.colorScheme.error)
                if (callAudio.ownsOutputChange && h.shizuku == ShizukuConnector.State.CONNECTED) {
                    OutlinedButton(onClick = { rt.retryAudioRestoration() },
                        enabled = !callAudio.active && h.calls.count == 0 && h.session == null) {
                        Text("重试恢复本机声音")
                    }
                } else {
                    Text("若本机仍无声音，请在普通电话中调高通话音量。",
                        style = MaterialTheme.typography.bodySmall)
                }
            }

        }
        if (page == GatewayPage.CONNECTION) SettingsSection(rt, editor)
        if (page == GatewayPage.DEVICE) ConfigFileSection(rt)
        var advanced by rememberSaveable { mutableStateOf(false) }
        if (page == GatewayPage.DEVICE) OutlinedButton(onClick = { advanced = !advanced }) { Text(if (advanced) "收起高级设置" else "高级设置") }
        if (page == GatewayPage.DEVICE && advanced) {
            Section("通话诊断") {
                Toggle("来电回声测试", h.loopbackTest, { rt.setLoopbackTest(it) }) {
                    "开启后，来电会自动接听并回放对方语音，不再呼叫 SIP 端。修改在当前通话结束后生效。"
                }
                if (h.loopbackTest) {
                    Text("回声测试已开启", style = MaterialTheme.typography.titleSmall)
                    Button(onClick = { rt.setLoopbackTest(false) }) { Text("关闭回声测试") }
                }
            }
            Section("系统与音频路由") {
                val preferredCallAccess = pendingSettings?.callAccess ?: cur.callAccess
                Choice("通话权限", listOf(CallAccess.AUTO, CallAccess.COMPANION, CallAccess.DIALER), preferredCallAccess,
                    { when (it) { CallAccess.AUTO -> "自动"; CallAccess.COMPANION -> "协同模式"; else -> "默认电话应用" } },
                    enabled = { it != CallAccess.COMPANION || Build.VERSION.SDK_INT >= 31 }) {
                    rt.applySettings { current -> current.copy(callAccess = it) }
                }
                val callAccessHint = when (preferredCallAccess) {
                    CallAccess.AUTO -> if (Build.VERSION.SDK_INT < 31)
                        "Android 11 需要将本应用设为默认电话应用。"
                    else "与原电话应用协同工作；若已设为默认应用，则使用默认模式。"
                    CallAccess.COMPANION -> when {
                        Build.VERSION.SDK_INT < 31 -> "需要 Android 12 或以上。"
                        h.holdsDialer -> "先恢复原电话应用，再使用此模式。"
                        else -> "保留原电话应用。"
                    }
                    else -> if (h.holdsDialer) null
                        else "开启接管，或点击“设为默认电话应用”进行切换。"
                }
                if (callAccessHint != null) Text(callAccessHint, style = MaterialTheme.typography.bodySmall)
                if (preferredCallAccess != cur.callAccess) {
                    Text("当前通话结束后生效。", style = MaterialTheme.typography.bodySmall)
                }
                val dialerControlsEnabled = h.effectiveCallAccess == CallAccess.DIALER && !h.dialerChangeRunning
                Toggle("关闭网关后仍保留默认电话应用身份", cur.keepDefaultDialer,
                    { rt.setKeepDefaultDialer(it) }, enabled = dialerControlsEnabled) {
                    "关闭此项后，停用接管时将尝试恢复原电话应用。"
                }
                if (!h.holdsDialer && h.dialerRoleAvailable) {
                    OutlinedButton(onClick = requestDialer, enabled = dialerControlsEnabled) { Text("设为默认电话应用") }
                }
                OutlinedButton(onClick = chooseDialer) { Text("前往系统选择电话应用") }
                Text("手动选择电话应用不会改变接管开关。上方模式选择在下次开启接管时生效。",
                    style = MaterialTheme.typography.bodySmall)
                val preferredAudioMethod = pendingSettings?.audioMethod ?: cur.audioMethod
                Choice("蜂窝通话音频", listOf(AudioMethod.AUTO, AudioMethod.LEGACY, AudioMethod.OFFICIAL), preferredAudioMethod,
                    { when (it) { AudioMethod.AUTO -> "自动"; AudioMethod.LEGACY -> "直通采集"; else -> "通话重定向" } },
                    enabled = { it != AudioMethod.OFFICIAL || Build.VERSION.SDK_INT >= 33 }) {
                    rt.applySettings { current -> current.copy(audioMethod = it) }
                }
                Text(when (preferredAudioMethod) {
                    AudioMethod.AUTO -> "优先使用通话重定向，初始化失败时回退为直通采集。"
                    AudioMethod.LEGACY -> "直接采集并注入蜂窝音频，不尝试重定向。"
                    else -> "仅使用通话重定向，需要 Android 13 以上及特权权限。"
                } + " 下一通电话生效。", style = MaterialTheme.typography.bodySmall)
                if (preferredAudioMethod != cur.audioMethod) {
                    Text("当前通话结束后生效。", style = MaterialTheme.typography.bodySmall)
                }
            }
            Section("诊断详情") {
                Text("Android ${Build.VERSION.RELEASE}, API ${Build.VERSION.SDK_INT}")
                Text("requestedCallAccess=${cur.callAccess} effective=${h.effectiveCallAccess} audio=${cur.audioMethod}")
                if (callAudio.backend.isNotEmpty()) Text("最近使用的音频方式：${callAudio.backendLabel}")
                if (callAudio.muteDetail.isNotEmpty()) Text("播放静音：${callAudio.muteDetail}")
                if (callAudio.restoreDetail.isNotEmpty()) Text("声音恢复：${callAudio.restoreDetail}")
                Text(h.privileged?.entries?.joinToString("\n") { "${it.key}=${it.value}" } ?: "等待特权服务")
                Text(h.privilegedDetail)
                Text(h.lastSetupLog)
                Text("权限与帧计数不能证明远端可听见声音，请通过实际双向通话验证。")
            }
        }
        if (page == GatewayPage.LOGS) Section("事件日志") {
            Text(log.takeLast(60).reversed().joinToString("\n"), fontFamily = FontFamily.Monospace,
                fontSize = 11.sp, lineHeight = 14.sp)
        }
        Spacer(Modifier.height(16.dp))
    }
    }
}

@Composable
private fun SettingsSection(rt: GatewayRuntime, editor: SipSettingsDraft) = with(editor) {
    val cur by rt.settingsFlow.collectAsState()
    val pending by rt.pendingSettingsFlow.collectAsState()
    val health by rt.health.collectAsState()
    LaunchedEffect(cur, pending) { syncSaved(cur, pending) }
    val builtin = stack == SipStack.BUILTIN
    val unsaved = hasUnsavedChanges(cur, pending)
    val sipPending = pending?.hasSameSipSettings(cur) == false
    val portValidationError = portError
    Section("SIP 账号") {
        Field("服务器地址", server) { server = it }
        Field("服务器端口", port, KeyboardType.Number, error = portValidationError) { port = it }
        Field("SIP 域名（留空使用服务器地址）", domain) { domain = it }
        Field("账号 / 分机号", user) { user = it }
        OutlinedTextField(
            value = password, onValueChange = { password = it }, label = { Text("密码") },
            visualTransformation = PasswordVisualTransformation(), singleLine = true, modifier = Modifier.fillMaxWidth(),
        )
        Field("备用卡来电目标（留空使用账号）", target) { target = it }
        Field("允许外拨的号码前缀（逗号分隔，留空不限）", prefixes) { prefixes = it }
        var connectionAdvanced by rememberSaveable { mutableStateOf(false) }
        OutlinedButton(onClick = { connectionAdvanced = !connectionAdvanced }) {
            Text(if (connectionAdvanced) "收起协议与安全设置" else "协议与安全设置")
        }
        if (connectionAdvanced) {
        Choice("SIP 引擎", SipStack.entries, stack, { if (it == SipStack.BUILTIN) "旧版（弃用）" else it.id }) {
            stack = it
            // The built-in stack is UDP only.
            if (it == SipStack.BUILTIN) {
                if (port == transport.defaultPort.toString()) port = SipTransport.UDP.defaultPort.toString()
                transport = SipTransport.UDP
            }
        }
        Choice("传输协议", SipTransport.entries, transport, { it.id.uppercase() }, enabled = { !builtin || it == SipTransport.UDP }) {
            // Follow the default port when it was still the previous transport's default.
            if (port == transport.defaultPort.toString()) port = it.defaultPort.toString()
            transport = it
        }
        Choice("语音加密 SRTP（仅 TLS）", SrtpPolicy.entries, srtp, { when (it.id) { "off" -> "关闭"; "optional" -> "可选"; "mandatory" -> "必须"; else -> it.id } }, enabled = { !builtin && transport == SipTransport.TLS }) {
            srtp = it
        }
        TlsCertificateSettings(editor, enabled = !builtin && transport == SipTransport.TLS)
        }
        if (unsaved) Text("有尚未保存的修改", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary)
        if (sipPending) Text("配置将在当前通话结束后生效", style = MaterialTheme.typography.bodySmall)
        Button(onClick = { rt.applySettings(settingsUpdate()) }, enabled = portValidationError == null) { Text("保存并应用") }
        if (health.calls.count > 0 || health.session != null) {
            if (!sipPending) Text("已保存，当前通话结束后应用。", style = MaterialTheme.typography.bodySmall)
        } else if (!cur.takeover) {
            Text("已保存，下次开启接管时使用此配置。", style = MaterialTheme.typography.bodySmall)
        }
        Toggle("手机不可用时暂停 SIP 注册", cur.holdSipWhenNotReady,
            { rt.setHoldSipWhenNotReady(it) }) {
            "启动时等待手机就绪后再注册。" +
                "运行异常时保留 ${GatewayRuntime.SIP_HOLD_GRACE_MS / 1000} 秒恢复时间，随后暂停注册，让服务器切换线路。" +
                "通话结束后才调整注册，手机恢复就绪后自动重新注册。"
        }
        Toggle("SIP 调试日志", cur.sipDebugLog, { rt.setSipDebugLog(it) }) {
            "记录详细事件，号码自动脱敏"
        }
    }
}

/** Edits the draft only; Save & apply restarts pjsua2 when the certificate policy changes. */
@Composable
private fun TlsCertificateSettings(editor: SipSettingsDraft, enabled: Boolean) = with(editor) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var message by rememberSaveable { mutableStateOf("") }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)!!.use { TlsCertificates.normalize(TlsCertificates.read(it)) }
                }
            }.fold({ tlsCa = it; message = "" }, { message = "导入失败：${it.message ?: it.javaClass.simpleName}" })
        }
    }
    val dim = if (enabled) 1f else 0.38f
    Toggle("验证 TLS 证书", tlsVerify, { tlsVerify = it }, enabled = enabled) {
        if (tlsVerify) "检查证书链、有效期及服务器名称。"
        else "接受所有证书，包括过期、自签名或名称不匹配的证书。"
    }
    if (enabled && !tlsVerify) {
        Text("不安全：网络中间人可能冒充服务器、读取和篡改信令，" +
            "并获取语音加密密钥。仅用于测试或可信网络。",
            color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
    }
    Text("受信任的 TLS 证书", style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurface.copy(alpha = dim))
    val certs = remember(tlsCa) { runCatching { TlsCertificates.certificates(tlsCa) }.getOrDefault(emptyList()) }
    if (tlsCa.isEmpty()) {
        Text("Android 系统证书", color = MaterialTheme.colorScheme.onSurface.copy(alpha = dim))
    } else {
        Text("仅信任以下证书，替代系统证书：", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = dim))
        certs.forEach {
            Text(TlsCertificates.describe(it), fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 14.sp,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = dim))
        }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { picker.launch(arrayOf("*/*")) }, enabled = enabled) { Text("导入证书") }
        if (tlsCa.isNotEmpty()) OutlinedButton(onClick = { tlsCa = "" }, enabled = enabled) { Text("使用系统证书") }
    }
    Text("可导入私有 CA 或服务器自签名证书（PEM / DER）。服务器名称仍须匹配，" +
        "除非关闭证书验证。", style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurface.copy(alpha = dim))
    if (message.isNotEmpty()) Text(message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun ConfigFileSection(rt: GatewayRuntime) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var message by rememberSaveable { mutableStateOf("") }
    var preview by remember { mutableStateOf<Pair<ConfigFile.Import, List<String>>?>(null) }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val text = ConfigFile.export(rt.savedSettings(), ConfigFile.exportedBy(context))
        scope.launch {
            message = withContext(Dispatchers.IO) {
                runCatching { context.contentResolver.openOutputStream(uri, "w")!!.use { it.write(text.toByteArray()) } }
            }.fold({ "配置已导出。" }, { "导出失败：${it.message ?: it.javaClass.simpleName}" })
        }
    }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            withContext(Dispatchers.IO) {
                runCatching { context.contentResolver.openInputStream(uri)!!.use { ConfigFile.parse(ConfigFile.read(it)) } }
            }.fold({ import ->
                val current = rt.savedSettings()
                val changes = ConfigFile.changes(current, import.applyTo(current))
                if (changes.isEmpty()) message = "文件与当前配置相同。" else preview = import to changes
            }, { message = "导入失败：${it.message ?: it.javaClass.simpleName}" })
        }
    }
    preview?.let { (import, changes) ->
        AlertDialog(
            onDismissRequest = { preview = null },
            title = { Text("导入配置？") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("文件中共 ${import.keys.size} 项配置，其中 ${changes.size} 项将发生变化：")
                    changes.forEach { Text(it, fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 15.sp) }
                    Text("接管开关保持不变，修改等待当前通话结束后生效。",
                        style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    rt.applySettings(import::applyTo)
                    message = "已导入 ${changes.size} 项修改。"
                    preview = null
                }) { Text("导入") }
            },
            dismissButton = { TextButton(onClick = { preview = null }) { Text("取消") } },
        )
    }
    Section("配置备份") {
        Text("导出为 JSON 文件，包含明文 SIP 密码，但不包含接管开关。请妥善保管。" +
            "导入时只修改文件中列出的配置。", style = MaterialTheme.typography.bodySmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { exporter.launch(ConfigFile.DEFAULT_NAME) }) { Text("导出配置") }
            OutlinedButton(onClick = { importer.launch(arrayOf("application/json", "text/*", "application/octet-stream")) }) {
                Text("导入配置")
            }
        }
        if (message.isNotEmpty()) Text(message, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun SimInboundToggles(excluded: Set<Int>, h: HealthState, onChange: (Int, Boolean) -> Unit) {
    // Excluded slots stay listed while their SIM is inactive, so they can be switched back on.
    val slots = (h.sims.map { it.slot } + excluded).distinct().sorted()
    slots.forEach { slot ->
        val carrier = h.sims.firstOrNull { it.slot == slot }?.carrier ?: "没有可用 SIM 卡"
        Toggle("接管卡 ${slot + 1} 的来电", slot !in excluded, { onChange(slot, it) }) {
            if (slot in excluded) "$carrier：来电由本机处理" else "$carrier：来电转接至 SIP 网络"
        }
    }
}

@Composable
private fun DefaultSimChoice(selected: Int, h: HealthState, onSelect: (Int) -> Unit) {
    val slots = (h.sims.map { it.slot } + listOfNotNull(selected.takeIf { it >= 0 })).distinct().sorted()
    Choice("默认外拨 SIM 卡", listOf(DefaultSim.SYSTEM) + slots + DefaultSim.REFUSE, selected,
        { when (it) { DefaultSim.SYSTEM -> "跟随系统"; DefaultSim.REFUSE -> "拒绝外拨"; else -> "卡 ${it + 1}" } }, onSelect = onSelect)
    val carrier = h.sims.firstOrNull { it.slot == selected }?.carrier
    Text(when (selected) {
        DefaultSim.SYSTEM -> "使用系统默认通话卡（当前：" +
            (h.systemSimSlot?.let { s -> "卡 ${s + 1} ${h.sims.firstOrNull { it.slot == s }?.carrier.orEmpty()}".trim() } ?: "每次询问") + ")."
        DefaultSim.REFUSE -> "服务器必须通过 X-VSA-SIMSLOT 明确指定 SIM 卡。"
        else -> "固定使用卡 ${selected + 1}${carrier?.let { "（$it）" } ?: ""}；卡槽无可用 SIM 时拒绝外拨。"
    } + " 下一通电话生效。", style = MaterialTheme.typography.bodySmall)
    h.simWarning?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun <T> Choice(
    label: String,
    options: List<T>,
    selected: T,
    name: (T) -> String,
    enabled: (T) -> Boolean = { true },
    onSelect: (T) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = MaterialTheme.typography.bodySmall)
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
            options.forEachIndexed { i, opt ->
                SegmentedButton(
                    modifier = Modifier.fillMaxHeight(),
                    selected = opt == selected,
                    onClick = { onSelect(opt) },
                    enabled = enabled(opt),
                    shape = SegmentedButtonDefaults.itemShape(i, options.size),
                ) { Text(name(opt)) }
            }
        }
    }
}

@Composable
private fun Toggle(label: String, checked: Boolean, onChange: (Boolean) -> Unit,
    enabled: Boolean = true, detail: () -> String) {
    val color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else 0.38f)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, color = color)
            Text(detail(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 5.dp, end = 12.dp))
        }
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
    }
}

@Composable
private fun Field(label: String, value: String, type: KeyboardType = KeyboardType.Text,
    error: String? = null, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value, onValueChange = onChange, label = { Text(label) }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = type), modifier = Modifier.fillMaxWidth(),
        isError = error != null,
        supportingText = if (error != null) { { Text(uiStatus(error)) } } else null,
    )
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth(), colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
            content()
        }
    }
}

@Composable
private fun Check(label: String, ok: Boolean, detail: String = "") {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(if (ok) "●" else "○", color = if (ok) Color(0xFF2E7D32) else Color(0xFFC62828))
        Spacer(Modifier.width(8.dp))
        Column {
            Text(label)
            if (detail.isNotBlank()) Text(uiStatus(detail), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}


private fun shizukuStatus(state: ShizukuConnector.State): String = when (state) {
    ShizukuConnector.State.CONNECTED -> "已连接"
    ShizukuConnector.State.PERMISSION_REQUIRED -> "等待授权"
    ShizukuConnector.State.PERMISSION_DENIED -> "未获授权"
    else -> "未连接，请检查 Shizuku"
}

private fun smsTime(timestamp: Long): String = java.text.DateFormat.getDateTimeInstance(
    java.text.DateFormat.SHORT, java.text.DateFormat.SHORT
).format(java.util.Date(timestamp))

@Composable
private fun SmsOverview(rt: GatewayRuntime, onOpen: () -> Unit) {
    val enabled by rt.smsEnabled.collectAsState()
    val pending by rt.smsPending.collectAsState()
    val recent by rt.smsRecent.collectAsState()
    val error by rt.smsError.collectAsState()
    val health by rt.health.collectAsState()
    val permission = LocalContext.current.checkSelfPermission(android.Manifest.permission.RECEIVE_SMS) == android.content.pm.PackageManager.PERMISSION_GRANTED
    LaunchedEffect(Unit) { rt.refreshSms() }
    Section("短信中继") {
        Text(when {
            !enabled -> "短信转发已关闭"
            !permission -> "需要接收短信权限"
            error.isNotEmpty() -> "短信转发需要处理"
            !health.takeover || !health.sip.ready -> "短信暂存中，等待网关连接"
            pending > 0 -> "有短信等待提交"
            else -> "短信接收转发已开启"
        }, style = MaterialTheme.typography.titleMedium)
        Text("待提交 $pending 条 · 仅接收，不远程发送", style = MaterialTheme.typography.bodySmall)
        Text(recent.maxByOrNull { it.received }?.let { "最近接收：${smsTime(it.received)}" }
            ?: "启用后尚无接收记录", style = MaterialTheme.typography.bodySmall)
        TextButton(onClick = onOpen) { Text("查看短信记录与设置") }
    }
}

@Composable
private fun SmsSection(rt: GatewayRuntime) {
    val context = LocalContext.current
    val enabled by rt.smsEnabled.collectAsState()
    val savedTarget by rt.smsTarget.collectAsState()
    val recent by rt.smsRecent.collectAsState()
    val pending by rt.smsPending.collectAsState()
    val error by rt.smsError.collectAsState()
    var target by remember(savedTarget) { mutableStateOf(savedTarget) }
    var settingsExpanded by rememberSaveable { mutableStateOf(false) }
    var granted by remember { mutableStateOf(context.checkSelfPermission(android.Manifest.permission.RECEIVE_SMS) == android.content.pm.PackageManager.PERMISSION_GRANTED) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    LaunchedEffect(Unit) { rt.refreshSms() }
    Section("接收与转发") {
        Toggle("启用短信接收转发", enabled, { rt.configureSms(it, savedTarget) }) {
            "接收启用后到达的新短信，不远程发送。网关暂停时先暂存，恢复后继续转发。"
        }
        Check("接收短信权限", granted, if (granted) "已授权" else "需要授权")
        if (!granted) OutlinedButton(onClick = { permission.launch(android.Manifest.permission.RECEIVE_SMS) }) { Text("授权接收短信") }
        Text("待提交：$pending 条", style = MaterialTheme.typography.titleMedium)
        if (rt.settings.sipStack != SipStack.PJSUA2) Text("当前 SIP 引擎不支持短信，请切换到 PJSIP。", color = MaterialTheme.colorScheme.error)
        if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { rt.refreshSms() }) { Text("刷新状态") }
            if (pending > 0) OutlinedButton(onClick = { rt.retrySms(); rt.refreshSms() }) { Text("重试待提交短信") }
        }
        TextButton(onClick = { settingsExpanded = !settingsExpanded }) {
            Text(if (settingsExpanded) "收起转发设置" else "转发设置")
        }
        if (settingsExpanded) {
            Field("服务器短信接收分机", target, onChange = { target = it })
            OutlinedButton(onClick = { rt.configureSms(enabled, target.trim()) }) { Text("保存短信设置") }
        }
    }
    Section("最近短信") {
        Text("“服务器已接受”不代表 iPhone 已送达或已读。已提交记录保留 7 天，待提交记录保留至成功。",
            style = MaterialTheme.typography.bodySmall)
        if (recent.isEmpty()) Text("暂无记录；这里只显示启用中继后收到的短信。")
        recent.forEach { sms ->
            var expanded by remember(sms.id) { mutableStateOf(false) }
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(sms.sender.ifEmpty { "未知发件人" }, style = MaterialTheme.typography.titleMedium)
                    Text(smsTime(sms.received), style = MaterialTheme.typography.bodySmall)
                    Text(if (sms.submitted) "服务器已接受" else "待提交 · 已尝试 ${sms.attempts} 次",
                        color = if (sms.submitted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall)
                    if (expanded) {
                        Text(sms.body, style = MaterialTheme.typography.bodyMedium)
                        if (!sms.submitted && sms.result != 0) Text("服务器响应：${sms.result}", style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton(onClick = { expanded = !expanded }) { Text(if (expanded) "收起正文" else "查看正文") }
                }
            }
        }
    }
}
