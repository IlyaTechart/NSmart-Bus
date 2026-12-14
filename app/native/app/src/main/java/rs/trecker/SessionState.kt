package rs.trecker

import android.content.SharedPreferences
import android.os.Bundle

data class SessionState(
    val screen: String = "map",
    val catalogMode: String = "routes",
    val focus: String? = null,
    val city: Boolean = true,
    val suburban: Boolean = true,
    val gpsOnly: Boolean = false,
    val routeQuery: String = "",
    val stopQuery: String = "",
    val routeRv: String = "rvg",
    val routeDan: String = "R",
    val timetableBase: String? = null,
    val currentStopId: String? = null,
    val selectedBusId: String? = null,
) {
    init {
        require(screen in setOf("map", "routes", "timetable"))
        require(catalogMode in setOf("routes", "stops"))
        require(routeRv in setOf("rvg", "rvp"))
        require(routeDan in setOf("R", "S", "N", "P"))
    }

    fun saveToBundle(out: Bundle) {
        out.putString("screen", screen)
        out.putString("catalogMode", catalogMode)
        out.putString("focus", focus)
        out.putBoolean("city", city)
        out.putBoolean("suburban", suburban)
        out.putBoolean("gpsOnly", gpsOnly)
        out.putString("routeQuery", routeQuery)
        out.putString("stopQuery", stopQuery)
        out.putString("rv", routeRv)
        out.putString("day", routeDan)
        out.putString("timetableBase", timetableBase)
        out.putString("currentStopId", currentStopId)
        out.putString("selectedBusId", selectedBusId)
    }

    fun saveToPreferences(prefs: SharedPreferences) {
        prefs
            .edit()
            .putString("session_screen", screen)
            .putString("session_catalogMode", catalogMode)
            .putString("session_focus", focus)
            .putBoolean("city", city)
            .putBoolean("suburban", suburban)
            .putBoolean("session_gpsOnly", gpsOnly)
            .putString("session_routeQuery", routeQuery)
            .putString("session_stopQuery", stopQuery)
            .putString("session_rv", routeRv)
            .putString("session_day", routeDan)
            .putString("session_timetableBase", timetableBase)
            .apply()
    }

    companion object {
        fun fromBundle(bundle: Bundle, currentDay: String): SessionState =
            SessionState(
                screen = bundle.getString("screen").validScreen("map"),
                catalogMode = bundle.getString("catalogMode").validCatalogMode("routes"),
                focus = bundle.getString("focus"),
                city = bundle.getBoolean("city", true),
                suburban = bundle.getBoolean("suburban", true),
                gpsOnly = bundle.getBoolean("gpsOnly", false),
                routeQuery = bundle.getString("routeQuery").orEmpty(),
                stopQuery = bundle.getString("stopQuery").orEmpty(),
                routeRv = bundle.getString("rv").validRv("rvg"),
                routeDan = bundle.getString("day").validDay(currentDay),
                timetableBase = bundle.getString("timetableBase"),
                currentStopId = bundle.getString("currentStopId"),
                selectedBusId = bundle.getString("selectedBusId"),
            )

        fun fromPreferences(prefs: SharedPreferences, currentDay: String): SessionState =
            SessionState(
                screen = prefs.getString("session_screen", null).validScreen("map"),
                catalogMode = prefs.getString("session_catalogMode", null).validCatalogMode("routes"),
                focus = prefs.getString("session_focus", null),
                city = prefs.getBoolean("city", true),
                suburban = prefs.getBoolean("suburban", true),
                gpsOnly = prefs.getBoolean("session_gpsOnly", false),
                routeQuery = prefs.getString("session_routeQuery", "").orEmpty(),
                stopQuery = prefs.getString("session_stopQuery", "").orEmpty(),
                routeRv = prefs.getString("session_rv", null).validRv("rvg"),
                routeDan = prefs.getString("session_day", null).validDay(currentDay),
                timetableBase = prefs.getString("session_timetableBase", null),
            )

        private fun String?.validScreen(fallback: String): String =
            if (this in setOf("map", "routes", "timetable")) this!! else fallback

        private fun String?.validCatalogMode(fallback: String): String =
            if (this in setOf("routes", "stops")) this!! else fallback

        private fun String?.validRv(fallback: String): String =
            if (this in setOf("rvg", "rvp")) this!! else fallback

        private fun String?.validDay(fallback: String): String =
            if (this in setOf("R", "S", "N", "P")) this!! else fallback
    }
}
