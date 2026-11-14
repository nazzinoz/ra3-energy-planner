// Bộ duyệt theo phương pháp sinh, có cắt nhánh, trên lưới GRID_WIDTH x GRID_HEIGHT.
//
// Duyệt lần lượt từng ô của vùng trong (bỏ hàng, cột ngoài cùng để chừa chỗ cho center) theo thứ tự
// hàng rồi cột. Ở mỗi ô chọn: đặt một piece (refiner hoặc amp, loại nào còn thì thử) hoặc để ô đó không
// có piece. Ô không có piece là chỗ có thể đặt process center; loại center được giải ở lá bằng một bài
// CSP nhỏ. Mỗi lá là một cách đặt toàn bộ piece.
//
// Bỏ qua:
// - bố cục dời (tịnh tiến) được thành nhau: chỉ giữ bố cục có piece ở hàng trong đầu tiên và cột trong
//   đầu tiên;
// - bố cục biến được thành nhau qua 8 phép xoay, lật: chỉ đánh giá bố cục có mã nhỏ nhất (kiểm ở lá);
// - nhánh chắc chắn không vượt bố cục tốt nhất: mức trần trừ phần năng lượng đã chắc chắn mất (refiner
//   mà vùng xung quanh đã quyết xong nhưng không được amp mạnh nhất phủ) không lớn hơn bố cục tốt nhất;
// - nhánh có refiner không còn đủ ô kề trống để đặt các loại center nó cần.
//
// Hạng k của lá hiện tại và tổng số lá N tính trên không gian sinh chưa cắt: N là số cách đặt các
// piece vào vùng trong. Nhánh bị cắt hay lá bị bỏ qua đều được cộng vào k, nên k/N là phần cây đã xong.
// k và N quá lớn nên giữ dưới dạng log10.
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

// Phép xoay, lật thứ t trong 8 phép, áp lên toạ độ (x, y).
private fun transformX(t: Int, x: Int, y: Int): Int = when (t) {
    0, 2 -> x; 1, 3 -> -x; 4, 6 -> y; else -> -y
}
private fun transformY(t: Int, x: Int, y: Int): Int = when (t) {
    0, 1 -> y; 2, 3 -> -y; 4, 5 -> x; else -> -x
}

private class PieceType(
    val id: String, val kind: Kind, val level: Int, val value: Double, val needMask: Int, val radius: Int, var count: Int,
)

