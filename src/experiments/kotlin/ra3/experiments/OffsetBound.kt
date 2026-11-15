// Cận dưới cho số center của một cấu hình có đúng 2 amp, theo vị trí lệch (dx, dy) của amp thứ hai so với
// amp thứ nhất. Mô hình là relaxation trên mặt phẳng vô hạn: bố cục thật nào trên lưới 31 x 19 với amp lệch
// nhau (dx, dy) cũng cho ra một lời giải của mô hình với cùng số center (cạnh lưới chỉ làm mất ô kề), nên
// giá trị tối ưu của mô hình không bao giờ lớn hơn số center ít nhất thật.
//
// Vùng R gồm các ô cách một amp không quá depth bước; mọi ô trong vùng amp đều thuộc R. Ô trong R có biến
// riêng. Ngoài R chỉ còn refiner không được amp nhân, và được đếm gộp:
// - Refiner trong R kề ô ngoài R thì được lấy center loại t từ ngoài R (biến useOutside).
// - Refiner ngoài R cần loại t thì hoặc kề một center loại t ngoài R (đếm vào served), hoặc kề một center
//   loại t trong R; center trong R ở ô c kề tối đa outsideSides(c) ô ngoài R.
// - Mỗi center ngoài R kề tối đa 4 ô, nên served + số useOutside của loại t <= 4 * outsideCenters.
package ra3.experiments

import com.google.ortools.sat.BoolVar
import com.google.ortools.sat.CpModel
import com.google.ortools.sat.CpSolver
import com.google.ortools.sat.LinearExpr
import ra3.Kind
import ra3.Piece
import kotlin.math.abs

class OffsetResult(val status: String, val objective: Double, val bound: Double, val seconds: Double)

fun offsetBound(pieces: List<Piece>, target: Double, dx: Int, dy: Int, depth: Int, seconds: Double, workers: Int): OffsetResult {
    val ampPieces = pieces.filter { it.kind == Kind.AMP }
    require(ampPieces.size == 2) { "mô hình này chỉ viết cho đúng 2 amp" }
    val amps = listOf(Triple(0, 0, ampPieces[0]), Triple(dx, dy, ampPieces[1]))
    val refiners = pieces.filter { it.kind == Kind.REFINER }.groupBy { it.id to it.level }.values.map { it[0] to it.size }
    val baseEnergy = refiners.sumOf { (p, n) -> p.value * n }

    fun distanceToAmps(x: Int, y: Int) = amps.minOf { abs(it.first - x) + abs(it.second - y) }
    val cells = ArrayList<Pair<Int, Int>>()
    for (x in -depth - abs(dx)..depth + abs(dx)) for (y in -depth - abs(dy)..depth + abs(dy)) {
        if (distanceToAmps(x, y) <= depth) cells.add(x to y)
    }
    val index = HashMap<Pair<Int, Int>, Int>()
    cells.forEachIndexed { i, c -> index[c] = i }
    val ampCells = amps.map { index.getValue(it.first to it.second) }.toSet()
    val sides = listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1)
    fun neighbors(i: Int) = sides.mapNotNull { (ox, oy) -> index[(cells[i].first + ox) to (cells[i].second + oy)] }
    val outsideSides = IntArray(cells.size) { 4 - neighbors(it).size }
    fun factorAt(i: Int): Double {
        var factor = 1.0
        for ((ax, ay, p) in amps) if (abs(ax - cells[i].first) + abs(ay - cells[i].second) <= p.radius) factor = maxOf(factor, p.value)
        return factor
    }

    val model = CpModel()
    val free = cells.indices.filter { it !in ampCells }
    val r = Array(refiners.size) { k -> HashMap<Int, BoolVar>().also { m -> for (c in free) m[c] = model.newBoolVar("r${k}_$c") } }
    val cen = Array(3) { t -> HashMap<Int, BoolVar>().also { m -> for (c in free) m[c] = model.newBoolVar("c${t}_$c") } }
    val useOutside = Array(3) { t ->
        HashMap<Int, BoolVar>().also { m -> for (c in free) if (outsideSides[c] > 0) m[c] = model.newBoolVar("e${t}_$c") }
    }
    val outsideCenters = Array(3) { t -> model.newIntVar(0, 200, "m$t") }
    val served = Array(3) { t -> model.newIntVar(0, 200, "s$t") }

    for (c in free) model.addAtMostOne(refiners.indices.map { r[it].getValue(c) } + (0 until 3).map { cen[it].getValue(c) })
    for (k in refiners.indices) model.addLessOrEqual(LinearExpr.sum(r[k].values.toTypedArray()), refiners[k].second.toLong())

    // Năng lượng nhân 100 cho thành số nguyên; refiner ngoài R không được amp nhân.
    val energy = LinearExpr.newBuilder()
    for (c in free) {
        val factor = factorAt(c)
        if (factor <= 1.0) continue
        for (k in refiners.indices) energy.addTerm(r[k].getValue(c), Math.round(refiners[k].first.value * (factor - 1.0) * 100))
    }
    model.addGreaterOrEqual(energy.build(), Math.round(target * 100) - Math.round(baseEnergy * 100))

    for (k in refiners.indices) for (c in free) for (t in 0 until 3) {
        if ((refiners[k].first.needMask shr t) and 1 == 0) continue
        val options = ArrayList<BoolVar>()
        for (nb in neighbors(c)) cen[t][nb]?.let(options::add)
        useOutside[t][c]?.let(options::add)
        if (options.isEmpty()) model.addEquality(r[k].getValue(c), 0L) else model.addBoolOr(options).onlyEnforceIf(r[k].getValue(c))
    }

    for (t in 0 until 3) {
        val needing = refiners.indices.filter { (refiners[it].first.needMask shr t) and 1 == 1 }
        val total = needing.sumOf { refiners[it].second }.toLong()
        // Refiner cần t nằm ngoài R = total - số nằm trong R; mỗi cái được served hoặc kề center loại t ở mép R.
        val cover = LinearExpr.newBuilder()
        for (k in needing) for (v in r[k].values) cover.add(v)
        cover.add(served[t])
        for (c in free) if (outsideSides[c] > 0) cover.addTerm(cen[t].getValue(c), outsideSides[c].toLong())
        model.addGreaterOrEqual(cover.build(), total)
        val slots = LinearExpr.newBuilder().add(served[t]).addTerm(outsideCenters[t], -4)
        for (v in useOutside[t].values) slots.add(v)
        model.addLessOrEqual(slots.build(), 0L)
        // Đúng với mọi bố cục: mỗi center loại t kích hoạt tối đa 4 refiner. Thêm vào để solver nâng cận nhanh hơn.
        val all = LinearExpr.newBuilder().addTerm(outsideCenters[t], 4)
        for (v in cen[t].values) all.addTerm(v, 4)
        model.addGreaterOrEqual(all.build(), total)
    }

    val objective = LinearExpr.newBuilder()
    for (t in 0 until 3) {
        for (v in cen[t].values) objective.add(v)
        objective.add(outsideCenters[t])
    }
    model.minimize(objective.build())

    val solver = CpSolver()
    solver.parameters.maxTimeInSeconds = seconds
    solver.parameters.numWorkers = workers
    val status = solver.solve(model)
    return OffsetResult(status.name, solver.objectiveValue(), solver.bestObjectiveBound(), solver.wallTime())
}
