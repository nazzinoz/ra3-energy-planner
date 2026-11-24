// Tìm bố cục ít center hơn bằng cách thử nhiều cách đặt amp, mỗi cách giải bằng anneal với amp đứng yên
// (reduceAtAmpsOnce, reduceCentersAtAmps trong CenterReduce.kt). reduceCenters chỉ dời amp từng bước nên hay mắc ở
// một cách đặt amp không đạt số center ít nhất; ở đây cách đặt amp được chọn trước rồi giữ nguyên.
//
// Refiner nằm trong vùng amp ở bố cục hiện có được coi là phải nằm trong vùng. Với từng mức N từ cận dưới tới số
// center hiện có trừ 1:
// 1. Liệt kê mọi cách đặt amp mà các vùng liên thông với nhau (AmpConfigs.kt), giữ những cách qua AmpFilter với giới
//    hạn N và chưa thử ở mức trước. Khi số refiner trong vùng bằng tổng sức chứa các vùng thì lọc thêm bằng
//    FullZoneFilter. Lọc ở giới hạn thấp nhanh hơn hẳn: ngân sách lãng phí lớn làm bước phủ ô xấu của AmpFilter chậm.
// 2. Xếp các cách còn lại theo số ô G0 (trong và ngoài vùng) giảm dần, rồi theo số ô kề một ô G0 giảm dần.
// 3. Thử lần lượt từng cách bằng vài lượt anneal ngắn, xuất phát từ center dày đặc (denseCenters). Cách nào ra không
//    quá số center tốt nhất hiện có thì chạy thêm anneal đầy đủ từ bố cục vừa ra.
// Bố cục tốt nhất xuống tới N thì dừng, vì các mức dưới N đã thử hết. Hết giờ cũng dừng.
//
// Bộ lọc ở đây chỉ dùng để chọn cách đặt nào thử trước; bố cục trả về luôn là bố cục thật đã kiểm tra lại, nhưng
// không phải bằng chứng về số center ít nhất. Cách đặt mà các vùng tách thành nhiều nhóm xa nhau không được thử.
package ra3

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs
import kotlin.math.max

private const val SCREEN_ITERATIONS = 1_000_000
private const val SCREEN_SEEDS = 2
private const val FULL_ITERATIONS = 3_000_000
private const val FULL_RESTARTS = 16
private const val FULL_ROUNDS = 3
private const val RUN_TIME_LIMIT_MS = 60_000L
private const val SWEEP_ENERGY_EPS = 1e-6

// limit: mức N đang xét. candidates bằng -1 khi đang liệt kê cách đặt amp của mức đó.
class CenterSweepProgress(val limit: Int, val candidates: Int, val tried: Int, val centers: Int, val lowerBound: Int)

private class AmpCandidate(val key: String, val spots: Array<AmpSpot>, val room: Int, val covered: Int)

// Đồng hồ hết giờ không tính thời gian tạm dừng. Mọi lời gọi checkpoint của sweepCenters, kể cả trong các lượt anneal,
// đi qua tick. tick có thể được gọi từ nhiều luồng cùng lúc, mỗi luồng đều đứng chờ suốt lần tạm dừng; deadline chỉ
// lùi theo phần hợp của các khoảng chờ. tick trả về số mili giây đã chờ, như checkpoint.
private class SweepClock(timeLimitMs: Long, private val checkpoint: () -> Long) {
    private var deadline = System.currentTimeMillis() + timeLimitMs
    private var lastResume = 0L

    fun tick(): Long {
        val waited = checkpoint()
        if (waited <= 0) return waited
        val end = System.currentTimeMillis()
        synchronized(this) {
            deadline += max(0L, end - max(end - waited, lastResume))
            lastResume = max(lastResume, end)
        }
        return waited
    }

    fun expired() = System.currentTimeMillis() >= synchronized(this) { deadline }
}

