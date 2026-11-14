// Simulated annealing để có nhanh một bố cục tốt làm mốc ban đầu cho bộ duyệt (Search.kt). Mốc càng
// cao thì bộ duyệt cắt được càng nhiều nhánh. Kết quả ở đây không được coi là tối ưu.
package ra3

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

// Bộ sinh số ngẫu nhiên Mulberry32, gieo hạt cố định để mỗi lượt anneal chạy lại cho ra cùng kết quả.
class Mulberry32(private var seed: Int) {
    fun next(): Double {
        seed += 0x6D2B79F5
        var t = (seed xor (seed ushr 15)) * (1 or seed)
        t = (t + (t xor (t ushr 7)) * (61 or t)) xor t
        return ((t xor (t ushr 14)).toLong() and 0xFFFFFFFFL).toDouble() / 4294967296.0
    }
}

internal fun popcount(mask: Int): Int = Integer.bitCount(mask and 7)

private const val CENTER_COST = 0.05   // phạt nhẹ mỗi center, để bỏ center thừa
private const val SPREAD_COST = 0.01   // phạt nhẹ theo chu vi khung bao, để cụm gọn

private const val EMPTY: Byte = 0
private const val PIECE: Byte = 1
private const val CENTER: Byte = 2

private class AnnealProblem(val pieces: List<Piece>) {
    val refiners = pieces.indices.filter { pieces[it].kind == Kind.REFINER }.toIntArray()
    val amps = pieces.indices.filter { pieces[it].kind == Kind.AMP }.toIntArray()
    val side: Int
    val neighbors: Array<IntArray>

    init {
        val estimatedCells = pieces.size + ceil(refiners.size * 0.7).toInt() + 3
        side = max(7, ceil(sqrt(estimatedCells * 1.8)).toInt() + 2)
        neighbors = Array(side * side) { cell ->
            val x = cell % side
            val y = cell / side
            intArrayOf(
                if (x > 0) cell - 1 else -1,
                if (x < side - 1) cell + 1 else -1,
                if (y > 0) cell - side else -1,
                if (y < side - 1) cell + side else -1,
            )
        }
    }
}

// kind: EMPTY, PIECE (value = chỉ số piece) hoặc CENTER (value = loại center).
private class AnnealState(val kind: ByteArray, val value: IntArray, val pos: IntArray, var centers: Int) {
    constructor(cells: Int, pieceCount: Int) : this(ByteArray(cells), IntArray(cells), IntArray(pieceCount), 0)
    fun copy() = AnnealState(kind.copyOf(), value.copyOf(), pos.copyOf(), centers)
}

// Ngăn xếp số nguyên dùng lại giữa các vòng lặp để ghi lại thay đổi cần hoàn tác.
private class IntLog {
    var data = IntArray(64)
    var size = 0
    fun push(vararg values: Int) {
        if (size + values.size > data.size) data = data.copyOf(max(data.size * 2, size + values.size))
        for (v in values) data[size++] = v
    }
    fun clear() { size = 0 }
}

private fun refinerFactor(problem: AnnealProblem, state: AnnealState, p: Int): Double {
    val side = problem.side
    val cell = state.pos[p]
    val x = cell % side
    val y = cell / side
    var factor = 1.0
    for (a in problem.amps) {
        val ac = state.pos[a]
        val amp = problem.pieces[a]
        if (abs(ac % side - x) + abs(ac / side - y) <= amp.radius && amp.value > factor) factor = amp.value
    }
    return factor
}

private fun isActive(problem: AnnealProblem, state: AnnealState, p: Int): Boolean {
    var mask = 0
    for (nb in problem.neighbors[state.pos[p]]) if (nb >= 0 && state.kind[nb] == CENTER) mask = mask or (1 shl state.value[nb])
    val need = problem.pieces[p].needMask
    return (mask and need) == need
}

private fun energyOf(problem: AnnealProblem, state: AnnealState): Double {
    var energy = 0.0
    for (r in problem.refiners) if (isActive(problem, state, r)) energy += problem.pieces[r].value * refinerFactor(problem, state, r)
    return energy
}

private fun scoreOf(problem: AnnealProblem, state: AnnealState): Double {
    val side = problem.side
    var minX = side; var maxX = 0; var minY = side; var maxY = 0
    for (cell in state.pos) {
        val x = cell % side
        val y = cell / side
        if (x < minX) minX = x
        if (x > maxX) maxX = x
        if (y < minY) minY = y
        if (y > maxY) maxY = y
    }
    return energyOf(problem, state) - CENTER_COST * state.centers - SPREAD_COST * (maxX - minX + maxY - minY)
}

