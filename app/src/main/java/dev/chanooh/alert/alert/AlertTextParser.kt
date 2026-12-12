package dev.chanooh.alert.alert

import java.net.URI
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

enum class ExtractedEntityKind {
    URL,
    EVM_TX,
    EVM_ADDRESS,
    SOLANA_ADDRESS,
    SOLANA_TX
}

data class ExtractedEntity(
    val kind: ExtractedEntityKind,
    val value: String,
    val displayLabel: String
)

data class UrlMatch(
    val start: Int,
    val end: Int,
    val url: String
)

enum class InboxFilter {
    ALL,
    UNREAD,
    CRITICAL,
    URGENT,
    WARNING,
    INFO
}

enum class InboxCategoryFilter(val label: String) {
    ALL("全部类型"),
    HIDE_OUTER("隐藏外盘"),
    HIDE_SELLS("隐藏卖出"),
    INNER_AND_MINT("内盘 / 打新"),
    BRIDGE_AND_BATCH("跨链 / 分发"),
    OUTER_ONLY("仅看外盘");

    fun matches(kind: AlertActionBadgeKind): Boolean = when (this) {
        ALL -> true
        HIDE_OUTER -> kind != AlertActionBadgeKind.OUTER_BUY &&
            kind != AlertActionBadgeKind.OUTER_SELL &&
            kind != AlertActionBadgeKind.OUTER_SWAP
        HIDE_SELLS -> kind != AlertActionBadgeKind.OUTER_SELL &&
            kind != AlertActionBadgeKind.INNER_SELL
        INNER_AND_MINT -> kind in setOf(
            AlertActionBadgeKind.LAUNCH_BUY,
            AlertActionBadgeKind.INNER_BUY,
            AlertActionBadgeKind.CURVE_CANDIDATE,
            AlertActionBadgeKind.MINT,
            AlertActionBadgeKind.MINT_ASSISTED,
            AlertActionBadgeKind.IDO,
            AlertActionBadgeKind.PAID_CLUSTER
        )
        BRIDGE_AND_BATCH -> kind == AlertActionBadgeKind.BRIDGE ||
            kind == AlertActionBadgeKind.BATCH_GAS
        OUTER_ONLY -> kind == AlertActionBadgeKind.OUTER_BUY ||
            kind == AlertActionBadgeKind.OUTER_SELL ||
            kind == AlertActionBadgeKind.OUTER_SWAP
    }
}

enum class CleanupPreset(val title: String, val description: String) {
    INFO_ONLY("清空 Info 通知", "移除所有普通信息类通知"),
    INFO_AND_WARNING("清空 Info 与 Warning", "保留 Urgent 与 Critical 重要告警"),
    OLD_READ_24H("清空 24 小时前已读", "移除超过 24 小时且已读的记录"),
    ALL_ACKNOWLEDGED("清空全部已确认记录", "移除所有已确认记录（受保护的待确认 Critical 除外）")
}

fun matchesCleanupPreset(
    item: AlertHistoryItem,
    preset: CleanupPreset,
    nowMillis: Long = System.currentTimeMillis()
): Boolean = when (preset) {
    CleanupPreset.INFO_ONLY -> item.level == AlertLevel.INFO
    CleanupPreset.INFO_AND_WARNING -> item.level == AlertLevel.INFO || item.level == AlertLevel.WARNING
    CleanupPreset.OLD_READ_24H -> item.read && (nowMillis - item.createdAt) >= 24 * 60 * 60 * 1000L
    CleanupPreset.ALL_ACKNOWLEDGED -> item.acknowledged
}

object AlertTextParser {
    private val urlRegex = Regex("""https?://[^\s<>"'`\u3000-\u303F\uFF00-\uFFEF]+""", RegexOption.IGNORE_CASE)
    private val evmTxRegex = Regex("""(?<![0-9a-fA-F])0x[0-9a-fA-F]{64}(?![0-9a-fA-F])""")
    private val evmAddressRegex = Regex("""(?<![0-9a-fA-F])0x[0-9a-fA-F]{40}(?![0-9a-fA-F])""")
    private val base58CandidateRegex = Regex("""(?<![1-9A-HJ-NP-Za-km-z])[1-9A-HJ-NP-Za-km-z]{32,90}(?![1-9A-HJ-NP-Za-km-z])""")
    private val trailingPunctuation = setOf('.', ',', ';', ':', '!', '?', ')', ']', '}', '"', '\'')

    fun findUrls(text: String): List<UrlMatch> {
        if (text.isBlank()) return emptyList()
        return urlRegex.findAll(text).mapNotNull { match ->
            var end = match.range.last + 1
            while (end > match.range.first && text[end - 1] in trailingPunctuation) {
                val ch = text[end - 1]
                val candidate = text.substring(match.range.first, end)
                if (ch == ')' && candidate.count { it == '(' } >= candidate.count { it == ')' }) {
                    break
                }
                end -= 1
            }
            val cleaned = text.substring(match.range.first, end)
            if (cleaned.length <= 8) null else UrlMatch(match.range.first, end, cleaned)
        }.toList()
    }

