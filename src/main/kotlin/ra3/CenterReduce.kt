// Giảm số process center của một bố cục bằng simulated annealing, được dời cả refiner, amp lẫn center,
// miễn năng lượng không thấp hơn bố cục ban đầu. minimizeCenters (Centers.kt) chỉ chọn lại center quanh chỗ
// đặt refiner sẵn có; ở đây chỗ đặt refiner cũng đổi được, nên các refiner dồn lại để dùng chung center.
//
// Trong lúc anneal, năng lượng được phép tụt tạm thời để thoát chỗ kẹt, nhưng chỉ những trạng thái có năng
// lượng không thấp hơn bố cục ban đầu mới được ghi nhận làm kết quả. Kết quả không được coi là ít center
// nhất; nó chỉ không bao giờ nhiều center hơn minimizeCenters của bố cục ban đầu.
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

private const val CELL_FREE: Byte = 0
private const val CELL_PIECE: Byte = 1
private const val CELL_CENTER: Byte = 2
private const val CELLS = GRID_WIDTH * GRID_HEIGHT
private const val CENTER_WEIGHT = 1.0
private const val DEFICIT_WEIGHT = 2.0   // phạt thêm cho phần năng lượng hụt dưới bố cục ban đầu
private const val START_TEMP = 2.0
private const val END_TEMP = 0.02
private const val ENERGY_EPS = 1e-6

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

private class ReduceProblem(val layout: Layout) {
    val size = layout.pieces.size
    private val buildings = layout.pieces.map { BUILDING_BY_ID.getValue(it.id) }
    val value = DoubleArray(size) { buildings[it].values[layout.pieces[it].level - 1] }
    val need = IntArray(size) { buildings[it].needMask }
    val radius = IntArray(size) { buildings[it].radius }
    val isRefiner = BooleanArray(size) { buildings[it].kind == Kind.REFINER }
    val refiners = (0 until size).filter { isRefiner[it] }.toIntArray()
    val amps = (0 until size).filter { !isRefiner[it] }.toIntArray()
}

// Mảng số nguyên dùng lại giữa các vòng lặp để ghi thay đổi cần hoàn tác.
private class UndoLog {
    var data = IntArray(64)
    var size = 0
    fun push(a: Int, b: Int, c: Int) {
        if (size + 3 > data.size) data = data.copyOf(data.size * 2)
        data[size++] = a; data[size++] = b; data[size++] = c
    }
}

private class ReduceState(val problem: ReduceProblem) {
    val kind = ByteArray(CELLS)
    val content = IntArray(CELLS)   // chỉ số piece hoặc loại center
    val pos = IntArray(problem.size)
    var centers = 0
    val log = UndoLog()             // (ô, kind cũ, content cũ) hoặc (-1 - piece, pos cũ, 0)

    fun copyFrom(other: ReduceState) {
        other.kind.copyInto(kind); other.content.copyInto(content); other.pos.copyInto(pos); centers = other.centers
    }

    fun set(cell: Int, k: Byte, v: Int) {
        log.push(cell, kind[cell].toInt(), content[cell])
        if (kind[cell] == CELL_CENTER) centers--
        if (k == CELL_CENTER) centers++
        kind[cell] = k
        content[cell] = v
    }

    fun setPos(p: Int, cell: Int) {
        log.push(-1 - p, pos[p], 0)
        pos[p] = cell
    }

    fun undo() {
        var i = log.size - 3
        while (i >= 0) {
            val a = log.data[i]
            if (a < 0) {
                pos[-1 - a] = log.data[i + 1]
            } else {
                if (kind[a] == CELL_CENTER) centers--
                if (log.data[i + 1] == CELL_CENTER.toInt()) centers++
                kind[a] = log.data[i + 1].toByte()
                content[a] = log.data[i + 2]
            }
            i -= 3
        }
        log.size = 0
    }

    // Dời piece p tới ô target; thứ đang nằm ở target (piece khác hoặc center) chuyển về ô cũ của p.
    fun movePiece(p: Int, target: Int) {
        val from = pos[p]
        if (target == from) return
        val targetKind = kind[target]
        val targetContent = content[target]
        set(from, targetKind, targetContent)
        if (targetKind == CELL_PIECE) setPos(targetContent, from)
        set(target, CELL_PIECE, p)
        setPos(p, target)
    }

    fun haveMask(p: Int): Int {
        var mask = 0
        for (nb in GRID_NEIGHBORS[pos[p]]) if (nb >= 0 && kind[nb] == CELL_CENTER) mask = mask or (1 shl content[nb])
        return mask
    }

    fun isActive(p: Int): Boolean = (haveMask(p) and problem.need[p]) == problem.need[p]

    fun factor(p: Int): Double {
        val cell = pos[p]
        val x = cell % GRID_WIDTH
        val y = cell / GRID_WIDTH
        var factor = 1.0
        for (a in problem.amps) {
            val ac = pos[a]
            if (abs(ac % GRID_WIDTH - x) + abs(ac / GRID_WIDTH - y) <= problem.radius[a] && problem.value[a] > factor) factor = problem.value[a]
        }
        return factor
    }