private fun setCell(state: AnnealState, log: IntLog, cell: Int, kind: Byte, value: Int) {
    log.push(cell, state.kind[cell].toInt(), state.value[cell])
    if (state.kind[cell] == CENTER) state.centers--
    if (kind == CENTER) state.centers++
    state.kind[cell] = kind
    state.value[cell] = value
}

private fun undo(state: AnnealState, log: IntLog, posLog: IntLog) {
    var i = log.size - 3
    while (i >= 0) {
        val cell = log.data[i]
        if (state.kind[cell] == CENTER) state.centers--
        if (log.data[i + 1] == CENTER.toInt()) state.centers++
        state.kind[cell] = log.data[i + 1].toByte()
        state.value[cell] = log.data[i + 2]
        i -= 3
    }
    i = posLog.size - 2
    while (i >= 0) {
        state.pos[posLog.data[i]] = posLog.data[i + 1]
        i -= 2
    }
}

private fun nearCell(problem: AnnealProblem, cell: Int, radius: Int, rng: Mulberry32): Int {
    val side = problem.side
    val x = min(side - 1, max(0, cell % side + floor(rng.next() * (2 * radius + 1)).toInt() - radius))
    val y = min(side - 1, max(0, cell / side + floor(rng.next() * (2 * radius + 1)).toInt() - radius))
    return y * side + x
}

private fun movePiece(state: AnnealState, log: IntLog, posLog: IntLog, p: Int, target: Int) {
    val from = state.pos[p]
    if (target == from) return
    val targetKind = state.kind[target]
    val targetValue = state.value[target]
    setCell(state, log, from, targetKind, targetValue)
    if (targetKind == PIECE) {
        posLog.push(targetValue, state.pos[targetValue])
        state.pos[targetValue] = from
    }
    setCell(state, log, target, PIECE, p)
    posLog.push(p, from)
    state.pos[p] = target
}

private fun repairRefiner(problem: AnnealProblem, state: AnnealState, log: IntLog, r: Int, rng: Mulberry32) {
    var have = 0
    val free = ArrayList<Int>(4)
    for (nb in problem.neighbors[state.pos[r]]) {
        if (nb < 0) continue
        if (state.kind[nb] == CENTER) have = have or (1 shl state.value[nb])
        if (state.kind[nb] != PIECE) free.add(nb)
    }
    val need = problem.pieces[r].needMask
    for (type in 0 until 3) {
        if ((need and (1 shl type)) == 0 || (have and (1 shl type)) != 0) continue
        val candidates = free.filter { !(state.kind[it] == CENTER && (need and (1 shl state.value[it])) != 0) }
        if (candidates.isEmpty()) return
        setCell(state, log, candidates[floor(rng.next() * candidates.size).toInt()], CENTER, type)
        have = have or (1 shl type)
    }
}

private fun anneal(problem: AnnealProblem, iterations: Int, rng: Mulberry32, checkpoint: () -> Unit): AnnealState {
    val pieces = problem.pieces
    val side = problem.side
    val state = AnnealState(side * side, pieces.size)
    val scratch = IntLog()
    // Xáo ngẫu nhiên các ô (Fisher-Yates) rồi đặt piece p vào ô thứ p.
    val cells = IntArray(side * side) { it }
    for (i in cells.size - 1 downTo 1) {
        val j = floor(rng.next() * (i + 1)).toInt()
        val t = cells[i]; cells[i] = cells[j]; cells[j] = t
    }
    for (p in pieces.indices) {
        state.pos[p] = cells[p]
        state.kind[cells[p]] = PIECE
        state.value[cells[p]] = p
    }
    for (r in problem.refiners) repairRefiner(problem, state, scratch, r, rng)

    var current = scoreOf(problem, state)
    var best = state.copy()
    var bestScore = current
    val maxValue = max(1.0, problem.refiners.maxOfOrNull { pieces[it].value } ?: 1.0)
    val startTemp = maxValue * 0.5
    val endTemp = 0.005
    val log = IntLog()
    val posLog = IntLog()
    for (i in 0 until iterations) {
        if ((i and 4095) == 0) checkpoint()
        val temp = startTemp * (endTemp / startTemp).pow(i.toDouble() / iterations)
        log.clear(); posLog.clear()
        val move = rng.next()
        if (move < 0.4) {
            val p = floor(rng.next() * pieces.size).toInt()
            movePiece(state, log, posLog, p, nearCell(problem, state.pos[p], 3, rng))
        } else if (move < 0.55) {
            val p = floor(rng.next() * pieces.size).toInt()
            val q = floor(rng.next() * pieces.size).toInt()
            if (p != q) movePiece(state, log, posLog, p, state.pos[q])
        } else if (move < 0.85) {
            val p = floor(rng.next() * pieces.size).toInt()
            val cell = nearCell(problem, state.pos[p], 2, rng)
            if (state.kind[cell] == EMPTY) {
                setCell(state, log, cell, CENTER, floor(rng.next() * 3).toInt())
            } else if (state.kind[cell] == CENTER) {
                if (rng.next() < 0.5) setCell(state, log, cell, EMPTY, 0)
                else setCell(state, log, cell, CENTER, (state.value[cell] + 1 + floor(rng.next() * 2).toInt()) % 3)
            }
        } else if (problem.refiners.isNotEmpty()) {
            val r = problem.refiners[floor(rng.next() * problem.refiners.size).toInt()]
            if (!isActive(problem, state, r)) repairRefiner(problem, state, log, r, rng)
        }
        if (log.size == 0) continue
        val next = scoreOf(problem, state)
        val delta = next - current
        if (delta >= 0 || rng.next() < exp(delta / temp)) {
            current = next
            if (current > bestScore + 1e-9) { bestScore = current; best = state.copy() }
        } else {
            undo(state, log, posLog)
        }
    }
    // Bỏ những center mà bỏ đi cũng không mất năng lượng.
    val energy = energyOf(problem, best)
    for (cell in best.kind.indices) {
        if (best.kind[cell] != CENTER) continue
        val type = best.value[cell]
        best.kind[cell] = EMPTY; best.centers--
        if (energyOf(problem, best) < energy - 1e-9) { best.kind[cell] = CENTER; best.value[cell] = type; best.centers++ }
    }
    return best
}

