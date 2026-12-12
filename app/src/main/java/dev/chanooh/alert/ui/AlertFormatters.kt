package dev.chanooh.alert.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Campaign
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import dev.chanooh.alert.alert.AlertLevel
import dev.chanooh.alert.alert.AlertTextParser
import dev.chanooh.alert.alert.ExtractedEntityKind
import dev.chanooh.alert.alert.InboxFilter
import dev.chanooh.alert.ui.theme.LocalAlertColors

data class LevelVisual(
    val label: String,
    val shortLabel: String,
    val accent: Color,
    val container: Color,
    val icon: ImageVector
)

@Composable
fun levelVisual(level: AlertLevel): LevelVisual {
    val colors = LocalAlertColors.current
    return when (level) {
        AlertLevel.CRITICAL -> LevelVisual(
            label = "Critical 严重",
            shortLabel = "CRITICAL",
            accent = colors.critical,
            container = colors.criticalContainer,
            icon = Icons.Rounded.Error
        )
        AlertLevel.URGENT -> LevelVisual(
            label = "Urgent 紧急",
            shortLabel = "URGENT",
            accent = colors.urgent,
            container = colors.urgentContainer,
            icon = Icons.Rounded.Campaign
        )
        AlertLevel.WARNING -> LevelVisual(
            label = "Warning 提醒",
            shortLabel = "WARNING",
            accent = colors.warning,
            container = colors.warningContainer,
            icon = Icons.Rounded.Warning
        )
        AlertLevel.INFO -> LevelVisual(
            label = "Info 通知",
            shortLabel = "INFO",
            accent = colors.info,
            container = colors.infoContainer,
            icon = Icons.Rounded.Info
        )
    }
}

fun filterLabel(filter: InboxFilter): String = when (filter) {
    InboxFilter.ALL -> "全部"
    InboxFilter.UNREAD -> "未读"
    InboxFilter.CRITICAL -> "Critical"
    InboxFilter.URGENT -> "Urgent"
    InboxFilter.WARNING -> "Warning"
    InboxFilter.INFO -> "Info"
}

fun entityKindLabel(kind: ExtractedEntityKind): String = when (kind) {
    ExtractedEntityKind.URL -> "链接"
    ExtractedEntityKind.EVM_TX -> "EVM 交易"
    ExtractedEntityKind.EVM_ADDRESS -> "EVM 地址"
    ExtractedEntityKind.SOLANA_ADDRESS -> "SOL 地址"
    ExtractedEntityKind.SOLANA_TX -> "SOL 交易"
}

fun copyToClipboard(context: Context, label: String, text: String): Boolean = runCatching {
    val manager = context.getSystemService(ClipboardManager::class.java) ?: return false
    manager.setPrimaryClip(ClipData.newPlainText(label, text))
    true
}.getOrDefault(false)

fun openUrlInBrowser(context: Context, url: String): Boolean = runCatching {
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    context.startActivity(intent)
    true
}.getOrDefault(false)

fun buildLinkifiedText(
    text: String,
    linkColor: Color,
    onOpenUrl: (String) -> Unit
): AnnotatedString {
    val matches = AlertTextParser.findUrls(text)
    if (matches.isEmpty()) return AnnotatedString(text)
    return buildAnnotatedString {
        append(text)
        matches.forEach { match ->
            addLink(
                url = LinkAnnotation.Url(
                    url = match.url,
                    styles = TextLinkStyles(
                        style = SpanStyle(
                            color = linkColor,
                            textDecoration = TextDecoration.Underline
                        )
                    ),
                    linkInteractionListener = { onOpenUrl(match.url) }
                ),
                start = match.start,
                end = match.end
            )
        }
    }
}
