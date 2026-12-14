package rs.trecker

import android.os.Bundle
import android.test.InstrumentationTestCase

@Suppress("DEPRECATION")
class SessionStateTest : InstrumentationTestCase() {
    fun testBundleRoundTripUsesOnlyPrimitiveValuesAndIds() {
        val original =
            SessionState(
                screen = "timetable",
                catalogMode = "stops",
                focus = "14",
                city = false,
                suburban = true,
                gpsOnly = true,
                routeQuery = "14",
                stopQuery = "center",
                routeRv = "rvp",
                routeDan = "S",
                timetableBase = "14",
                currentStopId = "6712",
                selectedBusId = "v1015",
            )
        val bundle = Bundle()
        original.saveToBundle(bundle)
        val restored = SessionState.fromBundle(bundle, "R")

        assertEquals(original, restored)
        assertTrue(bundle.get("currentStopId") is String?)
        assertTrue(bundle.get("selectedBusId") is String?)
        assertFalse(bundle.containsKey("timetableJson"))
        assertFalse(bundle.containsKey("station"))
        assertFalse(bundle.containsKey("bus"))
    }

    fun testInvalidPersistedValuesFallBackWithoutClearingOtherContext() {
        val bundle =
            Bundle().apply {
                putString("screen", "invalid")
                putString("catalogMode", "invalid")
                putString("routeRv", "invalid")
                putString("routeDan", "invalid")
                putString("routeQuery", "14")
                putBoolean("city", false)
                putBoolean("suburban", true)
            }

        val restored = SessionState.fromBundle(bundle, "S")
        assertEquals("map", restored.screen)
        assertEquals("routes", restored.catalogMode)
        assertEquals("rvg", restored.routeRv)
        assertEquals("S", restored.routeDan)
        assertEquals("14", restored.routeQuery)
        assertFalse(restored.city)
        assertTrue(restored.suburban)
    }

    fun testDynamicIdsAreNotPersistedAsLongTermData() {
        val prefs = instrumentation.targetContext.getSharedPreferences("session_test", 0)
        val state = SessionState(currentStopId = "6712", selectedBusId = "v1015", routeQuery = "14")
        state.saveToPreferences(prefs)
        val restored = SessionState.fromPreferences(prefs, "R")

        assertNull(restored.currentStopId)
        assertNull(restored.selectedBusId)
        assertEquals("14", restored.routeQuery)
        prefs.edit().clear().commit()
    }
}
