// Thí nghiệm về số process center ít nhất bằng OR-Tools CP-SAT. Chạy:
//
//   .\gradlew.bat experiment --args="free <cấp> <mốc> <rộng> <cao> <giây>"
//   .\gradlew.bat experiment --args="offsets <cấp> <mốc> <depth> <giây mỗi trường hợp> [dx dy]"
//
// free: tìm bố cục ít center nhất của cấu hình mặc định một cấp, năng lượng không thấp hơn mốc, trên cửa sổ
// rộng x cao với amp đặt tự do. Kết quả là một bố cục có thật (kiểm tra lại bằng evaluateLayout), nhưng cận
// dưới solver báo ra không dùng làm chứng minh được vì cửa sổ giới hạn chỗ đặt.
//
// offsets: cận dưới theo từng vị trí lệch của hai amp (OffsetBound.kt), chỉ cho cấu hình có đúng 2 amp. Không
// truyền dx dy thì duyệt mọi vị trí lệch và in cận dưới chung, đúng với mọi bố cục đạt mốc.
//
// CP-SAT chạy trên mọi nhân và tốn nhiều RAM; lượt free dài nên chạy trong cửa sổ riêng.
package ra3.experiments

import com.google.ortools.Loader
import com.google.ortools.sat.BoolVar
import com.google.ortools.sat.CpModel
import com.google.ortools.sat.CpSolver
import com.google.ortools.sat.CpSolverSolutionCallback
import com.google.ortools.sat.LinearExpr
import ra3.BUILDINGS
import ra3.BuildingInput
import ra3.Input
import ra3.Kind
import ra3.Layout
import ra3.Piece
import ra3.PlacedCenter
import ra3.PlacedPiece
import ra3.defaultStage
import ra3.deployLimit
import ra3.evaluateLayout
import ra3.isUnlocked
import ra3.layoutToText
import ra3.maxBuildingLevel
import ra3.toPieces
import kotlin.math.abs

fun defaultPieces(baseLevel: Int): List<Piece> {
    val stage = defaultStage(baseLevel)
    val buildings = BUILDINGS.filter { isUnlocked(it, baseLevel, stage) }
        .map { BuildingInput(it.id, deployLimit(it, baseLevel), maxBuildingLevel(it, baseLevel)) }
    return toPieces(Input(baseLevel, stage, buildings))
}

fun main(args: Array<String>) {
    Loader.loadNativeLibraries()
    when (args.firstOrNull()) {
        "free" -> freeMain(args.drop(1))
        "offsets" -> offsetsMain(args.drop(1))
        else -> println("cần lệnh free hoặc offsets, xem đầu file Experiments.kt")
    }
}

private fun offsetsMain(args: List<String>) {
    val baseLevel = args[0].toInt()
    val target = args[1].toDouble()
    val depth = args[2].toInt()
    val seconds = args[3].toDouble()
    // Mỗi vị trí lệch đưa được về dx >= dy >= 0 bằng phép xoay hay lật. Hai amp cách nhau từ 2 x depth + 2 bước
    // trở lên thì hai phần xét từng ô không chạm nhau, mô hình giống hệt nhau với mọi khoảng cách như vậy, nên
    // một trường hợp đại diện phủ hết các trường hợp xa.
    val far = 2 * depth + 2
    val offsets = if (args.size >= 6) listOf(args[4].toInt() to args[5].toInt())
    else (1 until far).flatMap { d -> (0..d / 2).map { dy -> d - dy to dy } } + listOf(far to 0)
    val pieces = defaultPieces(baseLevel)
    println("cấp $baseLevel, mốc $target, depth $depth")
    var proven = Double.POSITIVE_INFINITY
    var complete = true
    for ((dx, dy) in offsets) {
        val result = offsetBound(pieces, target, dx, dy, depth, seconds, workers = 8)
        val label = if (dx + dy >= far) "d>=$far" else "d=${dx + dy}"
        println("(%d,%d) %s: %s, tốt nhất %.0f, cận dưới %.0f, %.1fs".format(dx, dy, label, result.status, result.objective, result.bound, result.seconds))
        when (result.status) {
            "INFEASIBLE" -> {}
            "OPTIMAL", "FEASIBLE" -> proven = minOf(proven, Math.ceil(result.bound - 1e-6))
            else -> complete = false
        }
    }
    if (args.size < 6) {
        if (complete && proven.isInfinite()) println("không vị trí nào của hai amp đạt được mốc")
        else if (complete) println("cận dưới cho mọi vị trí của hai amp: %.0f center".format(proven))
        else println("có trường hợp chưa giải xong (UNKNOWN), chưa có cận dưới chung")
    }
}

private class RefinerGroup(val id: String, val level: Int, val value: Double, val needMask: Int, val count: Int)
private class AmpGroup(val id: String, val level: Int, val factor: Double, val radius: Int, val count: Int)

