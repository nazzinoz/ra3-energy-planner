// Thí nghiệm về số process center ít nhất bằng OR-Tools CP-SAT. Chạy:
//
//   .\gradlew.bat experiment --args="free <cấp> <mốc> <rộng> <cao> <giây>"
//   .\gradlew.bat experiment --args="offsets <cấp> <mốc> <depth> <giây mỗi trường hợp> [dx dy]"
//   .\gradlew.bat experiment --args="fixed <cấu hình> <giây> [max=<số center>] [out=<file>] <id:x:y>... [id@x0:y0:x1:y1]..."
//   .\gradlew.bat experiment --args="sweep <cấu hình> <số center> <giây mỗi cách> <số lượt song song> <luồng mỗi lượt> [count] [sample=<số cách>] [out=<file>]"
//   .\gradlew.bat experiment --args="centersweep <cấp> [noreduce]"
//   .\gradlew.bat experiment --args="ampreduce <cấu hình> <mốc> <vòng lặp> [r=<lượt>] [k=<vòng>] [s=<số seed>] [board] [out=<file>] <id:x:y>..."
//   .\gradlew.bat experiment --args="placesweep <cấu hình> <mốc> <vòng lặp> [s=<số seed>] [stop=<số center>] [all] [top=<số chỗ>] <id:x:y>..."
//   .\gradlew.bat experiment --args="placebuild <cấu hình> <số center> <giây mỗi chỗ> [top=<số chỗ>] <id:x:y>..."
//   .\gradlew.bat experiment --args="ampstart <cấu hình> <mốc> <vòng lặp> <file bố cục> [line=<dòng>] [drop=<số center>] [dense] [s=<số seed>] [r=<lượt>] [k=<vòng>] [out=<file>]"
//   .\gradlew.bat experiment --args="centerretype <cấu hình> <số center> <giây mỗi bố cục> [grow=<bước>] [keep] [out=<file>] <file .jsonl>..."
//   .\gradlew.bat experiment --args="mipexport <cấu hình> <số center> <giây> <file .jsonl> [line=<dòng>] [w=<luồng>] out=<file .lp>"
//   .\gradlew.bat experiment --args="sweeprank"
//   .\gradlew.bat experiment --args="sweepprofile <cấu hình> <số center> <số cách> [bước]"
//
// sweepprofile: đo thời gian và số cách qua từng bộ lọc của sweep.
//
// ampstart: anneal có tìm lại được một bố cục đã biết không, xuất phát từ bố cục đó bỏ bớt vài center. centerretype:
// giữ các ô đặt center của một bố cục, chọn lại loại center và refiner bằng CP-SAT thì có bớt được center không.
//
// centersweep, ampreduce: thử bước giảm center (CenterSweep.kt, bản TS chạy trên trang). sweeprank: cách đặt
// amp khả thi đứng hạng mấy trong thứ tự thử của bước đó ở cấp 10.
//
// fixed: số center ít nhất ở năng lượng tối ưu với amp đặt cố định (FixedAmps.kt), in bố cục tìm được và ghi ra file
// nếu có out=. sweep: kiểm tra mọi cách đặt amp (AmpSweep.kt), docs/min-centers.md. <cấu hình> của fixed, sweep,
// ampreduce, placesweep, placebuild và centerretype là một cấp căn cứ (cấu hình mặc định của cấp đó) hoặc đường dẫn tới file JSON có baseLevel
// và buildings, ví dụ một kết quả xuất từ trang; với fixed, sweep, placebuild và centerretype, file có energy thì năng lượng đó phải bằng cận của
// coveredAtBound.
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
import kotlinx.serialization.json.JsonObject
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
import ra3.fits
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
        "placesweep" -> placeSweepMain(args.drop(1))
        "placebuild" -> placeBuildMain(args.drop(1))
        "ampstart" -> ampStartMain(args.drop(1))
        "centerretype" -> centerRetypeMain(args.drop(1))
        "mipexport" -> mipExportMain(args.drop(1))
        "centersweep" -> centerSweepMain(args.drop(1))
        "sweeprank" -> sweepRankMain()
        "sweepprofile" -> sweepProfileMain(args.drop(1))
        else -> println("lệnh không có, xem đầu file Experiments.kt")
    }
}

// Bài toán của sweep và fixed: các refiner phải nằm trong vùng amp ở năng lượng tối ưu và các amp đặt vùng đó
// (coveredAtBound). Refiner không chắc nằm trong vùng thì bỏ ra khỏi bài toán: số center chỉ có thể giảm, nên cận
// dưới tính trên phần còn lại vẫn đúng. Loại amp t là một cặp (id, cấp), bán kính radii[t] (giảm dần), ghi trong
// file bằng tên names[t]: id, thêm ".<cấp>" khi cùng id có nhiều cấp.
//
// minGain: khi amp khác hệ số, phần năng lượng amp cộng thêm mà các refiner trong cover phải mang lại. Ở năng lượng
// B mọi refiner hoạt động (bớt một refiner thì cận giảm ít nhất bằng giá trị của nó), nên phần cộng thêm của mọi
// refiner là B - (tổng giá trị gốc); refiner ngoài cover góp tối đa v x (hệ số lớn nhất - 1).
class SweepProblem(val label: String, val cover: CoveredAtBound, allPieces: List<Piece>) {
    val pieces = cover.refiners + cover.amps
    val ampPieces = cover.amps.groupBy { it.id to it.level }.values.map { it[0] }
        .sortedWith(compareByDescending<Piece> { it.radius }.thenByDescending { it.value })
    val radii = ampPieces.map { it.radius }.toIntArray()
    val counts = IntArray(radii.size) { t -> cover.amps.count { it.id == ampPieces[t].id && it.level == ampPieces[t].level } }
    val names = ampPieces.map { a -> if (ampPieces.count { it.id == a.id } == 1) a.id else "${a.id}.${a.level}" }
    val refiners = cover.refiners.size
    val demand = cover.refiners.sumOf { Integer.bitCount(it.needMask) }
    // full[t]: vùng của amp loại t phải đầy (cover.fullAmps). capacity: (id, cấp) -> sức chứa của các loại đó, null nếu
    // không loại nào phải đầy; radiusCapacity: bán kính -> sức chứa của các loại đó, cho FullZoneFilter.
    val full = BooleanArray(radii.size) { t -> cover.fullAmps.any { it.id == ampPieces[t].id && it.level == ampPieces[t].level } }
    val capacity: Map<Pair<String, Int>, Int>? = if (full.none { it }) null else
        ampPieces.filterIndexed { t, _ -> full[t] }.associate { (it.id to it.level) to zoneCapacity(it.radius) }
    val radiusCapacity: Map<Int, Int> = ampPieces.filterIndexed { t, _ -> full[t] }.associate { it.radius to zoneCapacity(it.radius) }
    val minGain: Double? = if (cover.amps.map { it.value }.distinct().size == 1) null else {
        val all = allPieces.filter { it.kind == Kind.REFINER }
        val outside = all.filter { p -> cover.refiners.none { it === p } }
        cover.energy - all.sumOf { it.value } - outside.sumOf { it.value } * (cover.amps.maxOf { it.value } - 1)
    }

