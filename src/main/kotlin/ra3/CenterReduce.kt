// Giảm số process center của một bố cục bằng simulated annealing trên tập center và vị trí amp, miễn năng lượng
// không thấp hơn bố cục ban đầu. minimizeCenters (Centers.kt) chỉ chọn lại center quanh chỗ đặt refiner sẵn có;
// ở đây cả refiner lẫn amp đều đổi chỗ được.
//
// Refiner không nằm trong trạng thái của anneal. Sau mỗi bước, refiner được xếp lại tối ưu vào các ô trống kề
// center: ô nhận được refiner khi các loại center kề ô đó đủ cho nhu cầu của refiner, và refiner ở ô đó cho năng
// lượng gốc nhân hệ số amp lớn nhất phủ ô. Các ô chỉ khác nhau qua tập loại center kề và hệ số amp, nên chia ô
// thành nhóm theo hai thứ đó; xếp refiner thành bài vận tải từ loại refiner sang nhóm ô, giải chính xác bằng
// luồng chi phí nhỏ nhất trên một đồ thị vài chục đỉnh. Ưu tiên xếp đủ mọi refiner, rồi tới năng lượng lớn nhất.
//
// Điểm của trạng thái là số center, cộng phạt cho refiner không còn chỗ và cho phần năng lượng hụt dưới bố cục
// ban đầu. Chỉ trạng thái xếp được mọi refiner với năng lượng không thấp hơn bố cục ban đầu mới được ghi nhận làm
// kết quả. Kết quả không được coi là ít center nhất; nó chỉ không bao giờ nhiều center hơn minimizeCenters của
// bố cục ban đầu.
package ra3

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

private const val CELLS = GRID_WIDTH * GRID_HEIGHT
private const val NO_CENTER = -1
private const val START_TEMP = 1.5
private const val END_TEMP = 0.05
private const val CYCLES = 4                 // số lần hạ nhiệt từ START_TEMP xuống END_TEMP trong một lượt
private const val AMP_SHIFT_RATE = 0.12
private const val DEFICIT_WEIGHT = 1.0       // phạt cho mỗi đơn vị năng lượng hụt dưới bố cục ban đầu
private const val MISSING_WEIGHT = 50.0      // phạt cho mỗi refiner không còn chỗ
private const val PLACE_BONUS = 10_000.0     // cộng vào giá trị mỗi refiner được xếp, để luồng ưu tiên xếp đủ
private const val ENERGY_EPS = 1e-6
private val AMP_STEPS = listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1, 1 to 1, 1 to -1, -1 to 1, -1 to -1)

private val GRID_NEIGHBORS: Array<IntArray> = Array(CELLS) { cell ->
    val x = cell % GRID_WIDTH
    val y = cell / GRID_WIDTH
    intArrayOf(
        if (x > 0) cell - 1 else -1,
        if (x < GRID_WIDTH - 1) cell + 1 else -1,
        if (y > 0) cell - GRID_WIDTH else -1,
        if (y < GRID_HEIGHT - 1) cell + GRID_WIDTH else -1,
    )
}

private class RefinerType(val id: String, val level: Int, val value: Double, val need: Int, val count: Int)
private class AmpPiece(val id: String, val level: Int, val value: Double, val radius: Int)

// Luồng chi phí nhỏ nhất trên đồ thị nhỏ, đường tăng tìm bằng SPFA. Chi phí là số thực.
private class MinCostFlow(private val n: Int, maxEdges: Int) {
    private val to = IntArray(2 * maxEdges)
    private val cap = IntArray(2 * maxEdges)
    private val cost = DoubleArray(2 * maxEdges)
    private val next = IntArray(2 * maxEdges)
    private val head = IntArray(n) { -1 }
    private var size = 0
    private val dist = DoubleArray(n)
    private val prevEdge = IntArray(n)
    private val inQueue = BooleanArray(n)
    private val queue = IntArray(n + 1)

    var totalCost = 0.0
        private set

    fun clear() {
        size = 0
        head.fill(-1)
    }