    fun extractEntities(text: String): List<ExtractedEntity> {
        if (text.isBlank()) return emptyList()
        val results = mutableListOf<ExtractedEntity>()
        val seen = mutableSetOf<String>()

        fun addUnique(kind: ExtractedEntityKind, value: String, display: String) {
            val key = "${kind.name}:$value"
            if (seen.add(key)) {
                results.add(ExtractedEntity(kind, value, display))
            }
        }

        findUrls(text).forEach { match ->
            addUnique(ExtractedEntityKind.URL, match.url, displayUrl(match.url))
        }

        evmTxRegex.findAll(text).forEach { match ->
            val value = match.value
            addUnique(ExtractedEntityKind.EVM_TX, value, abbreviate(value, 8, 6))
        }

        evmAddressRegex.findAll(text).forEach { match ->
            val value = match.value
            addUnique(ExtractedEntityKind.EVM_ADDRESS, value, abbreviate(value, 6, 4))
        }

        base58CandidateRegex.findAll(text).forEach { match ->
            val value = match.value
            if (value.startsWith("0x", ignoreCase = true)) return@forEach
            if (!looksLikeSolanaBase58(value)) return@forEach
            val kind = if (value.length >= 64) {
                ExtractedEntityKind.SOLANA_TX
            } else {
                ExtractedEntityKind.SOLANA_ADDRESS
            }
            addUnique(kind, value, abbreviate(value, 6, 4))
        }

        return results
    }

    private fun looksLikeSolanaBase58(value: String): Boolean {
        if (value.length !in 32..44 && value.length !in 64..90) return false
        var hasDigit = false
        var hasLower = false
        var hasUpper = false
        for (ch in value) {
            when {
                ch in '1'..'9' -> hasDigit = true
                ch in 'a'..'z' -> hasLower = true
                ch in 'A'..'Z' -> hasUpper = true
            }
        }
        // Real Solana pubkeys/signatures have high entropy across digits + mixed case.
        // Pure hex SHA-256 hashes (64 chars of 0-9a-f) have no uppercase letters, so they are skipped.
        return hasDigit && hasLower && hasUpper
    }

    fun abbreviate(value: String, head: Int = 6, tail: Int = 4): String {
        if (value.length <= head + tail + 3) return value
        return "${value.take(head)}…${value.takeLast(tail)}"
    }

    fun displayUrl(url: String): String = runCatching {
        val uri = URI(url)
        val host = uri.host.orEmpty().removePrefix("www.")
        val path = uri.path.orEmpty().trimEnd('/')
        when {
            host.isBlank() -> abbreviate(url, 24, 10)
            path.isBlank() -> host
            path.length <= 22 -> "$host$path"
            else -> "$host${path.take(12)}…${path.takeLast(8)}"
        }
    }.getOrElse { abbreviate(url, 24, 10) }

    fun filterHistory(
        items: List<AlertHistoryItem>,
        filter: InboxFilter,
        query: String,
        category: InboxCategoryFilter = InboxCategoryFilter.ALL
    ): List<AlertHistoryItem> {
        val trimmed = query.trim()
        return items.filter { item ->
            val matchesFilter = when (filter) {
                InboxFilter.ALL -> true
                InboxFilter.UNREAD -> !item.read
                InboxFilter.CRITICAL -> item.level == AlertLevel.CRITICAL
                InboxFilter.URGENT -> item.level == AlertLevel.URGENT
                InboxFilter.WARNING -> item.level == AlertLevel.WARNING
                InboxFilter.INFO -> item.level == AlertLevel.INFO
            }
            if (!matchesFilter) return@filter false
            if (category != InboxCategoryFilter.ALL) {
                val kind = AlertSummaryDigest.parse(item).actionKind
                if (!category.matches(kind)) return@filter false
            }
            if (trimmed.isEmpty()) return@filter true
            item.title.contains(trimmed, ignoreCase = true) ||
                item.message.contains(trimmed, ignoreCase = true)
        }
    }

    fun formatRelativeTime(timestampMillis: Long, nowMillis: Long = System.currentTimeMillis()): String {
        val diff = nowMillis - timestampMillis
        if (diff < 0) {
            return SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(timestampMillis))
        }
        val seconds = diff / 1000L
        val minutes = seconds / 60L
        val hours = minutes / 60L
        return when {
            seconds < 45 -> "刚刚"
            minutes < 60 -> "${minutes} 分钟前"
            hours < 6 -> "${hours} 小时前"
            isSameDay(timestampMillis, nowMillis) ->
                "今天 " + SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(timestampMillis))
            isYesterday(timestampMillis, nowMillis) ->
                "昨天 " + SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(timestampMillis))
            else ->
                SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(timestampMillis))
        }
    }

    fun formatFullTime(timestampMillis: Long): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(timestampMillis))

    fun formatRemainingMute(remainingMillis: Long): String {
        if (remainingMillis <= 0L) return "已到期"
        val totalMinutes = ((remainingMillis + 59_999L) / 60_000L).coerceAtLeast(1L)
        val hours = totalMinutes / 60L
        val minutes = totalMinutes % 60L
        return when {
            hours > 0 && minutes > 0 -> "${hours} 小时 ${minutes} 分钟"
            hours > 0 -> "${hours} 小时"
            else -> "${minutes} 分钟"
        }
    }

    private fun isSameDay(a: Long, b: Long): Boolean {
        val ca = Calendar.getInstance().apply { timeInMillis = a }
        val cb = Calendar.getInstance().apply { timeInMillis = b }
        return ca.get(Calendar.YEAR) == cb.get(Calendar.YEAR) &&
            ca.get(Calendar.DAY_OF_YEAR) == cb.get(Calendar.DAY_OF_YEAR)
    }

    private fun isYesterday(timestampMillis: Long, nowMillis: Long): Boolean {
        val yesterday = Calendar.getInstance().apply {
            timeInMillis = nowMillis
            add(Calendar.DAY_OF_YEAR, -1)
        }
        val target = Calendar.getInstance().apply { timeInMillis = timestampMillis }
        return target.get(Calendar.YEAR) == yesterday.get(Calendar.YEAR) &&
            target.get(Calendar.DAY_OF_YEAR) == yesterday.get(Calendar.DAY_OF_YEAR)
    }
}
