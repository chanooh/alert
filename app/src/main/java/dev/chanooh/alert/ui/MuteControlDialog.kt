package dev.chanooh.alert.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.VolumeOff
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.chanooh.alert.alert.AlertTextParser
import dev.chanooh.alert.settings.AppSettings
import dev.chanooh.alert.ui.theme.LocalAlertColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MuteControlSheet(
    settings: AppSettings,
    nowMillis: Long,
    onDismiss: () -> Unit,
    onSelectNormal: () -> Unit,
    onSelectTemporaryMinutes: (Int) -> Unit,
    onSelectPermanentSilent: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val colors = LocalAlertColors.current
    val isSilent = settings.isEffectivelySilent(nowMillis)
    val statusText = when {
        settings.silentModeEnabled -> "当前已开启持续静音（需手动恢复）"
        settings.muteUntilMillis > nowMillis ->
            "当前临时静音中 · 剩余 ${AlertTextParser.formatRemainingMute(settings.remainingMuteMillis(nowMillis))}"
        else -> "当前正常响铃（Urgent / Critical 会播放声音与震动）"
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "静音控制",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = statusText,
                style = MaterialTheme.typography.bodyMedium,
                color = if (isSilent) colors.mutedBannerFg else MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = "静音期间通知和历史仍正常接收，仅关闭响铃、震动和自动拉高音量。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(4.dp))

            if (isSilent) {
                MuteOptionRow(
                    icon = Icons.Rounded.NotificationsActive,
                    title = "恢复正常响铃",
                    subtitle = "立即解除静音，恢复 Urgent / Critical 响铃",
                    highlighted = true,
                    onClick = {
                        onSelectNormal()
                        onDismiss()
                    }
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                QuickDurationChip(
                    label = "15 分钟",
                    modifier = Modifier.weight(1f),
                    onClick = {
                        onSelectTemporaryMinutes(15)
                        onDismiss()
                    }
                )
                QuickDurationChip(
                    label = "30 分钟",
                    modifier = Modifier.weight(1f),
                    onClick = {
                        onSelectTemporaryMinutes(30)
                        onDismiss()
                    }
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                QuickDurationChip(
                    label = "1 小时",
                    modifier = Modifier.weight(1f),
                    onClick = {
                        onSelectTemporaryMinutes(60)
                        onDismiss()
                    }
                )
                QuickDurationChip(
                    label = "2 小时",
                    modifier = Modifier.weight(1f),
                    onClick = {
                        onSelectTemporaryMinutes(120)
                        onDismiss()
                    }
                )
            }

            MuteOptionRow(
                icon = Icons.Rounded.VolumeOff,
                title = "持续静音",
                subtitle = "一直保持静音直到你手动恢复",
                highlighted = settings.silentModeEnabled,
                onClick = {
                    onSelectPermanentSilent()
                    onDismiss()
                }
            )
        }
    }
}

@Composable
private fun QuickDurationChip(
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.Schedule,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.primary
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = "静音 $label",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

@Composable
private fun MuteOptionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    highlighted: Boolean,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = if (highlighted) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        },
        border = BorderStroke(
            width = 1.dp,
            color = if (highlighted) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
            } else {
                MaterialTheme.colorScheme.outlineVariant
            }
        )
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(22.dp),
                tint = if (highlighted) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
