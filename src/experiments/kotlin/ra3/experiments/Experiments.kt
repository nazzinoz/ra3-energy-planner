// Thí nghiệm về số process center ít nhất bằng OR-Tools CP-SAT. Chạy:
//
//   .\gradlew.bat experiment --args="free <cấp> <mốc> <rộng> <cao> <giây>"
//   .\gradlew.bat experiment --args="offsets <cấp> <mốc> <depth> <giây mỗi trường hợp> [dx dy]"
//   .\gradlew.bat experiment --args="fixed <cấp> <giây> [max=<số center>] [out=<file>] <id:x:y>... [id@x0:y0:x1:y1]..."
//   .\gradlew.bat experiment --args="sweep <cấp> <số center> <giây mỗi cách> <số lượt song song> <luồng mỗi lượt> [count]"
//   .\gradlew.bat experiment --args="centersweep <cấp> [noreduce]"
//   .\gradlew.bat experiment --args="ampreduce <cấp> <mốc> <vòng lặp> [r=<lượt>] [k=<vòng>] [s=<số seed>] <id:x:y>..."
//   .\gradlew.bat experiment --args="rank <cấp> <số center>"
//   .\gradlew.bat experiment --args="screen <cấp> <số center> <mốc> <vòng lặp> <số mẫu>"
//
// centersweep, ampreduce, rank, screen: thử bước giảm center của server (CenterSweep.kt) mà không qua server; rank và
// screen đọc kết quả sweep trong .local để xem cách đặt khả thi đứng ở đâu khi xếp theo bộ lọc hay theo anneal ngắn.
//
// fixed: số center ít nhất ở năng lượng tối ưu của cấp 8 hoặc 10 với amp đặt cố định (FixedAmps.kt), in bố cục
// tìm được và ghi ra file nếu có out=. sweep: kiểm tra mọi cách đặt amp (AmpSweep.kt), README mục Số center ít nhất.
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
import ra3.AmpFilter
import ra3.AmpSpot
import ra3.BUILDINGS
import ra3.BuildingInput
import ra3.FullZoneFilter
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
        "fixed" -> fixedMain(args.drop(1))
        "sweep" -> sweepMain(args.drop(1))
        "ampreduce" -> ampReduceMain(args.drop(1))
        "rank" -> rankMain(args.drop(1))
        "screen" -> screenMain(args.drop(1))
        "centersweep" -> centerSweepMain(args.drop(1))
        else -> println("lệnh không có, xem đầu file Experiments.kt")
    }
}

// Các refiner phải nằm trong vùng amp khi năng lượng đạt mức tối ưu đã chứng minh của cấu hình mặc định. Cấp 10
// tối ưu bằng mức trần nên là mọi refiner. Cấp 8 tối ưu 4212 theo cận zone-capacity: các vùng nhận đúng 50 refiner,
// và 4 refiner ngoài vùng phải là 4 refiner năng lượng gốc thấp nhất, tức 4 Wood Refiner. Bỏ 4 cái đó ra khỏi bài
// toán thì số center chỉ có thể giảm, nên cận dưới tính trên phần còn lại vẫn đúng.
fun coveredPieces(baseLevel: Int): List<Piece> {
    val pieces = defaultPieces(baseLevel)
    return when (baseLevel) {
        10 -> pieces
        8 -> {
            var dropped = 0
            pieces.filter { !(it.id == "wood" && dropped < 4).also { drop -> if (drop) dropped++ } }
        }
        else -> error("chỉ viết cho cấp 8 và cấp 10")
    }
}

// Cấp 8 ở 4212: các vùng nhận đúng 50 refiner bằng tổng sức chứa, nên vùng nào cũng chứa đúng sức chứa (10 với bán
// kính 2, 20 với bán kính 3); refiner nằm trong hai vùng sẽ làm một vùng vượt sức chứa.
fun zoneCapacityFor(baseLevel: Int): Map<Int, Int>? = if (baseLevel == 8) mapOf(2 to 10, 3 to 20) else null