    fun energy(): Double {
        var energy = 0.0
        for (r in problem.refiners) if (isActive(r)) energy += problem.value[r] * factor(r)
        return energy
    }

    // Thêm center cho refiner r còn thiếu loại nào, đặt ở ô trống kề r có nhiều refiner cùng thiếu loại đó
    // nhất, để một center dùng chung được cho nhiều refiner.
    fun repair(r: Int, rng: Mulberry32) {
        var have = haveMask(r)
        val need = problem.need[r]
        val sides = GRID_NEIGHBORS[pos[r]]
        val start = floor(rng.next() * 4).toInt()
        for (type in 0 until 3) {
            val bit = 1 shl type
            if ((need and bit) == 0 || (have and bit) != 0) continue
            var bestCell = -1
            var bestGain = -1
            for (k in 0 until 4) {
                val cell = sides[(start + k) and 3]
                if (cell < 0 || kind[cell] != CELL_FREE) continue
                var gain = 0
                for (nb in GRID_NEIGHBORS[cell]) {
                    if (nb < 0 || kind[nb] != CELL_PIECE) continue
                    val q = content[nb]
                    if (problem.isRefiner[q] && (problem.need[q] and bit) != 0 && (haveMask(q) and bit) == 0) gain++
                }
                if (gain > bestGain) { bestGain = gain; bestCell = cell }
            }
            if (bestCell < 0) return
            set(bestCell, CELL_CENTER, type)
            have = have or bit
        }
    }

    // Sửa mọi refiner bị ảnh hưởng bởi các ô đã đổi trong log, tính từ vị trí logStart.
    fun repairAffected(logStart: Int, rng: Mulberry32) {
        val end = log.size
        var i = logStart
        while (i < end) {
            val cell = log.data[i]
            i += 3
            if (cell < 0) continue
            repairAt(cell, rng)
            for (nb in GRID_NEIGHBORS[cell]) if (nb >= 0) repairAt(nb, rng)
        }
    }

    private fun repairAt(cell: Int, rng: Mulberry32) {
        if (kind[cell] != CELL_PIECE) return
        val p = content[cell]
        if (problem.isRefiner[p] && !isActive(p)) repair(p, rng)
    }

    // Bỏ các center thừa nằm ở hoặc kề các ô đã đổi trong log: center mà không refiner kề nào cần riêng nó.
    // Không có bước này thì center cũ còn lại sau khi refiner dời đi cứ tích dần lên.
    fun pruneAffected() {
        val end = log.size
        var i = 0
        while (i < end) {
            val cell = log.data[i]
            i += 3
            if (cell < 0) continue
            pruneAt(cell)
            for (nb in GRID_NEIGHBORS[cell]) if (nb >= 0) pruneAt(nb)
        }
    }

    private fun pruneAt(cell: Int) {
        if (kind[cell] != CELL_CENTER) return
        val bit = 1 shl content[cell]
        for (nb in GRID_NEIGHBORS[cell]) {
            if (nb < 0 || kind[nb] != CELL_PIECE) continue
            val q = content[nb]
            if (!problem.isRefiner[q] || (problem.need[q] and bit) == 0) continue
            var others = 0
            for (side in GRID_NEIGHBORS[nb]) {
                if (side >= 0 && side != cell && kind[side] == CELL_CENTER && content[side] == content[cell]) others++
            }
            if (others == 0) return
        }
        set(cell, CELL_FREE, 0)
    }

    fun toLayout(): Layout {
        val pieces = (0 until problem.size).map { p ->
            val source = problem.layout.pieces[p]
            PlacedPiece(pos[p] % GRID_WIDTH, pos[p] / GRID_WIDTH, source.id, source.level)
        }
        val centers = (0 until CELLS).filter { kind[it] == CELL_CENTER }
            .map { PlacedCenter(it % GRID_WIDTH, it / GRID_WIDTH, content[it]) }
        return Layout(pieces, centers)
    }
}

private fun nearCell(cell: Int, radius: Int, rng: Mulberry32): Int {
    val x = min(GRID_WIDTH - 1, max(0, cell % GRID_WIDTH + floor(rng.next() * (2 * radius + 1)).toInt() - radius))
    val y = min(GRID_HEIGHT - 1, max(0, cell / GRID_WIDTH + floor(rng.next() * (2 * radius + 1)).toInt() - radius))
    return y * GRID_WIDTH + x
}

private fun pick(n: Int, rng: Mulberry32) = floor(rng.next() * n).toInt()

