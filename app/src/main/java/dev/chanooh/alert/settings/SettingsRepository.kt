package dev.chanooh.alert.settings

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.settingsDataStore by preferencesDataStore(name = "alert_settings")

class SettingsRepository(private val context: Context) {
    private object Keys {
        val serverBaseUrl = stringPreferencesKey("server_base_url")
        val mqttBroker = stringPreferencesKey("mqtt_broker")
        val mqttUsername = stringPreferencesKey("mqtt_username")
        val mqttEnabled = booleanPreferencesKey("mqtt_enabled")
        val transportMode = stringPreferencesKey("transport_mode")
        val deviceId = stringPreferencesKey("device_id")
        val criticalVolumePercent = intPreferencesKey("critical_volume_percent")
        val restoreVolumeAfterAck = booleanPreferencesKey("restore_volume_after_ack")
        val rootDndOverrideEnabled = booleanPreferencesKey("root_dnd_override_enabled")
        val silentModeEnabled = booleanPreferencesKey("silent_mode_enabled")
        val muteUntilMillis = longPreferencesKey("mute_until_millis")
    }

    val settings: Flow<AppSettings> = context.settingsDataStore.data.map { prefs ->
        AppSettings(
            serverBaseUrl = prefs[Keys.serverBaseUrl].orEmpty(),
            mqttBroker = prefs[Keys.mqttBroker].orEmpty(),
            mqttUsername = prefs[Keys.mqttUsername].orEmpty(),
            mqttEnabled = prefs[Keys.mqttEnabled] ?: false,
            transportMode = runCatching {
                TransportMode.valueOf(prefs[Keys.transportMode].orEmpty())
            }.getOrDefault(TransportMode.APP_FALLBACK),
            deviceId = prefs[Keys.deviceId].orEmpty(),
            criticalVolumePercent = prefs[Keys.criticalVolumePercent] ?: 100,
            restoreVolumeAfterAck = prefs[Keys.restoreVolumeAfterAck] ?: true,
            rootDndOverrideEnabled = prefs[Keys.rootDndOverrideEnabled] ?: false,
            silentModeEnabled = prefs[Keys.silentModeEnabled] ?: false,
            muteUntilMillis = prefs[Keys.muteUntilMillis] ?: 0L
        )
    }

    suspend fun save(settings: AppSettings) {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.serverBaseUrl] = settings.serverBaseUrl.trim()
            prefs[Keys.mqttBroker] = settings.mqttBroker.trim()
            prefs[Keys.mqttUsername] = settings.mqttUsername.trim()
            prefs[Keys.mqttEnabled] = settings.mqttEnabled
            prefs[Keys.transportMode] = settings.transportMode.name
            prefs[Keys.deviceId] = settings.deviceId.trim()
            prefs[Keys.criticalVolumePercent] = settings.criticalVolumePercent.coerceIn(10, 100)
            prefs[Keys.restoreVolumeAfterAck] = settings.restoreVolumeAfterAck
            prefs[Keys.rootDndOverrideEnabled] = settings.rootDndOverrideEnabled
            prefs[Keys.silentModeEnabled] = settings.silentModeEnabled
            prefs[Keys.muteUntilMillis] = settings.muteUntilMillis.coerceAtLeast(0L)
        }
    }

    suspend fun updateMute(silentModeEnabled: Boolean, muteUntilMillis: Long) {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.silentModeEnabled] = silentModeEnabled
            prefs[Keys.muteUntilMillis] = muteUntilMillis.coerceAtLeast(0L)
        }
    }
}
