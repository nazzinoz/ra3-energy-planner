// Thí nghiệm về số process center ít nhất bằng OR-Tools CP-SAT. Chạy:
//
//   .\gradlew.bat experiment --args="free <cấp> <mốc> <rộng> <cao> <giây>"
//   .\gradlew.bat experiment --args="offsets <cấp> <mốc> <depth> <giây mỗi trường hợp> [dx dy]"
//   .\gradlew.bat experiment --args="fixed <cấu hình> <giây> [max=<số center>] [out=<file>] <id:x:y>... [id@x0:y0:x1:y1]..."
//   .\gradlew.bat experiment --args="sweep <cấu hình> <số center> <giây mỗi cách> <số lượt song song> <luồng mỗi lượt> [count]"
//   .\gradlew.bat experiment --args="centersweep <cấp> [noreduce]"
//   .\gradlew.bat experiment --args="ampreduce <cấp> <mốc> <vòng lặp> [r=<lượt>] [k=<vòng>] [s=<số seed>] [board] [out=<file>] <id:x:y>..."
//   .\gradlew.bat experiment --args="sweeprank"
//
// centersweep, ampreduce: thử bước giảm center của server (CenterSweep.kt) mà không qua server. sweeprank: cách đặt
// amp khả thi đứng hạng mấy trong thứ tự thử của bước đó ở cấp 10.
//
// fixed: số center ít nhất ở năng lượng tối ưu với amp đặt cố định (FixedAmps.kt), in bố cục tìm được và ghi ra file
// nếu có out=. sweep: kiểm tra mọi cách đặt amp (AmpSweep.kt), README mục Số center ít nhất. <cấu hình> của hai lệnh
// này là một cấp căn cứ (cấu hình mặc định của cấp đó) hoặc đường dẫn tới file JSON có baseLevel và buildings, ví dụ
// file kết quả trong .local/results/; file có energy thì năng lượng đó phải bằng cận của coveredAtBound.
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
import kotlinx.serialization.json.jsonObject
import ra3.AmpFilter
import ra3.AmpSpot
import ra3.BUILDINGS
import ra3.BuildingInput
import ra3.CoveredAtBound
import ra3.FullZoneFilter
import ra3.compactJson
import ra3.coveredAtBound
import ra3.double
import ra3.inputKey
import ra3.parseInput
import ra3.zoneCapacity
import ra3.Input
import ra3.Kind
import ra3.Layout
import ra3.Piece
import ra3.PlacedCenter
import ra3.PlacedPiece
import ra3.RECTANGLE
import ra3.boardFor
import ra3.defaultStage
import ra3.deployLimit
import ra3.evaluateLayout
import ra3.isUnlocked
import ra3.layoutToText
import ra3.maxBuildingLevel
import ra3.toPieces
import kotlin.math.abs

fun defaultInput(baseLevel: Int): Input {
    val stage = defaultStage(baseLevel)
    val buildings = BUILDINGS.filter { isUnlocked(it, baseLevel, stage) }
        .map { BuildingInput(it.id, deployLimit(it, baseLevel), maxBuildingLevel(it, baseLevel)) }
    return Input(baseLevel, stage, buildings)
}

fun defaultPieces(baseLevel: Int): List<Piece> = toPieces(defaultInput(baseLevel))

fun main(args: Array<String>) {
    Loader.loadNativeLibraries()
    when (args.firstOrNull()) {
        "free" -> freeMain(args.drop(1))
        "offsets" -> offsetsMain(args.drop(1))
        "fixed" -> fixedMain(args.drop(1))
        "sweep" -> sweepMain(args.drop(1))
        "ampreduce" -> ampReduceMain(args.drop(1))
        "centersweep" -> centerSweepMain(args.drop(1))
        "sweeprank" -> sweepRankMain()
        else -> println("lệnh không có, xem đầu file Experiments.kt")
    }
}

// Bài toán của sweep và fixed: các refiner phải nằm trong vùng amp ở năng lượng tối ưu và các amp đặt vùng đó
// (coveredAtBound). Refiner không chắc nằm trong vùng thì bỏ ra khỏi bài toán: số center chỉ có thể giảm, nên cận
// dưới tính trên phần còn lại vẫn đúng. Amp cùng hệ số nên chỉ phân biệt theo bán kính: loại t có bán kính radii[t]
// (giảm dần) và ghi trong file bằng tên names[t].
class SweepProblem(val label: String, val cover: CoveredAtBound) {
    val pieces = cover.refiners + cover.amps
    val radii = cover.amps.map { it.radius }.distinct().sortedDescending().toIntArray()
    val counts = IntArray(radii.size) { t -> cover.amps.count { it.radius == radii[t] } }
    val names = radii.map { r -> cover.amps.first { it.radius == r }.id }
    val ampPieces = radii.map { r -> cover.amps.first { it.radius == r } }
    val refiners = cover.refiners.size
    val demand = cover.refiners.sumOf { Integer.bitCount(it.needMask) }
    // Bán kính -> sức chứa khi mọi vùng phải đầy, null nếu không.
    val capacity: Map<Int, Int>? = if (cover.fullZones) radii.associateWith { zoneCapacity(it) } else null

