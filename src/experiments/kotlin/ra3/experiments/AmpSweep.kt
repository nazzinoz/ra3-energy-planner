// Cận dưới số center ở năng lượng tối ưu cho mọi cách đặt amp: liệt kê mọi cách đặt tương đối (AmpConfigs.kt), loại
// bằng AmpFilter, rồi giải từng cách còn lại bằng fixedAmpsBound với giới hạn maxCenters. Không cách nào khả thi
// thì mọi bố cục đạt năng lượng tối ưu cần hơn maxCenters center.
//
// Các nhóm amp không chạm nhau thì đặt cách xa nhau; khi đó số liệu của AmpFilter là tổng của từng nhóm.
package ra3.experiments

import ra3.AmpConfigEnumerator
import ra3.AmpFilter
import ra3.AmpSpot
import ra3.canonicalKey
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

class AmpConfig(val spots: List<AmpSpot>)

// Mọi cách chia multiset counts thành các nhóm khác rỗng, không phân biệt thứ tự các nhóm.
private fun partitions(counts: IntArray): List<List<IntArray>> {
    val result = ArrayList<List<IntArray>>()
    fun parts(rest: IntArray, minPart: List<Int>?, acc: List<IntArray>) {
        if (rest.all { it == 0 }) { result.add(acc); return }
        // Liệt kê nhóm tiếp theo theo thứ tự từ điển không giảm để không lặp.
        fun build(t: Int, current: IntArray) {
            if (t == rest.size) {
                if (current.all { it == 0 }) return
                val asList = current.toList()
                if (minPart != null && compareLists(asList, minPart) < 0) return
                parts(IntArray(rest.size) { rest[it] - current[it] }, asList, acc + listOf(current.copyOf()))
                return
            }
            for (c in 0..rest[t]) { current[t] = c; build(t + 1, current) }
            current[t] = 0
        }
        build(0, IntArray(rest.size))
    }
    parts(counts, null, emptyList())
    return result
}

private fun compareLists(a: List<Int>, b: List<Int>): Int {
    for (i in a.indices) if (a[i] != b[i]) return a[i].compareTo(b[i])
    return 0
}

class SweepStats(val g0: Int, val covered: Int, val cells: Int, val g0Out: Int)

// Báo khi đã qua PROGRESS_SECONDS giây kể từ lần báo trước; gọi được từ nhiều luồng, mỗi lần chỉ một luồng nhận true.
private const val PROGRESS_SECONDS = 60L

private class Progress {
    val start = System.nanoTime()
    private val last = AtomicLong(start)

    fun due(): Boolean {
        val now = System.nanoTime()
        val before = last.get()
        return now - before >= PROGRESS_SECONDS * 1_000_000_000L && last.compareAndSet(before, now)
    }

    fun seconds() = (System.nanoTime() - start) / 1_000_000_000
}