    // Thêm cạnh u -> v, trả về chỉ số cạnh để đọc luồng qua nó sau khi chạy.
    fun edge(u: Int, v: Int, capacity: Int, c: Double): Int {
        to[size] = v; cap[size] = capacity; cost[size] = c; next[size] = head[u]; head[u] = size++
        to[size] = u; cap[size] = 0; cost[size] = -c; next[size] = head[v]; head[v] = size++
        return size - 2
    }

    fun flowOn(e: Int) = cap[e xor 1]

    // Đẩy luồng lớn nhất từ s tới t với chi phí nhỏ nhất; trả về lượng luồng, chi phí ghi vào totalCost.
    fun run(s: Int, t: Int): Int {
        var flow = 0
        totalCost = 0.0
        while (true) {
            dist.fill(Double.POSITIVE_INFINITY)
            dist[s] = 0.0
            var qHead = 0
            var qTail = 0
            queue[qTail++] = s
            inQueue[s] = true
            while (qHead != qTail) {
                val u = queue[qHead]
                qHead = if (qHead == n) 0 else qHead + 1
                inQueue[u] = false
                var e = head[u]
                while (e >= 0) {
                    val v = to[e]
                    if (cap[e] > 0 && dist[u] + cost[e] < dist[v] - 1e-9) {
                        dist[v] = dist[u] + cost[e]
                        prevEdge[v] = e
                        if (!inQueue[v]) {
                            inQueue[v] = true
                            queue[qTail] = v
                            qTail = if (qTail == n) 0 else qTail + 1
                        }
                    }
                    e = next[e]
                }
            }
            if (dist[t] == Double.POSITIVE_INFINITY) return flow
            var push = Int.MAX_VALUE
            var v = t
            while (v != s) { val e = prevEdge[v]; push = min(push, cap[e]); v = to[e xor 1] }
            v = t
            while (v != s) {
                val e = prevEdge[v]
                cap[e] -= push
                cap[e xor 1] += push
                v = to[e xor 1]
            }
            flow += push
            totalCost += push * dist[t]
        }
    }
}

private class ReduceState(val types: List<RefinerType>, val amps: List<AmpPiece>, val board: Board) {
    val centerAt = IntArray(CELLS) { NO_CENTER }
    val ampPos = IntArray(amps.size)
    val ampAt = IntArray(CELLS) { -1 }
    var centers = 0
    private val factorLevels = (amps.map { it.value } + 1.0).distinct().sorted().toDoubleArray()
    val totalRefiners = types.sumOf { it.count }

    // Kết quả của lần evaluate gần nhất.
    var placed = 0
    var energy = 0.0

    // Nhóm của mỗi ô: tập loại center kề x số mức hệ số + mức hệ số ở ô đó; -1 nếu ô không trống hoặc không kề
    // center nào. classCount đếm số ô của mỗi nhóm, cập nhật mỗi khi center hay amp đổi chỗ.
    private val classCount = IntArray(8 * factorLevels.size)
    private val cellClass = IntArray(CELLS) { -1 }
    private val factorAt = IntArray(CELLS)
    private val flow = MinCostFlow(2 + types.size + classCount.size, types.size * (classCount.size + 1) + classCount.size)
    private val typeClassEdge = Array(types.size) { IntArray(classCount.size) { -1 } }

    fun setCenter(cell: Int, type: Int) {
        if (centerAt[cell] != NO_CENTER) centers--
        if (type != NO_CENTER) centers++
        centerAt[cell] = type
        refresh(cell)
        for (nb in GRID_NEIGHBORS[cell]) if (nb >= 0) refresh(nb)
    }

    fun setAmp(a: Int, cell: Int) {
        val old = ampPos[a]
        if (ampAt[old] == a) ampAt[old] = -1
        ampPos[a] = cell
        ampAt[cell] = a
        recomputeFactors()
    }