// Chuyển trạng thái SA thành bố cục trên lưới 31 x 19: dời để piece bắt đầu từ ô (1, 1), chừa hàng
// và cột 0 cho center; nếu không vừa thì thử chuyển vị (đổi x với y).
private fun toLayout(problem: AnnealProblem, state: AnnealState): Layout {
    val side = problem.side
    class Cell(var x: Int, var y: Int, val kind: Byte, val value: Int)
    val cells = state.kind.indices.filter { state.kind[it] != EMPTY }
        .map { Cell(it % side, it / side, state.kind[it], state.value[it]) }
    val pieceCells = cells.filter { it.kind == PIECE }
    val width = pieceCells.maxOf { it.x } - pieceCells.minOf { it.x } + 1
    val height = pieceCells.maxOf { it.y } - pieceCells.minOf { it.y } + 1
    if (width > GRID_WIDTH - 2 || height > GRID_HEIGHT - 2) for (c in cells) { val t = c.x; c.x = c.y; c.y = t }
    val minX = pieceCells.minOf { it.x }
    val minY = pieceCells.minOf { it.y }
    val pieces = ArrayList<PlacedPiece>()
    val centers = ArrayList<PlacedCenter>()
    for (c in cells) {
        val x = c.x - minX + 1
        val y = c.y - minY + 1
        if (c.kind == PIECE) pieces.add(PlacedPiece(x, y, problem.pieces[c.value].id, problem.pieces[c.value].level))
        else centers.add(PlacedCenter(x, y, c.value))
    }
    return Layout(pieces, centers)
}

// Chạy nhiều lượt song song, trả về bố cục có năng lượng cao nhất; lượt bằng điểm nhau thì lấy lượt có
// số thứ tự nhỏ hơn, nên kết quả không phụ thuộc lượt nào xong trước. onRun(số lượt đã xong, tổng) được
// gọi sau mỗi lượt, lần lượt từng lần một; checkpoint được gọi định kỳ trong mỗi lượt để tạm dừng hoặc
// huỷ, từ nhiều luồng cùng lúc. Lỗi ném ra ở một lượt dừng mọi lượt khác rồi tới được nơi gọi.
fun annealLayout(
    pieces: List<Piece>,
    restarts: Int = 4,
    iterations: Int = 400000,
    onRun: (run: Int, runs: Int) -> Unit = { _, _ -> },
    checkpoint: () -> Unit = {},
): Layout {
    if (pieces.isEmpty()) return Layout(emptyList(), emptyList())
    val problem = AnnealProblem(pieces)
    val states = arrayOfNulls<AnnealState>(restarts)
    val runLock = Any()
    var finished = 0
    runBlocking(Dispatchers.Default) {
        for (run in 0 until restarts) launch {
            val context = coroutineContext
            states[run] = anneal(problem, iterations, Mulberry32(run * 7919 + 17)) { context.ensureActive(); checkpoint() }
            synchronized(runLock) { onRun(++finished, restarts) }
        }
    }
    var best: AnnealState? = null
    var bestEnergy = -1.0
    for (state in states) {
        val energy = energyOf(problem, state!!) - CENTER_COST * state.centers
        if (energy > bestEnergy) { bestEnergy = energy; best = state }
    }
    return toLayout(problem, best!!)
}
