package com.example.mqtttemp

const val PAGE_SIZE = 20

enum class WidgetType { TANK, THERMO, DIAL, LAMP }

data class SignalDef(
    val tag: String, val name: String, val unit: String, val group: String,
    val lo: Double, val hi: Double, val type: WidgetType
) {
    val warnAt: Double get() = lo + 0.75 * (hi - lo)
    val alarmAt: Double get() = lo + 0.90 * (hi - lo)

    /** 0 = normal, 1 = warning, 2 = alarm */
    fun state(v: Double): Int = when {
        type == WidgetType.LAMP -> if (v >= 0.5) 0 else 2
        v >= alarmAt -> 2
        v >= warnAt -> 1
        else -> 0
    }
}

data class Live(val value: Double, val quality: String, val time: String, val trend: List<Double>)

data class PageInfo(val items: List<SignalDef>, val page: Int, val pages: Int, val total: Int)

/** Demo signal list: 5 groups x 30 signals = 150 signals. Later this comes from the real tag list. */
object Catalog {
    val groups = listOf("Engine", "Boiler", "Turbine", "Cooling", "Electrical")
    private val codes = listOf("E", "B", "T", "C", "L")

    private class T(val prefix: String, val name: String, val unit: String,
                    val lo: Double, val hi: Double, val type: WidgetType)

    private val types = listOf(
        T("TE", "Temperature", "°C", 0.0, 150.0, WidgetType.THERMO),
        T("PE", "Pressure", "bar", 0.0, 60.0, WidgetType.DIAL),
        T("LE", "Level", "%", 0.0, 100.0, WidgetType.TANK),
        T("FE", "Flow", "m³/h", 0.0, 500.0, WidgetType.DIAL),
        T("SE", "Speed", "rpm", 0.0, 3000.0, WidgetType.DIAL),
        T("ST", "Status", "", 0.0, 1.0, WidgetType.LAMP)
    )

    val all: List<SignalDef> = groups.indices.flatMap { g ->
        (0 until 30).map { i ->
            val t = types[i % 6]
            val n = i / 6 + 1
            SignalDef("${t.prefix}-${codes[g]}$n", "${groups[g]} ${t.name} $n", t.unit, groups[g], t.lo, t.hi, t.type)
        }
    }
    val byTag: Map<String, SignalDef> = all.associateBy { it.tag }

    fun filter(group: String?, query: String): List<SignalDef> = all.filter {
        (group == null || it.group == group) &&
            (query.isBlank() || it.tag.contains(query, true) || it.name.contains(query, true))
    }
}

fun pageOf(group: String?, query: String, page: Int): PageInfo {
    val list = Catalog.filter(group, query)
    val pages = maxOf(1, (list.size + PAGE_SIZE - 1) / PAGE_SIZE)
    val p = page.coerceIn(0, pages - 1)
    return PageInfo(list.drop(p * PAGE_SIZE).take(PAGE_SIZE), p, pages, list.size)
}
