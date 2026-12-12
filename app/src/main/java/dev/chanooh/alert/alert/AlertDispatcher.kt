package dev.chanooh.alert.alert

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import dev.chanooh.alert.MainActivity
import dev.chanooh.alert.alarm.CriticalAlarmService
import dev.chanooh.alert.alarm.UrgentAlertService
import dev.chanooh.alert.network.AckWorker
import dev.chanooh.alert.security.AlertVerifier
import dev.chanooh.alert.security.SecretStore
import dev.chanooh.alert.settings.AppSettings
import dev.chanooh.alert.settings.SettingsRepository
import dev.chanooh.alert.trade.TradePrefetch
import dev.chanooh.alert.trade.TradeInput
import kotlinx.coroutines.flow.first

class AlertDispatcher(private val context: Context) {
    private val deduplicator = EventDeduplicator(context)
    private val activeStore = ActiveAlertStore(context)

    suspend fun handle(event: AlertEvent): DispatchResult {
        val settings = SettingsRepository(context).settings.first()
        val secret = SecretStore(context).getDeviceHmacSecret()
        if (!AlertVerifier.verify(event, settings.deviceId, secret)) return DispatchResult.REJECTED
        val summary = AlertVerifier.verifiedWalletEvent(event, secret)?.let(::walletEventSummary)

        val isFirstDelivery = deduplicator.tryReserve(event.id)
        if (!isFirstDelivery) {
            if (event.level != AlertLevel.CRITICAL) {
                // The original delivery may have reached the phone while its old
                // HTTP ACK failed. A QoS 1 retry is also an opportunity to repair
                // that server state without showing the notification again.
                AckWorker.acknowledge(context, event.id)
            }
            // CRITICAL events remain in ActiveAlertStore until the user ACKs.
            // If HyperOS/root kills the app while the alarm is active, the
            // server retry must be able to re-arm the alarm after Guardian
            // restores MQTT instead of being swallowed by durable dedupe.
            if (event.level == AlertLevel.CRITICAL && activeStore.contains(event.id)) {
                ensureCriticalAlarm(event, settings)
            }
            return DispatchResult.DUPLICATE
        }

        AlertHistoryStore.init(context)
        val priorHistory = AlertHistoryStore.history.value
        val incomingPreview = AlertHistoryItem(
            id = event.id,
            level = event.level,
            title = event.title,
            message = event.message,
            createdAt = event.createdAt,
            acknowledged = false,
            read = false,
            trade = event.trade,
            walletSummary = summary
        )
        val digest = AlertSummaryDigest.parse(incomingPreview)
        val suppressRepeatAlert = event.level != AlertLevel.CRITICAL &&
            AlertSummaryDigest.shouldSuppressSystemNotification(incomingPreview, priorHistory)
        val notificationSummary = summary ?: digest.takeIf { it.isWalletMonitorAlert }?.compactNotificationLine()?.takeIf { it.isNotBlank() }

        AlertHistoryStore.record(context, event, summary)
        val silent = settings.isEffectivelySilent()

        try {
            when (event.level) {
                AlertLevel.CRITICAL -> {
                    activeStore.add(event.id)
                    try {
                        ensureCriticalAlarm(event, settings, silent)
                    } catch (error: Throwable) {
                        activeStore.remove(event.id)
                        throw error
                    }
                }
                AlertLevel.URGENT -> {
                    if (!suppressRepeatAlert) {
                        UrgentAlertService.start(
                            context = context,
                            title = event.title,
                            message = notificationSummary ?: event.message,
                            volumePercent = settings.criticalVolumePercent,
                            silentMode = silent,
                            eventId = event.id
                        )
                    }
                    AckWorker.acknowledge(context, event.id)
                    AlertHistoryStore.markAcknowledged(context, listOf(event.id))
                }
                AlertLevel.WARNING -> {
                    if (!suppressRepeatAlert) {
                        showNotification(event, NotificationManager.IMPORTANCE_DEFAULT, vibrate = !silent, summary = notificationSummary)
                    }
                    AckWorker.acknowledge(context, event.id)
                    AlertHistoryStore.markAcknowledged(context, listOf(event.id))
                }
                AlertLevel.INFO -> {
                    if (!suppressRepeatAlert) {
                        showNotification(event, NotificationManager.IMPORTANCE_LOW, vibrate = false, summary = notificationSummary)
                    }
                    AckWorker.acknowledge(context, event.id)
                    AlertHistoryStore.markAcknowledged(context, listOf(event.id))
                }
            }
        } catch (error: Throwable) {
            deduplicator.forget(event.id)
            throw error
        }
        val input = event.trade?.let { TradeInput(it.chainId, it.txHash, it.token, it.wallet) }
            ?: TradeInput.fromMessage(event.message)
        input?.let { runCatching { TradePrefetch.enqueue(context, it, event.createdAt) } }
        return DispatchResult.PROCESSED
    }

    private fun ensureCriticalAlarm(
        event: AlertEvent,
        settings: AppSettings,
        silent: Boolean = settings.isEffectivelySilent()
    ) {
        UrgentAlertService.stop(context)
        CriticalAlarmService.start(
            context = context,
            title = event.title,
            message = event.message,
            volumePercent = settings.criticalVolumePercent,
            restoreVolume = settings.restoreVolumeAfterAck,
            rootDndOverride = settings.rootDndOverrideEnabled,
            silentMode = silent
        )
    }

    private fun showNotification(event: AlertEvent, importance: Int, vibrate: Boolean, summary: String? = null) {
        postStandardNotification(
            context = context,
            eventId = event.id,
            level = event.level,
            title = event.title,
            message = summary ?: event.message,
            importance = importance,
            vibrate = vibrate
        )
    }

    companion object {
        fun postStandardNotification(
            context: Context,
            eventId: String,
            level: AlertLevel,
            title: String,
            message: String,
            importance: Int,
            vibrate: Boolean
        ) {
            val manager = context.getSystemService(NotificationManager::class.java)
            val channelId = "alert_${level.name.lowercase()}"
            manager.createNotificationChannel(
                NotificationChannel(
                    channelId,
                    when (level) {
                        AlertLevel.INFO -> "Info 通知"
                        AlertLevel.WARNING -> "Warning 告警"
                        AlertLevel.URGENT -> "Urgent 告警"
                        AlertLevel.CRITICAL -> "Critical 告警"
                    },
                    importance
                ).apply {
                    enableVibration(vibrate)
                    if (vibrate) vibrationPattern = longArrayOf(0, 250, 150, 450)
                }
            )
            val openIntent = Intent(context, MainActivity::class.java).apply {
                action = MainActivity.ACTION_OPEN_ALERT
                putExtra(MainActivity.EXTRA_OPEN_EVENT_ID, eventId)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            val requestCode = eventId.hashCode()
            val pendingIntent = PendingIntent.getActivity(
                context,
                requestCode,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            manager.notify(
                requestCode,
                Notification.Builder(context, channelId)
                    .setSmallIcon(
                        if (level == AlertLevel.WARNING) android.R.drawable.ic_dialog_alert
                        else android.R.drawable.ic_dialog_info
                    )
                    .setContentTitle(title)
                    .setContentText(message)
                    .setStyle(Notification.BigTextStyle().bigText(message))
                    .setCategory(Notification.CATEGORY_MESSAGE)
                    .setContentIntent(pendingIntent)
                    .setAutoCancel(true)
                    .build()
            )
        }
    }
}

enum class DispatchResult { PROCESSED, DUPLICATE, REJECTED }
