// Liệt kê mọi cách đặt tương đối của các amp mà vùng amp liên thông với nhau, mỗi cách đúng một lần (thuật toán
// Redelmeier, gốc là amp nhỏ nhất theo thứ tự (y, x, loại)). Hai amp "chạm nhau" khi có một ô nằm trong hoặc kề
// vùng của cả hai, tức là khoảng cách hai amp không quá r1 + r2 + 2. Hai nhóm amp không chạm nhau thì bài toán
// số center tách thành hai bài riêng, nên khoảng cách cụ thể giữa hai nhóm như vậy không quan trọng.
package ra3

import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.abs

class AmpSpot(val type: Int, val x: Int, val y: Int)

// Khoá chuẩn theo 8 phép xoay, lật và phép tịnh tiến.
fun canonicalKey(spots: List<AmpSpot>): String {
    var best: String? = null
    for (s in 0 until 8) {
        val moved = spots.map { p ->
            var x = p.x
            var y = p.y
            if (s and 1 == 1) x = -x
            if (s and 2 == 2) y = -y
            if (s and 4 == 4) { val t = x; x = y; y = t }
            Triple(p.type, x, y)
        }
        val minX = moved.minOf { it.second }
        val minY = moved.minOf { it.third }
        val key = moved.map { Triple(it.first, it.second - minX, it.third - minY) }
            .sortedWith(compareBy({ it.first }, { it.third }, { it.second }))
            .joinToString(";") { "${it.first},${it.second},${it.third}" }
        if (best == null || key < best) best = key
    }
    return best!!
}

// Đỉnh mã hoá thành số nguyên: loại * SPAN^2 + (x + OFF) * SPAN + (y + OFF).
private const val SPAN = 256
private const val OFF = 128

private fun encode(type: Int, x: Int, y: Int) = (type * SPAN + x + OFF) * SPAN + y + OFF
private fun typeOf(v: Int) = v / (SPAN * SPAN)
private fun xOf(v: Int) = (v / SPAN) % SPAN - OFF
private fun yOf(v: Int) = v % SPAN - OFF

class AmpConfigEnumerator(private val radii: IntArray, private val counts: IntArray) {
    private val total = counts.sum()
    // offsets[a][b]: các độ lệch (dx, dy) để amp loại b chạm amp loại a.
    private val offsets = Array(radii.size) { a ->
        Array(radii.size) { b ->
            val d = radii[a] + radii[b] + 2
            val list = ArrayList<Int>()
            for (dx in -d..d) for (dy in -d..d) if (abs(dx) + abs(dy) in 1..d) { list.add(dx); list.add(dy) }
            list.toIntArray()
        }
    }

    private fun allowed(type: Int, x: Int, y: Int, rootType: Int) =
        y > 0 || (y == 0 && x > 0) || (y == 0 && x == 0 && type > rootType)

    // Đặt thành true (từ visitor) thì mọi luồng dừng liệt kê sớm.
    @Volatile var stopped = false

    // Gọi visitor với mọi tập liên thông có đúng counts[t] amp loại t. Mỗi luồng có visitor riêng; mảng truyền vào
    // visitor dùng lại giữa các lần gọi.
    fun forEach(parallel: Int, makeVisitor: () -> (Array<AmpSpot>) -> Unit) {
        val pool = Executors.newFixedThreadPool(parallel)
        val visitors = ThreadLocal.withInitial(makeVisitor)
        for (rootType in radii.indices) {
            if (counts[rootType] == 0) continue
            val root = encode(rootType, 0, 0)
            if (total == 1) {
                pool.submit { visitors.get()(arrayOf(AmpSpot(rootType, 0, 0))) }
                continue
            }
            val seed = State(rootType)
            seed.seen[root] = true
            val untried0 = IntArray(LIST_CAPACITY)
            val length0 = seed.addNeighbors(root, untried0, 0, null)
            // Mỗi phần tử thứ j của untried0 làm đỉnh thứ hai là một việc độc lập; các phần tử sau nó coi như đã loại.
            for (j in (0 until length0).reversed()) {
                val second = untried0[j]
                pool.submit {
                    val state = State(rootType)
                    state.seen[root] = true
                    for (i in 0 until length0) state.seen[untried0[i]] = true
                    state.chosen[0] = root
                    state.used[rootType]++
                    if (state.used[typeOf(second)] < counts[typeOf(second)] && second % (SPAN * SPAN) != root % (SPAN * SPAN)) {
                        state.chosen[1] = second
                        state.used[typeOf(second)]++
                        val list = state.lists[1]
                        System.arraycopy(untried0, 0, list, 0, j)
                        val length = state.addNeighbors(second, list, j, null)
                        state.recurse(2, length, visitors.get())
                    }
                }
            }
        }
        pool.shutdown()
        pool.awaitTermination(30, TimeUnit.DAYS)
    }

    private inner class State(val rootType: Int) {
        val seen = BooleanArray(radii.size * SPAN * SPAN)
        val chosen = IntArray(total)
        val used = IntArray(radii.size)
        val spots = arrayOfNulls<AmpSpot>(total)
        val lists = Array(total + 1) { IntArray(LIST_CAPACITY) }
        val added = Array(total + 1) { IntArray(LIST_CAPACITY) }

        // Thêm các đỉnh kề v chưa thấy vào into từ vị trí length; ghi lại các đỉnh đã thêm vào log nếu có. Trả về
        // độ dài mới.
        fun addNeighbors(v: Int, into: IntArray, length: Int, log: IntArray?): Int {
            val t = typeOf(v)
            val x = xOf(v)
            val y = yOf(v)
            var n = length
            var logged = 0
            for (b in radii.indices) {
                if (counts[b] == 0) continue
                val o = offsets[t][b]
                var i = 0
                while (i < o.size) {
                    val nx = x + o[i]
                    val ny = y + o[i + 1]
                    i += 2
                    if (!allowed(b, nx, ny, rootType)) continue
                    val w = encode(b, nx, ny)
                    if (!seen[w]) {
                        seen[w] = true
                        into[n++] = w
                        if (log != null) log[logged++] = w
                    }
                }
            }
            lastLogged = logged
            return n
        }

        var lastLogged = 0

        fun recurse(size: Int, length: Int, visit: (Array<AmpSpot>) -> Unit) {
            if (stopped) return
            if (size == total) {
                for (i in 0 until total) spots[i] = AmpSpot(typeOf(chosen[i]), xOf(chosen[i]), yOf(chosen[i]))
                @Suppress("UNCHECKED_CAST")
                visit(spots as Array<AmpSpot>)
                return
            }
            val untried = lists[size - 1]
            var end = length
            while (end > 0) {
                val v = untried[--end]
                val t = typeOf(v)
                if (used[t] >= counts[t]) continue
                val cell = v % (SPAN * SPAN)
                var clash = false
                for (i in 0 until size) if (chosen[i] % (SPAN * SPAN) == cell) { clash = true; break }
                if (clash) continue
                chosen[size] = v
                used[t]++
                val next = lists[size]
                System.arraycopy(untried, 0, next, 0, end)
                val log = added[size]
                val nextLength = addNeighbors(v, next, end, log)
                val logged = lastLogged
                recurse(size + 1, nextLength, visit)
                for (i in 0 until logged) seen[log[i]] = false
                used[t]--
            }
        }
    }
}

private const val LIST_CAPACITY = 8192
