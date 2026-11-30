package dev.chanooh.alert.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.chanooh.alert.alarm.CriticalAlarmService
import dev.chanooh.alert.alert.ActiveAlertStore
import dev.chanooh.alert.alert.AlertHistoryStore
import dev.chanooh.alert.network.AckWorker
import dev.chanooh.alert.ui.theme.AlertTheme
import dev.chanooh.alert.ui.theme.LocalAlertColors

class CriticalAlertActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setShowWhenLocked(true)
        setTurnScreenOn(true)

        val title = intent.getStringExtra(CriticalAlarmService.EXTRA_TITLE).orEmpty()
            .ifBlank { "Critical 告警" }
        val message = intent.getStringExtra(CriticalAlarmService.EXTRA_MESSAGE).orEmpty()
            .ifBlank { "需要立即处理" }

        setContent {
            AlertTheme {
                CriticalAlertScreen(
                    title = title,
                    message = message,
                    onSilence = { CriticalAlarmService.stop(this) },
                    onAcknowledge = {
                        val eventIds = ActiveAlertStore(applicationContext).drain()
                        eventIds.forEach { eventId ->
                            AckWorker.acknowledge(applicationContext, eventId)
                        }
                        AlertHistoryStore.markAcknowledged(applicationContext, eventIds, alsoMarkRead = true)
                        CriticalAlarmService.stop(this)
                        finishAndRemoveTask()
                    }
                )
            }
        }
    }
}

@Composable
private fun CriticalAlertScreen(
    title: String,
    message: String,
    onSilence: () -> Unit,
    onAcknowledge: () -> Unit
) {
    val colors = LocalAlertColors.current
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(horizontal = 24.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = colors.criticalContainer
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Error,
                        contentDescription = null,
                        modifier = Modifier
                            .padding(16.dp)
                            .size(44.dp),
                        tint = colors.critical
                    )
                }
                Spacer(Modifier.height(16.dp))
                Text(
                    text = "严重告警",
                    color = colors.critical,
                    fontWeight = FontWeight.Black,
                    fontSize = 32.sp
                )
                Spacer(Modifier.height(20.dp))
                Text(
                    text = title,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(14.dp))
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, colors.critical.copy(alpha = 0.35f))
                ) {
                    Text(
                        text = message,
                        modifier = Modifier.padding(16.dp),
                        style = MaterialTheme.typography.bodyLarge
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Button(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = colors.critical),
                    onClick = onAcknowledge
                ) {
                    Text("确认并停止", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                }
                OutlinedButton(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                    shape = RoundedCornerShape(14.dp),
                    onClick = onSilence
                ) {
                    Text("只停止响铃（保留待确认）")
                }
            }
        }
    }
}
