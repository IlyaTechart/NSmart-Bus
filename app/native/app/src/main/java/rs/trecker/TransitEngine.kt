package rs.trecker

import java.util.Calendar
import kotlin.math.abs
import org.json.JSONArray
import org.json.JSONObject

private val special = listOf("3A", "3B", "5N", "6A", "7A", "7B", "11A", "11B", "18A", "18B")

fun lineBase(line: String): String =
    special.firstOrNull { line.startsWith(it) && line.getOrNull(it.length)?.isDigit() != true }
        ?: line.takeWhile(Char::isDigit).ifEmpty { line.trimEnd('.', '*') }

fun compactCatalog(raw: String): JSONObject {
    val out = JSONObject()
    for (entry in JSONArray(raw).objects()) {
        val id = entry.optText("id")
        if (id.isBlank()) continue
        val coords = entry.optJSONObject("coordinates")
        val types = JSONObject()
        entry.optJSONArray("lines_for_station_additional_data")?.objects()?.forEach {
            types.put(it.optText("line_number_for_display"), it.optText("line_type"))
        }
        out.put(
            id,
            JSONObject()
                .put("n", entry.optText("name"))
                .put("c", entry.optText("station_id"))
                .put("la", coords?.optNullableDouble("latitude"))
                .put("lo", coords?.optNullableDouble("longitude"))
                .put("l", entry.optJSONArray("lines_for_station"))
                .put("t", types),
        )
    }
    require(out.length() >= 100) { "Incomplete station catalogue" }
    return out
}