// Một lượt anneal. Trả về trạng thái ít center nhất trong số các trạng thái có năng lượng không thấp hơn
// target, hoặc null nếu không có trạng thái nào ít center hơn bố cục ban đầu.
private fun reduceRun(
    problem: ReduceProblem,
    start: Layout,
    target: Double,
    iterations: Int,
    timeLimitMs: Long,
    rng: Mulberry32,
    checkpoint: () -> Long,
): ReduceState? {
    val state = ReduceState(problem)
    start.pieces.forEachIndexed { p, piece ->
        val cell = piece.y * GRID_WIDTH + piece.x
        state.pos[p] = cell
        state.kind[cell] = CELL_PIECE
        state.content[cell] = p
    }
    for (c in start.centers) state.set(c.y * GRID_WIDTH + c.x, CELL_CENTER, c.type)
    state.log.size = 0

    val best = ReduceState(problem)
    var bestCenters = state.centers
    var found = false
    fun score(energy: Double, centers: Int) = energy - DEFICIT_WEIGHT * max(0.0, target - energy) - CENTER_WEIGHT * centers
    var current = score(state.energy(), state.centers)
    var deadline = System.currentTimeMillis() + timeLimitMs
    val began = System.currentTimeMillis()
    var progress = 0.0
    var i = 0
    while (i < iterations) {
        if ((i and 1023) == 0) {
            deadline += checkpoint()
            val now = System.currentTimeMillis()
            if (now >= deadline) break
            progress = max(i.toDouble() / iterations, (now - began).toDouble() / (deadline - began))
        }
        i++
        val temp = START_TEMP * (END_TEMP / START_TEMP).pow(progress)
        val move = rng.next()
        if (move < 0.35) {
            val p = pick(problem.size, rng)
            state.movePiece(p, nearCell(state.pos[p], 2, rng))
        } else if (move < 0.5) {
            val p = pick(problem.size, rng)
            val q = pick(problem.size, rng)
            if (p != q) state.movePiece(p, state.pos[q])
        } else if (move < 0.75) {
            val r = problem.refiners[pick(problem.refiners.size, rng)]
            val cell = GRID_NEIGHBORS[state.pos[r]][pick(4, rng)]
            if (cell >= 0 && state.kind[cell] == CELL_FREE) {
                state.set(cell, CELL_CENTER, pick(3, rng))
            } else if (cell >= 0 && state.kind[cell] == CELL_CENTER) {
                if (rng.next() < 0.5) state.set(cell, CELL_FREE, 0)
                else state.set(cell, CELL_CENTER, (state.content[cell] + 1 + pick(2, rng)) % 3)
            }
        } else {
            val r = problem.refiners[pick(problem.refiners.size, rng)]
            val cell = GRID_NEIGHBORS[state.pos[r]][pick(4, rng)]
            if (cell >= 0 && state.kind[cell] == CELL_CENTER) {
                val target = nearCell(cell, 2, rng)
                if (state.kind[target] == CELL_FREE) {
                    val type = state.content[cell]
                    state.set(cell, CELL_FREE, 0)
                    state.set(target, CELL_CENTER, type)
                }
            }
        }
        if (state.log.size == 0) continue
        state.repairAffected(0, rng)
        state.pruneAffected()
        val energy = state.energy()
        val next = score(energy, state.centers)
        val delta = next - current
        if (delta >= 0 || rng.next() < exp(delta / temp)) {
            current = next
            state.log.size = 0
            if (energy >= target - ENERGY_EPS && state.centers < bestCenters && problem.refiners.all(state::isActive)) {
                bestCenters = state.centers
                best.copyFrom(state)
                found = true
            }
        } else {
            state.undo()
        }
    }
    return if (found) best else null
}

// Chạy nhiều lượt song song, mỗi lượt tối đa iterations vòng hoặc timeLimitMs mili giây (không tính thời
// gian tạm dừng), rồi lấy bố cục ít center nhất. checkpoint được gọi định kỳ từ nhiều luồng; nó trả về số
// mili giây đã đứng chờ khi tạm dừng, hoặc ném lỗi để huỷ. Lượt bằng nhau thì lấy lượt có số thứ tự nhỏ hơn.
// Bố cục phải có mọi refiner hoạt động; nếu không thì trả lại nguyên bố cục.
fun reduceCenters(
    layout: Layout,
    restarts: Int = 8,
    iterations: Int = 3_000_000,
    timeLimitMs: Long = 8_000,
    checkpoint: () -> Long = { 0L },
): Layout {
    val evaluation = evaluateLayout(layout)
    if (evaluation.inactive > 0) return layout
    val start = minimizeCenters(layout)
    val problem = ReduceProblem(start)
    if (problem.refiners.isEmpty()) return start
    val results = arrayOfNulls<Layout>(restarts)
    runBlocking(Dispatchers.Default) {
        for (run in 0 until restarts) launch {
            val context = coroutineContext
            val state = reduceRun(problem, start, evaluation.energy, iterations, timeLimitMs, Mulberry32(run * 6271 + 101)) {
                context.ensureActive()
                checkpoint()
            }
            results[run] = state?.let { minimizeCenters(it.toLayout()) }
        }
    }
    var best = start
    for (result in results) if (result != null && result.centers.size < best.centers.size) best = result
    return best
}