fun fullZoneFactory(baseLevel: Int, pieces: List<Piece>, radii: IntArray, maxCenters: Int, demand: Int): (() -> (Array<AmpSpot>) -> Boolean)? {
    val capacity = zoneCapacityFor(baseLevel) ?: return null
    val two = pieces.count { it.kind == Kind.REFINER && Integer.bitCount(it.needMask) >= 2 }
    val three = pieces.count { it.kind == Kind.REFINER && Integer.bitCount(it.needMask) == 3 }
    return {
        val filter = FullZoneFilter(radii, capacity, two, three, 4 * maxCenters - demand)
        val check: (Array<AmpSpot>) -> Boolean = { filter.passes(it) }
        check
    }
}

// sweep <cấp> <số center> <giây mỗi cách> <số lượt song song> <luồng mỗi lượt> [count]: kiểm tra mọi cách đặt amp
// (AmpSweep.kt) xem có bố cục nào đạt năng lượng tối ưu với không quá <số center> center. count thì chỉ đếm số cách
// qua bộ lọc.
private fun sweepMain(args: List<String>) {
    val baseLevel = args[0].toInt()
    val maxCenters = args[1].toInt()
    val pieces = coveredPieces(baseLevel)
    val refiners = pieces.count { it.kind == Kind.REFINER }
    val demand = pieces.filter { it.kind == Kind.REFINER }.sumOf { Integer.bitCount(it.needMask) }
    val radii = intArrayOf(3, 2)
    val counts = intArrayOf(pieces.count { it.kind == Kind.AMP && it.radius == 3 }, pieces.count { it.kind == Kind.AMP && it.radius == 2 })
    val log: (String) -> Unit = { synchronized(System.out) { println(it) } }
    log("cấp $baseLevel, ${refiners} refiner trong vùng, nhu cầu $demand, tối đa $maxCenters center")
    if (baseLevel == 10) {
        // Kiểm tra bộ lọc với cách đặt amp của bố cục 25 center đã biết: phải qua ở 25 và bị loại ở 24.
        val known = arrayOf(AmpSpot(0, 4, 6), AmpSpot(0, 8, 10), AmpSpot(1, 12, 13), AmpSpot(1, 5, 14), AmpSpot(1, 9, 16))
        log("bố cục 25 center đã biết: qua bộ lọc 25 = ${AmpFilter(radii, refiners, 25, demand).passes(known)}, " +
            "qua bộ lọc 24 = ${AmpFilter(radii, refiners, 24, demand).passes(known)}")
    }
    if (baseLevel == 8) {
        // Cách đặt amp của bố cục 27 center đã biết phải qua bộ lọc ở 27.
        val known = arrayOf(AmpSpot(0, 7, 7), AmpSpot(1, 11, 4), AmpSpot(1, 11, 10), AmpSpot(1, 14, 13))
        val full = FullZoneFilter(radii, zoneCapacityFor(8)!!, pieces.count { Integer.bitCount(it.needMask) >= 2 },
            pieces.count { Integer.bitCount(it.needMask) == 3 }, 4 * 27 - demand)
        log("mẫu vùng đầy: bán kính 2 có ${full.patternCount(2)}, bán kính 3 có ${full.patternCount(3)}")
        log("bố cục 27 center đã biết: qua bộ lọc 27 = ${AmpFilter(radii, refiners, 27, demand).passes(known) && full.passes(known)}, " +
            "cận lãng phí ${full.bestBound / 6.0} (lãng phí thật ${4 * 27 - demand})")
    }
    // Danh sách cách đặt qua bộ lọc ghi ra .local để lần sau khỏi liệt kê lại; kết quả từng cách ghi vào file riêng.
    val configFile = java.io.File(".local/sweep-$baseLevel-$maxCenters-configs.txt")
    val configs = if (configFile.exists()) configFile.readLines().filter { it.isNotBlank() }.map(::parseConfigSpec)
    else sweepCandidates(radii, counts, refiners, maxCenters, demand, log, fullZoneFactory(baseLevel, pieces, radii, maxCenters, demand)).also { list ->
        configFile.writeText(list.joinToString("\n", postfix = "\n") { configSpec(it) })
    }
    log("${configs.size} cách đặt amp cần giải (${configFile.path})")
    if (args.getOrNull(5) == "count") return
    val resultFile = java.io.File(".local/sweep-$baseLevel-$maxCenters-results.txt")
    val (feasible, unknown) = sweepSolve(pieces, configs, maxCenters, args[2].toDouble(), args[3].toInt(), args[4].toInt(), resultFile,
        zoneCapacityFor(baseLevel), log)
    log("khả thi $feasible, chưa giải xong $unknown")
    if (feasible == 0 && unknown == 0) log("mọi bố cục đạt năng lượng tối ưu cần hơn $maxCenters center")
}