private fun freeMain(args: List<String>) {
    val baseLevel = args[0].toInt()
    val target = args[1].toDouble()
    val width = args[2].toInt()
    val height = args[3].toInt()
    val seconds = args[4].toDouble()

    val pieces = defaultPieces(baseLevel)
    val refiners = pieces.filter { it.kind == Kind.REFINER }.groupBy { it.id to it.level }
        .map { (key, list) -> RefinerGroup(key.first, key.second, list[0].value, list[0].needMask, list.size) }
    val amps = pieces.filter { it.kind == Kind.AMP }.groupBy { it.id to it.level }
        .map { (key, list) -> AmpGroup(key.first, key.second, list[0].value, list[0].radius, list.size) }
    val baseEnergy = refiners.sumOf { it.value * it.count }
    println("cấp $baseLevel, mốc $target, cửa sổ ${width}x$height")

    val cells = width * height
    fun x(c: Int) = c % width
    fun y(c: Int) = c / width
    fun neighbors(c: Int) = listOf(-1 to 0, 1 to 0, 0 to -1, 0 to 1).mapNotNull { (dx, dy) ->
        val nx = x(c) + dx
        val ny = y(c) + dy
        if (nx in 0 until width && ny in 0 until height) ny * width + nx else null
    }

    val model = CpModel()
    val r = Array(refiners.size) { k -> Array(cells) { c -> model.newBoolVar("r${k}_$c") } }
    val a = Array(amps.size) { g -> Array(cells) { c -> model.newBoolVar("a${g}_$c") } }
    val cen = Array(3) { t -> Array(cells) { c -> model.newBoolVar("c${t}_$c") } }

    for (c in 0 until cells) {
        model.addAtMostOne(refiners.indices.map { r[it][c] } + amps.indices.map { a[it][c] } + (0 until 3).map { cen[it][c] })
    }
    for (k in refiners.indices) model.addEquality(LinearExpr.sum(r[k]), refiners[k].count.toLong())
    for (g in amps.indices) model.addEquality(LinearExpr.sum(a[g]), amps[g].count.toLong())
    // Bỏ đối xứng tịnh tiến: một amp cố định ở giữa cửa sổ.
    model.addEquality(a[0][(height / 2) * width + width / 2], 1L)

    for (k in refiners.indices) for (c in 0 until cells) for (t in 0 until 3) {
        if ((refiners[k].needMask shr t) and 1 == 0) continue
        model.addBoolOr(neighbors(c).map { cen[t][it] }).onlyEnforceIf(r[k][c])
    }

    // Năng lượng nhân 100 cho thành số nguyên. Với mỗi mức hệ số l, covered chỉ bật được khi ô nằm trong vùng
    // của một amp có hệ số không thấp hơn mức đó; refiner ở ô đó được cộng thêm value * (f_l - f_{l-1}).
    val factors = amps.map { it.factor }.distinct().sorted()
    val energy = LinearExpr.newBuilder()
    for ((l, f) in factors.withIndex()) {
        val previous = if (l == 0) 1.0 else factors[l - 1]
        for (c in 0 until cells) {
            val covered = model.newBoolVar("z${l}_$c")
            val sources = LinearExpr.newBuilder()
            for (g in amps.indices) {
                if (amps[g].factor < f) continue
                for (s in 0 until cells) if (abs(x(s) - x(c)) + abs(y(s) - y(c)) <= amps[g].radius) sources.add(a[g][s])
            }
            model.addLessOrEqual(LinearExpr.newBuilder().add(covered).addTerm(sources.build(), -1).build(), 0L)
            for (k in refiners.indices) {
                val gain = Math.round(refiners[k].value * (f - previous) * 100)
                if (gain == 0L) continue
                val both = model.newBoolVar("g${l}_${k}_$c")
                model.addImplication(both, covered)
                model.addImplication(both, r[k][c])
                energy.addTerm(both, gain)
            }
        }
    }
    model.addGreaterOrEqual(energy.build(), Math.round(target * 100) - Math.round(baseEnergy * 100))
    model.minimize(LinearExpr.sum(cen.flatten().toTypedArray<BoolVar>()))

    val solver = CpSolver()
    solver.parameters.maxTimeInSeconds = seconds
    solver.parameters.numWorkers = Runtime.getRuntime().availableProcessors()
    val callback = object : CpSolverSolutionCallback() {
        override fun onSolutionCallback() {
            println("  %.1fs: %d center, cận dưới %.0f".format(wallTime(), objectiveValue().toLong(), bestObjectiveBound()))
        }
    }
    val status = solver.solve(model, callback)
    println("trạng thái $status, ${solver.objectiveValue().toLong()} center, cận dưới ${solver.bestObjectiveBound()}, ${"%.1f".format(solver.wallTime())}s")
    if (solver.objectiveValue().isNaN()) return

    val placed = ArrayList<PlacedPiece>()
    val centers = ArrayList<PlacedCenter>()
    for (c in 0 until cells) {
        for (k in refiners.indices) if (solver.booleanValue(r[k][c])) placed.add(PlacedPiece(x(c), y(c), refiners[k].id, refiners[k].level))
        for (g in amps.indices) if (solver.booleanValue(a[g][c])) placed.add(PlacedPiece(x(c), y(c), amps[g].id, amps[g].level))
        for (t in 0 until 3) if (solver.booleanValue(cen[t][c])) centers.add(PlacedCenter(x(c), y(c), t))
    }
    val layout = Layout(placed, centers)
    val evaluation = evaluateLayout(layout)
    println("kiểm tra lại: năng lượng ${evaluation.energy}, refiner tắt ${evaluation.inactive}, ${centers.size} center")
    layoutToText(layout).forEach(::println)
}