    fun typeOf(id: String): Int {
        val radius = cover.amps.firstOrNull { it.id == id }?.radius ?: error("amp $id không có trong bài toán, chỉ có $names")
        return radii.indexOf(radius)
    }
}

// spec là một cấp căn cứ (cấu hình mặc định) hoặc đường dẫn file JSON có baseLevel và buildings. label dùng đặt tên
// file trong .local: số cấp, hoặc inputKey của cấu hình trong file.
fun sweepProblem(spec: String): SweepProblem {
    val level = spec.toIntOrNull()
    val json = if (level == null) compactJson.parseToJsonElement(java.io.File(spec).readText()).jsonObject else null
    val input = if (json == null) defaultInput(level!!) else parseInput(json)
    val cover = coveredAtBound(toPieces(input))
        ?: error("coveredAtBound không áp dụng được: cần mọi amp cùng hệ số, hoặc năng lượng tối ưu bằng mức trần")
    val saved = json?.double("energy")
    if (saved != null && abs(saved - cover.energy) > 1e-6) {
        error("năng lượng trong file ($saved) khác cận ${cover.energy}: cận chưa chứng minh được năng lượng tối ưu")
    }
    return SweepProblem(level?.toString() ?: inputKey(input), cover)
}

fun fullZoneFactory(problem: SweepProblem, maxCenters: Int): (() -> (Array<AmpSpot>) -> Boolean)? {
    val capacity = problem.capacity ?: return null
    val two = problem.cover.refiners.count { Integer.bitCount(it.needMask) >= 2 }
    val three = problem.cover.refiners.count { Integer.bitCount(it.needMask) == 3 }
    return {
        val filter = FullZoneFilter(problem.radii, capacity, two, three, 4 * maxCenters - problem.demand)
        val check: (Array<AmpSpot>) -> Boolean = { filter.passes(it) }
        check
    }
}

// sweep <cấu hình> <số center> <giây mỗi cách> <số lượt song song> <luồng mỗi lượt> [count]: kiểm tra mọi cách đặt
// amp (AmpSweep.kt) xem có bố cục nào đạt năng lượng tối ưu với không quá <số center> center. count thì chỉ đếm số
// cách qua bộ lọc.
private fun sweepMain(args: List<String>) {
    val problem = sweepProblem(args[0])
    val label = problem.label
    val maxCenters = args[1].toInt()
    val pieces = problem.pieces
    val refiners = problem.refiners
    val demand = problem.demand
    val radii = problem.radii
    val log: (String) -> Unit = { synchronized(System.out) { println(it) } }
    log("$label: năng lượng ${problem.cover.energy}, ${refiners} refiner trong vùng, nhu cầu $demand, " +
        "${if (problem.capacity != null) "mọi vùng đầy" else "vùng không cần đầy"}, " +
        "amp ${problem.names.indices.joinToString { "${problem.counts[it]} ${problem.names[it]} bán kính ${radii[it]}" }}, tối đa $maxCenters center")
    if (label == "10") {
        // Kiểm tra bộ lọc với cách đặt amp của bố cục 25 center đã biết: phải qua ở 25 và bị loại ở 24.
        val known = arrayOf(AmpSpot(0, 4, 6), AmpSpot(0, 8, 10), AmpSpot(1, 12, 13), AmpSpot(1, 5, 14), AmpSpot(1, 9, 16))
        log("bố cục 25 center đã biết: qua bộ lọc 25 = ${AmpFilter(radii, refiners, 25, demand).passes(known)}, " +
            "qua bộ lọc 24 = ${AmpFilter(radii, refiners, 24, demand).passes(known)}")
    }
    if (label == "8") {
        // Cách đặt amp của bố cục 27 center đã biết phải qua bộ lọc ở 27.
        val known = arrayOf(AmpSpot(0, 7, 7), AmpSpot(1, 11, 4), AmpSpot(1, 11, 10), AmpSpot(1, 14, 13))
        val full = FullZoneFilter(radii, problem.capacity!!, pieces.count { Integer.bitCount(it.needMask) >= 2 },
            pieces.count { Integer.bitCount(it.needMask) == 3 }, 4 * 27 - demand)
        log("mẫu vùng đầy: bán kính 2 có ${full.patternCount(2)}, bán kính 3 có ${full.patternCount(3)}")
        log("bố cục 27 center đã biết: qua bộ lọc 27 = ${AmpFilter(radii, refiners, 27, demand).passes(known) && full.passes(known)}, " +
            "cận lãng phí ${full.bestBound / 6.0} (lãng phí thật ${4 * 27 - demand})")
    }
    // Danh sách cách đặt qua bộ lọc ghi ra .local để lần sau khỏi liệt kê lại; kết quả từng cách ghi vào file riêng.
    val configFile = java.io.File(".local/sweep-$label-$maxCenters-configs.txt")
    val configs = if (configFile.exists()) configFile.readLines().filter { it.isNotBlank() }.map { parseConfigSpec(it, problem) }
    else sweepCandidates(radii, problem.counts, refiners, maxCenters, demand, log, fullZoneFactory(problem, maxCenters)).also { list ->
        configFile.writeText(list.joinToString("\n", postfix = "\n") { configSpec(it, problem) })
    }
    log("${configs.size} cách đặt amp cần giải (${configFile.path})")
    if (args.getOrNull(5) == "count") return
    val resultFile = java.io.File(".local/sweep-$label-$maxCenters-results.txt")
    val (feasible, unknown) = sweepSolve(problem, configs, maxCenters, args[2].toDouble(), args[3].toInt(), args[4].toInt(), resultFile, log)
    log("khả thi $feasible, chưa giải xong $unknown")
    if (feasible == 0 && unknown == 0) log("mọi bố cục đạt năng lượng tối ưu cần hơn $maxCenters center")
}

