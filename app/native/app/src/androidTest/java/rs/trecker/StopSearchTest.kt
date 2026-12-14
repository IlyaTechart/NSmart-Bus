package rs.trecker

import android.test.InstrumentationTestCase

@Suppress("DEPRECATION")
class StopSearchTest : InstrumentationTestCase() {
    private val stations =
        listOf(
            Station("6712", "Železnička stanica", "6712", 45.25, 19.85, listOf("14", "14S")),
            Station("6539", "Bulevar oslobođenja", "6539", null, null, listOf("1", "3A")),
            Station("6000", "Centar", "6000", 45.24, 19.82, listOf("2")),
        )

    fun testSearchByNameCodeAndLine() {
        val items = StopSearch.prepare(stations)

        assertEquals(listOf("6712"), StopSearch.filter(items, "želez").map { it.station.id })
        assertEquals(listOf("6539"), StopSearch.filter(items, "6539").map { it.station.id })
        assertEquals(listOf("6712"), StopSearch.filter(items, "14s").map { it.station.id })
    }

    fun testEmptyQuerySortsByNameAndKeepsStopsWithoutCoordinates() {
        val result = StopSearch.filter(StopSearch.prepare(stations), "")

        assertEquals(listOf("6539", "6000", "6712"), result.map { it.station.id })
        assertNull(result.first().station.lat)
        assertNull(result.first().station.lng)
    }

    fun testNoMatchReturnsEmptyStateContent() {
        assertTrue(StopSearch.filter(StopSearch.prepare(stations), "missing").isEmpty())
    }
}