    fun typeOf(name: String): Int {
        val t = names.indexOf(name)
        require(t >= 0) { "amp $name không có trong bài toán, chỉ có $names" }
        return t
    }
}

// spec là một cấp căn cứ (cấu hình mặc định) hoặc đường dẫn file JSON có baseLevel và buildings, ví dụ một kết quả xuất
// từ trang. Trả về cấu hình, nội dung file (null nếu spec là cấp) và label dùng đặt tên file trong .local: số cấp, hoặc
// inputKey của cấu hình trong file.
class InputSpec(val input: Input, val json: JsonObject?, val label: String)

fun inputSpec(spec: String): InputSpec {
    val level = spec.toIntOrNull()
    if (level != null) return InputSpec(defaultInput(level), null, level.toString())
    val json = compactJson.parseToJsonElement(java.io.File(spec).readText()).jsonObject
    val input = parseInput(json)
    return InputSpec(input, json, inputKey(input))
}

fun sweepProblem(spec: String): SweepProblem {
    val parsed = inputSpec(spec)
    val json = parsed.json
    val pieces = toPieces(parsed.input)
    val cover = coveredAtBound(pieces) ?: error("coveredAtBound không áp dụng được với cấu hình này")
    val saved = json?.double("energy")
    if (saved != null && abs(saved - cover.energy) > 1e-6) {
        error("năng lượng trong file ($saved) khác cận ${cover.energy}: cận chưa chứng minh được năng lượng tối ưu")
    }
    return SweepProblem(parsed.label, cover, pieces)
}

fun fullZoneFactory(problem: SweepProblem, maxCenters: Int): (() -> (Array<AmpSpot>) -> Boolean)? {
    if (problem.capacity == null) return null
    return {
        val filter = FullZoneFilter(problem.radii, problem.radiusCapacity, problem.cover.fullTwo, problem.cover.fullThree,
            4 * maxCenters - problem.demand, problem.full)
        val check: (Array<AmpSpot>) -> Boolean = { filter.passes(it) }
        check
    }
}

// Bước phủ ô xấu của AmpFilter tăng theo cấp số mũ; khi chỉ một phần các vùng phải đầy thì FullZoneFilter loại được
// gần hết và nhanh hơn, nên bỏ bước đó. Khi mọi vùng đầy (cấp 8) thì giữ như cũ.
fun coverLimit(problem: SweepProblem) = if (problem.full.any { it } && !problem.full.all { it }) -1 else 8

// sweep <cấu hình> <số center> <giây mỗi cách> <số lượt song song> <luồng mỗi lượt> [count]: kiểm tra mọi cách đặt
// amp (AmpSweep.kt) xem có bố cục nào đạt năng lượng tối ưu với không quá <số center> center. count thì chỉ đếm số
// cách qua bộ lọc. sample=<n>: chỉ giải n cách rải đều trong danh sách, để thử mô hình trên một mẫu nhỏ. out=<file>: ghi
// kết quả vào file này thay cho file mặc định, để không lẫn với kết quả của mô hình khác.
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
        "${when {
            problem.full.all { it } -> "mọi vùng đầy"
            problem.full.any { it } -> "vùng ${problem.names.filterIndexed { t, _ -> problem.full[t] }} đầy (${problem.cover.fullTwo} refiner cần từ hai loại, ${problem.cover.fullThree} cần ba loại)"
            else -> "vùng không cần đầy"
        }}, " +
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
        val full = FullZoneFilter(radii, problem.radiusCapacity, pieces.count { Integer.bitCount(it.needMask) >= 2 },
            pieces.count { Integer.bitCount(it.needMask) == 3 }, 4 * 27 - demand)
        log("mẫu vùng đầy: bán kính 2 có ${full.patternCount(2)}, bán kính 3 có ${full.patternCount(3)}")
        log("bố cục 27 center đã biết: qua bộ lọc 27 = ${AmpFilter(radii, refiners, 27, demand).passes(known) && full.passes(known)}, " +
            "cận lãng phí ${full.bestBound / 6.0} (lãng phí thật ${4 * 27 - demand})")
    }
    // Danh sách cách đặt qua bộ lọc ghi ra .local để lần sau khỏi liệt kê lại; kết quả từng cách ghi vào file riêng.
    val configFile = java.io.File(".local/sweep-$label-$maxCenters-configs.txt")
    val configs = if (configFile.exists()) configFile.readLines().filter { it.isNotBlank() }.map { parseConfigSpec(it, problem) }
    else sweepCandidates(radii, problem.counts, refiners, maxCenters, demand, log, fullZoneFactory(problem, maxCenters), coverLimit(problem)).also { list ->
        configFile.writeText(list.joinToString("\n", postfix = "\n") { configSpec(it, problem) })
    }
    log("${configs.size} cách đặt amp cần giải (${configFile.path})")
    val options = args.drop(5)
    if ("count" in options) return
    val sample = options.firstOrNull { it.startsWith("sample=") }?.substringAfter("=")?.toInt()
    val chosen = if (sample == null || sample >= configs.size) configs
    else List(sample) { i -> configs[(i.toLong() * configs.size / sample).toInt()] }.also { log("lấy mẫu ${it.size} cách") }
    val resultFile = java.io.File(options.firstOrNull { it.startsWith("out=") }?.substringAfter("=")
        ?: ".local/sweep-$label-$maxCenters-results.txt")
    val (feasible, unknown) = sweepSolve(problem, chosen, maxCenters, args[2].toDouble(), args[3].toInt(), args[4].toInt(), resultFile, log)
    log("khả thi $feasible, chưa giải xong $unknown")
    if (feasible == 0 && unknown == 0 && chosen.size == configs.size) log("mọi bố cục đạt năng lượng tối ưu cần hơn $maxCenters center")
}