// centersweep <cấp> [noreduce]: cấu hình mặc định, packZones rồi reduceCenters rồi sweepCenters trên bản đồ của cấp căn cứ
// như server làm khi không có kết quả đã lưu, in tiến độ và thời gian từng bước.
private fun centerSweepMain(args: List<String>) {
    val baseLevel = args[0].toInt()
    val stage = defaultStage(baseLevel)
    val buildings = BUILDINGS.filter { isUnlocked(it, baseLevel, stage) }
        .map { BuildingInput(it.id, deployLimit(it, baseLevel), maxBuildingLevel(it, baseLevel)) }
    val input = Input(baseLevel, stage, buildings)
    val pieces = toPieces(input)
    val board = boardFor(baseLevel)
    var t = System.nanoTime()
    fun lap(): String { val now = System.nanoTime(); val s = (now - t) / 1e9; t = now; return "%.1fs".format(s) }
    val packed = ra3.packZones(pieces, board) ?: run { println("packZones không ra"); return }
    println("packZones: ${evaluateLayout(packed).energy}, ${packed.centers.size} center, ${lap()}")
    // noreduce: bỏ qua reduceCenters, để thử sweepCenters từ một bố cục còn nhiều center.
    val reduced = if ("noreduce" in args) ra3.minimizeCenters(packed, board) else ra3.reduceCenters(packed, board)
    val energy = evaluateLayout(reduced).energy
    val lowerBound = ra3.centerLowerBound(input, energy)
    println("reduceCenters: $energy, ${reduced.centers.size} center, cận dưới $lowerBound, ${lap()}")
    val result = ra3.sweepCenters(pieces, board, reduced, lowerBound, 20 * 60_000L,
        onProgress = { println("  tiến độ: mức ${it.limit}, ${it.tried}/${it.candidates}, ${it.centers} center, ${lap()}") },
        onBetter = { println("  tốt hơn: ${it.centers.size} center, năng lượng ${evaluateLayout(it).energy}, ${lap()}") })
    val check = evaluateLayout(result)
    println("kết quả: ${result.centers.size} center, năng lượng ${check.energy}, refiner tắt ${check.inactive}")
    layoutToText(result).forEach(::println)
}

