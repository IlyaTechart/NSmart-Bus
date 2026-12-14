package rs.trecker

import android.test.InstrumentationTestCase
import org.json.JSONArray
import org.json.JSONObject

@Suppress("DEPRECATION")
class TransitTest : InstrumentationTestCase() {
    private fun fixture(name: String) =
        instrumentation.context.assets.open(name).bufferedReader().use { it.readText() }

    private fun data(name: String) =
        instrumentation.targetContext.assets.open(name).bufferedReader().use {
            JSONObject(it.readText())
        }

    fun testLiveProjectionAndCachedArrival() {
        val engine =
            TransitEngine(
                data("stations.json"),
                data("routes.json"),
                RoadNetwork(data("roads.json")),
                Schedule::dayType,
            )
        val raw = fixture("raw_6712_live_far.json")
        val now = 1800000000000L
        engine.observe(raw, now)
        val live = engine.snapshot(now, "14", true, true).first { it.garage == "1015" }
        assertEquals("gps", live.kind)
        assertTrue(live.routeKey.isNotEmpty())
        engine.observe(raw, now + 60000)
        val estimated = engine.snapshot(now + 60000, "14", true, true).first { it.id == live.id }
        assertEquals("est", estimated.kind)
        assertEquals(60L, estimated.age)
        val arrival =
            engine.arrivals(raw, "6712", now + 60000, now).getJSONArray("list").objects().first {
                it.optText("line") == "14S"
            }
        assertEquals(1149L, arrival.getLong("eta"))
        val route = engine.route(live.routeKey)!!
        val stop = route.stops.first { it.id == "6712" }
        val projected =
            engine.snapshot(now + 1209000 - 1, "14", true, true).first { it.id == live.id }
        assertTrue(Coord(projected.lat, projected.lng).distance(Coord(stop.lat!!, stop.lng!!)) < 80)
        assertTrue(engine.plan("14", false, false, JSONArray(), emptyMap()).isNotEmpty())
        engine.observe(fixture("raw_6539_empty.json"), now)
    }

    fun testPublishedTimetable() {
        val line = Schedule.tables(fixture("ispis_rvg_R_14.html")).getJSONObject("14")
        val directions = line.getJSONArray("directions").objects()
        assertEquals(listOf(55, 57), directions.map { it.getJSONArray("departures").length() })
        val day = Schedule.calendar(0).apply { set(2026, 3, 13, 12, 0) }
        assertEquals("P", Schedule.dayType(day.timeInMillis))
    }

    fun testTimetableTripsAndArrivals() {
        val engine =
            TransitEngine(data("stations.json"), JSONObject(), RoadNetwork(data("roads.json"))) {
                "R"
            }
        val raw = fixture("raw_6712_live_far.json")
        val sample = JSONArray(raw).objects().first { it.optText("garage_no") == "1015" }
        val dir = if (sample.optText("actual_line_number").endsWith("B")) "B" else "A"
        val now =
            Schedule.calendar(0)
                .apply {
                    set(2026, 10, 27, 12, 10, 0)
                    set(java.util.Calendar.MILLISECOND, 0)
                }
                .timeInMillis
        engine.observe(raw, now - 86400000)
        val direction =
            JSONObject()
                .put("header", "Smer $dir: Novi Sad")
                .put("departures", JSONArray().put(JSONObject().put("t", "12:05").put("mark", "S")))
        engine.table(
            JSONObject()
                .put("rv", "rvg")
                .put("dan", "R")
                .put(
                    "lines",
                    JSONObject()
                        .put("14", JSONObject().put("directions", JSONArray().put(direction))),
                )
        )
        val trips = engine.snapshot(now, "14", true, true)
        assertTrue(trips.any { it.kind == "sched" && it.dep == "12:05" })
        val rows =
            engine
                .arrivals(fixture("raw_6539_empty.json"), "6712", now, now)
                .getJSONArray("list")
                .objects()
        assertTrue(rows.any { it.optText("kind") == "sched" && it.getLong("eta") in 0..3600 })
        val immediate =
            engine.arrivals("""[{"just_coordinates":"1"}]""", "6712", now, now)
        assertTrue(immediate.getJSONArray("list").length() > 0)
    }

    fun testPersistentRequestLimit() {
        val gate = RequestGate(null) { 10_000L }
        assertEquals(0L, gate.waitMs(0))
        assertEquals(9_999L, gate.waitMs(1))
        assertEquals(0L, gate.waitMs(10_000))

        val burst = RequestGate(null) { 0L }
        for (i in 0 until 20) assertEquals(0L, burst.waitMs(i.toLong()))
        assertEquals(59_981L, burst.waitMs(19))

        gate.failure(60000, 429, 700)
        assertEquals(700000L, RequestGate(gate.save()) { 10_000L }.waitMs(60000))
    }
}
