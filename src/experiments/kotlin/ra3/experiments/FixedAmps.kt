// Số center ít nhất khi năng lượng bằng mức trần, tức là mọi refiner nằm trong vùng amp có hệ số lớn nhất, với
// một số amp đặt cố định và các amp còn lại đặt tự do trong một cửa sổ. Mô hình trên mặt phẳng vô hạn: refiner
// chỉ ở trong vùng amp, center ở trong vùng hoặc ở vòng ô sát bên ngoài; bố cục thật nào với amp ở đúng các vị
// trí đó cũng là một lời giải.
//
// Amp khác hệ số thì phải có minGain và mọi amp đặt cố định: mỗi ô có hệ số f(c) là hệ số lớn nhất trong các amp phủ
// nó, và tổng v x (f(c) - 1) trên các refiner trong pieces phải không nhỏ hơn minGain. Hệ số nhân với GAIN_SCALE, làm
// tròn lên, còn vế phải làm tròn xuống rồi trừ 1, để bố cục thật luôn thoả ràng buộc dù số thực có sai số.
//
// zoneCapacity, fullTwo, fullThree lấy từ CoveredAtBound: vùng của amp cố định có loại trong zoneCapacity phải đầy,
// không có chung refiner, và chứa ít nhất fullTwo refiner cần từ hai loại center, fullThree refiner cần ba loại.
//
// board: chỉ dùng ô đặt được của bản đồ đó, để dựng bố cục thật (placebuild). Khi đó mô hình không còn là relaxation
// trên mặt phẳng vô hạn, nên cận dưới nó báo ra không dùng làm chứng minh được.
//
// centerCells: center chỉ đặt được ở các ô này (centerretype). Cũng như board, cận dưới khi đó không dùng làm chứng
// minh được. keepRefiners (đi cùng maxCenters): thay vì ít center nhất, tìm bố cục giữ được nhiều refiner nhất ở đúng ô
// của danh sách này; objective và bound khi đó là số refiner giữ được. onModel: gọi với mô hình đã dựng xong, ngay trước
// khi giải (mipexport ghi mô hình ra file LP).
package ra3.experiments

import com.google.ortools.sat.BoolVar
import com.google.ortools.sat.CpModel
import com.google.ortools.sat.CpSolver
import com.google.ortools.sat.CpSolverStatus
import com.google.ortools.sat.LinearExpr
import ra3.Kind
import ra3.Layout
import ra3.Piece
import ra3.PlacedCenter
import ra3.PlacedPiece
import ra3.fullZonePatterns
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor

private const val GAIN_SCALE = 10_000.0

class PlacedAmp(val x: Int, val y: Int, val piece: Piece)

// Amp tự do đặt ở một ô bất kỳ trong khung [x0, x1] x [y0, y1].
class FreeAmp(val piece: Piece, val x0: Int, val y0: Int, val x1: Int, val y1: Int)

class FixedAmpsResult(val status: String, val objective: Double, val bound: Double, val seconds: Double, val layout: Layout?)