class TransitEngine(
    catalog: JSONObject,
    private val routes: JSONObject,
    private val roads: RoadNetwork,
    private val dayType: (Long) -> String,
) {
    private data class Stop(val id: String, val p: Coord, val tt: Long, val left: Long)

    private data class Route(
        val key: String,
        val base: String,
        val line: String,
        val dir: String,
        val dest: String,
        val title: String,
        val stops: List<Stop>,
    )

    private data class Mark(val p: Coord, val time: Double, val stop: String)

    private data class Vehicle(
        val bus: BusItem,
        val timeline: List<Mark>,
        val observed: Long,
        var seen: Long,
        val signature: String,
        val gps: Boolean,
    )

    private data class Trip(val route: Route, val start: Long, val time: String) {
        val id
            get() = "t${route.base}|${route.dir}|$start"
    }

    private val learned = mutableMapOf<String, Route>()
    private val geometry = mutableMapOf<String, RouteData>()
    private val vehicles = mutableMapOf<String, Vehicle>()
    private val tables = mutableMapOf<String, JSONObject>()
    private var tripsAt = Long.MIN_VALUE
    private var trips = emptyList<Trip>()
    private var matched = emptySet<String>()
    private var stations = emptyMap<String, Station>()
    private var lines = JSONArray()
    private var cityLines = emptySet<String>()

    init {
        setStations(catalog)
        for (k in routes.keys()) learned[k] = decode(routes.getJSONObject(k))
    }

    @Synchronized
    fun setStations(raw: JSONObject) {
        stations = parseStations(raw)
        val groups = mutableMapOf<String, MutableSet<String>>()
        val variants = mutableMapOf<String, MutableSet<String>>()
        val urban = mutableSetOf<String>()
        for ((id, station) in stations) for (line in station.lines) {
            val base = lineBase(line)
            groups.getOrPut(base) { mutableSetOf() }.add(id)
            variants.getOrPut(base) { sortedSetOf() }.add(line)
            if (raw.getJSONObject(id).optJSONObject("t")?.optText(line) == "1") urban.add(base)
        }
        cityLines = urban
        lines =
            JSONArray(
                groups.keys
                    .sortedWith(
                        compareBy<String> {
                                it.takeWhile(Char::isDigit).toIntOrNull() ?: Int.MAX_VALUE
                            }
                            .thenBy { it }
                    )
                    .map {
                        JSONObject()
                            .put("base", it)
                            .put("city", it in urban)
                            .put("variants", JSONArray(variants[it]))
                            .put("stops", groups[it]?.size)
                    }
            )
        geometry.clear()
    }

    private fun decode(r: JSONObject): Route {
        val stops =
            r.getJSONArray("s").objects().mapNotNull {
                val station = stations[it.optText("id")]
                val lat = it.optNullableDouble("la") ?: station?.lat ?: return@mapNotNull null
                val lng = it.optNullableDouble("lo") ?: station?.lng ?: return@mapNotNull null
                Stop(it.optText("id"), Coord(lat, lng), it.optLong("tt"), it.optLong("slr"))
            }
        return Route(
            r.getString("k"),
            r.getString("base"),
            r.getString("line"),
            r.optText("dir"),
            r.optText("dest"),
            r.optText("title"),
            stops,
        )
    }

    @Synchronized fun lines() = lines

    @Synchronized fun exportRoutes() = routes.toString()

    fun route(key: String): RouteData? {
        val (route, catalog) =
            synchronized(this) {
                geometry[key]?.let {
                    return it
                }
                (learned[key] ?: return null) to stations
            }
        val segments =
            route.stops.zipWithNext().map { (a, b) ->
                val path = roads.path(a.p, b.p)
                (path?.points ?: listOf(a.p, b.p)) to (path == null)
            }
        val result =
            RouteData(
                key,
                route.line,
                route.base,
                route.dir,
                route.stops.map { it.p.lat to it.p.lng },
                route.stops.map {
                    catalog[it.id]
                        ?: Station(it.id, it.id, "", it.p.lat, it.p.lng, listOf(route.line))
                },
                segments,
            )
        synchronized(this) {
            if (learned[key] === route && stations === catalog) geometry[key] = result
        }
        return result
    }

    fun routesOf(base: String): List<RouteData> {
        val keys = synchronized(this) { learned.values.filter { it.base == base }.map { it.key } }
        return keys.mapNotNull(::route)
    }

    private val titles = mutableMapOf<String, String>()

    @Synchronized
    fun lineName(base: String) =
        titles[base]
            ?: learned.values
                .firstOrNull { it.base == base }
                ?.let { it.title.ifEmpty { it.dest } }
                .orEmpty()

    private fun wanted(base: String, focus: String?, city: Boolean, sub: Boolean) =
        if (focus != null) base == focus else if (base in cityLines) city else sub

    @Synchronized
    fun plan(
        focus: String?,
        city: Boolean,
        sub: Boolean,
        bounds: JSONArray,
        polled: Map<String, Long>,
    ): List<String> {
        val ids = linkedSetOf<String>()
        for (route in learned.values.sortedByDescending { it.stops.size }) {
            if (!wanted(route.base, focus, city, sub) || route.stops.isEmpty()) continue
            val stops = route.stops
            var i = if (stops.size < 3) stops.lastIndex else stops.lastIndex - 1
            while (true) {
                ids.add(stops[i].id)
                if (i <= 1) break
                val end = i--
                while (i > 1 && stops[end].tt - stops[i - 1].tt <= 10) i--
            }
        }
        // Include lines whose shape has not been observed yet.
        val represented = learned.values.map { it.base }.toSet()
        for ((id, s) in stations) if (
            s.lines.any { lineBase(it) !in represented && wanted(lineBase(it), focus, city, sub) }
        )
            ids.add(id)
        val ordered =
            ids.sortedWith(
                compareBy<String> { polled[it] ?: 0L }
                    .thenByDescending { stations[it]?.lines?.size ?: 0 }
            )
        val visible =
            if (bounds.length() != 4) emptyList()
            else
                ordered
                    .filter {
                        val s = stations[it]
                        s?.lat != null &&
                            s.lng != null &&
                            s.lat in bounds.getDouble(0)..bounds.getDouble(1) &&
                            s.lng in bounds.getDouble(2)..bounds.getDouble(3)
                    }
                    .take(24)
        return (visible + ordered.filterNot { it in visible }).take(32)
    }

    private fun entries(raw: String): List<JSONObject> {
        val rows = JSONArray(raw)
        val first = rows.optJSONObject(0)
        require(first != null && (first.has("station_name") || first.has("gpsx"))) {
            "Invalid NSmart response"
        }
        if (first.optText("just_coordinates") == "1") return emptyList()
        return rows.objects().filter {
            it.has("seconds_left") && it.optText("garage_no").matches(Regex("[0-9]+"))
        }
    }

    @Synchronized
    fun observe(raw: String, now: Long) {
        for (entry in entries(raw)) {
            val garage = entry.optText("garage_no")
            val line = entry.optText("line_number")
            if (line.isEmpty()) continue
            val actual = entry.optText("actual_line_number")
            val dir = if (actual.endsWith("B", true)) "B" else "A"
            val loc = entry.optJSONArray("vehicles")?.optJSONObject(0)
            val gps =
                loc?.optNullableDouble("lat")?.let { la ->
                    loc.optNullableDouble("lng")?.let { Coord(la, it) }
                }
            val next = entry.optInt("next_station", 1) - 1
            val dep =
                entry
                    .optText("entered_departure_time")
                    .takeUnless { it == "00:00:00" }
                    .orEmpty()
                    .take(5)
            val signature = listOf(line, dep, gps, next).joinToString("|")
            val old = vehicles[garage]
            if (old != null && old.observed > now) continue
            if (old?.signature == signature) {
                old.seen = now
                continue
            }
            val rawStops = entry.optJSONArray("all_stations")?.objects().orEmpty()
            var key = ""
            if (rawStops.size >= 2) {
                key =
                    "$line|${rawStops.first().optText("id")}|${rawStops.last().optText("id")}|${rawStops.size}"
                val stops = JSONArray()
                var tt = 0L
                for (s in rawStops) {
                    val c = s.optJSONObject("coordinates")
                    tt = s.optNullableLong("tt_time") ?: tt
                    stops.put(
                        JSONObject()
                            .put("id", s.optText("id"))
                            .put("la", c?.optNullableDouble("latitude"))
                            .put("lo", c?.optNullableDouble("longitude"))
                            .put("tt", tt)
                            .put("slr", s.optLong("second_left_by_route"))
                    )
                }
                val r =
                    JSONObject()
                        .put("k", key)
                        .put("line", line)
                        .put("base", lineBase(line))
                        .put("actual", actual)
                        .put("dir", dir)
                        .put("title", entry.optText("line_title"))
                        .put("dest", entry.optText("to_price"))
                        .put("t", now)
                        .put("s", stops)
                routes.put(key, r)
                val updated = decode(r)
                val previous = learned.put(key, updated)
                if (
                    previous == null ||
                        previous.stops.size != updated.stops.size ||
                        previous.stops.zip(updated.stops).any { (a, b) ->
                            a.p != b.p || a.id != b.id
                        }
                )
                    geometry.remove(key)
            }
            val stops = learned[key]?.stops.orEmpty()
            val k = next.coerceIn(0, maxOf(stops.lastIndex, 0))
            val p = gps ?: stops.getOrNull(maxOf(k - 1, 0))?.p ?: continue
            val marks = mutableListOf(Mark(p, 0.0, ""))
            for (s in stops.drop(k)) if (s.left > 0 && s.left >= marks.last().time)
                marks.add(Mark(s.p, s.left.toDouble(), s.id))
            if (marks.size == 1 && stops.isNotEmpty()) {
                val offset = p.distance(stops[k].p) / 7
                for (s in stops.drop(k)) marks.add(
                    Mark(s.p, offset + (s.tt - stops[k].tt) * 60, s.id)
                )
            }
            val bus =
                BusItem(
                    "v$garage",
                    "gps",
                    lineBase(line),
                    line,
                    dir,
                    entry.optText("to_price"),
                    entry.optText("line_title"),
                    p.lat,
                    p.lng,
                    garage,
                    false,
                    0,
                    "",
                    dep,
                    key,
                )
            vehicles[garage] = Vehicle(bus, marks, now, now, signature, gps != null)
        }
        tripsAt = Long.MIN_VALUE
    }

    @Synchronized
    fun table(t: JSONObject) {
        t.optJSONArray("options")?.objects()?.forEach {
            titles[it.optText("value").trimEnd('.', '*')] = it.optText("label").substringAfter(' ')
        }
        tables[t.getString("rv") + "|" + t.getString("dan")] = t
        tripsAt = Long.MIN_VALUE
    }

    private fun routeFor(candidates: List<Route>, mark: String): Route {
        fun normalize(value: String) = value.uppercase().filter { it in 'A'..'Z' || it in '0'..'9' }
        val groups = candidates.groupBy { normalize(it.line.removePrefix(it.base)) }
        val token = normalize(mark)
        val variants =
            listOf(token, token.removePrefix("NR"), token.removePrefix("N"))
                .filter(String::isNotEmpty)
                .distinct()
        var suffix = variants.firstOrNull { it in groups }
        if (suffix == null)
            for (v in variants) {
                suffix =
                    groups.keys.singleOrNull {
                        it.isNotEmpty() && (it.startsWith(v) || v.startsWith(it))
                    }
                if (suffix != null) break
            }
        return (groups[suffix.orEmpty()] ?: candidates).maxBy { it.stops.size }
    }

    private fun refreshTrips(now: Long) {
        if (tripsAt != Long.MIN_VALUE && now - tripsAt in 0..15000) return
        tripsAt = now
        val all = mutableListOf<Trip>()
        val day = Schedule.calendar(now)
        val byLine = learned.values.filter { it.stops.size >= 2 }.groupBy { it.base to it.dir }
        repeat(2) {
            val timestamps = mutableMapOf<Pair<String, Int>, Long>()
            val dan = dayType(day.timeInMillis)
            for (rv in listOf("rvg", "rvp")) {
                val lines = tables["$rv|$dan"]?.optJSONObject("lines") ?: continue
                for (base in lines.keys()) {
                    val directions = lines.getJSONObject(base).getJSONArray("directions").objects()
                    for ((i, direction) in directions.withIndex()) {
                        val h = direction.optText("header").lowercase()
                        val dir =
                            when {
                                Regex("smer\\s*b|смер\\s*б|polasci iz|поласци из")
                                    .containsMatchIn(h) -> "B"
                                Regex("smer\\s*a|смер\\s*а|polasci za|поласци за")
                                    .containsMatchIn(h) -> "A"
                                i == 0 -> "A"
                                else -> "B"
                            }
                        val routes = byLine[lineBase(base) to dir] ?: continue
                        val deps = direction.getJSONArray("departures").objects()
                        var offset =
                            if (
                                deps.isNotEmpty() &&
                                    deps.all { it.optText("t").take(2).toIntOrNull() in 0..4 }
                            )
                                1
                            else 0
                        var previous = 0
                        val cal = day.clone() as Calendar
                        for (dep in deps) {
                            val time = dep.optText("t")
                            val hh = time.substringBefore(':').toIntOrNull() ?: continue
                            val mm = time.substringAfter(':').toIntOrNull() ?: continue
                            if (hh < previous) offset = 1
                            previous = hh
                            val ts =
                                timestamps.getOrPut(time to offset) {
                                    cal.timeInMillis = day.timeInMillis
                                    cal.add(Calendar.DATE, offset)
                                    cal.set(Calendar.HOUR_OF_DAY, hh)
                                    cal.set(Calendar.MINUTE, mm)
                                    cal.set(Calendar.SECOND, 0)
                                    cal.set(Calendar.MILLISECOND, 0)
                                    cal.timeInMillis
                                }
                            if (ts !in now - 10800000..now + 3600000) continue
                            val route = routeFor(routes, dep.optText("mark"))
                            if (ts + route.stops.last().tt * 60000 >= now - 60000)
                                all.add(Trip(route, ts, time))
                        }
                    }
                }
            }
            day.add(Calendar.DATE, -1)
        }
        trips = all
        val used = mutableSetOf<String>()
        val paired = mutableSetOf<String>()
        for (v in vehicles.values) {
            val exact =
                all.filter {
                        it.start <= now &&
                            it.id !in used &&
                            it.route.base == v.bus.base &&
                            it.route.dir == v.bus.dir
                    }
                    .firstOrNull { it.time == v.bus.dep }
            if (exact != null) {
                used.add(exact.id)
                paired.add(v.bus.id)
            }
        }
        for (v in vehicles.values.filterNot { it.bus.id in paired }) {
            val elapsed = (now - v.observed) / 1000.0
            val mark =
                v.timeline.firstOrNull { it.time >= elapsed && it.stop.isNotEmpty() } ?: continue
            val tt =
                learned[v.bus.routeKey]?.stops?.firstOrNull { it.id == mark.stop }?.tt ?: continue
            val expected = now - ((tt * 60 - mark.time + elapsed) * 1000).toLong()
            all.filter {
                    it.id !in used &&
                        it.start <= now &&
                        it.route.base == v.bus.base &&
                        it.route.dir == v.bus.dir &&
                        abs(expected - it.start) <= 360000
                }
                .minByOrNull { abs(expected - it.start) }
                ?.let { used.add(it.id) }
        }
        matched = used
    }

    private fun position(item: BusItem, marks: List<Mark>, seconds: Double): BusItem {
        val i =
            (1 until marks.size).firstOrNull { marks[it].time >= seconds }
                ?: return item.copy(lat = marks.last().p.lat, lng = marks.last().p.lng)
        val a = marks[i - 1]
        val b = marks[i]
        val f = ((seconds - a.time) / (b.time - a.time).coerceAtLeast(.001)).coerceIn(0.0, 1.0)
        val path = roads.path(a.p, b.p)
        val p = path?.at(f) ?: a.p.toward(b.p, f)
        return item.copy(
            lat = p.lat,
            lng = p.lng,
            roadAligned = path != null,
            next = stations[b.stop]?.name.orEmpty(),
        )
    }

    @Synchronized
    fun snapshot(now: Long, focus: String?, city: Boolean, sub: Boolean): List<BusItem> {
        vehicles.entries.removeAll { (_, v) ->
            now - v.seen > 1200000 ||
                (v.timeline.size > 1 && now - v.observed > v.timeline.last().time * 1000 + 90000)
        }
        refreshTrips(now)
        val items = mutableListOf<BusItem>()
        for (v in vehicles.values) {
            if (!wanted(v.bus.base, focus, city, sub)) continue
            val age = now - v.observed
            items.add(
                position(
                    v.bus.copy(
                        kind = if (v.gps && age <= 40000) "gps" else "est",
                        age = age / 1000,
                    ),
                    v.timeline,
                    age / 1000.0,
                )
            )
        }
        for (trip in trips) {
            val r = trip.route
            if (
                trip.id in matched ||
                    !wanted(r.base, focus, city, sub) ||
                    now !in trip.start..(trip.start + r.stops.last().tt * 60000)
            )
                continue
            val item =
                BusItem(
                    trip.id,
                    "sched",
                    r.base,
                    r.line,
                    r.dir,
                    r.dest,
                    r.title,
                    0.0,
                    0.0,
                    "",
                    false,
                    null,
                    "",
                    trip.time,
                    r.key,
                )
            items.add(
                position(
                    item,
                    r.stops.map { Mark(it.p, it.tt * 60.0, it.id) },
                    (now - trip.start) / 1000.0,
                )
            )
        }
        return items
    }

    @Synchronized
    fun arrivals(raw: String, uid: String, now: Long, at: Long): JSONObject {
        val rows = mutableListOf<JSONObject>()
        val seen = mutableSetOf<String>()
        fun add(bus: BusItem, eta: Long, between: Long? = null) {
            rows.add(
                JSONObject()
                    .put("kind", bus.kind)
                    .put("base", bus.base)
                    .put("line", bus.line)
                    .put("dest", bus.dest)
                    .put("eta", maxOf(eta, 0))
                    .put("between", between)
                    .put("dep", bus.dep)
            )
        }
        for (entry in entries(raw)) {
            val v = vehicles[entry.optText("garage_no")] ?: continue
            if (v.observed > at) continue
            seen.add(v.bus.id)
            add(
                v.bus.copy(kind = if (v.gps && now - v.observed <= 40000) "gps" else "est"),
                entry.optLong("seconds_left") - (now - at) / 1000,
                entry.optNullableLong("stations_between"),
            )
        }
        for (v in vehicles.values.filter { it.bus.id !in seen && now - it.seen <= 1200000 }) {
            val m = v.timeline.firstOrNull { it.stop == uid } ?: continue
            val eta = m.time.toLong() - (now - v.observed) / 1000
            if (eta in -30..3600) add(v.bus.copy(kind = "est"), eta)
        }
        refreshTrips(now)
        for (trip in trips.filter { it.id !in matched }) {
            val r = trip.route
            val stop = r.stops.firstOrNull { it.id == uid } ?: continue
            val eta = (trip.start - now) / 1000 + stop.tt * 60
            if (
                eta !in -60..3600 ||
                    rows.any {
                        it.optText("kind") != "sched" &&
                            it.optText("base") == r.base &&
                            abs(it.optLong("eta") - eta) < 360
                    }
            )
                continue
            rows.add(
                JSONObject()
                    .put("kind", "sched")
                    .put("base", r.base)
                    .put("line", r.line)
                    .put("dest", r.dest)
                    .put("eta", maxOf(0, eta))
                    .put("dep", trip.time)
            )
        }
        return JSONObject()
            .put("at", now)
            .put("dataAt", at)
            .put("list", JSONArray(rows.sortedBy { it.getLong("eta") }))
    }
}
