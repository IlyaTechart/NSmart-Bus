package rs.trecker

import java.util.Locale
import org.json.JSONObject

data class RouteSearchItem(
    val base: String,
    val title: String,
    val stops: Int,
    val variants: List<String>,
    val city: Boolean,
)

object RouteSearch {
    private fun normalize(value: String): String = value.trim().lowercase(Locale.ROOT)

    fun prepare(lines: List<JSONObject>, lineName: (String) -> String): List<RouteSearchItem> =
        lines.map { line ->
            val base = line.getString("base")
            val variants = line.getJSONArray("variants").stringList().filter { it != base }
            RouteSearchItem(base, lineName(base), line.getInt("stops"), variants, line.optBoolean("city"))
        }

    fun filter(items: List<RouteSearchItem>, query: String): List<RouteSearchItem> {
        val q = normalize(query)
        return items.filter {
            q.isEmpty() ||
                it.base.startsWith(q, true) ||
                it.title.contains(q, true) ||
                it.variants.any { variant -> variant.equals(q, true) }
        }
    }
}

data class StopSearchItem(
    val station: Station,
    val normalizedName: String,
    val normalizedCode: String,
    val normalizedLines: String,
)

object StopSearch {
    private fun normalize(value: String): String = value.trim().lowercase(Locale.ROOT)

    fun prepare(stations: Collection<Station>): List<StopSearchItem> =
        stations.map { station ->
            StopSearchItem(
                station,
                normalize(station.name),
                normalize(station.code),
                normalize(station.lines.joinToString(" ")),
            )
        }

    fun filter(items: List<StopSearchItem>, query: String): List<StopSearchItem> {
        val q = normalize(query)
        return items
            .filter {
                q.isEmpty() ||
                    it.normalizedName.contains(q) ||
                    it.normalizedCode.contains(q) ||
                    it.normalizedLines.contains(q)
            }
            .sortedWith(compareBy<StopSearchItem> { it.normalizedName }.thenBy { it.normalizedCode })
    }
}
