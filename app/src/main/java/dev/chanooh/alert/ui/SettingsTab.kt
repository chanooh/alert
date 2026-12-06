package dev.chanooh.alert.ui

import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.material.icons.rounded.Campaign
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import dev.chanooh.alert.BuildConfig
import dev.chanooh.alert.alarm.CriticalAlarmService
import dev.chanooh.alert.alarm.UrgentAlertService
import dev.chanooh.alert.alert.AlertDispatcher
import dev.chanooh.alert.alert.AlertLevel
import dev.chanooh.alert.alert.AlertTextParser
import dev.chanooh.alert.network.ServerHealthChecker
import dev.chanooh.alert.network.ServerHealthResult
import dev.chanooh.alert.security.SecretStore
import dev.chanooh.alert.settings.AppSettings
import dev.chanooh.alert.settings.SettingsRepository
import dev.chanooh.alert.settings.TransportMode
import dev.chanooh.alert.settings.redacted
import dev.chanooh.alert.transport.MqttTransportService
import dev.chanooh.alert.transport.RootTransportFiles
import dev.chanooh.alert.ui.theme.LocalAlertColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun SettingsTab(
    persisted: AppSettings,
    repository: SettingsRepository,
    secretStore: SecretStore,
    nowMillis: Long,
    onFeedback: (String) -> Unit,
    onOpenMuteSheet: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val notificationManager = remember(context) { context.getSystemService(NotificationManager::class.java) }
    val scope = rememberCoroutineScope()
    val colors = LocalAlertColors.current

    var rootStatus by remember { mutableStateOf(RootTransportFiles.status(context)) }
    var healthResult by remember { mutableStateOf<ServerHealthResult?>(null) }
    var checkingHealth by remember { mutableStateOf(false) }

    var serverUrl by remember { mutableStateOf("") }
    var mqttBroker by remember { mutableStateOf("") }
    var mqttUsername by remember { mutableStateOf("") }
    var mqttPassword by remember { mutableStateOf("") }
    var mqttEnabled by remember { mutableStateOf(false) }
    var transportMode by remember { mutableStateOf(TransportMode.APP_FALLBACK) }
    var deviceId by remember { mutableStateOf("") }
    var deviceApiToken by remember { mutableStateOf("") }
    var deviceHmacSecret by remember { mutableStateOf("") }
    var volume by remember { mutableStateOf(100f) }
    var restoreVolume by remember { mutableStateOf(true) }
    var rootDndOverride by remember { mutableStateOf(false) }
    var loaded by remember { mutableStateOf(false) }
    var savedPassword by remember { mutableStateOf("") }
    var savedToken by remember { mutableStateOf("") }
    var savedHmac by remember { mutableStateOf("") }

    LaunchedEffect(persisted) {
        if (!loaded || persisted != AppSettings()) {
            serverUrl = persisted.serverBaseUrl
            mqttBroker = persisted.mqttBroker
            mqttUsername = persisted.mqttUsername
            mqttEnabled = persisted.mqttEnabled
            transportMode = persisted.transportMode
            deviceId = persisted.deviceId
            val pwd = secretStore.getMqttPassword()
            val tok = secretStore.getDeviceApiToken()
            val hmac = secretStore.getDeviceHmacSecret()
            mqttPassword = pwd
            deviceApiToken = tok
            deviceHmacSecret = hmac
            savedPassword = pwd
            savedToken = tok
            savedHmac = hmac
            volume = persisted.criticalVolumePercent.toFloat()
            restoreVolume = persisted.restoreVolumeAfterAck
            rootDndOverride = persisted.rootDndOverrideEnabled
            loaded = true
        }
    }

    LaunchedEffect(persisted.transportMode) {
        if (persisted.transportMode != TransportMode.KERNELSU_ROOT) return@LaunchedEffect
        while (true) {
            rootStatus = RootTransportFiles.status(context)
            delay(5_000)
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        onFeedback(if (granted) "已授予通知权限" else "未授予通知权限")
    }

    val notificationsAllowed = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    val dndAccess = notificationManager.isNotificationPolicyAccessGranted
    val fullScreenAllowed = Build.VERSION.SDK_INT < 34 || notificationManager.canUseFullScreenIntent()

    val hasUnsavedChanges = loaded && (
        serverUrl.trim() != persisted.serverBaseUrl ||
            mqttBroker.trim() != persisted.mqttBroker ||
            mqttUsername.trim() != persisted.mqttUsername ||
            mqttEnabled != persisted.mqttEnabled ||
            transportMode != persisted.transportMode ||
            deviceId.trim() != persisted.deviceId ||
            mqttPassword != savedPassword ||
            deviceApiToken != savedToken ||
            deviceHmacSecret != savedHmac ||
            volume.toInt() != persisted.criticalVolumePercent ||
            restoreVolume != persisted.restoreVolumeAfterAck ||
            rootDndOverride != persisted.rootDndOverrideEnabled
        )

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        StatusCard(
            serverConfigured = persisted.serverBaseUrl.isNotBlank(),
            mqttConfigured = persisted.mqttBroker.isNotBlank() && persisted.deviceId.isNotBlank(),
            dndAccess = dndAccess,
            notificationsAllowed = notificationsAllowed,
            fullScreenAllowed = fullScreenAllowed,
            transportMode = persisted.transportMode,
            rootStatus = rootStatus,
            onRefreshRoot = {
                rootStatus = RootTransportFiles.status(context)
                onFeedback("已刷新 Root 状态")
            },
            onRequestNotifications = {
                if (Build.VERSION.SDK_INT >= 33) {
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                        putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                    })
                }
            },
            onOpenDndSettings = {
                context.startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
            },
            onOpenFullScreenSettings = {
                if (Build.VERSION.SDK_INT >= 34) {
                    context.startActivity(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT).apply {
                        data = Uri.parse("package:${context.packageName}")
                    })
                }
            }
        )

        SectionCard(title = "交易钱包") {
            WalletVaultImportSection(onFeedback = onFeedback)
        }

        SectionCard(title = "连接与传输配置") {
            Text(
                text = "密钥由 Android Keystore 加密保存；KernelSU 模式下仅同步 Broker 参数，HMAC 与 API Token 不离开 App。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            OutlinedTextField(
                value = serverUrl,
                onValueChange = { serverUrl = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("服务器地址") },
                placeholder = { Text("https://your-server.example") },
                singleLine = true,
                shape = RoundedCornerShape(12.dp)
            )
            OutlinedTextField(
                value = mqttBroker,
                onValueChange = { mqttBroker = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("MQTT 代理地址") },
                placeholder = { Text("mqtts://broker.example:8883") },
                singleLine = true,
                shape = RoundedCornerShape(12.dp)
            )
            OutlinedTextField(
                value = mqttUsername,
                onValueChange = { mqttUsername = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("MQTT 用户名（可选）") },
                singleLine = true,
                shape = RoundedCornerShape(12.dp)
            )
            RevealableSecretField("MQTT 密码（可选）", mqttPassword) { mqttPassword = it }
            RevealableSecretField("设备 ID", deviceId) { deviceId = it }
            RevealableSecretField("设备 API Token", deviceApiToken) { deviceApiToken = it }
            RevealableSecretField("设备 HMAC 密钥", deviceHmacSecret) { deviceHmacSecret = it }

            Text(
                text = "当前已保存设备：${persisted.deviceId.redacted()}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(Modifier.weight(1f)) {
                    Text("启用自建 MQTT 通道", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "QoS 1 持久会话 · 事件 HMAC 签名",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(checked = mqttEnabled, onCheckedChange = { mqttEnabled = it })
            }

            HorizontalDivider()
            Text("传输运行方式", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            TransportMode.entries.forEach { mode ->
                val selected = transportMode == mode
                Surface(
                    onClick = { transportMode = mode },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = if (selected) {
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerLow
                    },
                    border = BorderStroke(
                        1.dp,
                        if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                    )
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = selected, onClick = { transportMode = mode })
                        Column(Modifier.padding(start = 6.dp)) {
                            Text(
                                text = if (mode == TransportMode.KERNELSU_ROOT) "KernelSU 接管（推荐）" else "App MQTT 备用",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = if (mode == TransportMode.KERNELSU_ROOT) {
                                    "守护进程常驻持有 MQTT，App 仅在收到签名事件时短暂唤醒。"
                                } else {
                                    "Android 前台服务直连 MQTT，适合未安装模块或排障。"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }

        SectionCard(title = "响铃与静音策略") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("告警音量", style = MaterialTheme.typography.titleSmall)
                Text(
                    text = "${volume.toInt()}%",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Slider(value = volume, onValueChange = { volume = it }, valueRange = 10f..100f)

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(Modifier.weight(1f)) {
                    Text("ACK 后恢复闹钟音量", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "响铃结束后还原系统原有的闹钟音量",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(checked = restoreVolume, onCheckedChange = { restoreVolume = it })
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Root 免打扰覆盖", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "Critical 响铃时临时关闭免打扰并在 ACK 后恢复（需在 KernelSU 授予 App Root 权限）",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(checked = rootDndOverride, onCheckedChange = { rootDndOverride = it })
            }

            HorizontalDivider()

            val muteSummary = when {
                persisted.silentModeEnabled -> "已开启持续静音"
                persisted.muteUntilMillis > nowMillis ->
                    "临时静音中 · 剩余 ${AlertTextParser.formatRemainingMute(persisted.remainingMuteMillis(nowMillis))}"
                else -> "正常响铃中"
            }
            Surface(
                onClick = onOpenMuteSheet,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("静音与定时免响", style = MaterialTheme.typography.titleSmall)
                        Text(
                            text = muteSummary,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (persisted.isEffectivelySilent(nowMillis)) {
                                colors.mutedBannerFg
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                    Icon(
                        imageVector = Icons.Rounded.ChevronRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        Button(
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp),
            shape = RoundedCornerShape(14.dp),
            onClick = {
                scope.launch {
                    secretStore.setMqttPassword(mqttPassword)
                    secretStore.setDeviceApiToken(deviceApiToken)
                    secretStore.setDeviceHmacSecret(deviceHmacSecret)
                    savedPassword = mqttPassword
                    savedToken = deviceApiToken
                    savedHmac = deviceHmacSecret
                    val saved = AppSettings(
                        serverBaseUrl = serverUrl,
                        mqttBroker = mqttBroker,
                        mqttUsername = mqttUsername,
                        mqttEnabled = mqttEnabled,
                        transportMode = transportMode,
                        deviceId = deviceId,
                        criticalVolumePercent = volume.toInt(),
                        restoreVolumeAfterAck = restoreVolume,
                        rootDndOverrideEnabled = rootDndOverride,
                        silentModeEnabled = persisted.silentModeEnabled,
                        muteUntilMillis = persisted.muteUntilMillis
                    )
                    repository.save(saved)
                    RootTransportFiles.sync(context, saved, secretStore)
                    if (mqttEnabled && transportMode == TransportMode.APP_FALLBACK) {
                        MqttTransportService.start(context)
                        onFeedback("配置已保存，已启动 App MQTT 备用通道")
                    } else {
                        MqttTransportService.stop(context)
                        rootStatus = RootTransportFiles.status(context)
                        val msg = if (mqttEnabled && transportMode == TransportMode.KERNELSU_ROOT) {
                            "配置已保存，已同步到 KernelSU 守护"
                        } else {
                            "配置已保存（MQTT 通道已关闭）"
                        }
                        onFeedback(msg)
                    }
                }
            }
        ) {
            Text(
                text = if (hasUnsavedChanges) "保存并应用变更" else "保存并应用",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold
            )
        }

        SectionCard(title = "诊断与本地测试") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    onClick = {
                        if (checkingHealth) return@OutlinedButton
                        checkingHealth = true
                        scope.launch {
                            val result = ServerHealthChecker.check(serverUrl.ifBlank { persisted.serverBaseUrl })
                            healthResult = result
                            checkingHealth = false
                            if (result.reachable) {
                                onFeedback("服务器连通正常（${result.latencyMs}ms）")
                            } else {
                                onFeedback("服务器检查失败：${result.error}")
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    if (checkingHealth) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Rounded.NetworkCheck, contentDescription = null, modifier = Modifier.size(18.dp))
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(if (checkingHealth) "正在检测服务端 /health…" else "检测服务端连通性 (/health)")
                }
            }

            healthResult?.let { res ->
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = if (res.reachable) colors.successContainer else colors.criticalContainer
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = if (res.reachable) {
                                "服务可达 · ${res.latencyMs}ms"
                            } else {
                                "不可达 · ${res.error}"
                            },
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = if (res.reachable) colors.success else colors.critical
                        )
                        if (res.reachable) {
                            Text(
                                text = "Broker MQTT：${if (res.mqttConnected) "已连接" else "未连接"} · 服务端待确认：${res.pendingAlerts} 条",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }

            HorizontalDivider()
            Text(
                text = "本地模拟（仅本机触发，不走服务器）",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        AlertDispatcher.postStandardNotification(
                            context = context,
                            eventId = "local-test-info-${System.currentTimeMillis()}",
                            level = AlertLevel.WARNING,
                            title = "本地通知测试",
                            message = "点击这条系统通知可直接返回 Alert App。",
                            importance = NotificationManager.IMPORTANCE_DEFAULT,
                            vibrate = !persisted.isEffectivelySilent()
                        )
                        onFeedback("已发出本地 Warning 测试通知")
                    },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp)
                ) {
                    Icon(Icons.Rounded.Notifications, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("测试通知")
                }
                OutlinedButton(
                    onClick = {
                        UrgentAlertService.start(
                            context = context,
                            title = "Urgent 本地测试",
                            message = "测试 30 秒响铃与通知栏「停止响铃」按钮。",
                            volumePercent = persisted.criticalVolumePercent,
                            silentMode = persisted.isEffectivelySilent()
                        )
                        onFeedback("已触发本地 Urgent 测试")
                    },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp)
                ) {
                    Icon(Icons.Rounded.Campaign, contentDescription = null, modifier = Modifier.size(16.dp), tint = colors.urgent)
                    Spacer(Modifier.width(4.dp))
                    Text("测试 Urgent", color = colors.urgent)
                }
            }
            Button(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = colors.critical),
                onClick = {
                    CriticalAlarmService.start(
                        context = context,
                        title = "Critical 测试",
                        message = "锁定屏幕、开启免打扰并静音普通通知，以验证全屏强告警路径。",
                        volumePercent = persisted.criticalVolumePercent,
                        restoreVolume = persisted.restoreVolumeAfterAck,
                        rootDndOverride = persisted.rootDndOverrideEnabled,
                        silentMode = persisted.isEffectivelySilent()
                    )
                }
            ) {
                Icon(Icons.Rounded.Error, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("测试 Critical 全屏告警")
            }
        }

        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun SectionCard(
    title: String,
    content: @Composable () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            content()
        }
    }
}

@Composable
private fun RevealableSecretField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit
) {
    var visible by remember { mutableStateOf(false) }
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier.fillMaxWidth(),
        label = { Text(label) },
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        trailingIcon = {
            IconButton(onClick = { visible = !visible }) {
                Icon(
                    imageVector = if (visible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                    contentDescription = if (visible) "隐藏内容" else "显示内容"
                )
            }
        },
        singleLine = true,
        shape = RoundedCornerShape(12.dp)
    )
}

@Composable
private fun StatusCard(
    serverConfigured: Boolean,
    mqttConfigured: Boolean,
    dndAccess: Boolean,
    notificationsAllowed: Boolean,
    fullScreenAllowed: Boolean,
    transportMode: TransportMode,
    rootStatus: RootTransportFiles.Status,
    onRefreshRoot: () -> Unit,
    onRequestNotifications: () -> Unit,
    onOpenDndSettings: () -> Unit,
    onOpenFullScreenSettings: () -> Unit
) {
    val colors = LocalAlertColors.current
    val armed = serverConfigured && mqttConfigured && dndAccess && notificationsAllowed && fullScreenAllowed
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Shield,
                        contentDescription = null,
                        tint = if (armed) colors.success else colors.warning
                    )
                    Column {
                        Text("系统就绪状态", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(
                            text = "Alert Android v${BuildConfig.VERSION_NAME} (#${BuildConfig.VERSION_CODE})",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = if (armed) colors.successContainer else colors.warningContainer
                ) {
                    Text(
                        text = if (armed) "已就绪" else "需完善",
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = if (armed) colors.success else colors.warning
                    )
                }
            }

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = if (transportMode == TransportMode.KERNELSU_ROOT) {
                                rootStatus.display()
                            } else {
                                "App MQTT 备用模式"
                            },
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        if (transportMode == TransportMode.KERNELSU_ROOT && rootStatus.lastEventAt > 0) {
                            Text(
                                text = "最近收包：${AlertTextParser.formatRelativeTime(rootStatus.lastEventAt)} · 待处理 ${rootStatus.pendingInbox}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    if (transportMode == TransportMode.KERNELSU_ROOT) {
                        IconButton(onClick = onRefreshRoot) {
                            Icon(Icons.Rounded.Refresh, contentDescription = "刷新 Root 状态")
                        }
                    }
                }
            }

            StatusCheckRow("服务器配置", serverConfigured)
            StatusCheckRow("MQTT 与设备 ID", mqttConfigured)
            StatusCheckRow("通知权限", notificationsAllowed, onClick = onRequestNotifications)
            StatusCheckRow("免打扰访问权限", dndAccess, onClick = onOpenDndSettings)
            if (Build.VERSION.SDK_INT >= 34) {
                StatusCheckRow("全屏提醒权限", fullScreenAllowed, onClick = onOpenFullScreenSettings)
            }
        }
    }
}

@Composable
private fun StatusCheckRow(
    label: String,
    ok: Boolean,
    onClick: (() -> Unit)? = null
) {
    val colors = LocalAlertColors.current
    val content: @Composable () -> Unit = {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(text = label, style = MaterialTheme.typography.bodyMedium)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    imageVector = if (ok) Icons.Rounded.CheckCircle else Icons.Rounded.Warning,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = if (ok) colors.success else colors.warning
                )
                Text(
                    text = if (ok) "正常" else if (onClick != null) "去授权" else "未配置",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = if (ok) colors.success else colors.warning
                )
                if (onClick != null) {
                    Icon(
                        imageVector = Icons.Rounded.ChevronRight,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
    if (onClick != null) {
        Surface(
            onClick = onClick,
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.surface
        ) {
            content()
        }
    } else {
        content()
    }
}
