package com.block.behaviortlock.ui

import android.view.MotionEvent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.block.behaviortlock.PressureFusion
import com.block.behaviortlock.Recorder
import com.block.behaviortlock.ui.theme.TapMotionColors
import java.util.Locale

// ---------------------------------------------------------------------------
// Diagnostics.kt — live sensor readouts.
//
// This is the single most useful screen in the app. It answers one question:
// "what can this phone actually measure?" Every number updates in real time
// from the sensors, and the availability rows tell us at a glance which
// features will work and which will be skipped.
// ---------------------------------------------------------------------------

@Composable
fun DiagnosticsContent(recorder: Recorder) {
    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 116.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        IntroCard()

        PressureTestPadCard()

        SectionCard(
            title = "Sensor availability",
            subtitle = "Determines which factors the lock can score"
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SensorAvailability("Accelerometer", recorder.hasAccelerometer, "How the phone moves and is held")
                    SensorAvailability("Gravity", recorder.hasGravity, "Device tilt (portrait / landscape)")
                    SensorAvailability("Rotation vector", recorder.hasRotationVector, "Gyro orientation, drift-free")
                    SensorAvailability("Gyroscope", recorder.hasGyroscope, "Rotation speed")
                    SensorAvailability("Linear acceleration", recorder.hasLinearAcceleration, "Pure motion for shake detection")
                }
        }

        SectionCard(
            title = "Live motion",
            subtitle = "Waveforms update as you move the phone"
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                WaveBlock(
                    label = "Accelerometer magnitude",
                    color = MaterialTheme.colorScheme.primary
                ) { DiagnosticsBus.magAccel }
                WaveBlock(
                    label = "Rotation rate magnitude",
                    color = MaterialTheme.colorScheme.tertiary
                ) { DiagnosticsBus.magGyro }
                WaveBlock(
                    label = "Tilt (pitch / roll)",
                    color = MaterialTheme.colorScheme.secondary
                ) { DiagnosticsBus.tilt }
            }
        }

        SectionCard(
            title = "Live values"
        ) {
            ReadoutRow {
                Readout("Tilt X", String.format("%.1f°", DiagnosticsBus.pitch))
                Readout("Tilt Y", String.format("%.1f°", DiagnosticsBus.roll))
                Readout("Motion", String.format("%.2f", DiagnosticsBus.magAccel))
            }
        }
    }
}