// extraFactory: bộ lọc thêm (mỗi luồng một cái), chạy sau AmpFilter. coverLimit: như AmpFilter; khi có bộ lọc thêm
// đủ chặt thì -1 để bỏ bước phủ ô xấu tốn thời gian.
fun sweepCandidates(
    radii: IntArray,
    counts: IntArray,
    refiners: Int,
    maxCenters: Int,
    demand: Int,
    log: (String) -> Unit,
    extraFactory: (() -> (Array<AmpSpot>) -> Boolean)? = null,
    coverLimit: Int = 8,
): List<AmpConfig> {
    val extraLocal = ThreadLocal.withInitial { extraFactory?.invoke() ?: { _: Array<AmpSpot> -> true } }
    val budget = 4 * maxCenters - demand
    val needG0 = maxCenters - budget
    val needCovered = refiners - 3 * budget
    val filter = AmpFilter(radii, refiners, maxCenters, demand, coverLimit)
    val survivors = ConcurrentHashMap<String, AmpConfig>()
    val threads = Runtime.getRuntime().availableProcessors()

    // Số liệu của từng nhóm liên thông, theo multiset loại amp của nhóm.
    val componentCache = HashMap<List<Int>, List<Pair<List<AmpSpot>, SweepStats>>>()
    fun components(part: IntArray): List<Pair<List<AmpSpot>, SweepStats>> = componentCache.getOrPut(part.toList()) {
        val list = ConcurrentLinkedQueue<Pair<List<AmpSpot>, SweepStats>>()
        AmpConfigEnumerator(radii, part).forEach(threads) {
            val local = AmpFilter(radii, refiners, maxCenters, demand, coverLimit)
            val visit: (Array<AmpSpot>) -> Unit = { spots ->
                local.passes(spots)
                list.add(spots.map { AmpSpot(it.type, it.x, it.y) } to SweepStats(local.g0, local.covered, local.cells, local.g0Out))
            }
            visit
        }
        list.toList()
    }

    // Trường hợp liên thông chạy trước, khi bộ nhớ chưa giữ danh sách nhóm nào.
    for (partition in partitions(counts).sortedBy { it.size }) {
        val label = partition.joinToString(" + ") { it.joinToString("/") }
        if (partition.size == 1) {
            val total = AtomicLong()
            val start = System.nanoTime()
            val progress = Progress()
            AmpConfigEnumerator(radii, counts).forEach(threads) {
                val local = AmpFilter(radii, refiners, maxCenters, demand, coverLimit)
                val visit: (Array<AmpSpot>) -> Unit = { spots ->
                    val n = total.incrementAndGet()
                    if ((n and 0xFFFFL) == 0L && progress.due()) log("  $n cách đặt, còn ${survivors.size}, ${progress.seconds()}s")
                    if (local.passes(spots) && extraLocal.get()(spots)) {
                        val list = spots.map { AmpSpot(it.type, it.x, it.y) }
                        survivors.putIfAbsent(canonicalKey(list), AmpConfig(list))
                    }
                }
                visit
            }
            log("nhóm $label: ${total.get()} cách đặt, còn ${survivors.size} sau bộ lọc, ${(System.nanoTime() - start) / 1_000_000_000}s")
            continue
        }
        // Nhiều nhóm: ghép số liệu cộng dồn. Giữ ở mỗi nhóm các cách đặt không bị cách khác trội hơn ở cả ba số
        // liệu là chưa đủ để ghép đúng, nên duyệt tích Descartes nhưng cắt sớm theo giá trị lớn nhất còn lại.
        val lists = partition.map { components(it) }
        val maxG0 = lists.map { l -> l.maxOf { it.second.g0 } }
        val maxCov = lists.map { l -> l.maxOf { it.second.covered } }
        val maxCells = lists.map { l -> l.maxOf { it.second.cells } }
        val maxRoom = lists.map { l -> l.maxOf { it.second.cells + it.second.g0Out } }
        val needRoom = refiners + maxCenters - budget
        var combos = 0L
        var leaves = 0L
        val before = survivors.size
        val progress = Progress()
        fun combine(i: Int, s: SweepStats, acc: List<List<AmpSpot>>) {
            if (i == lists.size) {
                if ((++leaves and 0xFFFFL) == 0L && progress.due()) log("  nhóm $label: $leaves tổ hợp đã xét, $combos qua bộ lọc, ${progress.seconds()}s")
                // Đặt các nhóm cách xa nhau theo trục x rồi kiểm tra đủ bộ lọc trên cả bố cục ghép.
                val placed = acc.flatMapIndexed { k, group -> group.map { AmpSpot(it.type, it.x + 100 * k, it.y) } }
                if (filter.accepts(s.g0, s.covered, s.cells, s.g0Out) && filter.passes(placed.toTypedArray()) &&
                    extraLocal.get()(placed.toTypedArray())) {
                    combos++
                    survivors.getOrPut("far:" + acc.joinToString("|") { canonicalKey(it) }) { AmpConfig(placed) }
                }
                return
            }
            val rest = i + 1 until lists.size
            for ((spots, c) in lists[i]) {
                if (s.g0 + c.g0 + rest.sumOf { maxG0[it] } < needG0) continue
                if (s.covered + c.covered + rest.sumOf { maxCov[it] } < needCovered) continue
                if (s.cells + c.cells + rest.sumOf { maxCells[it] } < refiners) continue
                if (s.cells + s.g0Out + c.cells + c.g0Out + rest.sumOf { maxRoom[it] } < needRoom) continue
                combine(i + 1, SweepStats(s.g0 + c.g0, s.covered + c.covered, s.cells + c.cells, s.g0Out + c.g0Out), acc + listOf(spots))
            }
        }
        combine(0, SweepStats(0, 0, 0, 0), emptyList())
        log("nhóm $label: ${lists.joinToString(" x ") { it.size.toString() }} cách đặt, $combos tổ hợp qua bộ lọc, thêm ${survivors.size - before}")
    }
    return survivors.values.toList()
}

