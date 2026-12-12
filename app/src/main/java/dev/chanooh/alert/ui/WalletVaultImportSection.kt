package dev.chanooh.alert.ui

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.security.keystore.UserNotAuthenticatedException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.chanooh.alert.trade.AndroidTradeVault
import dev.chanooh.alert.trade.WalletVaultImport
import java.io.ByteArrayOutputStream
import java.security.GeneralSecurityException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun WalletVaultImportSection(onFeedback: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val vault = remember(context) { AndroidTradeVault(context) }
    var envelopeUri by remember { mutableStateOf<Uri?>(null) }
    var envelopeLabel by remember { mutableStateOf<String?>(null) }
    var unlockUri by remember { mutableStateOf<Uri?>(null) }
    var unlockLabel by remember { mutableStateOf<String?>(null) }
    var configured by remember { mutableStateOf(vault.isConfigured()) }
    var busy by remember { mutableStateOf(false) }

    val chooseEnvelope = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            envelopeUri = uri
            envelopeLabel = describeUri(context, uri)
        }
    }
    val chooseUnlock = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            unlockUri = uri
            unlockLabel = describeUri(context, uri)
        }
    }
    val authenticate = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val firstUri = envelopeUri
        val secondUri = unlockUri
        if (result.resultCode != Activity.RESULT_OK) {
            onFeedback("已取消锁屏认证")
            return@rememberLauncherForActivityResult
        }
        if (firstUri == null || secondUri == null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            val outcome = withContext(Dispatchers.IO) {
                runCatching {
                    val firstBytes = readBounded(context, firstUri, WalletVaultImport.MAX_ENVELOPE_BYTES)
                    try {
                        val secondBytes = readBounded(context, secondUri, WalletVaultImport.MAX_ENVELOPE_BYTES)
                        try {
                            // Auto-handle swapped selection: .unlock.key is always 32 bytes, envelope is JSON > 32 bytes.
                            val (envBytes, keyBytes) = if (firstBytes.size == 32 && secondBytes.size != 32) {
                                secondBytes to firstBytes
                            } else {
                                firstBytes to secondBytes
                            }
                            if (keyBytes.size != 32) {
                                error("UNLOCK_SIZE:${keyBytes.size}")
                            }
                            vault.importWalletVault(envBytes, keyBytes)
                        } finally { secondBytes.fill(0) }
                    } finally { firstBytes.fill(0) }
                }
            }
            busy = false
            outcome.onSuccess {
                configured = true
                envelopeUri = null
                envelopeLabel = null
                unlockUri = null
                unlockLabel = null
                onFeedback("钱包已加密保存")
            }.onFailure { err ->
                onFeedback(friendlyImportError(err))
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("WalletVault", style = MaterialTheme.typography.titleMedium)
        Text(
            text = if (configured) "EVM 钱包已加密保存" else "请选择 wallets.enc.json 与 .unlock.key（可改名如 unlock.key）",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(onClick = { chooseEnvelope.launch(arrayOf("*/*")) }, modifier = Modifier.weight(1f), enabled = !busy) {
                Text(if (envelopeUri == null) "选择钱包文件" else "钱包文件已选")
            }
            OutlinedButton(onClick = { chooseUnlock.launch(arrayOf("*/*")) }, modifier = Modifier.weight(1f), enabled = !busy) {
                Text(if (unlockUri == null) "选择解锁文件" else "解锁文件已选")
            }
        }
        if (envelopeLabel != null || unlockLabel != null) {
            Text(
                text = listOfNotNull(
                    envelopeLabel?.let { "钱包：$it" },
                    unlockLabel?.let { "解锁：$it" }
                ).joinToString(" · "),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Button(onClick = {
            val keyguard = context.getSystemService(KeyguardManager::class.java)
            @Suppress("DEPRECATION")
            val auth = keyguard.createConfirmDeviceCredentialIntent("保存交易钱包", null)
            if (auth == null) {
                onFeedback("请先设置手机锁屏密码")
            } else {
                vault.prepareDeviceKey()
                authenticate.launch(auth)
            }
        }, enabled = !busy && envelopeUri != null && unlockUri != null, modifier = Modifier.fillMaxWidth()) {
            Text(if (busy) "正在导入" else if (configured) "替换已保存的钱包" else "导入钱包")
        }
    }
}

private fun describeUri(context: Context, uri: Uri): String = runCatching {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
        if (c.moveToFirst()) {
            val name = c.getString(0).orEmpty().ifBlank { "已选文件" }
            val size = if (!c.isNull(1)) c.getLong(1) else -1L
            if (size >= 0) "$name (${size}B)" else name
        } else "已选文件"
    } ?: "已选文件"
}.getOrDefault("已选文件")

private fun friendlyImportError(err: Throwable): String {
    val msg = err.message.orEmpty()
    return when {
        msg.startsWith("UNLOCK_SIZE:") -> "解锁文件大小异常（${msg.removePrefix("UNLOCK_SIZE:")} 字节，应为 32 字节），请确认未选错或被传输损坏"
        err is UserNotAuthenticatedException -> "系统锁屏认证未生效，请重试或改用锁屏密码验证"
        err is SecurityException -> "无法读取所选文件，请重新选择这两个文件"
        msg.contains("Invalid EVM wallet key") -> "钱包内未找到有效的 EVM 私钥（PRIVATE_KEY）"
        msg.contains("Unsupported WalletVault format") -> "不支持的 WalletVault 版本或加密格式"
        err is GeneralSecurityException -> "解密失败：钱包文件与解锁文件不匹配，或文件已损坏"
        else -> "导入失败（${err.javaClass.simpleName}）"
    }
}

private fun readBounded(context: Context, uri: Uri, limit: Int): ByteArray {
    val input = context.contentResolver.openInputStream(uri) ?: error("Cannot open file")
    input.use {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(4096)
        while (true) {
            val count = it.read(buffer)
            if (count < 0) break
            if (out.size() + count > limit) error("File too large")
            out.write(buffer, 0, count)
        }
        return out.toByteArray()
    }
}