@Composable
private fun PressureTestPadCard() {
    var fingerPos by remember { mutableStateOf<Offset?>(null) }
    val padShape = RoundedCornerShape(18.dp)
    val hasSample = DiagnosticsBus.hasTouchSample
    val isLive = DiagnosticsBus.isLiveRawDigitizer
    val eff = DiagnosticsBus.effectivePressure
    val badgeText = when {
        !hasSample -> "Tap pad below to probe"
        isLive -> "Dynamic Digitizer"
        else -> "Static 1.0f -> Hybrid Fallback Active"
    }
    val badgeColor = when {
        !hasSample -> TapMotionColors.GraphiteMute
        isLive -> TapMotionColors.BiometricEmerald
        else -> TapMotionColors.VerityCobalt
    }

    SectionCard(
        title = "Touch Pressure & Contact Test Pad",
        subtitle = "Compare light fingertip vs firm flat-thumb press live"
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                StatusPill(text = badgeText, color = badgeColor)
                if (hasSample) {
                    FloatingPillButton(
                        label = "Reset",
                        icon = Icons.Outlined.Refresh,
                        containerColor = TapMotionColors.FrostMist,
                        onClick = {
                            DiagnosticsBus.resetTouchTest()
                            fingerPos = null
                        }
                    )
                }
            }

            @OptIn(ExperimentalComposeUiApi::class)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(120.dp)
                    .clip(padShape)
                    .background(TapMotionColors.FrostMist)
                    .border(
                        BorderStroke(
                            1.2.dp,
                            if (fingerPos != null) TapMotionColors.VerityCobalt.copy(alpha = 0.65f)
                            else TapMotionColors.HairlineBorder
                        ),
                        padShape
                    )
                    .pointerInteropFilter { event ->
                        when (event.actionMasked) {
                            MotionEvent.ACTION_DOWN,
                            MotionEvent.ACTION_POINTER_DOWN,
                            MotionEvent.ACTION_MOVE -> {
                                val idx = event.actionIndex.coerceIn(0, (event.pointerCount - 1).coerceAtLeast(0))
                                fingerPos = Offset(event.getX(idx), event.getY(idx))
                                DiagnosticsBus.recordTouchSample(
                                    pressure = event.getPressure(idx),
                                    size = event.getSize(idx),
                                    majorPx = event.getTouchMajor(idx),
                                    minorPx = event.getTouchMinor(idx),
                                    accelZ = DiagnosticsBus.liveAccelZ
                                )
                                true
                            }
                            MotionEvent.ACTION_UP,
                            MotionEvent.ACTION_CANCEL -> {
                                fingerPos = null
                                true
                            }
                            else -> false
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                val pos = fingerPos
                if (pos != null) {
                    Canvas(modifier = Modifier.matchParentSize()) {
                        val radiusPx = (36f + eff.coerceIn(0f, 1f) * 92f)
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(
                                    TapMotionColors.KineticViolet.copy(alpha = 0.48f),
                                    TapMotionColors.PulseCyan.copy(alpha = 0.24f),
                                    Color.Transparent
                                ),
                                center = pos,
                                radius = radiusPx
                            ),
                            radius = radiusPx,
                            center = pos
                        )
                    }
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = if (hasSample) {
                            "Effective: ${PressureFusion.formatEffectivePressure(eff)}"
                        } else {
                            "Press lightly, then press firmly"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = TapMotionColors.ObsidianSlate
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = if (hasSample) {
                            if (isLive) "Formula: 50% raw + 30% area + 20% Z-impulse"
                            else "Formula: 65% contact area + 35% Z-impulse"
                        } else {
                            "Samples getPressure(), touchMajor/Minor & |accelZ|"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = TapMotionColors.GraphiteMute
                    )
                }
            }

            ReadoutRow {
                Readout(
                    "Raw Pressure",
                    if (hasSample) String.format(Locale.US, "%.2f", DiagnosticsBus.rawPressure) else "—"
                )
                Readout(
                    "Area (px²)",
                    if (hasSample) String.format(Locale.US, "%.0f", DiagnosticsBus.contactAreaPx2) else "—"
                )
                Readout(
                    "Peak |accelZ|",
                    if (hasSample || DiagnosticsBus.liveAccelZ > 0f) {
                        String.format(Locale.US, "%.2f m/s²", maxOf(DiagnosticsBus.peakAccelZ, DiagnosticsBus.liveAccelZ))
                    } else "—"
                )
            }
            if (hasSample) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = String.format(
                            Locale.US,
                            "Ellipse: %.0f × %.0f px • Size: %.3f",
                            DiagnosticsBus.touchMajorPx,
                            DiagnosticsBus.touchMinorPx,
                            DiagnosticsBus.touchSize
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = TapMotionColors.GraphiteMute
                    )
                    Spacer(Modifier.width(4.dp))
                }
            }
        }
    }
}

@Composable
private fun IntroCard() {
    SectionCard(title = "Diagnostics", subtitle = "Check this phone's capabilities") {
        Row(verticalAlignment = Alignment.Top) {
            Icon(
                Icons.Default.Info,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(end = 10.dp)
            )
            Text(
                "Not sure why the lock isn't recognising you? Start here. " +
                    "If a factor is unavailable the lock skips it automatically rather than failing.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun SensorAvailability(name: String, available: Boolean, note: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            imageVector = if (available) Icons.Default.CheckCircle else Icons.Default.Warning,
            contentDescription = if (available) "Available" else "Not available",
            tint = if (available) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(end = 10.dp)
        )
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.bodyLarge)
            Text(
                note,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Text(
            if (available) "yes" else "no",
            style = MaterialTheme.typography.titleMedium,
            color = if (available) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.error
        )
    }
}

/** A labelled scrolling waveform. */
@Composable
private fun WaveBlock(
    label: String,
    color: Color,
    sample: () -> Float
) {
    Column {
        WaveformLabel(label)
        Box(
            Modifier
                .padding(top = 6.dp)
                .fillMaxWidth()
                .height(70.dp)
                .background(
                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                    androidx.compose.foundation.shape.RoundedCornerShape(12.dp)
                )
        ) {
            LiveWaveform(color = color, sample = sample)
        }
    }
}

/** A waveform that redraws from the shared sample buffer each frame. */
@Composable
private fun LiveWaveform(color: Color, sample: () -> Float) {
    Canvas(Modifier.fillMaxWidth().height(70.dp)) {
        val points = DiagnosticsBus.samples
        if (points.size < 2) return@Canvas
        val midY = size.height / 2f
        val path = Path()
        val stepX = size.width / (points.size - 1).coerceAtLeast(1)
        points.forEachIndexed { index, v ->
            val x = index * stepX
            val y = midY - (v.coerceIn(-1f, 1f) * (size.height / 2.4f))
            if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, color, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2f))
        // A live dot at the end so it reads as "streaming".
        drawCircle(color, radius = 4f, center = Offset(size.width - 2f, midY - sample().coerceIn(-1f, 1f) * (size.height / 2.4f)))
    }
}