    // Tính lại mức hệ số rồi nhóm của mọi ô; gọi sau khi amp đổi chỗ.
    fun recomputeFactors() {
        for (cell in 0 until CELLS) {
            val x = cell % GRID_WIDTH
            val y = cell / GRID_WIDTH
            var factor = 1.0
            for (a in amps.indices) {
                val ac = ampPos[a]
                if (abs(ac % GRID_WIDTH - x) + abs(ac / GRID_WIDTH - y) <= amps[a].radius && amps[a].value > factor) factor = amps[a].value
            }
            factorAt[cell] = factorLevels.indexOfFirst { abs(it - factor) < 1e-12 }
        }
        for (cell in 0 until CELLS) refresh(cell)
    }

    private fun refresh(cell: Int) {
        var have = 0
        for (nb in GRID_NEIGHBORS[cell]) if (nb >= 0 && centerAt[nb] != NO_CENTER) have = have or (1 shl centerAt[nb])
        val next = if (have != 0 && isFree(cell)) have * factorLevels.size + factorAt[cell] else -1
        val old = cellClass[cell]
        if (old == next) return
        if (old >= 0) classCount[old]--
        if (next >= 0) classCount[next]++
        cellClass[cell] = next
    }

    fun isFree(cell: Int) = board.open[cell] && centerAt[cell] == NO_CENTER && ampAt[cell] < 0

    // Xếp refiner tối ưu vào các ô trống kề center; cập nhật placed và energy.
    fun evaluate() {
        flow.clear()
        val source = 0
        val sink = 1
        val classNode = 2 + types.size
        for ((k, type) in types.withIndex()) {
            flow.edge(source, 2 + k, type.count, 0.0)
            for (j in classCount.indices) {
                typeClassEdge[k][j] = -1
                if (classCount[j] == 0 || (type.need and (j / factorLevels.size).inv()) != 0) continue
                val gain = type.value * factorLevels[j % factorLevels.size]
                typeClassEdge[k][j] = flow.edge(2 + k, classNode + j, type.count, -(gain + PLACE_BONUS))
            }
        }
        for (j in classCount.indices) if (classCount[j] > 0) flow.edge(classNode + j, sink, classCount[j], 0.0)
        placed = flow.run(source, sink)
        energy = -flow.totalCost - PLACE_BONUS * placed
    }

    // Dựng bố cục từ cách xếp của lần evaluate gần nhất.
    fun toLayout(): Layout {
        val perClass = Array(classCount.size) { ArrayList<Int>() }
        for (k in types.indices) for (j in classCount.indices) {
            val e = typeClassEdge[k][j]
            if (e >= 0) repeat(flow.flowOn(e)) { perClass[j].add(k) }
        }
        val pieces = ArrayList<PlacedPiece>()
        for (cell in 0 until CELLS) {
            if (cellClass[cell] < 0) continue
            val list = perClass[cellClass[cell]]
            if (list.isEmpty()) continue
            val type = types[list.removeAt(list.size - 1)]
            pieces.add(PlacedPiece(cell % GRID_WIDTH, cell / GRID_WIDTH, type.id, type.level))
        }
        for ((a, amp) in amps.withIndex()) pieces.add(PlacedPiece(ampPos[a] % GRID_WIDTH, ampPos[a] / GRID_WIDTH, amp.id, amp.level))
        val centerList = (0 until CELLS).filter { centerAt[it] != NO_CENTER }.map { PlacedCenter(it % GRID_WIDTH, it / GRID_WIDTH, centerAt[it]) }
        return Layout(pieces, centerList)
    }
}

private fun pick(n: Int, rng: Mulberry32) = floor(rng.next() * n).toInt()

private fun nearCell(cell: Int, radius: Int, rng: Mulberry32): Int {
    val x = min(GRID_WIDTH - 1, max(0, cell % GRID_WIDTH + pick(2 * radius + 1, rng) - radius))
    val y = min(GRID_HEIGHT - 1, max(0, cell / GRID_WIDTH + pick(2 * radius + 1, rng) - radius))
    return y * GRID_WIDTH + x
}

