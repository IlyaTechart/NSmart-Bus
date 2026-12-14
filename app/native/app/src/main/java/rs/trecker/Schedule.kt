package rs.trecker

import android.text.Html
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import org.json.JSONArray
import org.json.JSONObject

fun JSONArray.objects() = (0 until length()).mapNotNull { optJSONObject(it) }

object Schedule {
    private val zone = TimeZone.getTimeZone("Europe/Belgrade")

    fun calendar(time: Long): Calendar = Calendar.getInstance(zone).apply { timeInMillis = time }

    private fun plain(s: String) =
        Html.fromHtml(s.replace(Regex("<[^>]*>"), " "), Html.FROM_HTML_MODE_LEGACY)
            .toString()
            .replace('\u00a0', ' ')
            .trim()
            .replace(Regex("\\s+"), " ")

    private val indicator =
        Regex(
            """(?is)(?:danas voze po redu vo[žz]nje za|данас возе по реду вожње за)\s*(.*?)</p>"""
        )
    private val option = Regex("""(?is)<option\s+value=["']([^"']*)["'][^>]*>(.*?)</option>""")

    fun index(html: String): JSONObject {
        val name = indicator.find(html)?.groupValues?.get(1)?.let(::plain)?.uppercase(Locale.ROOT)
        val day =
            when (name) {
                "RADNI DAN",
                "РАДНИ ДАН" -> "R"
                "SUBOTA",
                "СУБОТА" -> "S"
                "NEDELJA",
                "НЕДЕЉА" -> "N"
                "PRAZNIK",
                "ПРАЗНИК" -> "P"
                else -> null
            }
        val dates =
            option
                .findAll(html)
                .map { it.groupValues[1] }
                .filter { it.matches(Regex("""\d{4}-\d\d-\d\d""")) }
                .distinct()
                .sorted()
                .toList()
        require(dates.isNotEmpty()) { "GSP: missing timetable dates" }
        return JSONObject().put("dayType", day).put("vaziod", JSONArray(dates))
    }

    fun options(html: String) =
        JSONArray(
            option
                .findAll(html)
                .map {
                    JSONObject()
                        .put("value", plain(it.groupValues[1]))
                        .put("label", plain(it.groupValues[2]))
                }
                .toList()
        )

    private val header = Regex("""(?is)<th>(.*?)</th>""")
    private val cell = Regex("""(?is)<td\s+valign='top'[^>]*>(.*?)</td>""")
    private val departure =
        Regex("""<br/><b>(\d\d)</b>|<span class='([^']*)'>(\d\d)<b>([^<]*)</b></span>""")

    fun tables(html: String): JSONObject {
        val result = JSONObject()
        for (chunk in html.split("table-title").drop(1)) {
            val title =
                plain(chunk.substringAfter('>').substringBefore("</div>"))
                    .substringAfter(':')
                    .trim()
            val directions = JSONArray()
            for ((h, c) in header.findAll(chunk).zip(cell.findAll(chunk))) {
                var hour = ""
                val times = JSONArray()
                for (entry in departure.findAll(c.groupValues[1])) {
                    val (_, hh, kind, mm, mark) = entry.groupValues
                    if (hh.isNotEmpty()) hour = hh
                    else if (hour.isNotEmpty())
                        times.put(
                            JSONObject()
                                .put("t", "$hour:$mm")
                                .put("mark", plain(plain(mark)).ifEmpty { null })
                                .put("low", kind.contains("niskopodni"))
                        )
                }
                directions.put(
                    JSONObject().put("header", plain(h.groupValues[1])).put("departures", times)
                )
            }
            val legend =
                Regex("""(?s)tabelapolascifooter[^>]*>(.*?)</td>""")
                    .find(chunk)
                    ?.groupValues
                    ?.get(1)
                    ?.let(::plain)
            result.put(
                title.substringBefore(' '),
                JSONObject().put("title", title).put("legend", legend).put("directions", directions),
            )
        }
        return result
    }

    fun dayType(time: Long): String {
        val day = calendar(time)
        val year = day.get(Calendar.YEAR)
        fun date(month: Int, d: Int) =
            calendar(time).apply {
                clear()
                set(year, month - 1, d, 12, 0)
            }
        fun Calendar.ordinal() = get(Calendar.DAY_OF_YEAR)
        val groups =
            listOf(
                listOf(date(1, 1), date(1, 2)),
                listOf(date(2, 15), date(2, 16)),
                listOf(date(5, 1), date(5, 2)),
                listOf(date(11, 11)),
            )
        val holidays = groups.flatten().map { it.ordinal() }.toMutableSet()
        holidays.add(date(1, 7).ordinal())
        val d = (19 * (year % 19) + 15) % 30
        val e = (2 * (year % 4) + 4 * (year % 7) - d + 34) % 7
        val easter = date((d + e + 114) / 31, (d + e + 114) % 31 + 1).ordinal() + 13
        holidays.addAll(easter - 2..easter + 1)
        for (group in
            groups.filter { it.any { c -> c.get(Calendar.DAY_OF_WEEK) == Calendar.SUNDAY } }) {
            val next = group.last().clone() as Calendar
            do {
                next.add(Calendar.DATE, 1)
            } while (
                next.ordinal() in holidays ||
                    next.get(Calendar.DAY_OF_WEEK) in listOf(Calendar.SUNDAY, Calendar.SATURDAY)
            )
            holidays.add(next.ordinal())
        }
        return when {
            day.ordinal() in holidays -> "P"
            day.get(Calendar.DAY_OF_WEEK) == Calendar.SATURDAY -> "S"
            day.get(Calendar.DAY_OF_WEEK) == Calendar.SUNDAY -> "N"
            else -> "R"
        }
    }
}