// sweepprofile <cấu hình> <số center> <số cách> [bước]: đo <số cách> cách đặt amp liền một nhóm như sweep, cứ <bước>
// cách lấy một (mặc định 1) để mẫu rải khắp thứ tự liệt kê; đo thời gian của AmpFilter và FullZoneFilter (chỉ chạy
// trên cách qua AmpFilter) và đếm số cách qua từng bộ lọc. Thêm FullZoneFilter chạy riêng trên mọi cách (không qua
// AmpFilter trước) để biết nó loại được bao nhiêu nếu chạy trước.
private fun sweepProfileMain(args: List<String>) {
    val problem = sweepProblem(args[0])
    val maxCenters = args[1].toInt()
    val step = args.getOrNull(3)?.toLong() ?: 1L
    val limit = args[2].toLong()
    val factory = fullZoneFactory(problem, maxCenters)
    val enumerator = ra3.AmpConfigEnumerator(problem.radii, problem.counts)
    val seen = java.util.concurrent.atomic.AtomicLong()
    val passA = java.util.concurrent.atomic.AtomicLong()
    val passB = java.util.concurrent.atomic.AtomicLong()
    val passBAlone = java.util.concurrent.atomic.AtomicLong()
    val timeA = java.util.concurrent.atomic.AtomicLong()
    val timeB = java.util.concurrent.atomic.AtomicLong()
    val timeBAlone = java.util.concurrent.atomic.AtomicLong()
    val start = System.nanoTime()
    enumerator.forEach(Runtime.getRuntime().availableProcessors()) {
        val ampFilter = AmpFilter(problem.radii, problem.refiners, maxCenters, problem.demand, coverLimit(problem))
        val full = factory?.invoke()
        val visit: (Array<AmpSpot>) -> Unit = visit@{ spots ->
            val all = seen.incrementAndGet()
            if (all % step != 0L) return@visit
            val n = all / step
            if (n > limit) { enumerator.stopped = true; return@visit }
            if ((n and 0xFFFFL) == 0L) println("  $n cách, ${(System.nanoTime() - start) / 1_000_000_000}s")
            val t0 = System.nanoTime()
            val okA = ampFilter.passes(spots)
            val t1 = System.nanoTime()
            timeA.addAndGet(t1 - t0)
            if (full != null) {
                val okB = full(spots)
                val t2 = System.nanoTime()
                timeBAlone.addAndGet(t2 - t1)
                if (okB) passBAlone.incrementAndGet()
                if (okA) { timeB.addAndGet(t2 - t1); if (okB) passB.incrementAndGet() }
            }
            if (okA) passA.incrementAndGet()
        }
        visit
    }
    val n = minOf(seen.get() / step, limit)
    fun ms(t: Long) = "%.1f".format(t / 1e6)
    println("$n cách, ${(System.nanoTime() - start) / 1_000_000_000}s")
    println("AmpFilter: qua ${passA.get()}, tổng ${ms(timeA.get())} ms CPU, ${"%.2f".format(timeA.get() / 1e3 / n)} us mỗi cách")
    println("FullZoneFilter sau AmpFilter: qua ${passB.get()} trên ${passA.get()}, tổng ${ms(timeB.get())} ms CPU")
    println("FullZoneFilter chạy riêng: qua ${passBAlone.get()} trên $n, ${"%.2f".format(timeBAlone.get() / 1e3 / n)} us mỗi cách")
}

// centersweep <cấp> [noreduce]: cấu hình mặc định, packZones rồi reduceCenters rồi sweepCenters trên bản đồ của cấp căn cứ
// như trang làm khi không có kết quả đã lưu, in tiến độ và thời gian từng bước.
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