// Bố cục ít center nhất tìm được, năng lượng không thấp hơn start; start nếu không tìm được gì tốt hơn.
// timeLimitMs tính cả phần liệt kê lẫn phần thử, không tính thời gian tạm dừng.
fun sweepCenters(
    pieces: List<Piece>,
    board: Board,
    start: Layout,
    lowerBound: Int,
    timeLimitMs: Long,
    checkpoint: () -> Long = { 0L },
    onProgress: (CenterSweepProgress) -> Unit = {},
    onBetter: (Layout) -> Unit = {},
): Layout {
    var best = start
    if (best.centers.size <= lowerBound) return best
    val evaluation = evaluateLayout(best)
    if (evaluation.inactive > 0) return best
    val target = evaluation.energy
    val ampKinds = pieces.filter { it.kind == Kind.AMP }.groupBy { it.id to it.level }.values.map { it[0] to it.size }
    if (ampKinds.isEmpty()) return best
    val kindPieces = ampKinds.map { it.first }
    val radii = IntArray(ampKinds.size) { ampKinds[it].first.radius }
    val counts = IntArray(ampKinds.size) { ampKinds[it].second }

    val placedAmps = best.pieces.filter { BUILDING_BY_ID.getValue(it.id).kind == Kind.AMP }
    val covered = best.pieces.filter { p ->
        val b = BUILDING_BY_ID.getValue(p.id)
        b.kind == Kind.REFINER && placedAmps.any { a -> abs(a.x - p.x) + abs(a.y - p.y) <= BUILDING_BY_ID.getValue(a.id).radius }
    }.map { BUILDING_BY_ID.getValue(it.id).needMask }
    if (covered.isEmpty()) return best
    val demand = covered.sumOf { Integer.bitCount(it) }
    val fullZones = covered.size == pieces.filter { it.kind == Kind.AMP }.sumOf { zoneCapacity(it.radius) }
    val capacity = radii.distinct().associateWith { zoneCapacity(it) }
    val needTwo = covered.count { Integer.bitCount(it) >= 2 }
    val needThree = covered.count { Integer.bitCount(it) == 3 }
    val threads = Runtime.getRuntime().availableProcessors()
    val clock = SweepClock(timeLimitMs, checkpoint)
    val tried = HashSet<String>()

    fun valid(layout: Layout?): Boolean {
        if (layout == null) return false
        val check = evaluateLayout(layout)
        return check.inactive == 0 && check.energy >= target - SWEEP_ENERGY_EPS
    }

    // Các cách đặt qua bộ lọc ở giới hạn limit, chưa thử; null nếu hết giờ giữa chừng.
    fun enumerate(limit: Int): List<AmpCandidate>? {
        val found = ConcurrentHashMap<String, AmpCandidate>()
        val enumerator = AmpConfigEnumerator(radii, counts)
        val failure = AtomicReference<Throwable?>()
        val visits = AtomicLong()
        enumerator.forEach(threads) {
            val filter = AmpFilter(radii, covered.size, limit, demand)
            val full = if (fullZones) FullZoneFilter(radii, capacity, needTwo, needThree, 4 * limit - demand) else null
            val visit: (Array<AmpSpot>) -> Unit = visit@{ spots ->
                if ((visits.incrementAndGet() and 0xFFFFF) == 0L) {
                    try {
                        clock.tick()
                    } catch (error: Throwable) {
                        failure.compareAndSet(null, error)
                        enumerator.stopped = true
                        return@visit
                    }
                    if (clock.expired()) { enumerator.stopped = true; return@visit }
                }
                if (!filter.passes(spots) || (full != null && !full.passes(spots))) return@visit
                val copy = Array(spots.size) { AmpSpot(spots[it].type, spots[it].x, spots[it].y) }
                val key = canonicalKey(copy.toList())
                if (key !in tried) found.putIfAbsent(key, AmpCandidate(key, copy, filter.g0 + filter.g0Out, filter.covered))
            }
            visit
        }
        failure.get()?.let { throw it }
        if (enumerator.stopped) return null
        return found.values.sortedWith(compareBy<AmpCandidate>({ -it.room }, { -it.covered }, { it.key }))
    }

    for (limit in lowerBound until best.centers.size) {
        if (best.centers.size <= limit) break
        onProgress(CenterSweepProgress(limit, -1, 0, best.centers.size, lowerBound))
        val candidates = enumerate(limit) ?: break
        var index = 0
        while (index < candidates.size && best.centers.size > limit) {
            clock.tick()
            if (clock.expired()) return best
            val chunk = candidates.subList(index, minOf(candidates.size, index + max(1, threads / SCREEN_SEEDS)))
            val amps = chunk.map { placeOnBoard(it.spots, kindPieces, radii, board) }
            val screened = Array(chunk.size) { arrayOfNulls<Layout>(SCREEN_SEEDS) }
            runBlocking(Dispatchers.Default) {
                for (i in chunk.indices) {
                    val placed = amps[i] ?: continue
                    for (s in 0 until SCREEN_SEEDS) launch {
                        val context = coroutineContext
                        screened[i][s] = reduceAtAmpsOnce(pieces, board, placed, denseCenters(placed, board), target, SCREEN_ITERATIONS,
                            RUN_TIME_LIMIT_MS, 1_000 * s + 17) {
                            context.ensureActive()
                            clock.tick()
                        }
                    }
                }
            }
            for (i in chunk.indices) {
                tried.add(chunk[i].key)
                val placed = amps[i] ?: continue
                val layout = screened[i].filter(::valid).minByOrNull { it!!.centers.size } ?: continue
                if (layout.centers.size < best.centers.size) {
                    best = layout
                    onBetter(best)
                }
                if (layout.centers.size > best.centers.size || best.centers.size <= limit) continue
                val full = reduceCentersAtAmps(pieces, board, placed, layout.centers, target, restarts = FULL_RESTARTS, rounds = FULL_ROUNDS,
                    iterations = FULL_ITERATIONS, timeLimitMs = RUN_TIME_LIMIT_MS, seed = tried.size, checkpoint = clock::tick)
                if (valid(full) && full!!.centers.size < best.centers.size) {
                    best = full
                    onBetter(best)
                }
            }
            index += chunk.size
            onProgress(CenterSweepProgress(limit, candidates.size, index, best.centers.size, lowerBound))
        }
    }
    return best
}