// sweeprank: liệt kê danh sách mức 24 của cấp 10 theo đúng thứ tự sweepCenters, in hạng của cách đặt amp trong
// bố cục 24 center đã biết và của các cách OPTIMAL trong .local/sweep-10-24-results.txt, kèm chỗ placeOnBoard chọn.
private fun sweepRankMain() {
    val limit = 24
    val pieces = defaultPieces(10)
    val board = boardFor(10)
    val ampKinds = pieces.filter { it.kind == Kind.AMP }.groupBy { it.id to it.level }.values.map { it[0] to it.size }
    val kindPieces = ampKinds.map { it.first }
    val radii = IntArray(ampKinds.size) { ampKinds[it].first.radius }
    val counts = IntArray(ampKinds.size) { ampKinds[it].second }
    val covered = pieces.filter { it.kind == Kind.REFINER }.map { it.needMask }
    val demand = covered.sumOf { Integer.bitCount(it) }
    val fullZones = covered.size == pieces.filter { it.kind == Kind.AMP }.sumOf { ra3.zoneCapacity(it.radius) }
    val capacity = radii.distinct().associateWith { ra3.zoneCapacity(it) }
    val needTwo = covered.count { Integer.bitCount(it) >= 2 }
    val needThree = covered.count { Integer.bitCount(it) == 3 }
    println("loại amp ${kindPieces.map { it.id }}, bán kính ${radii.toList()}, số lượng ${counts.toList()}, ${covered.size} refiner, nhu cầu $demand, vùng đầy $fullZones")

    class Candidate(val key: String, val room: Int, val covered: Int)
    val found = java.util.concurrent.ConcurrentHashMap<String, Candidate>()
    ra3.AmpConfigEnumerator(radii, counts).forEach(Runtime.getRuntime().availableProcessors()) {
        val filter = AmpFilter(radii, covered.size, limit, demand)
        val full = if (fullZones) FullZoneFilter(radii, capacity, needTwo, needThree, 4 * limit - demand) else null
        val visit: (Array<AmpSpot>) -> Unit = visit@{ spots ->
            if (!filter.passes(spots) || (full != null && !full.passes(spots))) return@visit
            val key = ra3.canonicalKey(spots.map { AmpSpot(it.type, it.x, it.y) })
            found.putIfAbsent(key, Candidate(key, filter.g0 + filter.g0Out, filter.covered))
        }
        visit
    }
    val sorted = found.values.sortedWith(compareBy<Candidate>({ -it.room }, { -it.covered }, { it.key }))
    val rank = sorted.withIndex().associate { it.value.key to it.index + 1 }
    println("${sorted.size} cách đặt qua bộ lọc ở mức $limit")

    fun parse(line: String) = line.trim().split(" ").map { part ->
        val (id, x, y) = part.split(":")
        AmpSpot(kindPieces.indexOfFirst { it.id == id }, x.toInt(), y.toInt())
    }
    fun describe(label: String, spots: List<AmpSpot>) {
        val key = ra3.canonicalKey(spots)
        val r = rank[key]
        val c = found[key]
        println("$label: hạng ${r ?: "không có trong danh sách"}" + (c?.let { ", room ${it.room}, covered ${it.covered}" } ?: ""))
        val (best, open, ties) = rankPlaceOnBoard(spots.toTypedArray(), radii, board)
        println("  placeOnBoard chọn ${best?.joinToString(" ") { "${kindPieces[it.first].id}:${it.second}:${it.third}" }}, $open ô đặt được, $ties chỗ cùng số ô")
    }
    val known = parse("effAmp:25:11 amp:22:7 amp:19:4 amp:23:3 effAmp:27:6")
    describe("bố cục 24 center trên bản đồ", known)
    val (_, knownOpen, _) = rankPlaceOnBoard(known.toTypedArray(), radii, board, fixed = true)
    println("  chỗ đặt của bố cục 24 có $knownOpen ô đặt được")
    val results = java.io.File(".local/sweep-10-24-results.txt").readLines().filter { it.startsWith("OPTIMAL\t") || it.startsWith("FEASIBLE\t") }
    for (line in results) describe("${line.substringBefore("\t")} trên lưới chữ nhật ${line.substringAfter("\t")}", parse(line.substringAfter("\t")))
}

