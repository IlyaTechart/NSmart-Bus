package rs.trecker

import org.json.JSONArray
import org.json.JSONObject

class RequestGate(
    saved: String?,
    private val nextSpacingMs: () -> Long = {
        java.util.concurrent.ThreadLocalRandom.current().nextLong(10_000, 15_001)
    },
) {
    private val state = saved?.let(::JSONObject) ?: JSONObject()
    private val starts = mutableListOf<Long>()
    private var spacingMs = nextSpacingMs()

    init {
        state.optJSONArray("starts")?.let { a ->
            for (i in 0 until a.length()) starts.add(a.getLong(i))
        }
    }

    @Synchronized
    fun waitMs(now: Long): Long {
        starts.removeAll { it <= now - 60000 }
        val spacing = starts.lastOrNull()?.plus(spacingMs) ?: 0
        val window = if (starts.size >= 20) starts.first() + 60000 else 0
        val delay = maxOf(spacing, window, state.optLong("blocked_until")) - now
        if (delay <= 0) {
            starts.add(now)
            spacingMs = nextSpacingMs()
        }
        return delay.coerceAtLeast(0)
    }

    @Synchronized
    fun success() {
        state.put("failures", 0).put("rate_failures", 0).put("blocked_until", 0)
    }

    @Synchronized
    fun failure(now: Long, status: Int, retry: Long?) {
        val failures = state.optInt("failures") + 1
        state.put("failures", failures)
        val delay =
            if (status == 429 || status == 403) {
                val restricted = state.optInt("rate_failures") + 1
                state.put("rate_failures", restricted)
                minOf(1800000L, 300000L shl (restricted - 1).coerceIn(0, 4))
            } else minOf(300000L, 15000L shl (failures - 1).coerceIn(0, 5))
        state.put(
            "blocked_until",
            maxOf(state.optLong("blocked_until"), now + maxOf(delay, (retry ?: 0) * 1000)),
        )
    }

    @Synchronized fun blockedUntil() = state.optLong("blocked_until")

    @Synchronized fun save(): String = state.put("starts", JSONArray(starts)).toString()
}
