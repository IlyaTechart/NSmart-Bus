package rs.trecker

import android.content.Context
import android.os.Handler
import android.os.Looper
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import org.json.JSONArray
import org.json.JSONObject

data class StopResult(
    val raw: String,
    val receivedAt: Long,
    val error: String = "",
    val fromNetwork: Boolean = false,
    val cached: Boolean = false,
    val errorKind: AppErrorKind? = null,
)

class TreckerRepository(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("trecker_native", Context.MODE_PRIVATE)
    private val main = Handler(Looper.getMainLooper())
    private val nsmartExecutor = Executors.newSingleThreadExecutor()
    private val mapExecutor = Executors.newSingleThreadExecutor()
    private val scheduleExecutor = Executors.newFixedThreadPool(2)
    private val closed = AtomicBoolean(false)
    private val cache = mutableMapOf<String, StopResult>()
    private val polledAt = mutableMapOf<String, Long>()
    private lateinit var engine: TransitEngine
    @Volatile private var engineReady = false
    private val gate = RequestGate(prefs.getString("gate", null))
    private var queue = mutableListOf<String>()
    private var cycleStarted = 0L
    private var pollPosted = false
    private var pollInFlight = false
    private var stationsAt = prefs.getLong("stations_at", 0)
    @Volatile private var scheduleIndex: JSONObject? = null
    private var scheduleLoading = false
    private val tableOperations = OperationRegistry<TimetableKey, ContentState<SavedTimetable>>()
    private val timetableKeys = mutableMapOf<String, List<String>>()
    private val arrivalsInFlight = mutableSetOf<String>()

    var stations: Map<String, Station> = emptyMap()
        private set

    var focus: String? = null
        private set

    var city = prefs.getBoolean("city", true)
    var suburban = prefs.getBoolean("suburban", true)
    @Volatile var active = false
    @Volatile
    var scheduleError = ""
        private set

    var lastOkAt = 0L
    var lastError = ""
    @Volatile var lastErrorKind: AppErrorKind? = null
    var viewport: JSONArray = JSONArray()
    var onUpdate: () -> Unit = {}

    init {
        I18n.english = prefs.getString("language", "ru") == "en"
        val savedStations = prefs.getString("stations", null)
        val stationJson = savedStations ?: readAsset("stations.json")
        stations = parseStations(JSONObject(stationJson))
        val routes = prefs.getString("routes", null) ?: readAsset("routes.json")
        prefs.getString("schedule_index", null)?.let { scheduleIndex = JSONObject(it) }
        for (rv in listOf("rvg", "rvp")) for (dan in listOf("R", "S", "N", "P")) reindexTimetable(rv, dan)
        scheduleExecutor.execute {
            engine =
                TransitEngine(
                    JSONObject(stationJson),
                    JSONObject(routes),
                    RoadNetwork(JSONObject(readAsset("roads.json"))),
                    ::currentDayType,
                )
            restoreTimetables()
            engineReady = true
            main.post {
                if (!closed.get()) {
                    if (active) pollNext()
                    onUpdate()
                }
            }
        }
    }

    private fun readAsset(name: String): String =
        app.assets.open(name).bufferedReader().use { it.readText() }

    private fun now(): Long = System.currentTimeMillis()

    private fun saveGate() = prefs.edit().putString("gate", gate.save()).apply()

    private fun notifyUpdate() = main.post { if (!closed.get()) onUpdate() }

    fun setLanguage(english: Boolean) {
        I18n.english = english
        prefs.edit().putString("language", if (english) "en" else "ru").apply()
    }

    fun setCategories(city: Boolean, suburban: Boolean) {
        this.city = city
        this.suburban = suburban
        prefs.edit().putBoolean("city", city).putBoolean("suburban", suburban).apply()
        queue.clear()
        cycleStarted = 0
        notifyUpdate()
    }

    fun setFocus(base: String?) {
        focus = base
        queue.clear()
        cycleStarted = 0
        notifyUpdate()
    }

    fun start() {
        if (closed.get() || active) return
        active = true
        if (stations.isEmpty()) refreshStations()
        else if (now() - stationsAt > 14 * 86_400_000L) main.postDelayed(refreshTask, 12_000)
        pollNext()
        scheduleExecutor.execute { loadScheduleBackground() }
    }

    private val refreshTask = Runnable { if (active && !closed.get()) refreshStations() }

    fun stop() {
        active = false
        main.removeCallbacks(refreshTask)
        main.removeCallbacks(pollTask)
        pollPosted = false
    }

    fun close() {
        if (!closed.compareAndSet(false, true)) return
        stop()
        saveRoutes()
        nsmartExecutor.shutdownNow()
        scheduleExecutor.shutdownNow()
        mapExecutor.shutdownNow()
    }

    private val pollTask =
        object : Runnable {
            override fun run() {
                pollPosted = false
                pollNext()
            }
        }

    private fun schedulePoll(delay: Long) {
        if (!active || pollPosted || closed.get()) return
        pollPosted = true
        main.postDelayed(pollTask, delay)
    }

    private fun pollNext() {
        if (!active || closed.get() || pollInFlight) return
        if (!engineReady) {
            schedulePoll(100)
            return
        }
        if (queue.isEmpty()) {
            if (cycleStarted > 0 && now() - cycleStarted < 40_000) {
                schedulePoll(750)
                return
            }
            queue = engine.plan(focus, city, suburban, viewport, polledAt).toMutableList()
            cycleStarted = now()
            saveRoutes()
            if (queue.isEmpty()) {
                schedulePoll(3_000)
                return
            }
        }
        val uid = queue.removeAt(0)
        polledAt[uid] = now()
        pollInFlight = true
        fetchStop(uid) { result ->
            pollInFlight = false
            if (result.fromNetwork) {
                if (result.error.isEmpty()) {
                    lastOkAt = maxOf(lastOkAt, result.receivedAt)
                    lastError = ""
                    lastErrorKind = null
                } else {
                    lastError = result.error
                    lastErrorKind = result.errorKind
                }
                notifyUpdate()
            }
            schedulePoll(if (result.fromNetwork) 0 else 250)
        }
    }

    fun fetchStop(uid: String, force: Boolean = false, callback: (StopResult) -> Unit) {
        nsmartExecutor.execute {
            if (!engineReady) {
                main.post { if (!closed.get()) callback(StopResult("", now(), "pending")) }
                return@execute
            }
            val cached = cache[uid]
            if (!force && cached != null && now() - cached.receivedAt < 30_000) {
                main.post {
                    if (!closed.get()) callback(cached.copy(cached = true, fromNetwork = false))
                }
                return@execute
            }
            while (active && !closed.get()) {
                val delay = gate.waitMs(now())
                if (delay == 0L) break
                try {
                    Thread.sleep(delay.coerceIn(100, 1_000))
                } catch (_: InterruptedException) {
                    return@execute
                }
            }
            if (!active || closed.get()) {
                main.post {
                    if (!closed.get())
                        callback(
                            StopResult("", now(), "paused", errorKind = AppErrorKind.RATE_LIMITED)
                        )
                }
                return@execute
            }
            saveGate()
            val result =
                try {
                    val body =
                        "station_uid=${Network.encode(uid)}&ibfm=TS001831&direction=2&company_info_id=216&radius="
                    val response =
                        Network.request(
                            "POST",
                            "https://online.nsmart.rs/sr/najava-dolaska/",
                            body,
                            mapOf(
                                "X-Requested-With" to "XMLHttpRequest",
                                "Content-Type" to "application/x-www-form-urlencoded; charset=UTF-8",
                            ),
                            15_000,
                        )
                    if (response.status != 200) {
                        gate.failure(now(), response.status, response.retryAfter)
                        val kind =
                            if (response.status == 403 || response.status == 429)
                                AppErrorKind.RATE_LIMITED
                            else AppErrorKind.SOURCE_UNAVAILABLE
                        StopResult("", now(), "nsmart HTTP ${response.status}", true, false, kind)
                    } else {
                        val received = now()
                        engine.observe(response.text, received)
                        gate.success()
                        StopResult(response.text, received, fromNetwork = true)
                    }
                } catch (error: Exception) {
                    gate.failure(now(), 0, null)
                    StopResult("", now(), error.message ?: error.toString(), true, false, errorKind(error))
                }
            saveGate()
            if (result.error.isEmpty()) {
                cache.remove(uid)
                cache[uid] = result
                if (cache.size > 128) cache.remove(cache.keys.first())
            }
            main.post { if (!closed.get()) callback(result) }
        }
    }

    private fun refreshStations() {
        nsmartExecutor.execute {
            if (!engineReady) {
                main.postDelayed(refreshTask, 100)
                return@execute
            }
            try {
                while (active && !closed.get()) {
                    val delay = gate.waitMs(now())
                    if (delay == 0L) break
                    Thread.sleep(delay.coerceIn(100, 1_000))
                }
                if (!active || closed.get()) return@execute
                saveGate()
                val response =
                    Network.request(
                        "POST",
                        "https://online.nsmart.rs/sr/AnnouncementForStation/getAllStations",
                        "",
                        timeout = 60_000,
                    )
                if (response.status == 200) {
                    val compact = compactCatalog(response.text).toString()
                    engine.setStations(JSONObject(compact))
                    gate.success()
                    val updated = parseStations(JSONObject(compact))
                    val receivedAt = now()
                    prefs
                        .edit()
                        .putString("stations", compact)
                        .putLong("stations_at", receivedAt)
                        .apply()
                    main.post {
                        if (!closed.get()) {
                            stations = updated
                            stationsAt = receivedAt
                            queue.clear()
                            onUpdate()
                        }
                    }
                } else {
                    gate.failure(now(), response.status, response.retryAfter)
                    lastError = "nsmart HTTP ${response.status}"
                    lastErrorKind =
                        if (response.status == 403 || response.status == 429)
                            AppErrorKind.RATE_LIMITED
                        else AppErrorKind.SOURCE_UNAVAILABLE
                }
                saveGate()
            } catch (error: Exception) {
                gate.failure(now(), 0, null)
                saveGate()
                lastError = error.message.orEmpty()
                lastErrorKind = errorKind(error)
                notifyUpdate()
            }
        }
    }

    fun backoffMs() = (gate.blockedUntil() - now()).coerceAtLeast(0)

    fun loadFrame(selected: BusItem?, callback: (List<BusItem>, List<RouteData>) -> Unit) {
        val base = focus
        val urban = city
        val sub = suburban
        mapExecutor.execute {
            if (!engineReady) {
                main.post { if (!closed.get()) callback(emptyList(), emptyList()) }
                return@execute
            }
            val items = engine.snapshot(now(), base, urban, sub)
            val routes =
                when {
                    selected == null -> base?.let(engine::routesOf).orEmpty()
                    selected.routeKey.isNotEmpty() -> listOfNotNull(engine.route(selected.routeKey))
                    else ->
                        listOfNotNull(
                            engine.routesOf(selected.base).singleOrNull {
                                it.line == selected.line && it.dir == selected.dir
                            }
                        )
                }
            main.post { if (!closed.get()) callback(items, routes) }
        }
    }

    fun lines(): JSONArray = if (engineReady) engine.lines() else JSONArray()

    fun lineName(base: String): String = if (engineReady) engine.lineName(base) else ""

    fun saveRoutes() {
        if (engineReady) prefs.edit().putString("routes", engine.exportRoutes()).apply()
    }

    fun arrivals(uid: String, callback: (JSONObject) -> Unit) {
        if (engineReady) {
            mapExecutor.execute {
                val local =
                    try {
                        engine.arrivals("""[{"just_coordinates":"1"}]""", uid, now(), now())
                            .put("pending", true)
                            .put("local", true)
                    } catch (_: Exception) {
                        null
                    }
                if (local != null) main.post { if (!closed.get()) callback(local) }
            }
        }
        val shouldStart = synchronized(arrivalsInFlight) { arrivalsInFlight.add(uid) }
        if (!shouldStart) return
        fetchStop(uid) { result ->
            fun finish(payload: JSONObject) {
                synchronized(arrivalsInFlight) { arrivalsInFlight.remove(uid) }
                callback(payload)
            }
            if (result.error == "pending") {
                finish(JSONObject().put("pending", true).put("list", JSONArray()))
            } else if (result.error.isNotEmpty()) {
                finish(
                    JSONObject()
                        .put("error", result.error)
                        .put("errorKind", result.errorKind?.name)
                        .put("list", JSONArray())
                        .put("at", now())
                        .put("dataAt", result.receivedAt)
                )
            } else {
                mapExecutor.execute {
                    val arrivals =
                        try {
                            engine.arrivals(result.raw, uid, now(), result.receivedAt)
                        } catch (error: Exception) {
                            JSONObject()
                                .put("error", error.message)
                                .put("errorKind", AppErrorKind.INVALID_DATA.name)
                                .put("list", JSONArray())
                        }
                    synchronized(arrivalsInFlight) { arrivalsInFlight.remove(uid) }
                    main.post { if (!closed.get()) callback(arrivals) }
                }
            }
        }
    }

    private fun belgradeDay(timestamp: Long = now()): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.US)
            .apply { timeZone = TimeZone.getTimeZone("Europe/Belgrade") }
            .format(Date(timestamp))

    @Synchronized
    private fun loadIndexBackground(force: Boolean = false): JSONObject {
        val today = belgradeDay()
        val existing = scheduleIndex
        if (!force && existing != null && existing.optString("day") == today) return existing
        return try {
            val html =
                Network.request(
                    "GET",
                    "https://gspns.rs/red-voznje/gradski?selected_lang=lat",
                    timeout = 25_000,
                )
            require(html.status == 200) { "gspns HTTP ${html.status}" }
            val index = Schedule.index(html.text)
            index.put("day", today).put("at", now())
            scheduleIndex = index
            prefs.edit().putString("schedule_index", index.toString()).apply()
            index
        } catch (error: Exception) {
            if (existing != null) existing else throw error
        }
    }

    fun currentDayType(timestamp: Long = now()): String {
        val index = scheduleIndex
        if (index != null && index.optString("day") == belgradeDay(timestamp)) {
            val dayType = index.optString("dayType")
            if (dayType in setOf("R", "S", "N", "P")) return dayType
        }
        return Schedule.dayType(timestamp)
    }

    private fun vaziod(index: JSONObject): String {
        val dates = index.optJSONArray("vaziod") ?: JSONArray()
        val today = belgradeDay()
        val values = dates.stringList().sorted()
        return values.lastOrNull { it <= today } ?: values.firstOrNull() ?: today
    }

    private fun reindexTimetable(rv: String, dan: String) {
        timetableKeys["$rv|$dan"] =
            prefs.all.keys
                .filter { it.startsWith("tt2|") && it.endsWith("|$rv|$dan") }
                .sortedDescending()
    }

    fun cachedTable(rv: String, dan: String): SavedTimetable? {
        TimetableKey(rv, dan)
        val keys = timetableKeys["$rv|$dan"].orEmpty()
        for (key in keys) {
            try {
                return SavedTimetable.fromJson(JSONObject(prefs.getString(key, null) ?: continue))
            } catch (_: Exception) {}
        }
        return null
    }

    fun ensureTable(
        rv: String,
        dan: String,
        force: Boolean = false,
        callback: (ContentState<SavedTimetable>) -> Unit,
    ) {
        val cached = cachedTable(rv, dan)
        if (cached != null && !force && now() - cached.fetched < 7 * 86_400_000L) {
            if (engineReady) engine.table(cached.toJson())
            callbackOnMain(
                callback,
                ContentState.Cached(cached, cached.fetched, cached.vaziod, false, null),
            )
            return
        }
        if (cached != null) {
            callbackOnMain(
                callback,
                ContentState.Cached(cached, cached.fetched, cached.vaziod, true, null),
            )
        } else callbackOnMain(callback, ContentState.Loading(null, now()))
        val operationKey = TimetableKey(rv, dan)
        if (!tableOperations.subscribe(operationKey, callback)) return
        scheduleExecutor.execute {
            val result =
                try {
                    val table = ensureTableBackground(rv, dan, force)
                    ContentState.Fresh(table, now(), DataOrigin.GSP)
                } catch (error: Exception) {
                    val kind = errorKind(error)
                    val latest = cachedTable(rv, dan)
                    if (latest != null)
                        ContentState.Cached(latest, latest.fetched, latest.vaziod, false, kind)
                    else ContentState.Unavailable(kind, true, backoffMs().takeIf { it > 0 })
                }
            tableOperations.complete(operationKey).forEach { listener ->
                callbackOnMain(listener, result)
            }
        }
    }

    private fun callbackOnMain(
        callback: (ContentState<SavedTimetable>) -> Unit,
        result: ContentState<SavedTimetable>,
    ) = main.post { if (!closed.get()) callback(result) }

    private fun errorKind(error: Exception): AppErrorKind {
        val text = error.message.orEmpty()
        return when {
            text.contains("HTTP 403") || text.contains("HTTP 429") -> AppErrorKind.RATE_LIMITED
            error is org.json.JSONException ||
                text.contains("missing", true) ||
                text.contains("parsable", true) ||
                text.contains("Invalid", true) -> AppErrorKind.INVALID_DATA
            error is java.io.IOException -> AppErrorKind.OFFLINE
            else -> AppErrorKind.SOURCE_UNAVAILABLE
        }
    }

    private fun ensureTableBackground(rv: String, dan: String, force: Boolean): SavedTimetable {
        TimetableKey(rv, dan, force)
        val index = loadIndexBackground()
        val date = vaziod(index)
        val key = "tt2|$date|$rv|$dan"
        Thread.sleep(1_000)
        val optionsUrl =
            "https://gspns.rs/red-voznje/lista-linija?" +
                Network.query(mapOf("rv" to rv, "vaziod" to date, "dan" to dan))
        val optionsResponse = Network.request("GET", optionsUrl, timeout = 25_000)
        require(optionsResponse.status == 200) { "gspns HTTP ${optionsResponse.status}" }
        val options = Schedule.options(optionsResponse.text)
        Thread.sleep(1_000)
        val values = List(options.length()) { options.getJSONObject(it).getString("value") }
        val tableUrl =
            "https://gspns.rs/red-voznje/ispis-polazaka?" +
                Network.query(
                    mapOf("rv" to rv, "vaziod" to date, "dan" to dan, "linija[]" to values)
                )
        val tableResponse = Network.request("GET", tableUrl, timeout = 25_000)
        require(tableResponse.status == 200) { "gspns HTTP ${tableResponse.status}" }
        val lines = Schedule.tables(tableResponse.text)
        require(lines.length() > 0) { "GSP: no parsable timetable lines" }
        val table = SavedTimetable(key, rv, dan, date, now(), options, lines)
        prefs.edit().putString(key, table.toJson().toString()).apply()
        reindexTimetable(rv, dan)
        engine.table(table.toJson())
        return table
    }

    private fun loadScheduleBackground() {
        if (scheduleLoading) return
        scheduleLoading = true
        try {
            loadIndexBackground()
            val calendar = java.util.Calendar.getInstance(TimeZone.getTimeZone("Europe/Belgrade"))
            val days = mutableSetOf(currentDayType(calendar.timeInMillis))
            if (calendar.get(java.util.Calendar.HOUR_OF_DAY) < 5) {
                calendar.add(java.util.Calendar.DATE, -1)
                days += currentDayType(calendar.timeInMillis)
            }
            for (dan in days) for (rv in listOf("rvg", "rvp")) {
                scheduleExecutor.execute {
                    try {
                        ensureTableBackground(rv, dan, false)
                        scheduleError = ""
                    } catch (error: Exception) {
                        scheduleError = error.message.orEmpty()
                    } finally {
                        notifyUpdate()
                    }
                }
            }
        } catch (error: Exception) {
            scheduleError = error.message.orEmpty()
            notifyUpdate()
        } finally {
            scheduleLoading = false
        }
    }

    private fun restoreTimetables() {
        for (rv in listOf("rvg", "rvp")) for (dan in listOf("R", "S", "N", "P")) {
            val keys =
                prefs.all.keys.filter { it.startsWith("tt2|") && it.endsWith("|$rv|$dan") }.sorted()
            val latest = keys.lastOrNull() ?: continue
            prefs.getString(latest, null)?.let {
                try {
                    engine.table(JSONObject(it))
                } catch (_: Exception) {}
            }
        }
    }
}