// Một lượt anneal từ bố cục start, tối đa iterations vòng hoặc timeLimitMs mili giây (không tính thời gian tạm
// dừng). Trả về bố cục ít center nhất có năng lượng không thấp hơn target, hoặc null nếu không có.
// moveAmps = false thì amp đứng yên, chỉ center đổi; refiner trong start chỉ dùng để đếm loại, không dùng vị trí.
private fun reduceRun(
    start: Layout, board: Board, target: Double, iterations: Int, timeLimitMs: Long, rng: Mulberry32, checkpoint: () -> Long,
    moveAmps: Boolean = true,
): Layout? {
    val refinerPieces = start.pieces.filter { BUILDING_BY_ID.getValue(it.id).kind == Kind.REFINER }
    val types = refinerPieces.groupBy { it.id to it.level }.map { (key, list) ->
        val b = BUILDING_BY_ID.getValue(key.first)
        RefinerType(key.first, key.second, b.values[key.second - 1], b.needMask, list.size)
    }
    val ampPieces = start.pieces.filter { BUILDING_BY_ID.getValue(it.id).kind == Kind.AMP }
    val amps = ampPieces.map { val b = BUILDING_BY_ID.getValue(it.id); AmpPiece(it.id, it.level, b.values[it.level - 1], b.radius) }
    val state = ReduceState(types, amps, board)
    ampPieces.forEachIndexed { a, p -> val cell = p.y * GRID_WIDTH + p.x; state.ampPos[a] = cell; state.ampAt[cell] = a }
    state.recomputeFactors()
    for (c in start.centers) state.setCenter(c.y * GRID_WIDTH + c.x, c.type)

    fun score(): Double = state.centers + MISSING_WEIGHT * (state.totalRefiners - state.placed) +
        DEFICIT_WEIGHT * max(0.0, target - state.energy)
    fun feasible() = state.placed == state.totalRefiners && state.energy >= target - ENERGY_EPS

    state.evaluate()
    var current = score()
    var best: Layout? = null
    var bestCenters = Int.MAX_VALUE
    if (feasible()) { best = state.toLayout(); bestCenters = state.centers }

    // Nhật ký để hoàn tác: (ô, loại center cũ) hoặc (-1 - amp, ô cũ của amp).
    val undoCell = ArrayList<Int>()
    val undoValue = ArrayList<Int>()
    fun setCenter(cell: Int, type: Int) { undoCell.add(cell); undoValue.add(state.centerAt[cell]); state.setCenter(cell, type) }
    fun moveAmp(a: Int, cell: Int) { undoCell.add(-1 - a); undoValue.add(state.ampPos[a]); state.setAmp(a, cell) }
    fun undo() {
        for (i in undoCell.indices.reversed()) {
            val c = undoCell[i]
            if (c >= 0) state.setCenter(c, undoValue[i]) else state.setAmp(-1 - c, undoValue[i])
        }
        undoCell.clear(); undoValue.clear()
    }

    // Dời amp a một bước cùng các center trong khối quanh nó (vùng cùng vành ngoài), để các vùng xích lại và dùng
    // chung center ở vành ngoài. Refiner trong vùng tự đi theo vì được xếp lại sau mỗi bước.
    fun shiftAmp(a: Int, vx: Int, vy: Int): Boolean {
        val ax = state.ampPos[a] % GRID_WIDTH
        val ay = state.ampPos[a] / GRID_WIDTH
        if (ax + vx !in 0 until GRID_WIDTH || ay + vy !in 0 until GRID_HEIGHT) return false
        val target = (ay + vy) * GRID_WIDTH + ax + vx
        if (state.ampAt[target] >= 0 || !board.open[target]) return false
        val reach = amps[a].radius + 1
        val moved = ArrayList<Pair<Int, Int>>()
        for (y in ay - reach..ay + reach) for (x in ax - reach..ax + reach) {
            if (x !in 0 until GRID_WIDTH || y !in 0 until GRID_HEIGHT || abs(x - ax) + abs(y - ay) > reach) continue
            val cell = y * GRID_WIDTH + x
            if (state.centerAt[cell] == NO_CENTER) continue
            if (x + vx !in 0 until GRID_WIDTH || y + vy !in 0 until GRID_HEIGHT) return false
            moved.add(cell to state.centerAt[cell])
        }
        for ((cell, _) in moved) setCenter(cell, NO_CENTER)
        if (state.centerAt[target] != NO_CENTER) setCenter(target, NO_CENTER)
        moveAmp(a, target)
        for ((cell, type) in moved) {
            val shifted = cell + vy * GRID_WIDTH + vx
            if (state.ampAt[shifted] < 0 && board.open[shifted]) setCenter(shifted, type)
        }
        return true
    }

    // Nhiệt độ chỉ tính theo số vòng, để kết quả không phụ thuộc tốc độ máy; giới hạn thời gian chỉ để chặn
    // trường hợp máy quá chậm.
    val centerCells = IntArray(CELLS)
    var deadline = System.currentTimeMillis() + timeLimitMs
    for (i in 0 until iterations) {
        if ((i and 255) == 0) {
            deadline += checkpoint()
            if (System.currentTimeMillis() >= deadline) break
        }
        val temp = START_TEMP * (END_TEMP / START_TEMP).pow((i.toDouble() / iterations * CYCLES) % 1.0)
        var count = 0
        for (cell in 0 until CELLS) if (state.centerAt[cell] != NO_CENTER) centerCells[count++] = cell
        if (count == 0) break
        val move = rng.next()
        if (move < AMP_SHIFT_RATE) {
            if (amps.isEmpty() || !moveAmps) continue
            val (vx, vy) = AMP_STEPS[pick(AMP_STEPS.size, rng)]
            if (!shiftAmp(pick(amps.size, rng), vx, vy)) continue
        } else if (move < 0.3) {
            setCenter(centerCells[pick(count, rng)], NO_CENTER)
        } else if (move < 0.5) {
            val cell = nearCell(centerCells[pick(count, rng)], 2, rng)
            if (!state.isFree(cell)) continue
            setCenter(cell, pick(3, rng))
        } else if (move < 0.82) {
            val from = centerCells[pick(count, rng)]
            val to = nearCell(from, 2, rng)
            if (!state.isFree(to)) continue
            val type = state.centerAt[from]
            setCenter(from, NO_CENTER)
            setCenter(to, type)
        } else {
            val cell = centerCells[pick(count, rng)]
            setCenter(cell, (state.centerAt[cell] + 1 + pick(2, rng)) % 3)
        }
        state.evaluate()
        val next = score()
        val delta = next - current
        if (delta <= 0 || rng.next() < exp(-delta / temp)) {
            current = next
            undoCell.clear(); undoValue.clear()
            if (feasible() && state.centers < bestCenters) {
                bestCenters = state.centers
                best = state.toLayout()
            }
        } else {
            undo()
        }
    }
    return best
}

