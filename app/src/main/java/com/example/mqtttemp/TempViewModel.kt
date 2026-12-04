package com.example.mqtttemp

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.sin

data class UiState(
    val connected: Boolean = false,
    val status: String = "Starting…",
    val host: String = "broker.hivemq.com",
    val port: Int = 8884,
    val base: String = "thashwin/plant",
    val demo: Boolean = true,
    val group: String? = null,
    val query: String = "",
    val page: Int = 0,
    val live: Map<String, Live> = emptyMap()
)

class TempViewModel(private val app: Application) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("plant_prefs", Context.MODE_PRIVATE)
    private val fmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
    private var mqtt: MqttClientManager? = null
    private var simJob: Job? = null
    private val store = HistoryStore(app)

    private val _state = MutableStateFlow(
        UiState(
            host = prefs.getString("host", "broker.hivemq.com")!!,
            port = prefs.getInt("port", 8884),
            base = prefs.getString("base", "thashwin/plant")!!,
            demo = prefs.getBoolean("demo", true)
        )
    )
    val state: StateFlow<UiState> = _state

    init { store.purgeNow(); connect() }

    fun connect() {
        mqtt?.disconnect(); mqtt = null
        simJob?.cancel()
        val s = _state.value
        if (s.demo) { startSim(); return }

        _state.update { it.copy(connected = false, status = "Connecting…") }
        mqtt = MqttClientManager(app, s.host, s.port, s.base, "", "").also { m ->
            m.connect(
                onMessage = { topic, msg -> onMessage(topic, msg) },
                onStatus = { ok, text -> _state.update { it.copy(connected = ok, status = text) } }
            )
        }
        refreshSubs()
    }

    fun saveSettings(host: String, port: Int, base: String, demo: Boolean) {
        prefs.edit().putString("host", host).putInt("port", port)
            .putString("base", base).putBoolean("demo", demo).apply()
        _state.update { it.copy(host = host, port = port, base = base, demo = demo, live = emptyMap()) }
        connect()
    }

    fun setGroup(g: String?) { _state.update { it.copy(group = g, page = 0) }; refreshSubs() }
    fun setQuery(q: String) { _state.update { it.copy(query = q, page = 0) }; refreshSubs() }
    fun setPage(p: Int) { _state.update { it.copy(page = p) }; refreshSubs() }

    private fun refreshSubs() {
        val s = _state.value
        mqtt?.setTags(pageOf(s.group, s.query, s.page).items.map { it.tag })
    }

    private fun h32(s: String): Long {
        var h = -2128831035
        for (c in s) { h = h xor c.code; h *= 16777619 }
        return h.toLong() and 0xFFFFFFFFL
    }

    /** Pure function of (tag, time): the laptop page (laptop-view.html) computes the exact same values. */
    private fun simValue(tag: String, tick: Long): Double {
        val p = tag.substringBefore('-')
        val hi = when (p) {
            "TE" -> 150.0; "PE" -> 60.0; "LE" -> 100.0
            "FE" -> 500.0; "SE" -> 3000.0; "ST" -> 1.0; else -> 100.0
        }
        val forced = tick % 20 < 8 && h32("$tag|${tick / 20}") % 50 == 0L   // alarm for 16 s
        if (p == "ST") return if (forced || h32("$tag|$tick") % 100 == 0L) 0.0 else 1.0
        if (forced) return Math.round(0.95 * hi * 10) / 10.0
        val hs = h32(tag)
        val period = 60.0 + (hs % 90)
        val phase = (hs % 1000) / 1000.0 * 2 * PI
        val t = tick * 2.0
        val x = 0.45 + 0.10 * sin(2 * PI * t / period + phase) + 0.03 * sin(2 * PI * t / 7 + phase * 3)
        return Math.round(hi * x * 10) / 10.0
    }

    /** Built-in simulator: 150 signals, updated every 2 s on the clock (same values as the laptop page). */
    private fun startSim() {
        simJob = viewModelScope.launch(Dispatchers.Default) {
            _state.update { it.copy(connected = true, status = "Built-in simulator (no internet needed)") }
            while (isActive) {
                val tick = System.currentTimeMillis() / 2000
                val time = fmt.format(Date())
                val batch = HashMap<String, Double>()
                for (tag in Catalog.byTag.keys) {
                    val v = simValue(tag, tick)
                    store.save(tag, v)
                    batch[tag] = v
                }
                _state.update { st ->
                    val nl = st.live.toMutableMap()
                    for ((tag, v) in batch) {
                        val trend = ((nl[tag]?.trend ?: emptyList()) + v).takeLast(30)
                        nl[tag] = Live(v, "good", time, trend)
                    }
                    st.copy(live = nl)
                }
                delay(2000 - System.currentTimeMillis() % 2000)
            }
        }
    }

    /** Payload: {"v":42.1,"q":"good","ts":...}  (a plain number also works) */
    private fun onMessage(topic: String, msg: String) {
        val tag = topic.substringAfterLast('/')
        if (Catalog.byTag[tag] == null) return
        val (v, q) = try {
            val o = JSONObject(msg)
            Pair(o.getDouble("v"), o.optString("q", "good"))
        } catch (e: Exception) {
            Pair(msg.trim().toDoubleOrNull() ?: return, "good")
        }
        if (q == "good") store.save(tag, v)
        val time = fmt.format(Date())
        _state.update { st ->
            val trend = ((st.live[tag]?.trend ?: emptyList()) + v).takeLast(30)
            st.copy(live = st.live + (tag to Live(v, q, time, trend)))
        }
    }

    /** Stored points for one signal over the last [hours] hours (from the phone's database). */
    suspend fun history(tag: String, hours: Int): List<Pair<Long, Double>> =
        withContext(Dispatchers.IO) { store.query(tag, System.currentTimeMillis() - hours * 3_600_000L) }

    override fun onCleared() { simJob?.cancel(); mqtt?.disconnect(); store.close() }
}