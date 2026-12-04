package com.example.mqtttemp

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.sin

val NormalBlue = Color(0xFF29B6F6)
val WarnAmber = Color(0xFFFFB300)
val AlarmRed = Color(0xFFE53935)
val BadGrey = Color(0xFF9E9E9E)
val OkGreen = Color(0xFF43A047)

fun stateColor(s: Int) = when (s) { 0 -> NormalBlue; 1 -> WarnAmber; else -> AlarmRed }

/** Liquid tank (waves on top) or thermometer (tube + bulb). f = fill 0..1, read only while drawing. */
@Composable
fun TankGauge(f: State<Float>, color: Color, phase: State<Float>, thermo: Boolean, modifier: Modifier = Modifier) {
    val outline = MaterialTheme.colorScheme.outline
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val fr = f.value
        if (thermo) {
            val tubeW = w * 0.28f
            val left = (w - tubeW) / 2
            val bulbR = tubeW * 0.95f
            val tubeBottom = h - bulbR * 1.6f
            val tube = Path().apply {
                addRoundRect(RoundRect(Rect(left, 0f, left + tubeW, tubeBottom + bulbR), CornerRadius(tubeW / 2)))
            }
            drawPath(tube, outline.copy(alpha = 0.25f))
            clipPath(tube) {
                drawRect(color, Offset(left, tubeBottom * (1f - fr)), Size(tubeW, h))
            }
            drawCircle(color, bulbR, Offset(w / 2, h - bulbR))
            drawPath(tube, outline, style = Stroke(2f))
        } else {
            val tankW = w * 0.7f
            val left = (w - tankW) / 2
            val body = Path().apply {
                addRoundRect(RoundRect(Rect(left, 0f, left + tankW, h), CornerRadius(14f)))
            }
            drawPath(body, outline.copy(alpha = 0.2f))
            clipPath(body) {
                val y = h * (1f - fr)
                val ph = phase.value
                val wave = Path().apply {
                    moveTo(left, y)
                    var x = 0f
                    while (x <= tankW) {
                        lineTo(left + x, y + 4f * sin(x / tankW * 2f * PI.toFloat() * 1.5f + ph))
                        x += 4f
                    }
                    lineTo(left + tankW, h)
                    lineTo(left, h)
                    close()
                }
                drawPath(wave, color)
            }
            drawPath(body, outline, style = Stroke(2f))
        }
    }
}

@Composable
fun DialGauge(f: State<Float>, color: Color, modifier: Modifier = Modifier) {
    val track = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)
    Canvas(modifier) {
        val stroke = size.minDimension * 0.14f
        val d = size.minDimension - stroke
        val tl = Offset((size.width - d) / 2, (size.height - d) / 2)
        drawArc(track, 150f, 240f, false, topLeft = tl, size = Size(d, d), style = Stroke(stroke, cap = StrokeCap.Round))
        drawArc(color, 150f, 240f * f.value, false, topLeft = tl, size = Size(d, d), style = Stroke(stroke, cap = StrokeCap.Round))
    }
}

@Composable
fun LampGauge(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val r = size.minDimension * 0.28f
        drawCircle(color.copy(alpha = 0.25f), r * 1.5f, center)
        drawCircle(color, r, center)
    }
}

@Composable
fun Spark(v: List<Double>, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        if (v.size < 2) return@Canvas
        val lo = v.min()
        val hi = v.max().let { if (it == lo) lo + 1 else it }
        val p = Path()
        v.forEachIndexed { i, y ->
            val x = size.width * i / (v.size - 1)
            val py = size.height * (1f - ((y - lo) / (hi - lo)).toFloat())
            if (i == 0) p.moveTo(x, py) else p.lineTo(x, py)
        }
        drawPath(p, color, style = Stroke(3f))
    }
}

@Composable
fun SignalCard(def: SignalDef, live: Live?, phase: State<Float>, onClick: () -> Unit) {
    val bad = live != null && live.quality != "good"
    val st = if (live == null) 0 else def.state(live.value)
    val color = when {
        live == null || bad -> BadGrey
        def.type == WidgetType.LAMP -> if (st == 0) OkGreen else AlarmRed
        else -> stateColor(st)
    }
    val target = if (live == null) 0f else ((live.value - def.lo) / (def.hi - def.lo)).toFloat().coerceIn(0f, 1f)
    val f = animateFloatAsState(target, tween(600), label = "fill")

    val valueText = when {
        live == null -> "--"
        def.type == WidgetType.LAMP -> if (st == 0) "NORMAL" else "ALARM"
        else -> "%.1f %s".format(live.value, def.unit)
    }
    val statusText = when {
        live == null -> "Waiting for data…"
        bad -> "BAD QUALITY · ${live.time}"
        st == 2 -> "⚠ ALARM · ${live.time}"
        st == 1 -> "Warning · ${live.time}"
        else -> "Normal · ${live.time}"
    }

    Card(Modifier.fillMaxWidth().clickable(onClick = onClick), shape = RoundedCornerShape(16.dp)) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            val gm = Modifier.size(width = 72.dp, height = 96.dp)
            when (def.type) {
                WidgetType.TANK -> TankGauge(f, color, phase, false, gm)
                WidgetType.THERMO -> TankGauge(f, color, phase, true, gm)
                WidgetType.DIAL -> DialGauge(f, color, gm)
                WidgetType.LAMP -> LampGauge(color, gm)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(def.tag, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text(def.name, fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                Text(valueText, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                Text(statusText, fontSize = 12.sp, color = if (st == 2 || bad) color else MaterialTheme.colorScheme.outline)
                Spark(live?.trend ?: emptyList(), color, Modifier.fillMaxWidth().height(28.dp))
            }
        }
    }
}
