package com.example.mqtttemp

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { Surface { App() } } }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun App(vm: TempViewModel = viewModel()) {
    val s by vm.state.collectAsState()
    var showSettings by remember { mutableStateOf(false) }
    var pageMenu by remember { mutableStateOf(false) }
    var openTag by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(s.group, s.query, s.page) { openTag = null }   // close any open box when the page changes

    // one shared wave animation for all tanks (read only while drawing, so no recomposition)
    val phase = rememberInfiniteTransition(label = "wave").animateFloat(
        0f, (2 * Math.PI).toFloat(), infiniteRepeatable(tween(2500, easing = LinearEasing)), label = "phase"
    )

    val info = remember(s.group, s.query, s.page) { pageOf(s.group, s.query, s.page) }
    val alarms = info.items.count { d ->
        s.live[d.tag]?.let { it.quality == "good" && d.state(it.value) == 2 } == true
    }
    val from = if (info.total == 0) 0 else info.page * PAGE_SIZE + 1
    val to = info.page * PAGE_SIZE + info.items.size

    Scaffold(
        topBar = {
            TopAppBar(title = { Text("Plant Monitor") },
                actions = {
                    TextButton(onClick = { showSettings = true }) { Text("⚙ Settings") }
                })
        },
        bottomBar = {
            Surface(tonalElevation = 3.dp) {
                Row(Modifier.fillMaxWidth().padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = { vm.setPage(info.page - 1) }, enabled = info.page > 0) { Text("◀ Prev") }
                    Box {
                        TextButton(onClick = { pageMenu = true }) { Text("Page ${info.page + 1} of ${info.pages}") }
                        DropdownMenu(expanded = pageMenu, onDismissRequest = { pageMenu = false }) {
                            (1..info.pages).forEach { p ->
                                DropdownMenuItem(text = { Text("Page $p") },
                                    onClick = { vm.setPage(p - 1); pageMenu = false })
                            }
                        }
                    }
                    Button(onClick = { vm.setPage(info.page + 1) }, enabled = info.page < info.pages - 1) { Text("Next ▶") }
                }
            }
        }
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            // status line
            Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).clip(CircleShape)
                    .background(if (s.connected) Color(0xFF2E7D32) else Color(0xFFC62828)))
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(s.status, fontWeight = FontWeight.Medium)
                    Text("Signals $from–$to of ${info.total}", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                }
                if (alarms > 0) Text("⚠ $alarms alarm(s) on page", color = Color(0xFFE53935), fontWeight = FontWeight.Bold)
            }
            // groups
            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item { FilterChip(selected = s.group == null, onClick = { vm.setGroup(null) }, label = { Text("All") }) }
                items(Catalog.groups) { g ->
                    FilterChip(selected = s.group == g, onClick = { vm.setGroup(g) }, label = { Text(g) })
                }
            }
            // search
            OutlinedTextField(
                value = s.query, onValueChange = vm::setQuery, singleLine = true,
                label = { Text("Search tag or name (e.g. TE-)") },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)
            )
            // the 20 signals of this page
            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (info.items.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) { Text("No signals match your search") }
                gridItems(
                    info.items,
                    key = { it.tag },
                    span = { d -> GridItemSpan(if (d.tag == openTag) maxLineSpan else 1) }
                ) { d ->
                    SignalTile(d, s.live[d.tag], phase, d.tag == openTag, vm) {
                        openTag = if (openTag == d.tag) null else d.tag
                    }
                }
            }
        }
    }

    if (showSettings) SettingsDialog(s, { showSettings = false }) { h, p, b, d ->
        vm.saveSettings(h, p, b, d); showSettings = false
    }
}

@Composable
fun SettingsDialog(s: UiState, onDismiss: () -> Unit, onSave: (String, Int, String, Boolean) -> Unit) {
    var host by remember { mutableStateOf(s.host) }
    var port by remember { mutableStateOf(s.port.toString()) }
    var base by remember { mutableStateOf(s.base) }
    var demo by remember { mutableStateOf(s.demo) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Broker settings") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Built-in simulator (no internet)", Modifier.weight(1f))
                    Switch(checked = demo, onCheckedChange = { demo = it })
                }
                OutlinedTextField(host, { host = it }, label = { Text("Host") }, singleLine = true)
                OutlinedTextField(port, { port = it }, label = { Text("Port") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                OutlinedTextField(base, { base = it }, label = { Text("Base topic") }, singleLine = true)
                Text("Signals are read from: $base/<TAG>   e.g. $base/TE-E1",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val p = port.toIntOrNull()
                if (host.isNotBlank() && p != null && base.isNotBlank()) onSave(host.trim(), p, base.trim().trimEnd('/'), demo)
            }) { Text("Save & reconnect") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}