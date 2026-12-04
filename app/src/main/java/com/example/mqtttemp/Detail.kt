package com.example.mqtttemp

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/** Tap a signal card -> history chart from the phone's database. Refreshes every 5 s. */
@Composable
fun DetailDialog(def: SignalDef, vm: TempViewModel, onClose: () -> Unit) {
    var hours by remember { mutableIntStateOf(1) }
    var points by remember { mutableStateOf<List<Pair<Long, Double>>>(emptyList()) }

    LaunchedEffect(def.tag, hours) {
        while (true) {
            points = vm.history(def.tag, hours)
            delay(5000)
        }
    }

    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("${def.tag} · ${def.name}", fontSize = 18.sp) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(1, 6, 24).forEach { h ->
                        FilterChip(selected = hours == h, onClick = { hours = h }, label = { Text("$h h") })
                    }
                }
                HistoryChart(points, hours, def, Modifier.fillMaxWidth().height(170.dp))
                if (points.isEmpty()) {
                    Text("No history yet. Keep this signal's page open for a few seconds.",
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                } else {
                    val v = points.map { it.second }
                    Text("${points.size} points · Min %.1f · Avg %.1f · Max %.1f %s"
                        .format(v.min(), v.average(), v.max(), def.unit), fontSize = 12.sp)
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Close") } }
    )
}

@Composable
fun HistoryChart(points: List<Pair<Long, Double>>, hours: Int, def: SignalDef, modifier: Modifier = Modifier) {
    val line = MaterialTheme.colorScheme.primary
    val grid = MaterialTheme.colorScheme.outline
    val end = remember(points) { System.currentTimeMillis() }
    val start = end - hours * 3_600_000L
    Canvas(modifier) {
        drawRect(grid.copy(alpha = 0.1f))
        val range = def.hi - def.lo
        fun yOf(v: Double) = size.height * (1f - ((v - def.lo) / range).toFloat().coerceIn(0f, 1f))
        if (def.type != WidgetType.LAMP) {
            val dash = PathEffect.dashPathEffect(floatArrayOf(10f, 10f))
            drawLine(WarnAmber, Offset(0f, yOf(def.warnAt)), Offset(size.width, yOf(def.warnAt)), 2f, pathEffect = dash)
            drawLine(AlarmRed, Offset(0f, yOf(def.alarmAt)), Offset(size.width, yOf(def.alarmAt)), 2f, pathEffect = dash)
        }
        if (points.size < 2) return@Canvas
        val k = maxOf(1, points.size / 300)
        val p = Path()
        points.filterIndexed { i, _ -> i % k == 0 }.forEachIndexed { i, (ts, v) ->
            val x = size.width * ((ts - start).toFloat() / (end - start).toFloat()).coerceIn(0f, 1f)
            if (i == 0) p.moveTo(x, yOf(v)) else p.lineTo(x, yOf(v))
        }
        drawPath(p, line, style = Stroke(3f))
    }
}
