package rs.trecker

import android.os.SystemClock
import android.test.ActivityInstrumentationTestCase2
import android.util.Log
import android.widget.EditText
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@Suppress("DEPRECATION")
class BaselinePerformanceTest : ActivityInstrumentationTestCase2<MainActivity>(MainActivity::class.java) {
    private fun showScreen(target: String) {
        activity.runOnUiThread {
            val method = MainActivity::class.java.getDeclaredMethod("showScreen", String::class.java)
            method.isAccessible = true
            method.invoke(activity, target)
        }
        instrumentation.waitForIdleSync()
    }

    private fun repository(): TreckerRepository {
        val field = MainActivity::class.java.getDeclaredField("repo")
        field.isAccessible = true
        return field.get(activity) as TreckerRepository
    }

    private fun tableLatency(repo: TreckerRepository): Long {
        val done = CountDownLatch(1)
        var success = false
        val start = SystemClock.elapsedRealtimeNanos()
        repo.ensureTable("rvg", "R", false) { result ->
            success =
                result is ContentState.Fresh<*> ||
                    result is ContentState.Cached<*> ||
                    result is ContentState.Empty
            if (success) done.countDown()
        }
        assertTrue(done.await(90, TimeUnit.SECONDS))
        assertTrue(success)
        return (SystemClock.elapsedRealtimeNanos() - start) / 1_000_000
    }

    fun testSearchBaseline() {
        showScreen("routes")
        val search = activity.findViewById<android.view.View>(android.R.id.content).findViewWithTag<EditText>("search")
        val values = LongArray(20)
        activity.runOnUiThread {
            for (i in values.indices) {
                val start = SystemClock.elapsedRealtimeNanos()
                search.setText(if (i % 2 == 0) "14" else "1")
                values[i] = (SystemClock.elapsedRealtimeNanos() - start) / 1_000_000
            }
        }
        instrumentation.waitForIdleSync()
        values.sort()
        Log.i("TreckerBaseline", "SEARCH_P95_MS=${values[18]} SEARCH_ALL_MS=${values.joinToString()}")
        assertEquals(20, values.size)
    }

    fun testCachedTimetableBaseline() {
        val repo = repository()
        val warmup = tableLatency(repo)
        val values = LongArray(20) { tableLatency(repo) }
        values.sort()
        Log.i(
            "TreckerBaseline",
            "TIMETABLE_WARMUP_MS=$warmup TIMETABLE_P95_MS=${values[18]} TIMETABLE_ALL_MS=${values.joinToString()}",
        )
        assertEquals(20, values.size)
    }
}