// ampreduce <cấu hình> <mốc> <vòng lặp> <id:x:y>...: chạy reduceCentersAtAmps trên lưới chữ nhật với amp cố định (toạ độ
// tương đối, tự dời vào lưới), hoặc trên bản đồ của cấp căn cứ nếu có board, xuất phát từ denseCenters. Thử xem anneal không dùng CP-SAT có ra được số center ít nhất
// mà CP-SAT tìm ra trên cùng lưới không.
private fun ampReduceMain(args: List<String>) {
    val input = inputSpec(args[0]).input
    val baseLevel = input.baseLevel
    val target = args[1].toDouble()
    val iterations = args[2].toInt()
    val pieces = toPieces(input)
    val ampPieces = pieces.filter { it.kind == Kind.AMP }
    fun opt(name: String, default: Int) = args.firstOrNull { it.startsWith("$name=") }?.substringAfter("=")?.toInt() ?: default
    val restarts = opt("r", 16)
    val rounds = opt("k", 3)
    val seeds = opt("s", 1)
    // board: chạy trên bản đồ của cấp căn cứ, toạ độ amp là toạ độ tuyệt đối trên bản đồ.
    val onBoard = "board" in args
    val board = if (onBoard) boardFor(baseLevel) else RECTANGLE
    // Đối số dạng key=value (out=) có thể chứa `:`, ví dụ đường dẫn có ổ đĩa, nên không phải amp.
    val specs = args.drop(3).filter { ":" in it && "=" !in it }.map { val (id, x, y) = it.split(":"); Triple(ampPieces.first { p -> p.id == id }, x.toInt(), y.toInt()) }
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
        // out=<file>: ghi bố cục dạng bố cục mồi {"layout": ...}, dán vào ô Bố cục mồi của trang.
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

// ampstart <cấu hình> <mốc> <vòng lặp> <file bố cục> [line=<dòng>] [drop=<số center>] [dense] [s=<số seed>] [r=<lượt>]
// [k=<vòng>] [out=<file>]: đọc một bố cục trên bản đồ của cấp căn cứ, từ file {"layout": ...} hoặc từ dòng thứ line (đếm
// từ 1) của file .jsonl do placesweep, placebuild ghi. Trước hết in số center khi anneal xếp lại refiner quanh đúng các
// center của bố cục (0 vòng lặp), để biết anneal có coi bố cục đó là đạt mốc không. Rồi với mỗi seed, bỏ ngẫu nhiên drop
// center khỏi bố cục và chạy reduceCentersAtAmps với amp giữ nguyên chỗ, như ampreduce, xem anneal có tìm lại được số
// center cũ không. Với mỗi bố cục tìm được, in các center và refiner có trong một bên mà không có trong bên kia, kèm khung
// chữ nhật bao các center đó, để biết bố cục tìm được khác bố cục gốc ở một vùng nhỏ hay khắp bản đồ.
// dense: xuất phát từ denseCenters thay cho bố cục, như ampreduce, để so với amp đặt ở cùng chỗ.
// out=: mỗi bố cục tìm được ghi thêm một dòng {"seed":..., "layout":...} vào file .jsonl này.
private fun ampStartMain(args: List<String>) {
    val input = inputSpec(args[0]).input
    val target = args[1].toDouble()
    val iterations = args[2].toInt()
    val file = java.io.File(args[3])
    fun opt(name: String, default: Int) = args.firstOrNull { it.startsWith("$name=") }?.substringAfter("=")?.toInt() ?: default
    val line = opt("line", 1)
    val drop = opt("drop", 0)
    val seeds = opt("s", 1)
    val restarts = opt("r", 16)
    val rounds = opt("k", 3)
    val dense = "dense" in args
    val outFile = args.firstOrNull { it.startsWith("out=") }?.substringAfter("=")?.let { java.io.File(it) }
    val text = if (file.name.endsWith(".jsonl")) file.readLines().filter { it.isNotBlank() }[line - 1] else file.readText()
    val layout = ra3.parseLayout(compactJson.parseToJsonElement(text).jsonObject["layout"]!!)
    val pieces = toPieces(input)
    val board = boardFor(input.baseLevel)
    val amps = layout.pieces.filter { ra3.BUILDING_BY_ID.getValue(it.id).kind == Kind.AMP }
    val check = evaluateLayout(layout)
    println("bố cục gốc: ${layout.centers.size} center, năng lượng ${check.energy}, refiner tắt ${check.inactive}, " +
        "amp ${amps.joinToString(" ") { "${it.id}:${it.x}:${it.y}" }}")
    layoutToText(layout).forEach { println("  $it") }
    val own = ra3.reduceAtAmpsOnce(pieces, board, amps, layout.centers, target, 0, 600_000, 0) { 0L }
    println("anneal xếp lại refiner quanh đúng các center đó: ${own?.centers?.size?.let { "$it center" } ?: "không đạt mốc"}")
    for (seed in 0 until seeds) {
        val kept = if (dense) ra3.denseCenters(amps, board) else layout.centers.shuffled(java.util.Random(seed.toLong())).drop(drop)
        val start = System.nanoTime()
        val result = ra3.reduceCentersAtAmps(pieces, board, amps, kept, target, restarts = restarts, rounds = rounds,
            iterations = iterations, timeLimitMs = 600_000, seed = seed)
        val seconds = (System.nanoTime() - start) / 1e9
        fun key(centers: List<PlacedCenter>) = centers.mapTo(HashSet()) { "${it.x}:${it.y}:${it.type}" }
        val same = result?.let { key(it.centers) == key(layout.centers) } ?: false
        val from = if (dense) "từ center dày đặc" else "bỏ $drop center"
        println("seed $seed: $from, ${result?.centers?.size?.let { "ra $it center" } ?: "không đạt mốc"}" +
            "${if (same) ", trùng bố cục gốc" else ""}, %.1fs".format(seconds))
        if (result == null || same) continue
        val removed = layout.centers.filter { "${it.x}:${it.y}:${it.type}" !in key(result.centers) }
        val added = result.centers.filter { "${it.x}:${it.y}:${it.type}" !in key(layout.centers) }
        val changed = removed + added
        println("  center chỉ có ở bố cục gốc (${removed.size}): ${removed.joinToString(" ") { "${it.x}:${it.y}:${it.type}" }}")
        println("  center chỉ có ở bố cục tìm được (${added.size}): ${added.joinToString(" ") { "${it.x}:${it.y}:${it.type}" }}")
        if (changed.isNotEmpty()) {
            println("  khung bao các center đó: x ${changed.minOf { it.x }}..${changed.maxOf { it.x }}, " +
                "y ${changed.minOf { it.y }}..${changed.maxOf { it.y }}")
        }
        fun refiners(l: Layout) = l.pieces.filter { ra3.BUILDING_BY_ID.getValue(it.id).kind != Kind.AMP }
            .mapTo(HashSet()) { "${it.x}:${it.y}:${it.id}" }
        val originalRefiners = refiners(layout)
        val foundRefiners = refiners(result)
        println("  refiner khác chỗ: ${(originalRefiners - foundRefiners).size} chỉ có ở bố cục gốc, " +
            "${(foundRefiners - originalRefiners).size} chỉ có ở bố cục tìm được")
        layoutToText(result).forEach { println("  $it") }
        outFile?.appendText("{\"seed\":$seed,\"layout\":{\"pieces\":[" +
            result.pieces.joinToString(",") { "{\"x\":${it.x},\"y\":${it.y},\"id\":\"${it.id}\",\"level\":${it.level}}" } +
            "],\"centers\":[" + result.centers.joinToString(",") { "{\"x\":${it.x},\"y\":${it.y},\"type\":${it.type}}" } + "]}}\n")
    }
}

// centerretype <cấu hình> <số center> <giây mỗi bố cục> [grow=<bước>] [keep] [out=<file>] <file .jsonl>...: với mỗi bố cục trong các file
// .jsonl (mỗi dòng có "layout", như file ampstart, placebuild ghi), giữ amp ở nguyên chỗ và chỉ cho đặt center ở các ô
// bố cục đó đang đặt center, rồi dựng lại bằng mô hình của placebuild (fixedAmpsBound có board) với không quá <số
// center>: CP-SAT chọn ô nào giữ center, loại center và chỗ đặt refiner. Xem từ một bố cục anneal tìm được, chỉ chọn lại
// loại center và refiner thì có bớt được center không. INFEASIBLE nghĩa là trong mô hình đó, giữ các ô ấy thì không bớt
// được. grow=: cho đặt center thêm ở các ô cách ô center của bố cục không quá chừng ấy bước đi ngang dọc, để biết phải
// dời center xa tới đâu mới bớt được. Bố cục dựng được thì in các ô center bỏ, thêm, số center đổi loại và số refiner
// khác chỗ (cùng ô, cùng loại refiner thì tính là trùng). keep: trong các bố cục không quá <số center>, tìm bố cục giữ
// được nhiều refiner nhất ở đúng ô cũ, in số giữ được và cận trên của số đó. Chỉ chạy được khi mọi refiner nằm trong bài toán của placebuild (không có refiner đặt sau). out=: mỗi bố cục qua
// evaluateLayout ghi thêm một dòng {"source":..., "line":..., "layout":...} vào file này.
private fun centerRetypeMain(args: List<String>) {
    val parsed = inputSpec(args[0])
    val maxCenters = args[1].toInt()
    val seconds = args[2].toDouble()
    val outFile = args.firstOrNull { it.startsWith("out=") }?.substringAfter("=")?.let { java.io.File(it) }
    val grow = args.firstOrNull { it.startsWith("grow=") }?.substringAfter("=")?.toInt() ?: 0
    val keep = "keep" in args
    val files = args.drop(3).filter { !it.startsWith("out=") && !it.startsWith("grow=") && it != "keep" }.map { java.io.File(it) }
    val problem = sweepProblem(args[0])
    val target = problem.cover.energy
    val refinerCount = toPieces(parsed.input).count { it.kind == Kind.REFINER }
    require(refinerCount == problem.cover.refiners.size) { "có ${refinerCount - problem.cover.refiners.size} refiner đặt sau, lệnh này chưa xử lý" }
    val board = boardFor(parsed.input.baseLevel)
    println("mốc $target, không quá $maxCenters center")
    for (file in files) {
        for ((index, text) in file.readLines().filter { it.isNotBlank() }.withIndex()) {
            val layout = ra3.parseLayout(compactJson.parseToJsonElement(text).jsonObject["layout"]!!)
            val amps = layout.pieces.filter { ra3.BUILDING_BY_ID.getValue(it.id).kind == Kind.AMP }.map { p ->
                PlacedAmp(p.x, p.y, problem.ampPieces.first { it.id == p.id && it.level == p.level })
            }
            val original = layout.centers.mapTo(HashSet()) { it.x to it.y }
            val cells = original.flatMapTo(HashSet()) { (x, y) ->
                (-grow..grow).flatMap { dx -> (-grow..grow).filter { dy -> abs(dx) + abs(dy) <= grow }.map { dy -> (x + dx) to (y + dy) } }
            }
            val result = fixedAmpsBound(problem.pieces, amps, seconds, workers = Runtime.getRuntime().availableProcessors(),
                maxCenters = maxCenters, zoneCapacity = problem.capacity, minGain = problem.minGain,
                fullTwo = problem.cover.fullTwo, fullThree = problem.cover.fullThree, board = board, centerCells = cells,
                keepRefiners = if (keep) layout.pieces.filter { ra3.BUILDING_BY_ID.getValue(it.id).kind != Kind.AMP } else null)
            val built = result.layout?.takeIf { val e = evaluateLayout(it); e.inactive == 0 && e.energy >= target - 1e-6 && it.fits(board) }
            println("${file.name} dòng ${index + 1}: bố cục ${layout.centers.size} center, ${result.status}, " +
                "${built?.centers?.size?.let { "ra $it center" } ?: if (result.layout != null) "bố cục không qua evaluateLayout" else "x"}, " +
                (if (keep && result.layout != null) "giữ ${result.objective.toInt()} refiner, cận trên ${result.bound.toInt()}, " else "") +
                "%.1fs".format(result.seconds))
            if (built == null) continue
            val kept = built.centers.mapTo(HashSet()) { it.x to it.y }
            println("  bỏ ô ${original.filter { it !in kept }.joinToString(" ") { "${it.first}:${it.second}" }}, " +
                "thêm ô ${kept.filter { it !in original }.joinToString(" ") { "${it.first}:${it.second}" }}, " +
                "đổi loại ${built.centers.count { c -> layout.centers.any { it.x == c.x && it.y == c.y && it.type != c.type } }} center")
            fun refiners(l: Layout) = l.pieces.filter { ra3.BUILDING_BY_ID.getValue(it.id).kind != Kind.AMP }
                .mapTo(HashSet()) { "${it.x}:${it.y}:${it.id}" }
            val before = refiners(layout)
            val after = refiners(built)
            println("  refiner khác chỗ: ${(before - after).size}/${before.size}, " +
                "ô refiner mới: ${(after - before).joinToString(" ")}")
            layoutToText(built).forEach { println("  $it") }
            outFile?.appendText("{\"source\":\"${file.name}\",\"line\":${index + 1},\"layout\":{\"pieces\":[" +
                built.pieces.joinToString(",") { "{\"x\":${it.x},\"y\":${it.y},\"id\":\"${it.id}\",\"level\":${it.level}}" } +
                "],\"centers\":[" + built.centers.joinToString(",") { "{\"x\":${it.x},\"y\":${it.y},\"type\":${it.type}}" } + "]}}\n")
        }
    }
}

// mipexport <cấu hình> <số center> <giây> <file .jsonl> [line=<dòng>] [w=<luồng>] out=<file .lp>: dựng mô hình của
// placebuild (fixedAmpsBound có board, ít center nhất, không quá <số center>) với amp ở đúng chỗ của bố cục dòng line,
// ghi mô hình ra file LP cho solver MIP khác (MipExport.kt), rồi giải bằng CP-SAT với w luồng để so thời gian.
private fun mipExportMain(args: List<String>) {
    val parsed = inputSpec(args[0])
    val maxCenters = args[1].toInt()
    val seconds = args[2].toDouble()
    val file = java.io.File(args[3])
    fun opt(name: String) = args.firstOrNull { it.startsWith("$name=") }?.substringAfter("=")
    val line = opt("line")?.toInt() ?: 1
    val workers = opt("w")?.toInt() ?: Runtime.getRuntime().availableProcessors()
    val out = java.io.File(opt("out")!!)
    val problem = sweepProblem(args[0])
    val board = boardFor(parsed.input.baseLevel)
    val text = file.readLines().filter { it.isNotBlank() }[line - 1]
    val layout = ra3.parseLayout(compactJson.parseToJsonElement(text).jsonObject["layout"]!!)
    val amps = layout.pieces.filter { ra3.BUILDING_BY_ID.getValue(it.id).kind == Kind.AMP }.map { p ->
        PlacedAmp(p.x, p.y, problem.ampPieces.first { it.id == p.id && it.level == p.level })
    }
    val result = fixedAmpsBound(problem.pieces, amps, seconds, workers = workers, maxCenters = maxCenters,
        zoneCapacity = problem.capacity, minGain = problem.minGain, fullTwo = problem.cover.fullTwo,
        fullThree = problem.cover.fullThree, board = board) { model ->
        val proto = model.model()
        out.writeText(cpModelToLp(proto))
        println("đã ghi ${out.path}: ${proto.variablesCount} biến, ${proto.constraintsCount} ràng buộc")
    }
    println("CP-SAT $workers luồng: ${result.status}, ${result.objective.toInt()} center, cận dưới ${result.bound.toInt()}, " +
        "%.1fs".format(result.seconds))
}

// placesweep <cấu hình> <mốc> <vòng lặp> [s=<số seed>] [stop=<số center>] [all] [top=<số chỗ>] <id:x:y>...: đặt một cách
// đặt amp (toạ độ tương đối, như dòng kết quả của sweep) lên bản đồ của cấp căn cứ ở mọi chỗ hợp lệ, xếp theo số ô đặt
// được giảm dần như placeOnBoard, rồi chạy reduceCentersAtAmps như ampreduce ở từng chỗ, mỗi seed một lượt. Kết quả
// từng chỗ ghi dần vào .local/placesweep-<cấp hoặc khoá cấu hình>-<cách đặt>.txt (số ô, chỗ đặt, số center của từng seed, x nếu không ra
// bố cục đạt mốc); chạy lại thì bỏ qua những chỗ đã có trong file. top=: chỉ xét chừng ấy chỗ đầu. stop=: chỗ nào ra
// không quá số center này thì ghi bố cục ra file .json cùng tên, dạng bố cục mồi cho trang, rồi dừng. all (đi cùng
// stop=): chạy hết mọi chỗ, mỗi bố cục không quá số center đó ghi thêm một dòng vào file -layouts.jsonl cùng tên,
// dạng {"spot":..., "seed":..., "layout":...}; các seed ra cùng một bố cục ở một chỗ thì chỉ ghi một dòng.
private fun placeSweepMain(args: List<String>) {
    val parsed = inputSpec(args[0])
    val baseLevel = parsed.input.baseLevel
    val target = args[1].toDouble()
    val iterations = args[2].toInt()
    val pieces = toPieces(parsed.input)
    val ampPieces = pieces.filter { it.kind == Kind.AMP }
    fun opt(name: String) = args.firstOrNull { it.startsWith("$name=") }?.substringAfter("=")?.toInt()
    val seeds = opt("s") ?: 1
    val stop = opt("stop")
    val top = opt("top") ?: Int.MAX_VALUE
    val keepAll = "all" in args
    require(!keepAll || stop != null) { "all cần đi cùng stop=" }
    val board = boardFor(baseLevel)
    val specs = args.drop(3).filter { ":" in it && "=" !in it }.map {
        val (id, x, y) = it.split(":")
        Triple(ampPieces.first { p -> p.id == id }, x.toInt(), y.toInt())
    }
    val placements = allPlacementsOnBoard(specs, board)
    val name = specs.joinToString("-") { "${it.first.id}_${it.second}_${it.third}" }
    val resultFile = java.io.File(".local/placesweep-${parsed.label}-$name.txt")
    val done = if (resultFile.exists()) resultFile.readLines().mapNotNull { it.split("\t").getOrNull(1) }.toSet() else emptySet()
    println("${placements.size} chỗ đặt hợp lệ, đã chạy ${done.size} chỗ, ghi vào ${resultFile.path}")
    for ((index, placement) in placements.take(top).withIndex()) {
        val (amps, open) = placement
        val spec = amps.joinToString(" ") { "${it.id}:${it.x}:${it.y}" }
        if (spec in done) continue
        val start = System.nanoTime()
        val layouts = (0 until seeds).map { seed ->
            ra3.reduceCentersAtAmps(pieces, board, amps, ra3.denseCenters(amps, board), target, restarts = 16, rounds = 3,
                iterations = iterations, timeLimitMs = 600_000, seed = seed)
                ?.takeIf { val e = evaluateLayout(it); e.inactive == 0 && e.energy >= target - 1e-6 }
        }
        val counts = layouts.joinToString(" ") { it?.centers?.size?.toString() ?: "x" }
        resultFile.appendText("$open\t$spec\t$counts\n")
        println("${index + 1}/${placements.size}: $open ô, $spec: $counts, %.1fs".format((System.nanoTime() - start) / 1e9))
        fun layoutJson(layout: Layout) = buildString {
            append("{\"pieces\":[")
            append(layout.pieces.joinToString(",") { "{\"x\":${it.x},\"y\":${it.y},\"id\":\"${it.id}\",\"level\":${it.level}}" })
            append("],\"centers\":[")
            append(layout.centers.joinToString(",") { "{\"x\":${it.x},\"y\":${it.y},\"type\":${it.type}}" })
            append("]}")
        }
        if (keepAll) {
            val layoutsFile = java.io.File(resultFile.path.removeSuffix(".txt") + "-layouts.jsonl")
            val seen = HashSet<Pair<Set<String>, Set<String>>>()
            for ((seed, layout) in layouts.withIndex()) {
                if (layout == null || layout.centers.size > stop!!) continue
                val key = layout.pieces.map { "${it.x}:${it.y}:${it.id}:${it.level}" }.toSet() to
                    layout.centers.map { "${it.x}:${it.y}:${it.type}" }.toSet()
                if (!seen.add(key)) continue
                layoutsFile.appendText("{\"spot\":\"$spec\",\"seed\":$seed,\"layout\":${layoutJson(layout)}}\n")
            }
            if (seen.isNotEmpty()) println("ghi ${seen.size} bố cục vào ${layoutsFile.path}")
            continue
        }
        val best = layouts.filterNotNull().minByOrNull { it.centers.size } ?: continue
        if (stop != null && best.centers.size <= stop) {
            val json = "{\"layout\":${layoutJson(best)}}"
            val file = java.io.File(resultFile.path.removeSuffix(".txt") + ".json")
            file.writeText(json)
            println("ra ${best.centers.size} center, đã ghi ${file.path}")
            return
        }
    }
}

// placebuild <cấu hình> <số center> <giây mỗi chỗ> [top=<số chỗ>] <id:x:y>...: như placesweep nhưng mỗi chỗ đặt dựng bố
// cục bằng mô hình của fixed (fixedAmpsBound) giới hạn trên ô đặt được của bản đồ, thay cho anneal. Mô hình chỉ xếp
// các refiner phải nằm trong vùng amp (coveredAtBound); refiner còn lại (cấp 8 có 4 Wood Refiner) đặt sau vào ô trống
// đầu tiên kề đủ loại center nó cần, không thêm center. Kết quả từng chỗ ghi dần vào
// .local/placebuild-<cấp hoặc khoá cấu hình>-<cách đặt>.txt (số ô, chỗ đặt, trạng thái của solver, số center hoặc x, giây); chạy lại thì
// bỏ qua những chỗ đã có trong file. Bố cục nào qua evaluateLayout (mọi refiner hoạt động, năng lượng bằng cận của
// coveredAtBound) thì ghi thêm một dòng {"spot":..., "layout":...} vào file -layouts.jsonl cùng tên.
private fun placeBuildMain(args: List<String>) {
    val parsed = inputSpec(args[0])
    val baseLevel = parsed.input.baseLevel
    val maxCenters = args[1].toInt()
    val seconds = args[2].toDouble()
    val top = args.firstOrNull { it.startsWith("top=") }?.substringAfter("=")?.toInt() ?: Int.MAX_VALUE
    val problem = sweepProblem(args[0])
    val target = problem.cover.energy
    // Refiner không nằm trong cover: lấy theo số lượng từng loại, vì cover.refiners là Piece của một danh sách khác.
    val leftover = toPieces(parsed.input).filter { it.kind == Kind.REFINER }.groupBy { it.id to it.level }.flatMap { (key, list) ->
        list.drop(problem.cover.refiners.count { (it.id to it.level) == key })
    }
    val board = boardFor(baseLevel)
    val specs = args.drop(3).filter { ":" in it && "=" !in it }.map {
        val (id, x, y) = it.split(":")
        Triple(problem.ampPieces[problem.typeOf(id)], x.toInt(), y.toInt())
    }
    val placements = allPlacementsOnBoard(specs, board)
    val name = specs.joinToString("-") { "${it.first.id}_${it.second}_${it.third}" }
    val resultFile = java.io.File(".local/placebuild-${parsed.label}-$name.txt")
    val layoutsFile = java.io.File(resultFile.path.removeSuffix(".txt") + "-layouts.jsonl")
    val done = if (resultFile.exists()) resultFile.readLines().mapNotNull { it.split("\t").getOrNull(1) }.toSet() else emptySet()
    println("${placements.size} chỗ đặt hợp lệ, đã chạy ${done.size} chỗ, mốc $target, ${leftover.size} refiner đặt sau, ghi vào ${resultFile.path}")
    val pieceOf = specs.associate { (it.first.id to it.first.level) to it.first }
    val sides = listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1)
    for ((index, placement) in placements.take(top).withIndex()) {
        val (amps, open) = placement
        val spec = amps.joinToString(" ") { "${it.id}:${it.x}:${it.y}" }
        if (spec in done) continue
        val result = fixedAmpsBound(problem.pieces, amps.map { PlacedAmp(it.x, it.y, pieceOf.getValue(it.id to it.level)) }, seconds,
            workers = Runtime.getRuntime().availableProcessors(), maxCenters = maxCenters, zoneCapacity = problem.capacity,
            minGain = problem.minGain, fullTwo = problem.cover.fullTwo, fullThree = problem.cover.fullThree, board = board)
        // Đặt refiner còn lại vào ô trống đầu tiên (theo hàng rồi cột) kề đủ loại center nó cần.
        val built = result.layout?.let { partial ->
            val used = HashSet((partial.pieces.map { it.x to it.y } + partial.centers.map { it.x to it.y }))
            val centerAt = partial.centers.associate { (it.x to it.y) to it.type }
            val placed = ArrayList(partial.pieces)
            for (p in leftover) {
                val cell = (0 until ra3.GRID_HEIGHT).flatMap { y -> (0 until ra3.GRID_WIDTH).map { x -> x to y } }.firstOrNull { c ->
                    board.isOpen(c.first, c.second) && c !in used && (0 until 3).all { t ->
                        (p.needMask shr t) and 1 == 0 || sides.any { (ox, oy) -> centerAt[(c.first + ox) to (c.second + oy)] == t }
                    }
                } ?: return@let null
                used.add(cell)
                placed.add(PlacedPiece(cell.first, cell.second, p.id, p.level))
            }
            Layout(placed, partial.centers)
        }
        val layout = built?.takeIf { val e = evaluateLayout(it); e.inactive == 0 && e.energy >= target - 1e-6 && it.fits(board) }
        val centers = layout?.centers?.size?.toString() ?: "x"
        resultFile.appendText("$open\t$spec\t${result.status}\t$centers\t${"%.1f".format(result.seconds)}\n")
        println("${index + 1}/${placements.size}: $open ô, $spec: ${result.status}, $centers center, %.1fs".format(result.seconds))
        if (layout == null) continue
        val json = buildString {
            append("{\"spot\":\"$spec\",\"layout\":{\"pieces\":[")
            append(layout.pieces.joinToString(",") { "{\"x\":${it.x},\"y\":${it.y},\"id\":\"${it.id}\",\"level\":${it.level}}" })
            append("],\"centers\":[")
            append(layout.centers.joinToString(",") { "{\"x\":${it.x},\"y\":${it.y},\"type\":${it.type}}" })
            append("]}}")
        }
        layoutsFile.appendText(json + "\n")
    }
}

