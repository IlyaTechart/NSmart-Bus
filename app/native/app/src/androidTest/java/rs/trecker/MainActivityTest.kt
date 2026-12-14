package rs.trecker

import android.test.ActivityInstrumentationTestCase2

@Suppress("DEPRECATION")
class MainActivityTest : ActivityInstrumentationTestCase2<MainActivity>(MainActivity::class.java) {
    fun testRequestGuardRejectsOlderGeneration() {
        val guard = RequestGuard()
        val first = guard.next("stop:6712")
        val second = guard.next("stop:6712")
        val other = guard.next("stop:6539")

        assertEquals(first.key, second.key)
        assertTrue(second.generation > first.generation)
        assertFalse(guard.isCurrent(first))
        assertFalse(guard.isCurrent(second))
        assertTrue(guard.isCurrent(other))
        assertTrue(first.submittedAt > 0)
    }

    fun testOperationRegistryCoalescesSubscribers() {
        val registry = OperationRegistry<String, String>()
        val results = mutableListOf<String>()

        assertTrue(registry.subscribe("timetable:rvg:R") { results += "first:$it" })
        assertFalse(registry.subscribe("timetable:rvg:R") { results += "second:$it" })
        assertTrue(registry.subscribe("timetable:rvp:R") { results += "other:$it" })

        val listeners = registry.complete("timetable:rvg:R")
        assertEquals(2, listeners.size)
        listeners.forEach { it("cached") }
        assertEquals(listOf("first:cached", "second:cached"), results)
        assertFalse(registry.isActive("timetable:rvg:R"))
        assertTrue(registry.isActive("timetable:rvp:R"))
    }

    fun testInvalidatedStopCannotOverwriteNewStop() {
        val guard = RequestGuard()
        val oldStop = guard.next("stop:6712")
        val newStop = guard.next("stop:6539")

        assertFalse(guard.isCurrent(oldStop))
        assertTrue(guard.isCurrent(newStop))
        guard.invalidate("stop:6539")
        assertFalse(guard.isCurrent(newStop))
    }

    fun testStopErrorNeverBecomesEmptyContent() {
        val error = StopResult("", 1000L, "nsmart HTTP 500", true, false, AppErrorKind.SOURCE_UNAVAILABLE)
        val state = error.toContentState(0)
        assertTrue(state is ContentState.Unavailable)
        assertEquals(AppErrorKind.SOURCE_UNAVAILABLE, (state as ContentState.Unavailable).error)
    }

    fun testSuccessfulEmptyStopHasObservedTime() {
        val result = StopResult("[]", 1000L, fromNetwork = true)
        val state = result.toContentState(0)
        assertTrue(state is ContentState.Empty)
        assertEquals(1000L, (state as ContentState.Empty).observedAt)
    }

    fun testCachedStopKeepsOriginalDataTime() {
        val result = StopResult("[]", 1000L, cached = true)
        val state = result.toContentState(2)
        assertTrue(state is ContentState.Cached<*>)
        assertEquals(1000L, (state as ContentState.Cached<StopResult>).fetchedAt)
    }

    fun testAccessibilitySemanticsExposeStateAndDecorations() {
        activity.runOnUiThread {
            val button = android.widget.Button(activity)
            Ui.accessibility(button, "Expand status", AccessibilityState.EXPANDED)
            assertEquals("Expand status", button.contentDescription)
            if (android.os.Build.VERSION.SDK_INT >= 30)
                assertEquals("expanded", button.stateDescription)
            Ui.decorative(button)
            assertEquals(
                android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO,
                button.importantForAccessibility,
            )
        }
    }

    fun testMapControlsHaveNamesAndMinimumTargets() {
        val root = activity.findViewById<android.view.View>(android.R.id.content)
        for (tag in listOf("map-reset", "map-zoom-in", "map-zoom-out", "status-toggle")) {
            val view = root.findViewWithTag<android.view.View>(tag)
            assertNotNull(tag, view)
            assertTrue(tag, view.isClickable)
            assertTrue(tag, view.contentDescription.isNotEmpty())
            assertTrue(tag, view.minimumHeight >= Ui.dp(activity, 48f))
        }
    }

    fun testTextAndStatusColorsHaveRequiredContrast() {
        assertTrue(Ui.contrastRatio(Ui.BG, Ui.MUTED) >= 4.5)
        assertTrue(Ui.contrastRatio(android.graphics.Color.WHITE, Ui.GOLD) >= 4.5)
    }

    fun testLocationDenialHasLocalizedNonBlockingError() {
        val currentActivity = activity
        currentActivity.runOnUiThread {
            currentActivity.onRequestPermissionsResult(
                1,
                arrayOf(android.Manifest.permission.ACCESS_FINE_LOCATION),
                intArrayOf(android.content.pm.PackageManager.PERMISSION_DENIED),
            )
            val field = MainActivity::class.java.getDeclaredField("lastLocationError")
            field.isAccessible = true
            assertEquals(AppErrorKind.LOCATION_PERMISSION_DENIED, field.get(currentActivity))
        }
    }

    fun testLocationTimeoutReleasesRequestState() {
        val currentActivity = activity
        currentActivity.runOnUiThread {
            val method = MainActivity::class.java.getDeclaredMethod("finishLocationRequest", AppErrorKind::class.java)
            method.isAccessible = true
            method.invoke(currentActivity, AppErrorKind.LOCATION_UNAVAILABLE)
            val error = MainActivity::class.java.getDeclaredField("lastLocationError")
            error.isAccessible = true
            val active = MainActivity::class.java.getDeclaredField("locationInFlight")
            active.isAccessible = true
            assertEquals(AppErrorKind.LOCATION_UNAVAILABLE, error.get(currentActivity))
            assertFalse(active.getBoolean(currentActivity))
        }
    }

    fun testRouteSearchLatencyP95() {
        val currentActivity = activity
        currentActivity.runOnUiThread {
            val method = MainActivity::class.java.getDeclaredMethod("showScreen", String::class.java)
            method.isAccessible = true
            method.invoke(currentActivity, "routes")
        }
        instrumentation.waitForIdleSync()
        val search =
            currentActivity.findViewById<android.view.View>(android.R.id.content)
                .findViewWithTag<android.widget.EditText>("search")
        val values = LongArray(20)
        currentActivity.runOnUiThread {
            for (i in values.indices) {
                val start = android.os.SystemClock.elapsedRealtimeNanos()
                search.setText(if (i % 2 == 0) "14" else "1")
                values[i] = (android.os.SystemClock.elapsedRealtimeNanos() - start) / 1_000_000
            }
        }
        instrumentation.waitForIdleSync()
        values.sort()
        assertTrue("Search p95 was ${values[18]} ms", values[18] <= 300)
    }

    fun testFrameGuardSkipsOnlyUnchangedFrames() {
        val guard = FrameRenderGuard()
        val signature = MapFrameSignature(emptyList(), emptyList(), null, false, null, emptyList())

        assertTrue(guard.shouldRender(signature))
        assertFalse(guard.shouldRender(signature))
        assertTrue(guard.shouldRender(signature.copy(gpsOnly = true)))
        assertTrue(guard.shouldRender(signature))
        guard.reset()
        assertTrue(guard.shouldRender(signature))
    }
}