// Đặt cách đặt amp (toạ độ tương đối) lên bản đồ: thử 8 phép xoay, lật cùng mọi phép tịnh tiến mà amp nằm trên ô đặt
// được; chọn chỗ có nhiều ô đặt được nhất trong vùng và vành ngoài, bằng nhau thì lấy chỗ thử trước. Vùng và vành ngoài
// được vươn ra ngoài lưới, ô ngoài lưới tính như ô không đặt được. Null nếu không chỗ nào hợp.
private fun placeOnBoard(spots: Array<AmpSpot>, kinds: List<Piece>, radii: IntArray, board: Board): List<PlacedPiece>? {
    var best: List<PlacedPiece>? = null
    var bestOpen = -1
    val mark = IntArray(GRID_WIDTH * GRID_HEIGHT)
    var stamp = 0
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
        val maxX = moved.maxOf { it.second }
        val minY = moved.minOf { it.third }
        val maxY = moved.maxOf { it.third }
        for (oy in -minY..GRID_HEIGHT - 1 - maxY) for (ox in -minX..GRID_WIDTH - 1 - maxX) {
            if (moved.any { !board.isOpen(it.second + ox, it.third + oy) }) continue
            stamp++
            var open = 0
            for ((type, ax, ay) in moved) {
                val reach = radii[type] + 1
                for (dy in -reach..reach) for (dx in -reach..reach) {
                    if (abs(dx) + abs(dy) > reach) continue
                    val x = ax + ox + dx
                    val y = ay + oy + dy
                    if (x !in 0 until GRID_WIDTH || y !in 0 until GRID_HEIGHT) continue
                    val cell = y * GRID_WIDTH + x
                    if (mark[cell] == stamp) continue
                    mark[cell] = stamp
                    if (board.open[cell]) open++
                }
            }
            if (open > bestOpen) {
                bestOpen = open
                best = moved.map { PlacedPiece(it.second + ox, it.third + oy, kinds[it.first].id, kinds[it.first].level) }
            }
        }
    }
    return best
}