// rank <cấp> <số center>: in số liệu bộ lọc của từng cách đặt trong .local/sweep-<cấp>-<số center>-configs.txt kèm
// kết quả CP-SAT trong ...-results.txt, để xem cách khả thi đứng ở đâu khi xếp theo số liệu.
private fun rankMain(args: List<String>) {
    val baseLevel = args[0].toInt()
    val maxCenters = args[1].toInt()
    val pieces = coveredPieces(baseLevel)
    val refiners = pieces.count { it.kind == Kind.REFINER }
    val demand = pieces.filter { it.kind == Kind.REFINER }.sumOf { Integer.bitCount(it.needMask) }
    val radii = intArrayOf(3, 2)
    val status = java.io.File(".local/sweep-$baseLevel-$maxCenters-results.txt").readLines().filter { "\t" in it }
        .associate { it.substringAfter("\t") to it.substringBefore("\t") }
    val fullFilter = zoneCapacityFor(baseLevel)?.let { cap ->
        FullZoneFilter(radii, cap, pieces.count { Integer.bitCount(it.needMask) >= 2 }, pieces.count { Integer.bitCount(it.needMask) == 3 }, 4 * maxCenters - demand)
    }
    println("status\tminN\tshare\tfullBound\tg0\tcovered\tcells\tg0Out\tspec")
    for (line in java.io.File(".local/sweep-$baseLevel-$maxCenters-configs.txt").readLines().filter { it.isNotBlank() }) {
        val spots = parseConfigSpec(line).spots.toTypedArray()
        var minN = -1
        for (n in (demand + 3) / 4..maxCenters) if (AmpFilter(radii, refiners, n, demand).passes(spots)) { minN = n; break }
        val f = AmpFilter(radii, refiners, maxCenters, demand)
        f.passes(spots)
        val fb = fullFilter?.let { it.passes(spots); it.bestBound } ?: -1
        println("${status[line] ?: "?"}\t$minN\t${f.shareBound}\t$fb\t${f.g0}\t${f.covered}\t${f.cells}\t${f.g0Out}\t$line")
    }
}

// centersweep <cấp> [noreduce]: cấu hình mặc định, packZones rồi reduceCenters rồi sweepCenters như server làm khi không có kết
// quả đã lưu, in tiến độ và thời gian từng bước.
private fun centerSweepMain(args: List<String>) {
    val baseLevel = args[0].toInt()
    val stage = defaultStage(baseLevel)
    val buildings = BUILDINGS.filter { isUnlocked(it, baseLevel, stage) }
        .map { BuildingInput(it.id, deployLimit(it, baseLevel), maxBuildingLevel(it, baseLevel)) }
    val input = Input(baseLevel, stage, buildings)
    val pieces = toPieces(input)
    var t = System.nanoTime()
    fun lap(): String { val now = System.nanoTime(); val s = (now - t) / 1e9; t = now; return "%.1fs".format(s) }
    val packed = ra3.packZones(pieces) ?: run { println("packZones không ra"); return }
    println("packZones: ${evaluateLayout(packed).energy}, ${packed.centers.size} center, ${lap()}")
    // noreduce: bỏ qua reduceCenters, để thử sweepCenters từ một bố cục còn nhiều center.
    val reduced = if ("noreduce" in args) ra3.minimizeCenters(packed) else ra3.reduceCenters(packed)
    val energy = evaluateLayout(reduced).energy
    val lowerBound = ra3.centerLowerBound(input, energy)
    println("reduceCenters: $energy, ${reduced.centers.size} center, cận dưới $lowerBound, ${lap()}")
    val result = ra3.sweepCenters(pieces, reduced, lowerBound, 20 * 60_000L,
        onProgress = { println("  tiến độ: mức ${it.limit}, ${it.tried}/${it.candidates}, ${it.centers} center, ${lap()}") },
        onBetter = { println("  tốt hơn: ${it.centers.size} center, năng lượng ${evaluateLayout(it).energy}, ${lap()}") })
    val check = evaluateLayout(result)
    println("kết quả: ${result.centers.size} center, năng lượng ${check.energy}, refiner tắt ${check.inactive}")
    layoutToText(result).forEach(::println)
}