// Chạy rounds vòng nối tiếp; mỗi vòng chạy restarts lượt song song bắt đầu từ bố cục tốt nhất của vòng trước,
// mỗi lượt tối đa iterations vòng hoặc timeLimitMs mili giây (không tính thời gian tạm dừng). Giới hạn chính là
// số vòng, nên trên máy chạy kịp trong giới hạn thời gian thì kết quả không phụ thuộc tốc độ máy. checkpoint được gọi định kỳ từ nhiều luồng;
// nó trả về số mili giây đã đứng chờ khi tạm dừng, hoặc ném lỗi để huỷ. Lượt bằng nhau thì lấy lượt có số thứ
// tự nhỏ hơn. Bố cục phải có mọi refiner hoạt động; nếu không thì trả lại nguyên bố cục.
fun reduceCenters(
    layout: Layout,
    board: Board,
    restarts: Int = 16,
    rounds: Int = 3,
    iterations: Int = 300_000,
    timeLimitMs: Long = 15_000,
    checkpoint: () -> Long = { 0L },
): Layout {
    val evaluation = evaluateLayout(layout)
    if (evaluation.inactive > 0) return layout
    var best = minimizeCenters(layout, board)
    if (best.pieces.none { BUILDING_BY_ID.getValue(it.id).kind == Kind.REFINER }) return best
    for (round in 0 until rounds) {
        val start = best
        val results = arrayOfNulls<Layout>(restarts)
        runBlocking(Dispatchers.Default) {
            for (run in 0 until restarts) launch {
                val context = coroutineContext
                val rng = Mulberry32(round * 1_000_003 + run * 6271 + 101)
                results[run] = reduceRun(start, board, evaluation.energy, iterations, timeLimitMs, rng, checkpoint = {
                    context.ensureActive()
                    checkpoint()
                })?.let { minimizeCenters(it, board) }
            }
        }
        for (result in results) {
            if (result == null || result.centers.size >= best.centers.size) continue
            val check = evaluateLayout(result)
            if (check.inactive == 0 && check.energy >= evaluation.energy - ENERGY_EPS) best = result
        }
    }
    return best
}

