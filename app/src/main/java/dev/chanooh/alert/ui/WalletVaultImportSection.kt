package dev.chanooh.alert.ui

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.net.Uri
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun WalletVaultImportSection(onFeedback: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val vault = remember(context) { AndroidTradeVault(context) }
    var envelopeUri by remember { mutableStateOf<Uri?>(null) }
    var unlockUri by remember { mutableStateOf<Uri?>(null) }
    var configured by remember { mutableStateOf(vault.isConfigured()) }
    var busy by remember { mutableStateOf(false) }
    val chooseEnvelope = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? -> if (uri != null) envelopeUri = uri }
    val chooseUnlock = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? -> if (uri != null) unlockUri = uri }
    val authenticate = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val envelope = envelopeUri
        val unlock = unlockUri
        if (result.resultCode == Activity.RESULT_OK && envelope != null && unlock != null) {
            busy = true
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    runCatching {
                        val envelopeBytes = readBounded(context, envelope, WalletVaultImport.MAX_ENVELOPE_BYTES)
                        try {
                            val keyBytes = readBounded(context, unlock, 32)
                            try { vault.importWalletVault(envelopeBytes, keyBytes) }
                            finally { keyBytes.fill(0) }
                        } finally { envelopeBytes.fill(0) }
                    }.isSuccess
                }
                busy = false
                if (ok) {
                    configured = true
                    envelopeUri = null
                    unlockUri = null
                    onFeedback("钱包已加密保存")
                } else onFeedback("导入失败，请核对文件和手机锁屏认证")
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("WalletVault", style = MaterialTheme.typography.titleMedium)
        Text(if (configured) "EVM 钱包已加密保存" else "wallets.enc.json / .unlock.key", style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(onClick = { chooseEnvelope.launch(arrayOf("*/*")) }, modifier = Modifier.weight(1f), enabled = !busy) {
                Text(if (envelopeUri == null) "选择钱包文件" else "钱包文件已选")
            }
            OutlinedButton(onClick = { chooseUnlock.launch(arrayOf("*/*")) }, modifier = Modifier.weight(1f), enabled = !busy) {
                Text(if (unlockUri == null) "选择解锁文件" else "解锁文件已选")
            }
        }
        Button(onClick = {
            val keyguard = context.getSystemService(KeyguardManager::class.java)
            @Suppress("DEPRECATION")
            val auth = keyguard.createConfirmDeviceCredentialIntent("保存交易钱包", null)
            if (auth == null) onFeedback("请先设置手机锁屏密码") else authenticate.launch(auth)
        }, enabled = !busy && envelopeUri != null && unlockUri != null, modifier = Modifier.fillMaxWidth()) {
            Text(if (busy) "正在导入" else if (configured) "替换已保存的钱包" else "导入钱包")
        }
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
