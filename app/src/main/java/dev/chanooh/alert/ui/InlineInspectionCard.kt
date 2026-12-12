package dev.chanooh.alert.ui

import android.graphics.BitmapFactory
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.SubdirectoryArrowRight
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.chanooh.alert.alert.AlertTextParser
import dev.chanooh.alert.trade.BtcInspection
import dev.chanooh.alert.trade.BtcLineageItem
import dev.chanooh.alert.trade.BtcOrdinalsInfo
import dev.chanooh.alert.trade.BtcProtostoneStep
import dev.chanooh.alert.trade.BtcRunestoneInfo
import dev.chanooh.alert.trade.BtcTransferredAsset
import dev.chanooh.alert.trade.BtcUtxoRow
import dev.chanooh.alert.trade.EvmChainAssets
import dev.chanooh.alert.trade.NATIVE
import dev.chanooh.alert.trade.TradeAnalysis
import dev.chanooh.alert.ui.theme.LocalAlertColors
import java.util.Locale

/**
 * Full-detail inline EVM transaction & token inspection card rendered directly inside AlertDetailSheet.
 * Designed so numbers, asset flows, method signatures, and calldata args wrap cleanly with zero overlap.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun InlineEvmInspectionCard(
    analysis: TradeAnalysis,
    onCopy: (String, String) -> Unit,
    onOpenUrl: (String) -> Unit
) {
    val colors = LocalAlertColors.current
    val digest = analysis.digest
    var showRawCalldata by remember(digest?.transactionHash) { mutableStateOf(false) }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.28f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Header row: status + chain + block
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (digest != null) {
                    val okColor = if (digest.success) colors.success else MaterialTheme.colorScheme.error
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = okColor.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, okColor.copy(alpha = 0.35f))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = if (digest.success) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
                                contentDescription = null,
                                tint = okColor,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = if (digest.success) "链上已确认" else "交易执行失败",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = okColor
                            )
                        }
                    }
                    if (!digest.blockNumber.isNullOrBlank()) {
                        val blockDec = remember(digest.blockNumber) { formatHexBlock(digest.blockNumber) }
                        InlineChip(text = "区块 #$blockDec")
                    }
                }
                InlineChip(
                    text = analysis.profile.name,
                    containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                )
                analysis.inner?.let { inner ->
                    InlineChip(
                        text = "内盘 · ${inner.label}",
                        containerColor = Color(0xFFFF9800).copy(alpha = 0.16f),
                        contentColor = Color(0xFFEF6C00)
                    )
                }
                if (digest?.hasSwapEvent == true) {
                    InlineChip(
                        text = "含 Swap 事件",
                        containerColor = colors.info.copy(alpha = 0.14f),
                        contentColor = colors.info
                    )
                }
                if (digest != null && digest.nftContracts.isNotEmpty()) {
                    InlineChip(
                        text = "NFT ×${digest.nftContracts.size}",
                        containerColor = Color(0xFF8B5CF6).copy(alpha = 0.15f),
                        contentColor = Color(0xFF7C3AED)
                    )
                }
            }

            // Token identity block (Symbol + Name + Full CA)
            if (!analysis.token.isNullOrBlank() || analysis.tokenSymbol.isNotBlank() || analysis.tokenName.isNotBlank()) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        val titleLine = buildString {
                            if (analysis.tokenSymbol.isNotBlank()) append(analysis.tokenSymbol)
                            if (analysis.tokenName.isNotBlank() && !analysis.tokenName.equals(analysis.tokenSymbol, ignoreCase = true)) {
                                if (isNotEmpty()) append(" · ")
                                append(analysis.tokenName)
                            }
                            if (isEmpty()) append("目标代币")
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = titleLine,
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            if (!analysis.token.isNullOrBlank()) {
                                Spacer(Modifier.width(8.dp))
                                CompactIconBox(Icons.Rounded.ContentCopy, "复制代币 CA") {
                                    onCopy("代币 CA", analysis.token)
                                }
                            }
                        }
                        if (!analysis.token.isNullOrBlank()) {
                            SelectionContainer {
                                Text(
                                    text = analysis.token,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            // Full Asset Flows (every line wraps cleanly, never clipped)
            if (analysis.flows.isNotEmpty()) {
                SectionSubheader("链上资产净流向 (${analysis.flows.size})")
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    SelectionContainer {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            analysis.flows.forEachIndexed { idx, line ->
                                if (idx > 0) {
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                                }
                                val isIn = line.startsWith("收到")
                                val isOut = line.startsWith("支出")
                                val lineColor = when {
                                    isIn -> colors.success
                                    isOut -> MaterialTheme.colorScheme.onSurface
                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                }
                                Text(
                                    text = line,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = if (isIn) FontWeight.Bold else FontWeight.Medium,
                                    color = lineColor
                                )
                            }
                        }
                    }
                }
            }

            // Live Balances (stacked cleanly so long balances never clip)
            if (!analysis.walletTokenBalance.isNullOrBlank() || !analysis.myTokenBalance.isNullOrBlank()) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (!analysis.walletTokenBalance.isNullOrBlank()) {
                        KeyValueRowBox(
                            label = "监控钱包当前持仓",
                            value = analysis.walletTokenBalance,
                            valueColor = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    if (!analysis.myTokenBalance.isNullOrBlank()) {
                        KeyValueRowBox(
                            label = "我的钱包当前持仓",
                            value = analysis.myTokenBalance,
                            valueColor = colors.success
                        )
                    }
                }
            }

            // Inner Market / Protocol details
            analysis.inner?.let { inner ->
                SectionSubheader("内盘 / 路由识别")
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        val payLabel = if (inner.payment.equals(NATIVE, ignoreCase = true)) {
                            analysis.profile.symbol
                        } else {
                            EvmChainAssets.knownTokenSymbol(analysis.profile.id, inner.payment)
                                ?: AlertTextParser.abbreviate(inner.payment, 8, 6)
                        }
                        InlineKeyValue("识别结果", inner.label)
                        InlineKeyValue("支付资产", payLabel)
                        inner.inner?.let { meta ->
                            if (meta.protocol.isNotBlank()) InlineKeyValue("协议内核", meta.protocol)
                            if (meta.router.isNotBlank()) InlineKeyValue("入口合约", meta.router, monospace = true)
                            if (!meta.signature.isNullOrBlank()) InlineKeyValue("内盘函数", meta.signature, monospace = true)
                        }
                    }
                }
            }

            // Mint Plan details (if NFT / Mint tx)
            analysis.mintPlan?.let { plan ->
                SectionSubheader("Mint / 铸造分析")
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        InlineKeyValue("模式", "${plan.mode} · ${if (plan.replayable) "可构造跟打" else "不可直接构造"}")
                        if (plan.valueFormatted.isNotBlank()) {
                            InlineKeyValue("附带金额", "${plan.valueFormatted} ${plan.nativeSymbol}")
                        }
                        InlineKeyValue(
                            "本地模拟",
                            if (plan.simOk) "模拟通过" else (plan.simError.ifBlank { "未通过/未模拟" }),
                            valueColor = if (plan.simOk) colors.success else MaterialTheme.colorScheme.error
                        )
                        if (plan.reason.isNotBlank()) {
                            InlineKeyValue("说明", plan.reason)
                        }
                    }
                }
            }

            // Method Signature + Decoded Calldata Args (full multi-line, never truncated!)
            val hasMethod = analysis.methodSignature.isNotBlank() ||
                analysis.methodArgsSummary.isNotBlank() ||
                analysis.signatures.isNotEmpty() ||
                !digest?.selector.isNullOrBlank()
            if (hasMethod) {
                SectionSubheader("方法与参数解码")
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (analysis.methodSignature.isNotBlank()) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.Top,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                SelectionContainer(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = analysis.methodSignature,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                                Spacer(Modifier.width(8.dp))
                                CompactIconBox(Icons.Rounded.ContentCopy, "复制方法签名") {
                                    onCopy("方法签名", analysis.methodSignature)
                                }
                            }
                        } else if (!digest?.selector.isNullOrBlank()) {
                            Text(
                                text = "Selector: ${digest?.selector}",
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        if (analysis.methodArgsSummary.isNotBlank()) {
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(8.dp),
                                    verticalAlignment = Alignment.Top
                                ) {
                                    SelectionContainer(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = analysis.methodArgsSummary,
                                            style = MaterialTheme.typography.bodySmall,
                                            fontFamily = FontFamily.Monospace,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                    Spacer(Modifier.width(6.dp))
                                    CompactIconBox(Icons.Rounded.ContentCopy, "复制解码参数") {
                                        onCopy("解码参数", analysis.methodArgsSummary)
                                    }
                                }
                            }
                        }

                        if (analysis.signatures.isNotEmpty()) {
                            Text(
                                text = "候选签名：${analysis.signatures.take(4).joinToString(" | ")}",
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        if (!digest?.calldata.isNullOrBlank() && digest!!.calldata.length > 2) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { showRawCalldata = !showRawCalldata }
                                    .padding(top = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(Icons.Rounded.Code, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text(
                                        text = "原始 Calldata (${(digest.calldata.length - 2) / 2} B)",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Icon(
                                    imageVector = if (showRawCalldata) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            AnimatedVisibility(visible = showRawCalldata) {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    SelectionContainer {
                                        Text(
                                            text = digest.calldata,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontFamily = FontFamily.Monospace,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    TextButton(
                                        onClick = { onCopy("Calldata", digest.calldata) },
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                                    ) {
                                        Icon(Icons.Rounded.ContentCopy, null, Modifier.size(14.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("复制完整 Calldata", style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Extra notes (estimated native outflow / V4 / OKX / unwrap warnings)
            if (!analysis.note.isNullOrBlank()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Info,
                        contentDescription = null,
                        modifier = Modifier
                            .padding(top = 2.dp)
                            .size(14.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = analysis.note,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Quick explorer links if token or tx available
            val txUrl = digest?.transactionHash?.takeIf { it.isNotBlank() }?.let {
                EvmChainAssets.explorerTxUrl(analysis.profile.id, it)
            }.orEmpty()
            val dexUrl = analysis.token?.takeIf { it.isNotBlank() }?.let {
                EvmChainAssets.dexScreenerUrl(analysis.profile.id, it)
            }.orEmpty()
            if (txUrl.isNotEmpty() || dexUrl.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (txUrl.isNotEmpty()) {
                        SmallLinkButton("区块链浏览器") { onOpenUrl(txUrl) }
                    }
                    if (dexUrl.isNotEmpty()) {
                        SmallLinkButton("DexScreener") { onOpenUrl(dexUrl) }
                    }
                }
            }
        }
    }
}

/**
 * Full-detail local BTC forensic card (Alkanes Protostone callstack, Runes, Ordinals image/text preview,
 * live Commit↔Reveal drill-down, annotated UTXOs, actor wallet live balance, external explorer links).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun InlineBtcInspectionCard(
    inspection: BtcInspection,
    originalTxid: String,
    onDrillTx: (String) -> Unit,
    onCopy: (String, String) -> Unit,
    onOpenUrl: (String) -> Unit
) {
    val colors = LocalAlertColors.current
    var showUtxos by remember(inspection.txid) { mutableStateOf(false) }
    val isDrilled = originalTxid.isNotBlank() && !inspection.txid.equals(originalTxid, ignoreCase = true)

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, Color(0xFFF7931A).copy(alpha = 0.42f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Drilled-down indicator bar with 1-tap return to original tx
            if (isDrilled) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "关联交易 ${AlertTextParser.abbreviate(inspection.txid, 8, 6)}",
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.labelMedium,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold
                        )
                        TextButton(
                            onClick = { onDrillTx(originalTxid) },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, null, Modifier.size(14.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("返回原交易", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }

            // Status + Fee + Mirror + Protocols FlowRow
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val confColor = if (inspection.confirmed) colors.success else Color(0xFFF59E0B)
                InlineChip(
                    text = if (inspection.confirmed) "已确认 #${inspection.blockHeight ?: "-"}" else "Mempool 待确认",
                    containerColor = confColor.copy(alpha = 0.16f),
                    contentColor = confColor
                )
                InlineChip(
                    text = String.format(Locale.US, "%.1f sat/vB", inspection.feeRateSatVb),
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = MaterialTheme.colorScheme.onSurface
                )
                InlineChip(text = "${inspection.feeSats} sats · ${String.format(Locale.US, "%.0f", inspection.vsize)} vB")
                if (inspection.rbf) {
                    InlineChip(
                        text = "RBF",
                        containerColor = Color(0xFFF59E0B).copy(alpha = 0.15f),
                        contentColor = Color(0xFFD97706)
                    )
                }
                inspection.protocols.forEach { proto ->
                    InlineChip(
                        text = proto,
                        containerColor = Color(0xFFF7931A).copy(alpha = 0.16f),
                        contentColor = Color(0xFFEA580C)
                    )
                }
                InlineChip(text = "源: ${inspection.mirror}")
            }

            // Action Headline Banner (clearly separates Mint/Reveal vs Transferred Asset / PSBT Sale!)
            if (inspection.actionHeadline.isNotBlank()) {
                val isNonMint = inspection.actionHeadline.contains("非 Mint")
                val bannerAccent = if (isNonMint) Color(0xFF6366F1) else Color(0xFFEA580C)
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(11.dp),
                    color = bannerAccent.copy(alpha = 0.10f),
                    border = BorderStroke(1.dp, bannerAccent.copy(alpha = 0.30f))
                ) {
                    SelectionContainer {
                        Text(
                            text = inspection.actionHeadline,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }

            // Transferred Assets traced via Ordinal Theory FIFO multi-hop provenance (shows exact PNG image / text!)
            if (inspection.transferredAssets.isNotEmpty()) {
                SectionSubheader("追溯到的链上资产（非 Mint · 原铭刻溯源）")
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    inspection.transferredAssets.forEach { asset ->
                        TransferredAssetCard(
                            asset = asset,
                            onDrillTx = onDrillTx,
                            onCopy = onCopy
                        )
                    }
                }
            }

            // Alkanes Protostone Callstack
            if (inspection.protostones.isNotEmpty()) {
                SectionSubheader("Alkanes Protostone 调用链 (${inspection.protostones.size} 步)")
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    inspection.protostones.forEach { step ->
                        ProtostoneStepCard(step = step)
                    }
                }
            }

            // Runes Runestone
            inspection.runestone?.let { rune ->
                SectionSubheader("Runes Runestone 解析")
                RunestoneCard(rune = rune)
            }

            // Ordinals Envelopes (with inline PNG/JPEG/WEBP image preview + text/JSON)
            if (inspection.ordinals.isNotEmpty()) {
                SectionSubheader("Ordinals 铭文 (${inspection.ordinals.size})")
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    inspection.ordinals.forEach { ord ->
                        OrdinalsEnvelopeCard(ord = ord, onCopy = onCopy)
                    }
                }
            }

            // Other OP_RETURN (SHORD / CRC-20 / SATFLOW)
            if (inspection.otherOpReturns.isNotEmpty()) {
                SectionSubheader("OP_RETURN 附加协议")
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    SelectionContainer {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            inspection.otherOpReturns.forEach { note ->
                                InlineKeyValue(note.protocol, note.summary, monospace = true)
                            }
                        }
                    }
                }
            }

            // Commit <-> Reveal Live Lineage (tappable inline drill-down)
            if (inspection.lineage.isNotEmpty()) {
                SectionSubheader("Commit ↔ Reveal 关联追踪 (点击原位穿透)")
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    inspection.lineage.forEach { rel ->
                        LineageRowCard(item = rel, onClick = { onDrillTx(rel.txid) })
                    }
                }
            }

            // Actor Wallet Live Stats
            inspection.actorStats?.let { stats ->
                SectionSubheader("监控钱包实时状态")
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(Icons.Rounded.AccountBalanceWallet, null, Modifier.size(15.dp), tint = Color(0xFFF7931A))
                            Text(
                                text = AlertTextParser.abbreviate(stats.address, 10, 6),
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.labelMedium,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold
                            )
                            CompactIconBox(Icons.Rounded.ContentCopy, "复制钱包地址") {
                                onCopy("BTC 地址", stats.address)
                            }
                        }
                        InlineKeyValue("确认余额", "${stats.confirmedBtc} BTC", valueColor = colors.success, monospace = true)
                        if (stats.mempoolDeltaBtc != "0" && stats.mempoolDeltaBtc != "0.0") {
                            InlineKeyValue("Mempool 变化", "${stats.mempoolDeltaBtc} BTC", monospace = true)
                        }
                        InlineKeyValue("历史交易 / 已收笔数", "${stats.txCount} 笔 / ${stats.fundedCount} UTXO")
                    }
                }
            }

            // Collapsible Annotated UTXO Inputs & Outputs
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showUtxos = !showUtxos }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "UTXO 资金流明细 · 输入 ${inspection.inputs.size} / 输出 ${inspection.outputs.size}",
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold
                        )
                        Icon(
                            imageVector = if (showUtxos) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            contentDescription = "展开 UTXO"
                        )
                    }
                    AnimatedVisibility(visible = showUtxos) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 10.dp, end = 10.dp, bottom = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                            Text(
                                text = "输入 (${inspection.inputs.size})",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            inspection.inputs.take(16).forEach { row ->
                                UtxoItemRow(row = row, onCopy = onCopy)
                            }
                            if (inspection.inputs.size > 16) {
                                Text(
                                    text = "…其余 ${inspection.inputs.size - 16} 笔输入已省略",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                            Text(
                                text = "输出 (${inspection.outputs.size})",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            inspection.outputs.take(16).forEach { row ->
                                UtxoItemRow(row = row, onCopy = onCopy)
                            }
                            if (inspection.outputs.size > 16) {
                                Text(
                                    text = "…其余 ${inspection.outputs.size - 16} 笔输出已省略",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            // One-tap BTC external explorer links
            BtcQuickLinksRow(txid = inspection.txid, onOpenUrl = onOpenUrl)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BtcQuickLinksRow(
    txid: String,
    onOpenUrl: (String) -> Unit
) {
    if (txid.isBlank()) return
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        SmallLinkButton("Mempool") { onOpenUrl("https://mempool.space/tx/$txid") }
        SmallLinkButton("Ordiscan") { onOpenUrl("https://ordiscan.com/tx/$txid") }
        SmallLinkButton("Ordpool") { onOpenUrl("https://ordpool.space/tx/$txid") }
        SmallLinkButton("UniSat") { onOpenUrl("https://unisat.io/tx/$txid") }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProtostoneStepCard(step: BtcProtostoneStep) {
    val actionColor = when (step.action) {
        "swap-buy", "wrap", "mint" -> Color(0xFF10B981)
        "swap-sell", "unwrap" -> Color(0xFFEF4444)
        "swap", "add-lp", "remove-lp" -> Color(0xFF3B82F6)
        else -> Color(0xFFF59E0B)
    }
    val actionTitle = when (step.action) {
        "wrap" -> "Wrap → frBTC"
        "unwrap" -> "Unwrap → BTC"
        "swap-buy" -> "AMM 买入"
        "swap-sell" -> "AMM 卖出"
        "swap" -> "AMM 兑换"
        "mint" -> "Mint 铸造"
        "add-lp" -> "添加流动性"
        "remove-lp" -> "移除流动性"
        "edict" -> "Edict 分配"
        else -> step.action.ifBlank { "Protostone" }
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, actionColor.copy(alpha = 0.32f))
    ) {
        SelectionContainer {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    InlineChip(
                        text = "#${step.index + 1} $actionTitle",
                        containerColor = actionColor.copy(alpha = 0.16f),
                        contentColor = actionColor
                    )
                    if (step.contract.isNotBlank()) {
                        InlineChip(text = "合约 ${step.contract}")
                    }
                    if (step.opcode.isNotBlank()) {
                        InlineChip(text = "op=${step.opcode}")
                    }
                }
                if (step.summary.isNotBlank()) {
                    Text(
                        text = step.summary,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                if (step.path.isNotEmpty()) {
                    InlineKeyValue("路由路径", step.path.joinToString(" → "), monospace = true)
                }
                if (!step.amountIn.isNullOrBlank()) {
                    InlineKeyValue("输入量", step.amountIn, monospace = true)
                }
                if (!step.minOut.isNullOrBlank()) {
                    InlineKeyValue("最小输出", step.minOut, monospace = true)
                }
                if (!step.deadline.isNullOrBlank()) {
                    InlineKeyValue("截止区块", "#${step.deadline}", monospace = true)
                }
                if (step.edicts.isNotEmpty()) {
                    step.edicts.forEach { e ->
                        Text(
                            text = "• Edict: ${e.amount} ${e.label} → 输出 #${e.output}",
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RunestoneCard(rune: BtcRunestoneInfo) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            1.dp,
            if (rune.cenotaph) MaterialTheme.colorScheme.error.copy(alpha = 0.55f)
            else MaterialTheme.colorScheme.outlineVariant
        )
    ) {
        SelectionContainer {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                if (rune.cenotaph) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(Icons.Rounded.Warning, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.error)
                        Text(
                            text = "Cenotaph 异常 Runestone（该笔符文将被销毁/无效）",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
                rune.mint?.let { m ->
                    val sym = m.symbol.takeIf { it.isNotBlank() }?.let { " $it" }.orEmpty()
                    InlineKeyValue("Mint 符文", "${m.name}$sym (${m.id})", monospace = true)
                    if (!m.defaultAmount.isNullOrBlank()) {
                        InlineKeyValue("单次铸造量", m.defaultAmount, monospace = true)
                    }
                }
                rune.etching?.let { e ->
                    val sym = e.symbol.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
                    InlineKeyValue("蚀刻新符文", "${e.name}$sym", monospace = true)
                    if (!e.cap.isNullOrBlank()) InlineKeyValue("铸造次数上限 (Cap)", e.cap, monospace = true)
                    if (!e.amount.isNullOrBlank()) InlineKeyValue("每次铸造量 (Amount)", e.amount, monospace = true)
                    if (!e.premine.isNullOrBlank()) InlineKeyValue("预挖 (Premine)", e.premine, monospace = true)
                    InlineKeyValue("精度 (Divisibility)", e.divisibility.toString())
                }
                if (rune.edicts.isNotEmpty()) {
                    rune.edicts.forEach { e ->
                        val sym = e.symbol.takeIf { it.isNotBlank() }?.let { " $it" }.orEmpty()
                        Text(
                            text = "• 转出 ${e.amount} ${e.name}$sym (${e.id}) → 输出 #${e.output}",
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OrdinalsEnvelopeCard(
    ord: BtcOrdinalsInfo,
    onCopy: (String, String) -> Unit
) {
    val bitmap = remember(ord.imageBytes) {
        ord.imageBytes?.let { bytes ->
            runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }.getOrNull()
        }
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                InlineChip(
                    text = ord.contentType.ifBlank { "binary" },
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                )
                InlineChip(text = "${ord.bodyLength} B")
                if (ord.imageWidth != null && ord.imageHeight != null) {
                    InlineChip(text = "${ord.imageWidth}×${ord.imageHeight}")
                }
                if (!ord.jsonKind.isNullOrBlank()) {
                    InlineChip(text = ord.jsonKind)
                }
                if (!ord.encoding.isNullOrBlank()) {
                    InlineChip(text = "编码: ${ord.encoding}")
                }
                if (!ord.metaprotocol.isNullOrBlank()) {
                    InlineChip(text = "元协议: ${ord.metaprotocol}")
                }
            }

            if (bitmap != null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                        .padding(8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Image(
                        bitmap = bitmap,
                        contentDescription = "Ordinals 铭文图片",
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 96.dp, max = 260.dp)
                            .clip(RoundedCornerShape(8.dp)),
                        contentScale = ContentScale.Fit,
                        filterQuality = if ((ord.imageWidth ?: 999) <= 128 && (ord.imageHeight ?: 999) <= 128) {
                            FilterQuality.None
                        } else FilterQuality.Medium
                    )
                }
            }

            if (!ord.textPreview.isNullOrBlank()) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(8.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        SelectionContainer(modifier = Modifier.weight(1f)) {
                            Text(
                                text = ord.textPreview,
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        Spacer(Modifier.width(6.dp))
                        CompactIconBox(Icons.Rounded.ContentCopy, "复制铭文内容") {
                            onCopy("铭文内容", ord.textPreview)
                        }
                    }
                }
            }

            if (!ord.parent.isNullOrBlank()) {
                InlineKeyValue("Parent", ord.parent, monospace = true)
            }
            if (!ord.delegate.isNullOrBlank()) {
                InlineKeyValue("Delegate", ord.delegate, monospace = true)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TransferredAssetCard(
    asset: BtcTransferredAsset,
    onDrillTx: (String) -> Unit,
    onCopy: (String, String) -> Unit
) {
    val accent = Color(0xFF6366F1)
    val ord = asset.ordinals
    val bitmap = remember(ord?.imageBytes) {
        ord?.imageBytes?.let { bytes ->
            runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }.getOrNull()
        }
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.35f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                InlineChip(
                    text = "非 Mint · 追溯 ${asset.hops} 跳",
                    containerColor = accent.copy(alpha = 0.16f),
                    contentColor = accent
                )
                asset.originBlockHeight?.let { h ->
                    InlineChip(text = "原铭刻 #$h")
                }
                InlineChip(text = "vout #${asset.voutIndex} · ${asset.sats} sats")
                if (ord?.imageWidth != null && ord.imageHeight != null) {
                    InlineChip(text = "${ord.imageWidth}×${ord.imageHeight}")
                }
            }

            if (bitmap != null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                        .padding(8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Image(
                        bitmap = bitmap,
                        contentDescription = "溯源铭文图片",
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 110.dp, max = 240.dp)
                            .clip(RoundedCornerShape(8.dp)),
                        contentScale = ContentScale.Fit,
                        filterQuality = if ((ord?.imageWidth ?: 999) <= 128 && (ord?.imageHeight ?: 999) <= 128) {
                            FilterQuality.None
                        } else FilterQuality.Medium
                    )
                }
            }

            Text(
                text = asset.summary,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )

            if (!ord?.textPreview.isNullOrBlank()) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(8.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        SelectionContainer(modifier = Modifier.weight(1f)) {
                            Text(
                                text = ord!!.textPreview!!,
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        Spacer(Modifier.width(6.dp))
                        CompactIconBox(Icons.Rounded.ContentCopy, "复制铭文文本") {
                            onCopy("铭文文本", ord.textPreview!!)
                        }
                    }
                }
            }

            if (!asset.inscriptionId.isNullOrBlank()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Inscription ID", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        SelectionContainer {
                            Text(
                                text = asset.inscriptionId,
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                    Spacer(Modifier.width(6.dp))
                    CompactIconBox(Icons.Rounded.ContentCopy, "复制 Inscription ID") {
                        onCopy("Inscription ID", asset.inscriptionId)
                    }
                }
            }

            if (asset.recipient.isNotBlank()) {
                InlineKeyValue("当前接收地址", asset.recipient, monospace = true)
            }

            OutlinedButton(
                onClick = { onDrillTx(asset.originTxid) },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
            ) {
                Icon(Icons.Rounded.SubdirectoryArrowRight, null, Modifier.size(16.dp), tint = accent)
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "穿透查看原铭刻交易 (${AlertTextParser.abbreviate(asset.originTxid, 8, 6)})",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = accent
                )
            }
        }
    }
}

@Composable
private fun LineageRowCard(
    item: BtcLineageItem,
    onClick: () -> Unit
) {
    val isParent = item.relation == "parent-commit"
    val badgeColor = if (isParent) Color(0xFF6366F1) else Color(0xFF10B981)
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(11.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.35f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.SubdirectoryArrowRight,
                contentDescription = null,
                tint = badgeColor,
                modifier = Modifier.size(18.dp)
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = (if (isParent) "父交易 Commit" else "子交易 Reveal") +
                        (item.vout?.let { " · vout #$it" }.orEmpty()) +
                        (item.blockHeight?.let { " · #$it" } ?: if (item.confirmed) " · 已确认" else " · Mempool"),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = badgeColor
                )
                Text(
                    text = AlertTextParser.abbreviate(item.txid, 12, 8),
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (item.summary.isNotBlank()) {
                    Text(
                        text = item.summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                contentDescription = "穿透查看",
                tint = badgeColor,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UtxoItemRow(
    row: BtcUtxoRow,
    onCopy: (String, String) -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(9.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "#${row.index} · ${row.btcText} BTC (${row.sats} sats)",
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.labelMedium,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (row.address.isNotBlank() && row.address != "OP_RETURN") {
                    Spacer(Modifier.width(6.dp))
                    CompactIconBox(Icons.Rounded.ContentCopy, "复制地址") {
                        onCopy("UTXO 地址", row.address)
                    }
                }
            }
            if (row.address.isNotBlank()) {
                SelectionContainer {
                    Text(
                        text = row.address,
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            if (row.tags.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    row.tags.forEach { tag ->
                        val isWallet = tag.contains("监控钱包")
                        InlineChip(
                            text = tag,
                            containerColor = if (isWallet) Color(0xFF10B981).copy(alpha = 0.16f)
                            else MaterialTheme.colorScheme.surfaceContainerHigh,
                            contentColor = if (isWallet) Color(0xFF059669)
                            else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionSubheader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.primary
    )
}

@Composable
private fun KeyValueRowBox(
    label: String,
    value: String,
    valueColor: Color
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 7.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            SelectionContainer {
                Text(
                    text = value,
                    style = MaterialTheme.typography.bodyMedium,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    color = valueColor
                )
            }
        }
    }
}

@Composable
private fun InlineKeyValue(
    label: String,
    value: String,
    valueColor: Color = MaterialTheme.colorScheme.onSurface,
    monospace: Boolean = false
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(1.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            fontFamily = if (monospace) FontFamily.Monospace else FontFamily.Default,
            fontWeight = FontWeight.Medium,
            color = valueColor
        )
    }
}

@Composable
private fun InlineChip(
    text: String,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    contentColor: Color = MaterialTheme.colorScheme.onSurfaceVariant
) {
    Surface(
        shape = RoundedCornerShape(7.dp),
        color = containerColor
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = contentColor
        )
    }
}

@Composable
private fun SmallLinkButton(
    label: String,
    onClick: () -> Unit
) {
    OutlinedButton(
        onClick = onClick,
        shape = RoundedCornerShape(9.dp),
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
    ) {
        Icon(Icons.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(13.dp))
        Spacer(Modifier.width(4.dp))
        Text(label, style = MaterialTheme.typography.labelMedium)
    }
}

private fun formatHexBlock(raw: String): String {
    val clean = raw.trim()
    return if (clean.startsWith("0x", ignoreCase = true)) {
        clean.drop(2).toLongOrNull(16)?.toString() ?: clean
    } else clean
}