// Center dày đặc quanh các amp, làm điểm xuất phát khi chưa có bố cục nào với các amp đó: mọi ô cách một amp không
// quá bán kính + 1 (vùng và vành ngoài), đặt được, có x + y chẵn, loại x mod 3. Ô lẻ nào có đủ 4 ô kề đặt được thì
// kề đủ ba loại.
fun denseCenters(amps: List<PlacedPiece>, board: Board): List<PlacedCenter> {
    val ampCells = amps.mapTo(HashSet()) { it.y * GRID_WIDTH + it.x }
    val result = ArrayList<PlacedCenter>()
    for (y in 0 until GRID_HEIGHT) for (x in 0 until GRID_WIDTH) {
        if ((x + y) % 2 != 0 || !board.isOpen(x, y) || y * GRID_WIDTH + x in ampCells) continue
        if (amps.none { abs(it.x - x) + abs(it.y - y) <= BUILDING_BY_ID.getValue(it.id).radius + 1 }) continue
        result.add(PlacedCenter(x, y, x % 3))
    }
    return result
}

// Bố cục ít center nhất tìm được với amp đứng yên ở amps (vị trí trên lưới), xuất phát từ startCenters. Mỗi vòng chạy
// restarts lượt song song từ bố cục tốt nhất của vòng trước. Trả về null nếu không lượt nào xếp được mọi refiner của
// pieces với năng lượng không thấp hơn target.
fun reduceCentersAtAmps(
    pieces: List<Piece>,
    board: Board,
    amps: List<PlacedPiece>,
    startCenters: List<PlacedCenter>,
    target: Double,
    restarts: Int = 16,
    rounds: Int = 3,
    iterations: Int = 300_000,
    timeLimitMs: Long = 15_000,
    seed: Int = 0,
    checkpoint: () -> Long = { 0L },
): Layout? {
    var best: Layout? = null
    var startFrom = startCenters
    for (round in 0 until rounds) {
        val from = startFrom
        val results = arrayOfNulls<Layout>(restarts)
        runBlocking(Dispatchers.Default) {
            for (run in 0 until restarts) launch {
                val context = coroutineContext
                results[run] = reduceAtAmpsOnce(pieces, board, amps, from, target, iterations, timeLimitMs,
                    seed * 7_919 + round * 1_000_003 + run * 6271 + 101) {
                    context.ensureActive()
                    checkpoint()
                }
            }
        }
        for (result in results) {
            if (result == null || (best != null && result.centers.size >= best.centers.size)) continue
            val check = evaluateLayout(result)
            if (check.inactive == 0 && check.energy >= target - ENERGY_EPS) best = result
        }
        best?.let { startFrom = it.centers }
    }
    return best
}

// Một lượt anneal (một luồng) với amp đứng yên, như một lượt của reduceCentersAtAmps.
fun reduceAtAmpsOnce(
    pieces: List<Piece>,
    board: Board,
    amps: List<PlacedPiece>,
    startCenters: List<PlacedCenter>,
    target: Double,
    iterations: Int,
    timeLimitMs: Long,
    seed: Int,
    checkpoint: () -> Long,
): Layout? {
    val refiners = pieces.filter { it.kind == Kind.REFINER }.map { PlacedPiece(-1, -1, it.id, it.level) }
    val start = Layout(refiners + amps, startCenters)
    return reduceRun(start, board, target, iterations, timeLimitMs, Mulberry32(seed), checkpoint, moveAmps = false)
        ?.let { minimizeCenters(it, board) }
}