// Mọi chỗ đặt một cách đặt amp lên bản đồ theo cách của placeOnBoard (CenterSweep.kt): 8 phép xoay, lật cùng mọi phép
// tịnh tiến mà amp nằm trên ô đặt được, kèm số ô đặt được trong vùng và vành ngoài. Chỗ trùng nhau (cùng tập amp) chỉ giữ
// một. Xếp theo số ô giảm dần, bằng nhau thì theo thứ tự placeOnBoard thử, nên chỗ đầu là chỗ placeOnBoard chọn.
private fun allPlacementsOnBoard(specs: List<Triple<Piece, Int, Int>>, board: ra3.Board): List<Pair<List<PlacedPiece>, Int>> {
    val found = LinkedHashMap<Set<Triple<String, Int, Int>>, Pair<List<PlacedPiece>, Int>>()
    for (s in 0 until 8) {
        val moved = specs.map { (piece, x0, y0) ->
            var x = x0
            var y = y0
            if (s and 1 == 1) x = -x
            if (s and 2 == 2) y = -y
            if (s and 4 == 4) { val t = x; x = y; y = t }
            Triple(piece, x, y)
        }
        val minX = moved.minOf { it.second }
        val maxX = moved.maxOf { it.second }
        val minY = moved.minOf { it.third }
        val maxY = moved.maxOf { it.third }
        for (oy in -minY..ra3.GRID_HEIGHT - 1 - maxY) for (ox in -minX..ra3.GRID_WIDTH - 1 - maxX) {
            if (moved.any { !board.isOpen(it.second + ox, it.third + oy) }) continue
            val cells = HashSet<Int>()
            for ((piece, ax, ay) in moved) {
                val reach = piece.radius + 1
                for (dy in -reach..reach) for (dx in -reach..reach) {
                    if (abs(dx) + abs(dy) > reach) continue
                    val x = ax + ox + dx
                    val y = ay + oy + dy
                    if (board.isOpen(x, y)) cells.add(y * ra3.GRID_WIDTH + x)
                }
            }
            val amps = moved.map { PlacedPiece(it.second + ox, it.third + oy, it.first.id, it.first.level) }
            found.putIfAbsent(amps.map { Triple(it.id, it.x, it.y) }.toSet(), amps to cells.size)
        }
    }
    return found.values.sortedByDescending { it.second }
}