fun fixedAmpsBound(
    pieces: List<Piece>,
    amps: List<PlacedAmp>,
    seconds: Double,
    workers: Int,
    maxCenters: Int? = null,
    freeAmps: List<FreeAmp> = emptyList(),
    zoneCapacity: Map<Pair<String, Int>, Int>? = null,
    minGain: Double? = null,
    fullTwo: Int = 0,
    fullThree: Int = 0,
    board: ra3.Board? = null,
    centerCells: Set<Pair<Int, Int>>? = null,
    keepRefiners: List<PlacedPiece>? = null,
    onModel: ((CpModel) -> Unit)? = null,
): FixedAmpsResult {
    require(keepRefiners == null || maxCenters != null) { "keepRefiners cần đi cùng maxCenters" }
    val refiners = pieces.filter { it.kind == Kind.REFINER }.groupBy { it.id to it.level }.values.map { it[0] to it.size }
    if (minGain == null) {
        require((amps.map { it.piece } + freeAmps.map { it.piece }).map { it.value }.distinct().size == 1) { "mọi amp phải cùng hệ số" }
    } else {
        require(freeAmps.isEmpty()) { "ràng buộc năng lượng chỉ dùng khi mọi amp đặt cố định" }
    }
    val sides = listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1)
    fun diamond(x: Int, y: Int, radius: Int) =
        (-radius..radius).flatMap { dx -> (-radius..radius).filter { dy -> abs(dx) + abs(dy) <= radius }.map { dy -> (x + dx) to (y + dy) } }

    val fixedCells = amps.map { it.x to it.y }.toSet()
    val freePositions = freeAmps.map { f -> (f.x0..f.x1).flatMap { x -> (f.y0..f.y1).map { y -> x to y } }.filter { it !in fixedCells } }
    // Ô có thể nằm trong vùng amp.
    val zone = LinkedHashSet<Pair<Int, Int>>()
    for (a in amps) zone.addAll(diamond(a.x, a.y, a.piece.radius))
    freeAmps.forEachIndexed { i, f -> for (p in freePositions[i]) zone.addAll(diamond(p.first, p.second, f.piece.radius)) }
    zone.removeAll(fixedCells)
    if (board != null) zone.removeAll { !board.isOpen(it.first, it.second) }
    val cells = LinkedHashSet<Pair<Int, Int>>(zone)
    for (c in zone) for ((ox, oy) in sides) cells.add((c.first + ox) to (c.second + oy))
    cells.removeAll(fixedCells)
    if (board != null) cells.removeAll { !board.isOpen(it.first, it.second) }

    val model = CpModel()
    val r = Array(refiners.size) { HashMap<Pair<Int, Int>, BoolVar>().also { m -> for (c in zone) m[c] = model.newBoolVar("") } }
    val cen = Array(3) { HashMap<Pair<Int, Int>, BoolVar>().also { m -> for (c in cells) m[c] = model.newBoolVar("") } }
    val amp = Array(freeAmps.size) { i -> HashMap<Pair<Int, Int>, BoolVar>().also { m -> for (p in freePositions[i]) m[p] = model.newBoolVar("") } }
    for (i in freeAmps.indices) model.addExactlyOne(amp[i].values)
    if (centerCells != null) for (t in 0 until 3) for ((c, v) in cen[t]) if (c !in centerCells) model.addEquality(v, 0L)
    for (c in cells) {
        model.addAtMostOne(refiners.indices.mapNotNull { r[it][c] } + (0 until 3).map { cen[it].getValue(c) } + freeAmps.indices.mapNotNull { amp[it][c] })
    }
    for (k in refiners.indices) model.addEquality(LinearExpr.sum(r[k].values.toTypedArray()), refiners[k].second.toLong())

    // Loại amp có trong zoneCapacity ((id, cấp) -> sức chứa) phải đầy: vùng của mỗi amp cố định loại đó chứa đúng sức
    // chứa của nó.
    val fullFixed = if (zoneCapacity == null) emptyList() else amps.filter { (it.piece.id to it.piece.level) in zoneCapacity }
    for (a in fullFixed) {
        val inZone = LinearExpr.newBuilder()
        for (c in diamond(a.x, a.y, a.piece.radius)) for (k in refiners.indices) r[k][c]?.let(inZone::add)
        model.addEquality(inZone.build(), zoneCapacity!!.getValue(a.piece.id to a.piece.level).toLong())
    }
    // Các ràng buộc sau là hệ quả của vùng đầy (CoveredAtBound), thêm vào để solver suy ra nhanh hơn.
    fun occupancy(c: Pair<Int, Int>) = LinearExpr.newBuilder().also { e -> for (k in refiners.indices) r[k][c]?.let(e::add) }
    // Không vùng đầy nào có chung refiner.
    for (i in fullFixed.indices) for (j in i + 1 until fullFixed.size) {
        val a = fullFixed[i]
        val b = fullFixed[j]
        for (c in diamond(a.x, a.y, a.piece.radius)) {
            if (c !in zone || abs(b.x - c.first) + abs(b.y - c.second) > b.piece.radius) continue
            model.addEquality(occupancy(c).build(), 0L)
        }
    }
    // Tập ô không phải refiner trong mỗi vùng đầy là một mẫu (fullZonePatterns): mỗi vùng chọn đúng một mẫu, và số
    // refiner ở ô c bằng tổng các biến chọn mẫu có c là ô refiner. Mẫu có ô refiner trùng ô amp thì bỏ ngay.
    for (a in fullFixed) {
        val radius = a.piece.radius
        val patterns = fullZonePatterns(radius, zoneCapacity!!.getValue(a.piece.id to a.piece.level)).filter { p ->
            diamond(0, 0, radius).all { (dx, dy) -> (dx == 0 && dy == 0) || (dx to dy) in p || ((a.x + dx) to (a.y + dy)) in zone }
        }
        val choose = patterns.map { model.newBoolVar("") }
        model.addExactlyOne(choose)
        for ((dx, dy) in diamond(0, 0, radius)) {
            if (dx == 0 && dy == 0) continue
            val c = (a.x + dx) to (a.y + dy)
            if (c !in zone) continue
            val sum = occupancy(c)
            patterns.forEachIndexed { p, pattern -> if ((dx to dy) !in pattern) sum.addTerm(choose[p], -1) }
            model.addEquality(sum.build(), 0L)
        }
    }
    // Trong các vùng đầy có ít nhất fullTwo refiner cần từ hai loại center, fullThree refiner cần ba loại. Chỉ đếm được
    // khi mọi amp phải đầy đều cố định.
    val fullFree = freeAmps.any { (it.piece.id to it.piece.level) in (zoneCapacity ?: emptyMap()) }
    if (fullFixed.isNotEmpty() && !fullFree && (fullTwo > 0 || fullThree > 0)) {
        val fullCells = fullFixed.flatMap { a -> diamond(a.x, a.y, a.piece.radius) }.filter { it in zone }.toSet()
        for ((least, minNeeds) in listOf(fullTwo to 2, fullThree to 3)) {
            if (least <= 0) continue
            val count = LinearExpr.newBuilder()
            for (k in refiners.indices) {
                if (Integer.bitCount(refiners[k].first.needMask) < minNeeds) continue
                for (c in fullCells) r[k][c]?.let(count::add)
            }
            model.addGreaterOrEqual(count.build(), least.toLong())
        }
    }

    // Refiner chỉ đặt được ở ô nằm trong vùng của một amp.
    for (c in zone) {
        if (amps.any { abs(it.x - c.first) + abs(it.y - c.second) <= it.piece.radius }) continue
        val sources = ArrayList<BoolVar>()
        freeAmps.forEachIndexed { i, f ->
            for (p in diamond(c.first, c.second, f.piece.radius)) amp[i][p]?.let(sources::add)
        }
        for (k in refiners.indices) model.addBoolOr(sources).onlyEnforceIf(r[k].getValue(c))
    }

    if (minGain != null) {
        val gain = LinearExpr.newBuilder()
        for (c in zone) {
            val factor = amps.filter { abs(it.x - c.first) + abs(it.y - c.second) <= it.piece.radius }.maxOfOrNull { it.piece.value } ?: continue
            for (k in refiners.indices) {
                val coefficient = ceil(refiners[k].first.value * (factor - 1) * GAIN_SCALE).toLong()
                if (coefficient > 0) gain.addTerm(r[k].getValue(c), coefficient)
            }
        }
        model.addGreaterOrEqual(gain.build(), floor(minGain * GAIN_SCALE).toLong() - 1)
    }

    // Bỏ hoán vị giữa các amp tự do giống nhau: xếp theo thứ tự ô.
    val order = HashMap<Pair<Int, Int>, Long>()
    cells.sortedWith(compareBy({ it.second }, { it.first })).forEachIndexed { i, c -> order[c] = i.toLong() }
    for (i in freeAmps.indices) for (j in i + 1 until freeAmps.size) {
        val a = freeAmps[i]
        val b = freeAmps[j]
        if (a.piece.id != b.piece.id || a.x0 != b.x0 || a.y0 != b.y0 || a.x1 != b.x1 || a.y1 != b.y1) continue
        val diff = LinearExpr.newBuilder()
        for ((p, v) in amp[i]) diff.addTerm(v, order.getValue(p))
        for ((p, v) in amp[j]) diff.addTerm(v, -order.getValue(p))
        model.addLessOrEqual(diff.build(), -1L)
    }

    for (k in refiners.indices) for (c in zone) for (t in 0 until 3) {
        if ((refiners[k].first.needMask shr t) and 1 == 0) continue
        val options = sides.mapNotNull { (ox, oy) -> cen[t][(c.first + ox) to (c.second + oy)] }
        model.addBoolOr(options).onlyEnforceIf(r[k].getValue(c))
    }

    // Mỗi center loại t kích hoạt tối đa số refiner cần t nằm kề nó, nên tổng số đó trên các center loại t phải
    // không nhỏ hơn số refiner cần t. Đúng với mọi bố cục; thêm vào để cận LP chặt hơn.
    for (t in 0 until 3) {
        val needing = refiners.indices.filter { (refiners[it].first.needMask shr t) and 1 == 1 }
        val demand = needing.sumOf { refiners[it].second }.toLong()
        val served = LinearExpr.newBuilder()
        for (c in cells) {
            val u = model.newIntVar(0, 4, "")
            model.addLessOrEqual(LinearExpr.newBuilder().add(u).addTerm(cen[t].getValue(c), -4).build(), 0L)
            val around = LinearExpr.newBuilder().add(u)
            for ((ox, oy) in sides) {
                val n = (c.first + ox) to (c.second + oy)
                for (k in needing) r[k][n]?.let { around.addTerm(it, -1) }
            }
            model.addLessOrEqual(around.build(), 0L)
            served.add(u)
        }
        model.addGreaterOrEqual(served.build(), demand)
        model.addGreaterOrEqual(LinearExpr.sum(cen[t].values.toTypedArray()), (demand + 3) / 4)

        // Lãng phí của loại t: 4 x (số center loại t) - (số refiner cần t) bằng tổng số cạnh của center loại t không
        // kề refiner cần t, cộng số lần một refiner cần t kề thừa center loại t. Mỗi thành phần được chặn dưới bằng
        // biến riêng, để solver suy ra ngay ở từng ô khi lãng phí còn lại bằng 0.
        fun needT(n: Pair<Int, Int>) = needing.mapNotNull { r[it][n] }
        val waste = LinearExpr.newBuilder()
        for (c in cells) {
            val arms = model.newIntVar(0, 4, "")
            val bound = LinearExpr.newBuilder().add(arms).addTerm(cen[t].getValue(c), -4)
            for ((ox, oy) in sides) for (v in needT((c.first + ox) to (c.second + oy))) bound.add(v)
            model.addGreaterOrEqual(bound.build(), 0L)
            waste.add(arms)
        }
        for (n in zone) {
            val need = needT(n)
            if (need.isEmpty()) continue
            val over = model.newIntVar(0, 3, "")
            val bound = LinearExpr.newBuilder().add(over).add(5L)
            for ((ox, oy) in sides) cen[t][(n.first + ox) to (n.second + oy)]?.let { bound.addTerm(it, -1) }
            for (v in need) bound.addTerm(v, -4)
            model.addGreaterOrEqual(bound.build(), 0L)
            waste.add(over)
        }
        for (v in cen[t].values) waste.addTerm(v, -4)
        model.addLessOrEqual(waste.build(), -demand)
    }

    val total = LinearExpr.sum(cen.flatMap { it.values }.toTypedArray())
    if (maxCenters != null) model.addLessOrEqual(total, maxCenters.toLong())
    if (keepRefiners == null) {
        model.minimize(total)
    } else {
        // Giữ được càng nhiều refiner ở đúng ô cũ (cùng loại, cùng cấp) càng tốt; số center chỉ bị chặn bởi maxCenters.
        val kept = keepRefiners.mapNotNull { p ->
            val k = refiners.indexOfFirst { it.first.id == p.id && it.first.level == p.level }
            if (k < 0) null else r[k][p.x to p.y]
        }
        model.maximize(LinearExpr.sum(kept.toTypedArray()))
    }

    onModel?.invoke(model)
    val solver = CpSolver()
    solver.parameters.maxTimeInSeconds = seconds
    solver.parameters.numWorkers = workers
    val status = solver.solve(model)
    var layout: Layout? = null
    if (status == CpSolverStatus.OPTIMAL || status == CpSolverStatus.FEASIBLE) {
        val placed = ArrayList<PlacedPiece>()
        val centers = ArrayList<PlacedCenter>()
        for (a in amps) placed.add(PlacedPiece(a.x, a.y, a.piece.id, a.piece.level))
        freeAmps.forEachIndexed { i, f ->
            for ((p, v) in amp[i]) if (solver.booleanValue(v)) placed.add(PlacedPiece(p.first, p.second, f.piece.id, f.piece.level))
        }
        for (k in refiners.indices) for ((c, v) in r[k]) {
            if (solver.booleanValue(v)) placed.add(PlacedPiece(c.first, c.second, refiners[k].first.id, refiners[k].first.level))
        }
        for (t in 0 until 3) for ((c, v) in cen[t]) if (solver.booleanValue(v)) centers.add(PlacedCenter(c.first, c.second, t))
        layout = Layout(placed, centers)
    }
    return FixedAmpsResult(status.name, solver.objectiveValue(), solver.bestObjectiveBound(), solver.wallTime(), layout)
}
