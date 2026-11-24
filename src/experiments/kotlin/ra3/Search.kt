// Bộ duyệt theo phương pháp sinh, có cắt nhánh, trên bản đồ căn cứ.
//
// Duyệt lần lượt từng ô đặt được của bản đồ theo thứ tự hàng rồi cột. Ở mỗi ô chọn: đặt một piece
// (refiner hoặc amp, loại nào còn thì thử) hoặc để ô đó không có piece. Ô đặt được mà không có piece là chỗ
// có thể đặt process center; loại center được giải ở lá bằng một bài CSP nhỏ. Mỗi lá là một cách đặt toàn
// bộ piece. Bản đồ không đối xứng qua phép dời, xoay hay lật, nên không bỏ qua bố cục nào theo đối xứng.
//
// Bỏ qua:
// - nhánh chắc chắn không vượt bố cục tốt nhất: mức trần trừ phần năng lượng đã chắc chắn mất (refiner
//   mà vùng xung quanh đã quyết xong nhưng không được amp mạnh nhất phủ) không lớn hơn bố cục tốt nhất;
// - nhánh có refiner không còn đủ ô kề trống để đặt các loại center nó cần.
//
// Hạng k của lá hiện tại và tổng số lá N tính trên không gian sinh chưa cắt: N là số cách đặt các
// piece vào các ô đặt được. Nhánh bị cắt được cộng vào k, nên k/N là phần cây đã xong. k và N quá lớn
// nên giữ dưới dạng log10.
//
// Chạy song song: mỗi nhánh đang duyệt giữ trạng thái riêng trong một Walker. Khi số nhánh đang chờ
// hoặc đang chạy ít hơn mức cần để mọi nhân đều bận, một nút chép trạng thái rồi launch nhánh con
// trong scope gốc thay vì đệ quy tại chỗ. Dispatchers.Default tự chia nhánh cho luồng rảnh. Bố cục
// tốt nhất dùng chung để nhánh này cắt theo kết quả của nhánh khác; onBest và onTick luôn được gọi
// tuần tự dưới cùng một khoá.
package ra3

import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

private const val EPS = 1e-9
// Chỉ tách nhánh con có từ 10^4 lá trở lên (tính trên không gian chưa cắt).
private const val SPLIT_MIN_LOG = 4.0
private const val W = GRID_WIDTH
private const val H = GRID_HEIGHT

fun addLog10(a: Double, b: Double): Double {
    if (a == Double.NEGATIVE_INFINITY) return b
    if (b == Double.NEGATIVE_INFINITY) return a
    val hi = max(a, b)
    val lo = min(a, b)
    return hi + log10(1 + 10.0.pow(lo - hi))
}

class SearchProgress(
    val nodes: Long,
    val doneLog: Double,
    val totalLog: Double,
    val best: Double,
    val ceiling: Double,
    val completed: Boolean = false,
)

private class PieceType(
    val id: String, val kind: Kind, val level: Int, val value: Double, val needMask: Int, val radius: Int, var count: Int,
)