// screen <cấp> <số center> <mốc> <vòng lặp> <số mẫu không khả thi>: chạy một lượt anneal ngắn (một luồng) cho mọi cách
// khả thi trong ...-results.txt và một mẫu các cách không khả thi, in số center mỗi cách ra được.
private fun screenMain(args: List<String>) {
    val baseLevel = args[0].toInt()
    val maxCenters = args[1].toInt()
    val target = args[2].toDouble()
    val iterations = args[3].toInt()
    val sample = args[4].toInt()
    val pieces = defaultPieces(baseLevel)
    val ampPieces = pieces.filter { it.kind == Kind.AMP }
    val byRadius = ampPieces.groupBy { it.radius }
    val lines = java.io.File(".local/sweep-$baseLevel-$maxCenters-results.txt").readLines().filter { "\t" in it }
    val feasible = lines.filter { !it.startsWith("INFEASIBLE") }.map { "OK\t" + it.substringAfter("\t") }
    val infeasible = lines.filter { it.startsWith("INFEASIBLE") }.shuffled(java.util.Random(1)).take(sample).map { "NO\t" + it.substringAfter("\t") }
    val pool = java.util.concurrent.Executors.newFixedThreadPool(Runtime.getRuntime().availableProcessors())
    val start = System.nanoTime()
    val futures = (feasible + infeasible).map { line ->
        pool.submit<String> {
            val config = parseConfigSpec(line.substringAfter("\t"))
            val radii = intArrayOf(3, 2)
            val minX = config.spots.minOf { it.x - radii[it.type] - 1 }
            val minY = config.spots.minOf { it.y - radii[it.type] - 1 }
            val amps = config.spots.map { s -> val p = byRadius.getValue(radii[s.type])[0]; PlacedPiece(s.x - minX, s.y - minY, p.id, p.level) }
            val counts = (0 until 2).map { seed ->
                ra3.reduceCentersAtAmps(pieces, amps, ra3.denseCenters(amps), target, restarts = 1, rounds = 1, iterations = iterations,
                    timeLimitMs = 600_000, seed = seed)?.centers?.size ?: 99
            }
            "${line.substringBefore("\t")}\t${counts.min()}\t${counts.joinToString(",")}\t${line.substringAfter("\t")}"
        }
    }
    val results = futures.map { it.get() }
    pool.shutdown()
    results.sortedBy { it.split("\t")[1].toInt() }.forEach(::println)
    println("%.1fs".format((System.nanoTime() - start) / 1e9))
}

