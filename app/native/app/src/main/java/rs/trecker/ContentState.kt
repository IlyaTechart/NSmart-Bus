package rs.trecker

import org.json.JSONArray
import org.json.JSONObject

sealed class ContentState<out T> {
    data class Loading<T>(val previous: T?, val startedAt: Long) : ContentState<T>() {
        init {
            require(startedAt > 0)
        }
    }

    data class Fresh<T>(val data: T, val observedAt: Long, val source: DataOrigin) : ContentState<T>() {
        init {
            require(observedAt > 0)
        }
    }

    data class Empty(val observedAt: Long, val source: DataOrigin) : ContentState<Nothing>() {
        init {
            require(observedAt > 0)
        }
    }

    data class Cached<T>(
        val data: T,
        val fetchedAt: Long,
        val effectiveFrom: String?,
        val isRefreshing: Boolean,
        val refreshError: AppErrorKind?,
    ) : ContentState<T>() {
        init {
            require(fetchedAt > 0)
        }
    }

    data class Unavailable(
        val error: AppErrorKind,
        val retryAllowed: Boolean,
        val retryAfterMs: Long?,
    ) : ContentState<Nothing>() {
        init {
            require(retryAfterMs == null || retryAfterMs >= 0)
        }
    }
}

enum class DataOrigin {
    NSMART,
    GSP,
    BUNDLED,
    PERSISTED_CACHE,
}

data class DataFreshness(
    val observedAt: Long,
    val effectiveFrom: String?,
    val origin: DataOrigin,
    val positionKind: PositionKind?,
) {
    init {
        require(observedAt > 0)
    }
}

enum class PositionKind(val wireValue: String) {
    GPS("gps"),
    EST("est"),
    SCHED("sched"),
}

enum class AppErrorKind {
    OFFLINE,
    RATE_LIMITED,
    SOURCE_UNAVAILABLE,
    INVALID_DATA,
    LOCATION_PERMISSION_DENIED,
    LOCATION_DISABLED,
    LOCATION_UNAVAILABLE,
    MAP_UNAVAILABLE,
}

data class TimetableKey(val rv: String, val dan: String, val force: Boolean = false) {
    init {
        require(rv in setOf("rvg", "rvp"))
        require(dan in setOf("R", "S", "N", "P"))
    }

    val operationKey: String get() = "timetable:$rv:$dan"
}

data class SavedTimetable(
    val key: String,
    val rv: String,
    val dan: String,
    val vaziod: String,
    val fetched: Long,
    val options: JSONArray,
    val lines: JSONObject,
) {
    init {
        TimetableKey(rv, dan)
        require(key.isNotEmpty())
        require(vaziod.isNotEmpty())
        require(fetched > 0)
    }

    fun toJson(): JSONObject =
        JSONObject()
            .put("key", key)
            .put("rv", rv)
            .put("dan", dan)
            .put("vaziod", vaziod)
            .put("fetched", fetched)
            .put("options", options)
            .put("lines", lines)

    companion object {
        fun fromJson(raw: JSONObject): SavedTimetable =
            SavedTimetable(
                raw.getString("key"),
                raw.getString("rv"),
                raw.getString("dan"),
                raw.getString("vaziod"),
                raw.getLong("fetched"),
                raw.getJSONArray("options"),
                raw.getJSONObject("lines"),
            )
    }
}

data class RequestToken(val key: String, val generation: Long, val submittedAt: Long) {
    init {
        require(key.isNotEmpty())
        require(generation > 0)
        require(submittedAt > 0)
    }
}

class RequestGuard {
    private var current: RequestToken? = null
    private var generation = 0L

    @Synchronized
    fun next(key: String): RequestToken {
        val token = RequestToken(key, ++generation, System.currentTimeMillis())
        current = token
        return token
    }

    @Synchronized
    fun isCurrent(token: RequestToken): Boolean = current == token

    @Synchronized
    fun invalidate(key: String) {
        if (current?.key == key) current = null
    }
}

class OperationRegistry<K, T> {
    private val active = mutableMapOf<K, MutableList<(T) -> Unit>>()

    @Synchronized
    fun subscribe(key: K, listener: (T) -> Unit): Boolean {
        val existing = active[key]
        if (existing != null) {
            existing += listener
            return false
        }
        active[key] = mutableListOf(listener)
        return true
    }

    @Synchronized
    fun complete(key: K): List<(T) -> Unit> = active.remove(key).orEmpty()

    @Synchronized
    fun isActive(key: K): Boolean = active.containsKey(key)
}

fun StopResult.toContentState(arrivalCount: Int): ContentState<StopResult> =
    when {
        error.isNotEmpty() ->
            ContentState.Unavailable(errorKind ?: AppErrorKind.SOURCE_UNAVAILABLE, true, null)
        arrivalCount == 0 -> ContentState.Empty(receivedAt, DataOrigin.NSMART)
        cached -> ContentState.Cached(this, receivedAt, null, false, null)
        else -> ContentState.Fresh(this, receivedAt, DataOrigin.NSMART)
    }

data class MarkerFrameSignature(
    val id: String,
    val lat: Double,
    val lng: Double,
    val kind: String,
    val roadAligned: Boolean,
)

data class MapFrameSignature(
    val markers: List<MarkerFrameSignature>,
    val routes: List<String>,
    val selectedId: String?,
    val gpsOnly: Boolean,
    val expanded: String?,
    val viewport: List<Double>,
)

class FrameRenderGuard {
    private var previous: MapFrameSignature? = null

    @Synchronized
    fun shouldRender(signature: MapFrameSignature): Boolean {
        if (previous == signature) return false
        previous = signature
        return true
    }

    @Synchronized
    fun reset() {
        previous = null
    }
}