// upperBound: cận trên toàn cục đã biết (ví dụ cận chia kho theo vùng); mặc định là mức trần.
// parallelism: số luồng muốn giữ bận; 1 thì duyệt tuần tự ngay trên luồng gọi run().
// tickEvery: mỗi nhánh gọi onTick sau mỗi chừng ấy nút nó duyệt.
class Search(
    pieces: List<Piece>,
    board: Board,
    bestEnergy: Double = -1.0,
    private val upperBound: Double = Double.POSITIVE_INFINITY,
    private val onBest: (energy: Double, layout: Layout) -> Unit = { _, _ -> },
    private val onTick: (SearchProgress) -> Unit = {},
    private val tickEvery: Int = 4096,
    private val parallelism: Int = Runtime.getRuntime().availableProcessors(),
) {
    // Gom piece giống nhau (cùng công trình, cùng cấp) thành một loại để không sinh hoán vị trùng.
    private val types: List<PieceType> = LinkedHashMap<String, PieceType>().also { map ->
        for (p in pieces) map.getOrPut("${p.id}@${p.level}") { PieceType(p.id, p.kind, p.level, p.value, p.needMask, p.radius, 0) }.count++
    }.values.sortedWith(
        compareBy<PieceType> { if (it.kind == Kind.REFINER) 0 else 1 }.thenByDescending { it.value }.thenByDescending { it.radius },
    )
    private val isRefiner = BooleanArray(types.size) { types[it].kind == Kind.REFINER }
    private val isAmp = BooleanArray(types.size) { types[it].kind == Kind.AMP }
    private val needCount = IntArray(types.size) { popcount(types[it].needMask) }
    private val typeValue = DoubleArray(types.size) { types[it].value }
    private val typeRadius = IntArray(types.size) { types[it].radius }
    private val maxFactor = max(1.0, types.filter { it.kind == Kind.AMP }.maxOfOrNull { it.value } ?: 1.0)
    private val maxRadius = max(0, types.filter { it.kind == Kind.AMP }.maxOfOrNull { it.radius } ?: 0)
    val ceiling = types.filter { it.kind == Kind.REFINER }.sumOf { it.value * it.count * maxFactor }

    private val openCells = (0 until W * H).filter { board.open[it] }.toIntArray()
    private val m = openCells.size
    // 4 ô kề đặt được của mỗi ô, -1 nếu ô kề nằm ngoài lưới hoặc không đặt được.
    private val neighbors: Array<IntArray> = Array(W * H) { cell ->
        val x = cell % W
        val y = cell / W
        intArrayOf(
            if (board.isOpen(x - 1, y)) cell - 1 else -1,
            if (board.isOpen(x + 1, y)) cell + 1 else -1,
            if (board.isOpen(x, y - 1)) cell - W else -1,
            if (board.isOpen(x, y + 1)) cell + W else -1,
        )
    }

    // Refiner ở ô f có cả vùng bán kính maxRadius đã quyết xong khi bộ duyệt tới ô f + maxRadius * W + 1.
    private val fixList: Array<IntArray> = run {
        val lists = Array(m) { ArrayList<Int>() }
        if (maxRadius > 0) {
            var prev = -1
            for (pos in 0 until m) {
                val cell = openCells[pos]
                for (i in prev + 1..cell) {
                    val f = i - maxRadius * W - 1
                    if (f >= 0) lists[pos].add(f)
                }
                prev = cell
            }
        }
        Array(m) { lists[it].toIntArray() }
    }

    private val logFact = DoubleArray(m + 1).also { for (i in 2..m) it[i] = it[i - 1] + log10(i.toDouble()) }

    private val pieceCount = pieces.size
    private val initialSumLogFactCounts = types.sumOf { logFact[it.count] }
    val totalLog: Double =
        if (pieceCount <= m) logFact[m] - initialSumLogFactCounts - logFact[m - pieceCount] else Double.NEGATIVE_INFINITY

    // Trạng thái dùng chung giữa các nhánh. nodes và doneLog chỉ đọc và ghi khi giữ lock.
    private val lock = Any()
    @Volatile private var best = bestEnergy
    private var nodes = 0L
    private var doneLog = Double.NEGATIVE_INFINITY
    private val pendingTasks = AtomicInteger(0)   // số nhánh đã launch mà chưa xong
    private val splitTarget = parallelism * 4

    fun progress(completed: Boolean = false) =
        synchronized(lock) { SearchProgress(nodes, doneLog, totalLog, best, ceiling, completed) }

    fun run(): SearchProgress {
        if (pieceCount <= m) {
            if (parallelism <= 1) {
                val root = rootWalker(null)
                try { root.search(0) } finally { root.flush() }
            } else {
                runBlocking(Dispatchers.Default) { spawn(rootWalker(this), 0) }
            }
        }
        return progress(completed = true)
    }

    private fun rootWalker(scope: CoroutineScope?) = Walker(
        scope, ByteArray(W * H) { -1 }, IntArray(types.size) { types[it].count }, pieceCount, initialSumLogFactCounts,
        IntArray(pieceCount), 0, 0.0,
    )

    // Mọi nhánh launch thẳng vào scope gốc: một nhánh ném lỗi là scope gốc bị huỷ, các nhánh khác thấy
    // ở lần tick kế tiếp, và runBlocking ném lại đúng lỗi đó cho nơi gọi run().
    private fun spawn(walker: Walker, pos: Int) {
        pendingTasks.incrementAndGet()
        walker.scope!!.launch {
            try { walker.search(pos) } finally { walker.flush(); pendingTasks.decrementAndGet() }
        }
    }

    // Trạng thái của một nhánh đang duyệt.
    private inner class Walker(
        val scope: CoroutineScope?,
        val role: ByteArray,   // -1: không có piece; k >= 0: piece loại k
        val counts: IntArray,
        var remaining: Int,
        var sumLogFactCounts: Double,
        val amps: IntArray,   // ô của các amp đã đặt
        var ampCount: Int,
        var lossFixed: Double,
    ) {
        // Số nút và phần cây đã xong mà nhánh chưa cộng vào tổng chung.
        private var pendingNodes = 0L
        private var pendingDoneLog = Double.NEGATIVE_INFINITY

        fun copy() = Walker(scope, role.copyOf(), counts.copyOf(), remaining, sumLogFactCounts, amps.copyOf(), ampCount, lossFixed)

        fun flush() = synchronized(lock) {
            nodes += pendingNodes
            doneLog = addLog10(doneLog, pendingDoneLog)
            pendingNodes = 0
            pendingDoneLog = Double.NEGATIVE_INFINITY
        }

        private fun addDone(log: Double) { pendingDoneLog = addLog10(pendingDoneLog, log) }

        private fun subtreeLog(slots: Int): Double = logFact[slots] - sumLogFactCounts - logFact[slots - remaining]

        private fun factorAt(cell: Int): Double {
            val x = cell % W
            val y = cell / W
            var factor = 1.0
            for (i in 0 until ampCount) {
                val a = amps[i]
                val k = role[a].toInt()
                if (typeValue[k] > factor && abs(a % W - x) + abs(a / W - y) <= typeRadius[k]) factor = typeValue[k]
            }
            return factor
        }

        private fun roomOk(cell: Int): Boolean {
            if (cell < 0) return true
            val k = role[cell].toInt()
            if (k < 0 || !isRefiner[k]) return true
            var room = 0
            for (nb in neighbors[cell]) if (nb >= 0 && role[nb] < 0) room++
            return needCount[k] <= room
        }

        // Đặt piece ở cell làm giảm chỗ trống của chính nó và của các ô kề.
        private fun roomOkAround(cell: Int): Boolean {
            if (!roomOk(cell)) return false
            for (nb in neighbors[cell]) if (!roomOk(nb)) return false
            return true
        }

        // Gán loại cho các ô center sao cho mọi refiner đủ loại cần. Trả về map ô -> loại, hoặc null.
        private fun assignCenters(refinerCells: List<Int>): Map<Int, Int>? {
            val centerType = LinkedHashMap<Int, Int>()
            val order = refinerCells.sortedByDescending { needCount[role[it].toInt()] }
            fun satisfy(i: Int): Boolean {
                if (i == order.size) return true
                val c = order[i]
                val need = types[role[c].toInt()].needMask
                var have = 0
                val free = ArrayList<Int>(4)
                for (nb in neighbors[c]) {
                    if (nb < 0 || role[nb] >= 0) continue
                    val type = centerType[nb]
                    if (type != null) have = have or (1 shl type) else free.add(nb)
                }
                val missing = need and have.inv()
                if (missing == 0) return satisfy(i + 1)
                if (popcount(missing) > free.size) return false
                val t = (0 until 3).first { (missing and (1 shl it)) != 0 }
                for (cell in free) {
                    centerType[cell] = t
                    if (satisfy(i)) return true
                    centerType.remove(cell)
                }
                return false
            }
            return if (satisfy(0)) centerType else null
        }

        private fun evaluateLeaf() {
            val placed = openCells.filter { role[it] >= 0 }
            val refinerCells = placed.filter { isRefiner[role[it].toInt()] }
            var energy = 0.0
            for (c in refinerCells) energy += typeValue[role[c].toInt()] * factorAt(c)
            if (energy <= best + EPS) return
            val centers = assignCenters(refinerCells) ?: return
            synchronized(lock) {
                // Nhánh khác có thể vừa tìm được bố cục tốt hơn trong lúc nhánh này giải center.
                if (energy <= best + EPS) return
                best = energy
                onBest(
                    energy,
                    Layout(
                        placed.map { PlacedPiece(it % W, it / W, types[role[it].toInt()].id, types[role[it].toInt()].level) },
                        centers.map { (c, type) -> PlacedCenter(c % W, c / W, type) },
                    ),
                )
            }
        }

        private fun tick() {
            pendingNodes++
            if (pendingNodes >= tickEvery) {
                if (scope != null && !scope.isActive) throw CancellationException()
                synchronized(lock) {
                    flush()
                    onTick(progress())
                }
            }
        }

        // Đi xuống một nhánh anh em ở ô pos: tách thành nhánh mới nếu còn luồng chưa đủ việc và cây con đủ
        // lớn, không thì đệ quy tại chỗ.
        private fun descend(pos: Int) {
            if (scope != null && pendingTasks.get() < splitTarget && subtreeLog(m - pos) >= SPLIT_MIN_LOG) spawn(copy(), pos)
            else search(pos)
        }

        fun search(pos: Int) {
            tick()
            // Refiner nào có vùng xung quanh đã quyết xong thì chốt hệ số và cộng phần năng lượng mất.
            val lossBefore = lossFixed
            if (pos < m) {
                for (f in fixList[pos]) {
                    val k = role[f].toInt()
                    if (k < 0 || !isRefiner[k]) continue
                    val loss = typeValue[k] * (maxFactor - factorAt(f))
                    if (loss > 0) lossFixed += loss
                }
            }
            try {
                if (min(ceiling - lossFixed, upperBound) <= best + EPS) { addDone(subtreeLog(m - pos)); return }
                if (remaining == 0) { evaluateLeaf(); addDone(0.0); return }

                val cell = openCells[pos]
                // Nhánh con đầu tiên luôn duyệt tại chỗ để đường duyệt chính đi đúng thứ tự như khi chạy
                // tuần tự (thứ tự đó tìm ra bố cục tốt sớm); chỉ các nhánh anh em phía sau mới được tách.
                var firstChild = true
                for (k in types.indices) {
                    if (counts[k] == 0) continue
                    sumLogFactCounts += logFact[counts[k] - 1] - logFact[counts[k]]
                    counts[k]--; remaining--
                    role[cell] = k.toByte()
                    if (isAmp[k]) amps[ampCount++] = cell
                    if (roomOkAround(cell)) {
                        if (firstChild) search(pos + 1) else descend(pos + 1)
                        firstChild = false
                    } else {
                        addDone(subtreeLog(m - pos - 1))
                    }
                    if (isAmp[k]) ampCount--
                    role[cell] = -1
                    counts[k]++; remaining++
                    sumLogFactCounts += logFact[counts[k]] - logFact[counts[k] - 1]
                }
                if (m - pos - 1 >= remaining) {
                    if (firstChild) search(pos + 1) else descend(pos + 1)
                }
            } finally {
                // Phần mất đã chốt ở nút này được trả lại khi rời nút, kể cả khi onBest hay onTick ném lỗi.
                lossFixed = lossBefore
            }
        }
    }
}