// fixed <cấu hình> <giây> <id:x:y>...: số center ít nhất ở năng lượng tối ưu (sweepProblem) với amp đặt cố định.
private fun fixedMain(args: List<String>) {
    val problem = sweepProblem(args[0])
    val pieces = problem.pieces
    val seconds = args[1].toDouble()
    val maxCenters = args.firstOrNull { it.startsWith("max=") }?.substringAfter("=")?.toInt()
    // Đối số dạng key=value (max=, out=) có thể chứa `:` hay `@`, ví dụ đường dẫn có ổ đĩa, nên không phải amp.
    val ampSpecs = args.drop(2).filter { "=" !in it }
    val amps = ampSpecs.filter { ":" in it && "@" !in it }.map { spec ->
        val (id, x, y) = spec.split(":")
        PlacedAmp(x.toInt(), y.toInt(), problem.ampPieces[problem.typeOf(id)])
    }
    // id@x0:y0:x1:y1 là amp tự do trong khung.
    val freeAmps = ampSpecs.filter { "@" in it }.map { spec ->
        val (id, box) = spec.split("@")
        val (x0, y0, x1, y1) = box.split(":").map { it.toInt() }
        FreeAmp(problem.ampPieces[problem.typeOf(id)], x0, y0, x1, y1)
    }
    val result = fixedAmpsBound(pieces, amps, seconds, workers = 16, maxCenters = maxCenters, freeAmps = freeAmps,
        zoneCapacity = problem.capacity, minGain = problem.minGain, fullTwo = problem.cover.fullTwo, fullThree = problem.cover.fullThree)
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