// Chép logic placeOnBoard của CenterSweep.kt: trả về chỗ đặt chọn được, số ô đặt được của nó và số chỗ đặt có cùng số ô.
// fixed: chỉ tính số ô đặt được ở đúng toạ độ truyền vào.
private fun rankPlaceOnBoard(spots: Array<AmpSpot>, radii: IntArray, board: ra3.Board, fixed: Boolean = false): Triple<List<Triple<Int, Int, Int>>?, Int, Int> {
    var best: List<Triple<Int, Int, Int>>? = null
    var bestOpen = -1
    var ties = 0
    val mark = IntArray(ra3.GRID_WIDTH * ra3.GRID_HEIGHT)
    var stamp = 0
    for (s in 0 until (if (fixed) 1 else 8)) {
        val moved = spots.map { p ->
            var x = p.x
            var y = p.y
            if (s and 1 == 1) x = -x
            if (s and 2 == 2) y = -y
            if (s and 4 == 4) { val t = x; x = y; y = t }
            Triple(p.type, x, y)
        }
        val minX = moved.minOf { it.second }
        val maxX = moved.maxOf { it.second }
        val minY = moved.minOf { it.third }
        val maxY = moved.maxOf { it.third }
        val ys = if (fixed) 0..0 else -minY..ra3.GRID_HEIGHT - 1 - maxY
        val xs = if (fixed) 0..0 else -minX..ra3.GRID_WIDTH - 1 - maxX
        for (oy in ys) for (ox in xs) {
            if (moved.any { !board.isOpen(it.second + ox, it.third + oy) }) continue
            stamp++
            var open = 0
            for ((type, ax, ay) in moved) {
                val reach = radii[type] + 1
                for (dy in -reach..reach) for (dx in -reach..reach) {
                    if (abs(dx) + abs(dy) > reach) continue
                    val x = ax + ox + dx
                    val y = ay + oy + dy
                    if (x !in 0 until ra3.GRID_WIDTH || y !in 0 until ra3.GRID_HEIGHT) continue
                    val cell = y * ra3.GRID_WIDTH + x
                    if (mark[cell] == stamp) continue
                    mark[cell] = stamp
                    if (board.open[cell]) open++
                }
            }
            if (open > bestOpen) {
                bestOpen = open
                ties = 1
                best = moved.map { Triple(it.first, it.second + ox, it.third + oy) }
            } else if (open == bestOpen) ties++
        }
    }
    return Triple(best, bestOpen, ties)
}

// ampreduce <cấp> <mốc> <vòng lặp> <id:x:y>...: chạy reduceCentersAtAmps trên lưới chữ nhật với amp cố định (toạ độ
// tương đối, tự dời vào lưới), hoặc trên bản đồ của cấp căn cứ nếu có board, xuất phát từ denseCenters. Thử xem anneal không dùng CP-SAT có ra được số center ít nhất
// mà CP-SAT tìm ra trên cùng lưới không.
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
    // board: chạy trên bản đồ của cấp căn cứ, toạ độ amp là toạ độ tuyệt đối trên bản đồ.
    val onBoard = "board" in args
    val board = if (onBoard) boardFor(baseLevel) else RECTANGLE
    val specs = args.drop(3).filter { ":" in it }.map { val (id, x, y) = it.split(":"); Triple(ampPieces.first { p -> p.id == id }, x.toInt(), y.toInt()) }
    val minX = if (onBoard) 0 else specs.minOf { it.second - it.first.radius - 1 }
    val minY = if (onBoard) 0 else specs.minOf { it.third - it.first.radius - 1 }
    val amps = specs.map { PlacedPiece(it.second - minX, it.third - minY, it.first.id, it.first.level) }
    for (seed in 0 until seeds) {
        val start = System.nanoTime()
        val layout = ra3.reduceCentersAtAmps(pieces, board, amps, ra3.denseCenters(amps, board), target, restarts = restarts, rounds = rounds,
            iterations = iterations, timeLimitMs = 600_000, seed = seed)
        val seconds = (System.nanoTime() - start) / 1e9
        if (layout == null) { println("seed $seed: không xếp được, %.1fs".format(seconds)); continue }
        val evaluation = evaluateLayout(layout)
        println("seed $seed: ${layout.centers.size} center, năng lượng ${evaluation.energy}, refiner tắt ${evaluation.inactive}, %.1fs".format(seconds))
        if (seeds == 1) layoutToText(layout).forEach(::println)
        // out=<file>: ghi bố cục dạng bố cục mồi {"layout": ...} cho .local/seeds/.
        args.firstOrNull { it.startsWith("out=") }?.let { arg ->
            val json = buildString {
                append("{\"layout\":{\"pieces\":[")
                append(layout.pieces.joinToString(",") { "{\"x\":${it.x},\"y\":${it.y},\"id\":\"${it.id}\",\"level\":${it.level}}" })
                append("],\"centers\":[")
                append(layout.centers.joinToString(",") { "{\"x\":${it.x},\"y\":${it.y},\"type\":${it.type}}" })
                append("]}}")
            }
            java.io.File(arg.substringAfter("=")).writeText(json)
            println("đã ghi ${arg.substringAfter("=")}")
        }
    }
}

// fixed <cấu hình> <giây> <id:x:y>...: số center ít nhất ở năng lượng tối ưu (sweepProblem) với amp đặt cố định.
private fun fixedMain(args: List<String>) {
    val problem = sweepProblem(args[0])
    val pieces = problem.pieces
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
        zoneCapacity = problem.capacity)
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
