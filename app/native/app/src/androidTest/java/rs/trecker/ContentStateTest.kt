package rs.trecker

import android.test.InstrumentationTestCase
import org.json.JSONArray
import org.json.JSONObject

@Suppress("DEPRECATION")
class ContentStateTest : InstrumentationTestCase() {
    fun testContentStateVariantsAndTransitions() {
        val cached = ContentState.Cached("14", 1000L, "2026-01-01", true, null)
        val loading = ContentState.Loading(cached.data, 2000L)
        val fresh = ContentState.Fresh("14A", 3000L, DataOrigin.GSP)
        val empty = ContentState.Empty(3000L, DataOrigin.NSMART)
        val failed = ContentState.Unavailable(AppErrorKind.OFFLINE, true, 5000L)

        assertEquals("14", loading.previous)
        assertTrue(cached.isRefreshing)
        assertEquals(DataOrigin.GSP, fresh.source)
        assertEquals(3000L, empty.observedAt)
        assertEquals(AppErrorKind.OFFLINE, failed.error)
        assertEquals(5000L, failed.retryAfterMs)
    }

    fun testTimestampsMustBePositive() {
        try {
            ContentState.Empty(0L, DataOrigin.NSMART)
            fail("Zero timestamp must be rejected")
        } catch (_: IllegalArgumentException) {
        }
        try {
            ContentState.Cached("14", -1L, null, false, null)
            fail("Negative timestamp must be rejected")
        } catch (_: IllegalArgumentException) {
        }
    }

    fun testDataFreshnessAndPositionKinds() {
        val freshness = DataFreshness(1000L, "2026-01-01", DataOrigin.NSMART, PositionKind.GPS)
        assertEquals("gps", freshness.positionKind?.wireValue)
        assertEquals("est", PositionKind.EST.wireValue)
        assertEquals("sched", PositionKind.SCHED.wireValue)
        assertEquals(DataOrigin.NSMART, freshness.origin)
    }

    fun testTimetableKeyAndSavedTimetableRoundTrip() {
        val key = TimetableKey("rvg", "R", true)
        assertTrue(key.force)
        try {
            TimetableKey("invalid", "R")
            fail("Invalid timetable category must be rejected")
        } catch (_: IllegalArgumentException) {
        }

        val raw =
            JSONObject()
                .put("key", "tt2|2026-01-01|rvg|R")
                .put("rv", "rvg")
                .put("dan", "R")
                .put("vaziod", "2026-01-01")
                .put("fetched", 1000L)
                .put("options", JSONArray())
                .put("lines", JSONObject())
        val saved = SavedTimetable.fromJson(raw)
        assertEquals("2026-01-01", saved.vaziod)
        assertEquals(raw.toString(), saved.toJson().toString())
    }

    fun testEveryErrorHasStableKind() {
        val expected =
            setOf(
                AppErrorKind.OFFLINE,
                AppErrorKind.RATE_LIMITED,
                AppErrorKind.SOURCE_UNAVAILABLE,
                AppErrorKind.INVALID_DATA,
                AppErrorKind.LOCATION_PERMISSION_DENIED,
                AppErrorKind.LOCATION_DISABLED,
                AppErrorKind.LOCATION_UNAVAILABLE,
                AppErrorKind.MAP_UNAVAILABLE,
            )
        assertEquals(expected, AppErrorKind.entries.toSet())
    }

    fun testCachedTimetableOfAnyAgeIsReturned() {
        val context = instrumentation.targetContext
        val prefs = context.getSharedPreferences("trecker_native", 0)
        prefs.all.keys.filter { it.startsWith("tt2|") && it.endsWith("|rvg|R") }.forEach {
            prefs.edit().remove(it).commit()
        }
        val raw =
            JSONObject()
                .put("key", "tt2|2020-01-01|rvg|R")
                .put("rv", "rvg")
                .put("dan", "R")
                .put("vaziod", "2020-01-01")
                .put("fetched", 1000L)
                .put("options", JSONArray())
                .put("lines", JSONObject())
        prefs.edit().putString("tt2|2020-01-01|rvg|R", raw.toString()).commit()
        val repo = TreckerRepository(context)
        try {
            val cached = repo.cachedTable("rvg", "R")
            assertEquals(1000L, cached?.fetched)
            assertEquals("2020-01-01", cached?.vaziod)
        } finally {
            repo.close()
            prefs.edit().remove("tt2|2020-01-01|rvg|R").commit()
        }
    }

    fun testMalformedNewerCacheFallsBackToLastValidEntry() {
        val context = instrumentation.targetContext
        val prefs = context.getSharedPreferences("trecker_native", 0)
        prefs.all.keys.filter { it.startsWith("tt2|") && it.endsWith("|rvg|R") }.forEach {
            prefs.edit().remove(it).commit()
        }
        val valid =
            JSONObject()
                .put("key", "tt2|2025-01-01|rvg|R")
                .put("rv", "rvg")
                .put("dan", "R")
                .put("vaziod", "2025-01-01")
                .put("fetched", 2000L)
                .put("options", JSONArray())
                .put("lines", JSONObject())
        prefs
            .edit()
            .putString("tt2|2025-01-01|rvg|R", valid.toString())
            .putString("tt2|2026-01-01|rvg|R", "{broken")
            .commit()
        val repo = TreckerRepository(context)
        try {
            assertEquals(2000L, repo.cachedTable("rvg", "R")?.fetched)
        } finally {
            repo.close()
            prefs
                .edit()
                .remove("tt2|2025-01-01|rvg|R")
                .remove("tt2|2026-01-01|rvg|R")
                .commit()
        }
    }

    fun testCachedTimetableLatencyP95() {
        val repo = TreckerRepository(instrumentation.targetContext)
        fun measure(): Long {
            val done = java.util.concurrent.CountDownLatch(1)
            val start = android.os.SystemClock.elapsedRealtimeNanos()
            repo.ensureTable("rvg", "R") { state ->
                if (state is ContentState.Fresh<*> || state is ContentState.Cached<*>) done.countDown()
            }
            assertTrue(done.await(90, java.util.concurrent.TimeUnit.SECONDS))
            return (android.os.SystemClock.elapsedRealtimeNanos() - start) / 1_000_000
        }
        try {
            measure()
            val values = LongArray(20) { measure() }
            values.sort()
            assertTrue("Cached timetable p95 was ${values[18]} ms", values[18] <= 1000)
        } finally {
            repo.close()
        }
    }
}
