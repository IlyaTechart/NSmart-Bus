package rs.trecker

import java.util.PriorityQueue
import kotlin.math.abs
import kotlin.math.hypot
import org.json.JSONObject

data class Coord(val lat: Double, val lng: Double) {
    fun distance(p: Coord) = hypot((lng - p.lng) * 78380, (lat - p.lat) * 111320)

    fun toward(p: Coord, t: Double) = Coord(lat + (p.lat - lat) * t, lng + (p.lng - lng) * t)
}

class RoadPath(val points: List<Coord>) {
    private val lengths = DoubleArray(points.size)

    init {
        for (i in 1 until points.size) lengths[i] =
            lengths[i - 1] + points[i - 1].distance(points[i])
    }

    val length
        get() = lengths.last()

    fun at(fraction: Double): Coord {
        val d = fraction.coerceIn(0.0, 1.0) * length
        val i = lengths.binarySearch(d)
        if (i >= 0) return points[i]
        val end = (-i - 1).coerceIn(1, points.lastIndex)
        return points[end - 1].toward(
            points[end],
            (d - lengths[end - 1]) / (lengths[end] - lengths[end - 1]),
        )
    }
}

class RoadNetwork(data: JSONObject) {
    private data class Edge(val a: Int, val b: Int, val flags: Int, val cost: Double)

    private data class Snap(val edge: Edge, val t: Double, val point: Coord, val gap: Double)

    private data class Step(
        val node: Int,
        val cost: Double,
        val estimate: Double,
        val start: Coord,
        val parent: Step?,
    )

    private val nodes =
        data.getJSONArray("nodes").let { rows ->
            List(rows.length()) {
                val row = rows.getJSONArray(it)
                Coord(row.getDouble(0), row.getDouble(1))
            }
        }
    private val grid = HashMap<Pair<Int, Int>, MutableList<Edge>>()
    private val links = Array(nodes.size) { mutableListOf<Pair<Int, Double>>() }
    private val cache = LinkedHashMap<Pair<Coord, Coord>, RoadPath?>(768, .75f, true)

    private fun x(p: Coord) = (p.lng * 78380 / 180).toInt()

    private fun y(p: Coord) = (p.lat * 111320 / 180).toInt()

    init {
        val edges = data.getJSONArray("edges")
        for (i in 0 until edges.length()) {
            val row = edges.getJSONArray(i)
            val a = row.getInt(0)
            val b = row.getInt(1)
            val p = nodes[a]
            val q = nodes[b]
            val edge = Edge(a, b, row.getInt(2), p.distance(q) * row.getDouble(3))
            if (edge.flags and 1 != 0) links[a].add(b to edge.cost)
            if (edge.flags and 2 != 0) links[b].add(a to edge.cost)
            for (cx in minOf(x(p), x(q))..maxOf(x(p), x(q))) for (cy in
                minOf(y(p), y(q))..maxOf(y(p), y(q))) grid
                .getOrPut(cx to cy) { mutableListOf() }
                .add(edge)
        }
    }

    private fun snaps(p: Coord): List<Snap> {
        val edges = mutableSetOf<Edge>()
        for (cx in x(p) - 1..x(p) + 1) for (cy in y(p) - 1..y(p) + 1) grid[cx to cy]?.let(
            edges::addAll
        )
        return edges
            .map { e ->
                val a = nodes[e.a]
                val b = nodes[e.b]
                val dx = (b.lng - a.lng) * 78380
                val dy = (b.lat - a.lat) * 111320
                val t =
                    (((p.lng - a.lng) * 78380 * dx + (p.lat - a.lat) * 111320 * dy) /
                            (dx * dx + dy * dy).coerceAtLeast(.000001))
                        .coerceIn(0.0, 1.0)
                val point = a.toward(b, t)
                Snap(e, t, point, p.distance(point))
            }
            .filter { it.gap <= 70 }
            .sortedBy { it.gap }
            .take(5)
    }

    @Synchronized
    fun path(a: Coord, b: Coord): RoadPath? {
        val key = a to b
        if (cache.containsKey(key)) return cache[key]
        val result = find(a, b)
        if (cache.size >= 768) cache.remove(cache.keys.first())
        cache[key] = result
        return result
    }

    private fun find(a: Coord, b: Coord): RoadPath? {
        val goals = snaps(b)
        if (goals.isEmpty()) return null
        val costs = mutableMapOf<Int, Double>()
        val queue = PriorityQueue(compareBy(Step::estimate))
        var best = Double.POSITIVE_INFINITY
        var path: List<Coord>? = null
        fun offer(node: Int, cost: Double, start: Coord, parent: Step?) {
            if (cost >= (costs[node] ?: Double.POSITIVE_INFINITY)) return
            costs[node] = cost
            queue.add(Step(node, cost, cost + nodes[node].distance(b), start, parent))
        }
        for (s in snaps(a)) {
            val e = s.edge
            for (g in goals.filter { it.edge == e }) {
                val t = g.t - s.t
                val cost = abs(t) * e.cost + (g.gap + s.gap) * 4
                if (cost < best && (if (t >= 0) e.flags and 1 else e.flags and 2) != 0) {
                    best = cost
                    path = listOf(s.point, g.point)
                }
            }
            if (e.flags and 1 != 0) offer(e.b, (1 - s.t) * e.cost + s.gap * 4, s.point, null)
            if (e.flags and 2 != 0) offer(e.a, s.t * e.cost + s.gap * 4, s.point, null)
        }
        var visits = 0
        while (queue.isNotEmpty() && visits++ < 18000) {
            val step = queue.remove()
            if (step.estimate >= best) break
            if (step.cost != costs[step.node]) continue
            for (g in goals) {
                val e = g.edge
                val tail =
                    when {
                        step.node == e.a && e.flags and 1 != 0 -> g.t
                        step.node == e.b && e.flags and 2 != 0 -> 1 - g.t
                        else -> continue
                    }
                val cost = step.cost + tail * e.cost + g.gap * 4
                if (cost < best) {
                    best = cost
                    path =
                        listOf(step.start) +
                            generateSequence(step) { it.parent }
                                .map { nodes[it.node] }
                                .toList()
                                .asReversed() +
                            g.point
                }
            }
            for ((next, cost) in links[step.node]) offer(next, step.cost + cost, step.start, step)
        }
        return path?.let(::RoadPath)?.takeIf { it.length <= maxOf(800.0, a.distance(b) * 5) }
    }
}