// upperBound: cận trên toàn cục đã biết (ví dụ cận chia kho theo vùng); mặc định là mức trần.
// parallelism: số luồng muốn giữ bận; 1 thì duyệt tuần tự ngay trên luồng gọi run().
// tickEvery: mỗi nhánh gọi onTick sau mỗi chừng ấy nút nó duyệt.
class Search(
    pieces: List<Piece>,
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

    private val innerW = W - 2
    private val innerH = H - 2
    private val m = innerW * innerH
    private val innerCells = IntArray(m) { (it / innerW + 1) * W + (it % innerW + 1) }

    // Refiner ở ô f có cả vùng bán kính maxRadius đã quyết xong khi bộ duyệt tới ô f + maxRadius * W + 1.
    private val fixList: Array<IntArray> = run {
        val lists = Array(m) { ArrayList<Int>() }
        if (maxRadius > 0) {
            var prev = -1
            for (pos in 0 until m) {
                val cell = innerCells[pos]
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
        IntArray(pieceCount), 0, 0.0, 0, 0,
    )

    // Mọi nhánh launch thẳng vào scope gốc: một nhánh ném lỗi là scope gốc bị huỷ, các nhánh khác thấy
    // ở lần tick kế tiếp, và runBlocking ném lại đúng lỗi đó cho nơi gọi run().
    private fun spawn(walker: Walker, pos: Int) {
        pendingTasks.incrementAndGet()
        walker.scope!!.launch {
            try { walker.search(pos) } finally { walker.flush(); pendingTasks.decrementAndGet() }
        }
    }

    // Mã của bố cục piece sau phép biến đổi t và dời về (1, 1); null nếu không vừa vùng trong.
    private fun encode(xs: IntArray, ys: IntArray, ks: IntArray, t: Int): IntArray? {
        var minX = Int.MAX_VALUE
        var minY = Int.MAX_VALUE
        for (i in xs.indices) {
            minX = min(minX, transformX(t, xs[i], ys[i]))
            minY = min(minY, transformY(t, xs[i], ys[i]))
        }
        val codes = IntArray(xs.size)
        for (i in xs.indices) {
            val nx = transformX(t, xs[i], ys[i]) - minX + 1
            val ny = transformY(t, xs[i], ys[i]) - minY + 1
            if (nx > innerW || ny > innerH) return null
            codes[i] = (ny * W + nx) * 32 + ks[i]
        }
        codes.sort()
        return codes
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
        var firstRowPieces: Int,
        var firstColPieces: Int,
    ) {
        // Số nút và phần cây đã xong mà nhánh chưa cộng vào tổng chung.
        private var pendingNodes = 0L
        private var pendingDoneLog = Double.NEGATIVE_INFINITY

        fun copy() = Walker(
            scope, role.copyOf(), counts.copyOf(), remaining, sumLogFactCounts, amps.copyOf(), ampCount, lossFixed,
            firstRowPieces, firstColPieces,
        )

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
            val k = role[cell].toInt()
            if (k < 0 || !isRefiner[k]) return true
            var room = 0
            if (role[cell - 1] < 0) room++
            if (role[cell + 1] < 0) room++
            if (role[cell - W] < 0) room++
            if (role[cell + W] < 0) room++
            return needCount[k] <= room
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
                for (nb in intArrayOf(c - 1, c + 1, c - W, c + W)) {
                    if (role[nb] >= 0) continue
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

        private fun isCanonical(placed: List<Int>): Boolean {
            val xs = IntArray(placed.size) { placed[it] % W }
            val ys = IntArray(placed.size) { placed[it] / W }
            val ks = IntArray(placed.size) { role[placed[it]].toInt() }
            val current = encode(xs, ys, ks, 0)!!
            for (t in 1 until 8) {
                val other = encode(xs, ys, ks, t) ?: continue
                for (i in current.indices) {
                    if (other[i] != current[i]) {
                        if (other[i] < current[i]) return false
                        break
                    }
                }
            }
            return true
        }

        private fun evaluateLeaf() {
            if (firstColPieces == 0) return
            val placed = innerCells.filter { role[it] >= 0 }
            val refinerCells = placed.filter { isRefiner[role[it].toInt()] }
            var energy = 0.0
            for (c in refinerCells) energy += typeValue[role[c].toInt()] * factorAt(c)
            if (energy <= best + EPS) return
            val centers = assignCenters(refinerCells) ?: return
            if (!isCanonical(placed)) return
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
                val prunedHere = min(ceiling - lossFixed, upperBound) <= best + EPS ||
                    (pos == innerW && firstRowPieces == 0) ||
                    (firstColPieces == 0 && pos > (innerH - 1) * innerW)
                if (prunedHere) { addDone(subtreeLog(m - pos)); return }
                if (remaining == 0) { evaluateLeaf(); addDone(0.0); return }

                val cell = innerCells[pos]
                val inFirstRow = pos < innerW
                val inFirstCol = pos % innerW == 0
                // Nhánh con đầu tiên luôn duyệt tại chỗ để đường duyệt chính đi đúng thứ tự như khi chạy
                // tuần tự (thứ tự đó tìm ra bố cục tốt sớm); chỉ các nhánh anh em phía sau mới được tách.
                var firstChild = true
                for (k in types.indices) {
                    if (counts[k] == 0) continue
                    sumLogFactCounts += logFact[counts[k] - 1] - logFact[counts[k]]
                    counts[k]--; remaining--
                    role[cell] = k.toByte()
                    if (inFirstRow) firstRowPieces++
                    if (inFirstCol) firstColPieces++
                    if (isAmp[k]) amps[ampCount++] = cell
                    if (roomOk(cell) && roomOk(cell - 1) && roomOk(cell - W)) {
                        if (firstChild) search(pos + 1) else descend(pos + 1)
                        firstChild = false
                    } else {
                        addDone(subtreeLog(m - pos - 1))
                    }
                    if (isAmp[k]) ampCount--
                    if (inFirstRow) firstRowPieces--
                    if (inFirstCol) firstColPieces--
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