fun configSpec(config: AmpConfig, problem: SweepProblem) = config.spots.joinToString(" ") { "${problem.names[it.type]}:${it.x}:${it.y}" }

fun parseConfigSpec(line: String, problem: SweepProblem) = AmpConfig(line.trim().split(" ").map { part ->
    val (id, x, y) = part.split(":")
    AmpSpot(problem.typeOf(id), x.toInt(), y.toInt())
})

// Giải từng cách đặt amp bằng CP-SAT. Mỗi kết quả ghi ngay một dòng "<trạng thái>\t<cách đặt>" vào resultFile;
// cách đặt đã có kết quả INFEASIBLE trong file thì bỏ qua, nên chạy lại được sau khi bị dừng. Trả về số cách khả
// thi, số cách chưa giải xong.
fun sweepSolve(
    problem: SweepProblem,
    allConfigs: List<AmpConfig>,
    maxCenters: Int,
    seconds: Double,
    parallel: Int,
    workersEach: Int,
    resultFile: java.io.File,
    log: (String) -> Unit,
): Pair<Int, Int> {
    val solved = if (resultFile.exists()) resultFile.readLines().filter { it.startsWith("INFEASIBLE\t") }.map { it.substringAfter("\t") }.toSet() else emptySet()
    val configs = allConfigs.filter { configSpec(it, problem) !in solved }
    log("${allConfigs.size - configs.size} cách đặt đã giải xong từ trước, còn ${configs.size}")
    val writer = java.io.FileWriter(resultFile, true)
    val feasible = AtomicInteger()
    val unknown = AtomicInteger()
    val done = AtomicInteger()
    val failures = ConcurrentLinkedQueue<String>()
    val pool = Executors.newFixedThreadPool(parallel)
    val start = System.nanoTime()
    val progress = Progress()
    for (config in configs) pool.submit {
        val amps = config.spots.map { PlacedAmp(it.x, it.y, problem.ampPieces[it.type]) }
        val result = fixedAmpsBound(problem.pieces, amps, seconds, workersEach, maxCenters, zoneCapacity = problem.capacity,
            minGain = problem.minGain, fullTwo = problem.cover.fullTwo, fullThree = problem.cover.fullThree)
        val spec = configSpec(config, problem)
        synchronized(writer) { writer.write("${result.status}\t$spec\n"); writer.flush() }
        when (result.status) {
            "INFEASIBLE" -> {}
            "OPTIMAL", "FEASIBLE" -> { feasible.incrementAndGet(); failures.add("khả thi ${result.objective}: $spec"); log("  khả thi ${result.objective}: $spec") }
            else -> { unknown.incrementAndGet(); failures.add("${result.status}: $spec"); log("  ${result.status}: $spec") }
        }
        val n = done.incrementAndGet()
        if (n % 200 == 0 || progress.due()) log("  $n/${configs.size}, khả thi ${feasible.get()}, chưa xong ${unknown.get()}, ${(System.nanoTime() - start) / 1_000_000_000}s")
    }
    pool.shutdown()
    pool.awaitTermination(30, TimeUnit.DAYS)
    writer.close()
    failures.forEach(log)
    return feasible.get() to unknown.get()
}