// ampreduce <cấp> <mốc> <vòng lặp> <id:x:y>...: chạy reduceCentersAtAmps với amp cố định (toạ độ tương đối, tự dời
// vào lưới), xuất phát từ denseCenters. Thử xem anneal không dùng CP-SAT có ra được số center ít nhất không.
private fun ampReduceMain(args: List<String>) {
    val baseLevel = args[0].toInt()
    val target = args[1].toDouble()
    val iterations = args[2].toInt()
    val pieces = defaultPieces(baseLevel)
    val ampPieces = pieces.filter { it.kind == Kind.AMP }
    fun opt(name: String, default: Int) = args.firstOrNull { it.startsWith("$name=") }?.substringAfter("=")?.toInt() ?: default
    val restarts = opt("r", 16)
    val rounds = opt("k", 3)
    val seeds = opt("s", 1)
    val specs = args.drop(3).filter { "=" !in it }.map { val (id, x, y) = it.split(":"); Triple(ampPieces.first { p -> p.id == id }, x.toInt(), y.toInt()) }
    val minX = specs.minOf { it.second - it.first.radius - 1 }
    val minY = specs.minOf { it.third - it.first.radius - 1 }
    val amps = specs.map { PlacedPiece(it.second - minX, it.third - minY, it.first.id, it.first.level) }
    for (seed in 0 until seeds) {
        val start = System.nanoTime()
        val layout = ra3.reduceCentersAtAmps(pieces, amps, ra3.denseCenters(amps), target, restarts = restarts, rounds = rounds,
            iterations = iterations, timeLimitMs = 600_000, seed = seed)
        val seconds = (System.nanoTime() - start) / 1e9
        if (layout == null) { println("seed $seed: không xếp được, %.1fs".format(seconds)); continue }
        val evaluation = evaluateLayout(layout)
        println("seed $seed: ${layout.centers.size} center, năng lượng ${evaluation.energy}, refiner tắt ${evaluation.inactive}, %.1fs".format(seconds))
        if (seeds == 1) layoutToText(layout).forEach(::println)
    }
}

// fixed <cấp> <giây> <id:x:y>...: số center ít nhất ở năng lượng tối ưu (coveredPieces) với amp đặt cố định.
private fun fixedMain(args: List<String>) {
    val pieces = coveredPieces(args[0].toInt())
    val seconds = args[1].toDouble()
    val ampPieces = pieces.filter { it.kind == Kind.AMP }
    val maxCenters = args.firstOrNull { it.startsWith("max=") }?.substringAfter("=")?.toInt()
    val amps = args.drop(2).filter { ":" in it && "@" !in it }.map { spec ->
        val (id, x, y) = spec.split(":")
        PlacedAmp(x.toInt(), y.toInt(), ampPieces.first { it.id == id })
    }
    // id@x0:y0:x1:y1 là amp tự do trong khung.
    val freeAmps = args.drop(2).filter { "@" in it }.map { spec ->
        val (id, box) = spec.split("@")
        val (x0, y0, x1, y1) = box.split(":").map { it.toInt() }
        FreeAmp(ampPieces.first { it.id == id }, x0, y0, x1, y1)
    }
    val result = fixedAmpsBound(pieces, amps, seconds, workers = 16, maxCenters = maxCenters, freeAmps = freeAmps,
        zoneCapacity = zoneCapacityFor(args[0].toInt()))
    println("${result.status}, tốt nhất ${result.objective}, cận dưới ${result.bound}, ${"%.1f".format(result.seconds)}s")
    val layout = result.layout ?: return
    // Dời bố cục vào lưới thật (cách mép 1 ô) nếu vừa, rồi kiểm tra lại bằng evaluateLayout.
    val minX = (layout.pieces.map { it.x } + layout.centers.map { it.x }).min()
    val minY = (layout.pieces.map { it.y } + layout.centers.map { it.y }).min()
    val moved = Layout(
        layout.pieces.map { PlacedPiece(it.x - minX, it.y - minY, it.id, it.level) },
        layout.centers.map { PlacedCenter(it.x - minX, it.y - minY, it.type) },
    )
    val evaluation = evaluateLayout(moved)
    println("kiểm tra lại: năng lượng ${evaluation.energy}, refiner tắt ${evaluation.inactive}, ${moved.centers.size} center")
    layoutToText(moved).forEach(::println)
    val json = buildString {
        append("{\"layout\":{\"pieces\":[")
        append(moved.pieces.joinToString(",") { "{\"x\":${it.x},\"y\":${it.y},\"id\":\"${it.id}\",\"level\":${it.level}}" })
        append("],\"centers\":[")
        append(moved.centers.joinToString(",") { "{\"x\":${it.x},\"y\":${it.y},\"type\":${it.type}}" })
        append("]}}")
    }
    args.firstOrNull { it.startsWith("out=") }?.let { java.io.File(it.substringAfter("=")).writeText(json) }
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
