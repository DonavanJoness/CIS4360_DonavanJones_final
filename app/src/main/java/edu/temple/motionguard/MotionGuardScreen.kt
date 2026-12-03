package edu.temple.motionguard

import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import edu.temple.motionguard.ui.theme.AlarmNavy
import edu.temple.motionguard.ui.theme.Blue
import edu.temple.motionguard.ui.theme.Green
import edu.temple.motionguard.ui.theme.Muted
import edu.temple.motionguard.ui.theme.Navy
import edu.temple.motionguard.ui.theme.Panel
import edu.temple.motionguard.ui.theme.Red
import edu.temple.motionguard.ui.theme.Yellow
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MotionGuardScreen(
    ui: MotionGuardUiState,
    onSensitivity: (Sensitivity) -> Unit,
    onArm: () -> Unit,
    onTestAlarm: () -> Unit,
    onDisarm: () -> Unit
) {
    val scrollState = rememberScrollState()
    LaunchedEffect(ui.state) { scrollState.scrollTo(0) }
    val disarmed = ui.state == MotionGuardState.DISARMED
    val alarming = ui.state == MotionGuardState.ALARM_TRIGGERED
    val accent = when (ui.state) {
        MotionGuardState.DISARMED -> Blue
        MotionGuardState.CALIBRATING -> Yellow
        MotionGuardState.ARMED -> Green
        MotionGuardState.ALARM_TRIGGERED -> Red
    }
    val action = when (ui.state) {
        MotionGuardState.DISARMED -> "Arm MotionGuard"
        MotionGuardState.CALIBRATING -> "Cancel"
        MotionGuardState.ARMED -> "Disarm"
        MotionGuardState.ALARM_TRIGGERED -> "Stop Alarm & Disarm"
    }

    BoxWithConstraints(
        Modifier.fillMaxSize().background(if (alarming) AlarmNavy else Navy)
            .windowInsetsPadding(WindowInsets.safeDrawing),
        contentAlignment = Alignment.TopCenter
    ) {
        val compact = maxHeight < 480.dp
        Column(Modifier.widthIn(max = 540.dp).fillMaxSize().padding(horizontal = 20.dp)) {
            Text(
                "MotionGuard",
                Modifier.padding(vertical = if (compact) 6.dp else 12.dp),
                color = Color.White,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
            Column(
                Modifier.weight(1f).verticalScroll(scrollState).padding(bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                StatusCard(ui, accent, compact)
                for (notice in listOfNotNull(ui.message, ui.audioNotice)) {
                    Text(
                        notice,
                        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        color = Yellow,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
                if (disarmed) {
                    OutlinedButton(
                        onClick = onTestAlarm,
                        enabled = !ui.testingAlarm,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    ) {
                        Text(if (ui.testingAlarm) "Playing test alarm…" else "Test Alarm")
                    }
                }
                MotionCard(ui, accent)
                if (!alarming) {
                    Card(colors = CardDefaults.cardColors(containerColor = Panel)) {
                        Column(Modifier.fillMaxWidth().padding(14.dp)) {
                            Text("Sensitivity", style = MaterialTheme.typography.titleMedium)
                            if (disarmed) {
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    for (sensitivity in Sensitivity.entries) {
                                        FilterChip(
                                            selected = ui.sensitivity == sensitivity,
                                            onClick = { onSensitivity(sensitivity) },
                                            label = { Text(sensitivity.label) },
                                            modifier = Modifier.heightIn(min = 48.dp)
                                        )
                                    }
                                }
                            } else {
                                Text(ui.sensitivity.label, color = Muted)
                            }
                        }
                    }
                    Card(colors = CardDefaults.cardColors(containerColor = Panel)) {
                        Column(
                            Modifier.fillMaxWidth().padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text("How It Works", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "Arm, place your phone in your bag within three seconds, and leave it still. " +
                                    "Monitoring works while this app is on screen. Leaving the app disarms it.",
                                color = Muted,
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    }
                }
            }
            Button(
                onClick = if (disarmed) onArm else onDisarm,
                enabled = !disarmed || ui.sensorsAvailable,
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp).heightIn(min = 54.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (alarming) Red else Blue,
                    contentColor = Navy
                )
            ) {
                Text(action, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun StatusCard(ui: MotionGuardUiState, accent: Color, compact: Boolean) {
    val status = when (ui.state) {
        MotionGuardState.DISARMED -> "MotionGuard is Disarmed."
        MotionGuardState.CALIBRATING -> "Calibrating"
        MotionGuardState.ARMED -> "MotionGuard is Armed."
        MotionGuardState.ALARM_TRIGGERED -> "Unexpected Movement Detected!"
    }
    val description = when (ui.state) {
        MotionGuardState.DISARMED -> "Press Arm, then put your phone inside your backpack and set it down."
        MotionGuardState.CALIBRATING -> when {
            ui.calibrationNotice != null -> ui.calibrationNotice
            ui.remainingMs > MotionDetector.BASELINE_MS -> "Place the phone in your backpack now."
            else -> "Keep the backpack still while MotionGuard measures the baseline."
        }
        MotionGuardState.ARMED -> "Monitoring while this app is on screen. Leaving the app disarms it."
        MotionGuardState.ALARM_TRIGGERED -> "The alarm stays active until you stop it or leave the app."
    }
    Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (ui.state == MotionGuardState.ALARM_TRIGGERED) Color(0xFF481C2A) else Panel
        )
    ) {
        Column(
            Modifier.fillMaxWidth().padding(if (compact) 12.dp else 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                painterResource(R.drawable.ic_shield),
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(if (compact) 44.dp else 76.dp)
            )
            Text(
                status,
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                color = accent,
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold
            )
            Text(
                description,
                textAlign = TextAlign.Center,
                color = Muted,
                style = MaterialTheme.typography.bodyMedium
            )
            when (ui.state) {
                MotionGuardState.CALIBRATING -> {
                    Text(
                        if (ui.calibrationNotice != null) "Calibration extended"
                        else "${(ui.remainingMs + 999) / 1000} seconds remaining",
                        color = accent
                    )
                    if (ui.calibrationNotice != null) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = accent)
                    } else {
                        LinearProgressIndicator(
                            progress = { ui.calibrationProgress },
                            modifier = Modifier.fillMaxWidth(),
                            color = accent
                        )
                    }
                }
                MotionGuardState.ARMED -> {
                    val seconds = ui.monitoringMs / 1000
                    Text("Monitoring time  %02d:%02d".format(seconds / 60, seconds % 60), color = accent)
                }
                MotionGuardState.ALARM_TRIGGERED -> {
                    val formatter = DateFormat.getTimeFormat(LocalContext.current)
                    ui.detectionReason?.let { Text(it.label, color = accent, textAlign = TextAlign.Center) }
                    ui.detectedAt?.let { Text("Detected at ${formatter.format(Date(it))}", color = accent) }
                }
                MotionGuardState.DISARMED -> Unit
            }
        }
    }
}

@Composable
private fun MotionCard(ui: MotionGuardUiState, accent: Color) {
    val alarming = ui.state == MotionGuardState.ALARM_TRIGGERED
    Card(colors = CardDefaults.cardColors(containerColor = Panel)) {
        Column(
            Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(if (alarming) "Captured motion" else "Motion readings", style = MaterialTheme.typography.titleMedium)
            Text("Linear acceleration   ${measurement(ui.reading.linearAcceleration, "m/s²")}",
                color = Muted, style = MaterialTheme.typography.bodyMedium)
            Text("Gyroscope magnitude   ${measurement(ui.reading.rotationMagnitude, "rad/s")}",
                color = Muted, style = MaterialTheme.typography.bodyMedium)
            if (!alarming) {
                Text("Current motion level", style = MaterialTheme.typography.labelLarge)
                val level = ui.reading.intensity
                if (level == null) {
                    Text("Unavailable", color = Muted, style = MaterialTheme.typography.bodySmall)
                } else {
                    LinearProgressIndicator(
                        progress = { level },
                        modifier = Modifier.fillMaxWidth(),
                        color = accent
                    )
                }
            }
        }
    }
}

private fun measurement(value: Double?, unit: String): String =
    if (value == null) "Unavailable" else String.format(Locale.getDefault(), "%.2f %s", value, unit)
