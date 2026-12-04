package com.example.mqtttemp

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

private fun isBad(live: Live?) = live != null && live.quality != "good"
private fun stateOf(def: SignalDef, live: Live?) = if (live == null) 0 else def.state(live.value)

private fun colorOf(def: SignalDef, live: Live?): Color {
    val st = stateOf(def, live)
    return when {
        live == null || isBad(live) -> BadGrey
        def.type == WidgetType.LAMP -> if (st == 0) OkGreen else AlarmRed
        else -> stateColor(st)
    }
}

/** Background of the closed square: tinted by state so alarms are visible without opening. */
private fun tileColor(def: SignalDef, live: Live?): Color = when {
    live == null -> Color(0xFFECEFF1)
    isBad(live) -> Color(0xFFE0E0E0)
    stateOf(def, live) == 2 -> Color(0xFFFFCDD2)
    stateOf(def, live) == 1 -> Color(0xFFFFE0B2)
    else -> Color(0xFFE1F5FE)
}

/**
 * Closed: a square showing only the name.
 * Open (tap): the same box grows to full width and shows the liquid gauge, values, limits, trend and history.
 */
@Composable
fun SignalTile(
    def: SignalDef, live: Live?, phase: State<Float>,
    expanded: Boolean, vm: TempViewModel, onToggle: () -> Unit
) {
    val base = Modifier.fillMaxWidth().animateContentSize()
    Card(
        modifier = if (expanded) base else base.aspectRatio(1f).clickable(onClick = onToggle),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = tileColor(def, live), contentColor = Color.Black)
    ) {
        if (expanded) {
            ExpandedBody(def, live, phase, colorOf(def, live), vm, onToggle)
        } else {
            Box(Modifier.fillMaxSize().padding(4.dp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(def.tag, fontSize = 15.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                    Text(def.name, fontSize = 10.sp, lineHeight = 12.sp, textAlign = TextAlign.Center,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun ExpandedBody(
    def: SignalDef, live: Live?, phase: State<Float>, color: Color,
    vm: TempViewModel, onToggle: () -> Unit
) {
    val st = stateOf(def, live)
    val bad = isBad(live)
    val target = if (live == null) 0f else ((live.value - def.lo) / (def.hi - def.lo)).toFloat().coerceIn(0f, 1f)
    val f = animateFloatAsState(target, tween(600), label = "fill")

    var hours by remember { mutableIntStateOf(1) }
    var points by remember { mutableStateOf<List<Pair<Long, Double>>>(emptyList()) }
    // loads history from the phone's database while this box is open (refreshes every 5 s)
    LaunchedEffect(def.tag, hours) {
        while (true) {
            points = vm.history(def.tag, hours)
            delay(5000)
        }
    }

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
    val limitText = if (def.type == WidgetType.LAMP) {
        "ON = normal, OFF = alarm"
    } else {
        "Range %.0f–%.0f %s\nWarning ≥ %.1f · Alarm ≥ %.1f".format(def.lo, def.hi, def.unit, def.warnAt, def.alarmAt)
    }

    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // header (tap to close)
        Row(Modifier.fillMaxWidth().clickable(onClick = onToggle), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(def.tag, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Text(def.name, fontSize = 12.sp)
            }
            Text("✕ Close", fontSize = 13.sp, fontWeight = FontWeight.Medium)
        }
        // liquid gauge + live value
        Row(verticalAlignment = Alignment.CenterVertically) {
            val gm = Modifier.size(width = 90.dp, height = 120.dp)
            when (def.type) {
                WidgetType.TANK -> TankGauge(f, color, phase, false, gm)
                WidgetType.THERMO -> TankGauge(f, color, phase, true, gm)
                WidgetType.DIAL -> DialGauge(f, color, gm)
                WidgetType.LAMP -> LampGauge(color, gm)
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(valueText, fontSize = 30.sp, fontWeight = FontWeight.Bold)
                Text(statusText, fontSize = 13.sp, color = if (st == 2 || bad) color else Color.DarkGray)
                Text(limitText, fontSize = 12.sp, color = Color.DarkGray)
            }
        }
        // live trend (last readings since the app opened)
        Text("Live trend", fontSize = 12.sp, fontWeight = FontWeight.Medium)
        Spark(live?.trend ?: emptyList(), color, Modifier.fillMaxWidth().height(36.dp))
        // stored history
        Text("History (stored on this phone)", fontSize = 12.sp, fontWeight = FontWeight.Medium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(1, 6, 24).forEach { h ->
                FilterChip(selected = hours == h, onClick = { hours = h }, label = { Text("$h h") })
            }
        }
        HistoryChart(points, hours, def, Modifier.fillMaxWidth().height(150.dp))
        if (points.isEmpty()) {
            Text("No history yet. Keep this box open for a few seconds.", fontSize = 12.sp, color = Color.DarkGray)
        } else {
            val v = points.map { it.second }
            Text("${points.size} points · Min %.1f · Avg %.1f · Max %.1f %s"
                .format(v.min(), v.average(), v.max(), def.unit), fontSize = 12.sp)
        }
    }
}