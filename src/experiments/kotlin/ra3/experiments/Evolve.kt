// evolve <cấp> <số thế hệ> <số thay đổi,...> <số seed> [local|centerlocal]: thuật toán tiến hoá chỉ có đột biến trên bản đồ của cấp căn cứ,
// so với anneal (annealLayout mặc định) trên cùng cỡ số lần đánh giá.
//
// Thế hệ đầu là 10 bố cục đặt refiner và amp ngẫu nhiên lên ô đặt được, chưa có center. Mỗi thế hệ, mỗi bố cục sinh 9
// bản sao, mỗi bản sao chịu <số thay đổi> lần thay đổi ngẫu nhiên, mỗi lần chọn đều một trong sáu kiểu: không làm gì,
// đổi chỗ một refiner với một ô đặt được bất kỳ, đổi chỗ một amp với một ô đặt được bất kỳ, đổi loại một center, bỏ
// một center, thêm center loại ngẫu nhiên vào một ô trống. 10 bố cục cũ cùng 90 bản sao xếp theo năng lượng giảm dần,
// số center tăng dần, rồi ngẫu nhiên; lấy 10 bố cục đầu làm thế hệ sau. local và centerlocal thay sáu kiểu thay đổi
// bằng luật cục bộ (mutateLocal); centerlocal chỉ giới hạn center, refiner và amp vẫn đổi chỗ với ô bất kỳ.
//
// Mỗi mốc thế hệ in năng lượng và số center của bố cục tốt nhất, số bố cục khác nhau trong 10 bố cục giữ lại, và tỉ lệ
// bản sao tốt hơn hẳn bố cục cha của nó trong khoảng từ mốc trước.
package ra3.experiments

import ra3.GRID_WIDTH
import ra3.Kind
import ra3.Layout
import ra3.Piece
import ra3.PlacedCenter
import ra3.PlacedPiece
import ra3.annealLayout
import ra3.boardFor
import ra3.evaluateLayout
import java.util.SplittableRandom
import java.util.concurrent.Executors
import kotlin.math.abs

private const val EMPTY: Byte = 0
private const val PIECE: Byte = 1
private const val CENTER: Byte = 2
private const val PARENTS = 10
private const val COPIES = 9

private class Individual(val kind: ByteArray, val value: IntArray, val pos: IntArray, var centers: Int) {
    var energy = 0.0
    var tie = 0.0
    fun copy() = Individual(kind.copyOf(), value.copyOf(), pos.copyOf(), centers)
    fun key() = kind.contentHashCode() * 31 + value.contentHashCode()
}

private class EvolveProblem(val pieces: List<Piece>, baseLevel: Int) {
    val board = boardFor(baseLevel)
    val cells = board.open.size
    val openCells = board.open.indices.filter { board.open[it] }.toIntArray()
    val refiners = pieces.indices.filter { pieces[it].kind == Kind.REFINER }.toIntArray()
    val amps = pieces.indices.filter { pieces[it].kind == Kind.AMP }.toIntArray()
    val neighbors = Array(cells) { cell ->
        val x = cell % GRID_WIDTH
        intArrayOf(
            if (x > 0 && board.open[cell - 1]) cell - 1 else -1,
            if (x < GRID_WIDTH - 1 && board.open[cell + 1]) cell + 1 else -1,
            if (cell - GRID_WIDTH >= 0 && board.open[cell - GRID_WIDTH]) cell - GRID_WIDTH else -1,
            if (cell + GRID_WIDTH < cells && board.open[cell + GRID_WIDTH]) cell + GRID_WIDTH else -1,
        )
    }

    fun energy(ind: Individual): Double {
        var energy = 0.0
        for (r in refiners) {
            val cell = ind.pos[r]
            var mask = 0
            for (nb in neighbors[cell]) if (nb >= 0 && ind.kind[nb] == CENTER) mask = mask or (1 shl ind.value[nb])
            val need = pieces[r].needMask
            if ((mask and need) != need) continue
            val x = cell % GRID_WIDTH
            val y = cell / GRID_WIDTH
            var factor = 1.0
            for (a in amps) {
                val ac = ind.pos[a]
                val amp = pieces[a]
                if (abs(ac % GRID_WIDTH - x) + abs(ac / GRID_WIDTH - y) <= amp.radius && amp.value > factor) factor = amp.value
            }
            energy += pieces[r].value * factor
        }
        // Làm tròn để hai bố cục cùng năng lượng không lệch nhau vì sai số cộng dồn.
        return Math.round(energy * 1000) / 1000.0
    }

    fun random(rng: SplittableRandom): Individual {
        val ind = Individual(ByteArray(cells), IntArray(cells), IntArray(pieces.size), 0)
        val shuffled = openCells.copyOf()
        for (i in shuffled.size - 1 downTo 1) {
            val j = rng.nextInt(i + 1)
            val t = shuffled[i]; shuffled[i] = shuffled[j]; shuffled[j] = t
        }
        for (p in pieces.indices) {
            ind.pos[p] = shuffled[p]
            ind.kind[shuffled[p]] = PIECE
            ind.value[shuffled[p]] = p
        }
        ind.energy = energy(ind)
        return ind
    }

    private fun swapPiece(ind: Individual, p: Int, target: Int) {
        val from = ind.pos[p]
        if (target == from) return
        val kind = ind.kind[target]
        val value = ind.value[target]
        ind.kind[from] = kind
        ind.value[from] = value
        if (kind == PIECE) ind.pos[value] = from
        ind.kind[target] = PIECE
        ind.value[target] = p
        ind.pos[p] = target
    }

    // Ô của center thứ ngẫu nhiên, -1 nếu chưa có center nào.
    private fun randomCenter(ind: Individual, rng: SplittableRandom): Int {
        if (ind.centers == 0) return -1
        var k = rng.nextInt(ind.centers)
        for (cell in openCells) if (ind.kind[cell] == CENTER && k-- == 0) return cell
        error("số center lệch với lưới")
    }

    // Ô kề đặt được ngẫu nhiên của cell, -1 nếu không có.
    private fun randomNeighbor(cell: Int, rng: SplittableRandom): Int {
        val list = neighbors[cell]
        val count = list.count { it >= 0 }
        if (count == 0) return -1
        var k = rng.nextInt(count)
        for (nb in list) if (nb >= 0 && k-- == 0) return nb
        return -1
    }

    // Hợp các loại center mà refiner kề cell cần.
    private fun neededAround(ind: Individual, cell: Int): Int {
        var mask = 0
        for (nb in neighbors[cell]) if (nb >= 0 && ind.kind[nb] == PIECE && pieces[ind.value[nb]].kind == Kind.REFINER) mask = mask or pieces[ind.value[nb]].needMask
        return mask
    }

    private fun randomType(mask: Int, rng: SplittableRandom): Int {
        var k = rng.nextInt(Integer.bitCount(mask))
        for (t in 0 until 3) if ((mask shr t) and 1 == 1 && k-- == 0) return t
        error("mask rỗng")
    }

    // Luật cục bộ: đổi loại center chỉ sang loại mà refiner kề cần; thêm center chỉ vào ô trống kề refiner, loại do
    // refiner kề cần. localPieces: refiner và amp chỉ đổi chỗ với một trong 4 ô kề, không thì với ô đặt được bất kỳ.
    fun mutateLocal(ind: Individual, rng: SplittableRandom, localPieces: Boolean) {
        when (val move = rng.nextInt(6)) {
            0 -> {}
            1, 2 -> {
                val group = if (move == 1) refiners else amps
                val p = group[rng.nextInt(group.size)]
                val target = if (localPieces) randomNeighbor(ind.pos[p], rng) else openCells[rng.nextInt(openCells.size)]
                if (target >= 0) swapPiece(ind, p, target)
            }
            3 -> {
                val cell = randomCenter(ind, rng)
                if (cell >= 0) {
                    val mask = neededAround(ind, cell) and (1 shl ind.value[cell]).inv()
                    if (mask != 0) ind.value[cell] = randomType(mask, rng)
                }
            }
            4 -> {
                val cell = randomCenter(ind, rng)
                if (cell >= 0) { ind.kind[cell] = EMPTY; ind.value[cell] = 0; ind.centers-- }
            }
            5 -> {
                // Ô trống kề một refiner ngẫu nhiên; thử tối đa 50 lần rồi bỏ lượt.
                repeat(50) {
                    val cell = randomNeighbor(ind.pos[refiners[rng.nextInt(refiners.size)]], rng)
                    if (cell >= 0 && ind.kind[cell] == EMPTY) {
                        ind.kind[cell] = CENTER; ind.value[cell] = randomType(neededAround(ind, cell), rng); ind.centers++; return
                    }
                }
            }
        }
    }

    fun mutate(ind: Individual, rng: SplittableRandom) {
        when (rng.nextInt(6)) {
            0 -> {}
            1 -> swapPiece(ind, refiners[rng.nextInt(refiners.size)], openCells[rng.nextInt(openCells.size)])
            2 -> swapPiece(ind, amps[rng.nextInt(amps.size)], openCells[rng.nextInt(openCells.size)])
            3 -> {
                val cell = randomCenter(ind, rng)
                if (cell >= 0) ind.value[cell] = (ind.value[cell] + 1 + rng.nextInt(2)) % 3
            }
            4 -> {
                val cell = randomCenter(ind, rng)
                if (cell >= 0) { ind.kind[cell] = EMPTY; ind.value[cell] = 0; ind.centers-- }
            }
            5 -> {
                // Ô trống ngẫu nhiên; thử tối đa 50 lần rồi bỏ lượt.
                repeat(50) {
                    val cell = openCells[rng.nextInt(openCells.size)]
                    if (ind.kind[cell] == EMPTY) { ind.kind[cell] = CENTER; ind.value[cell] = rng.nextInt(3); ind.centers++; return }
                }
            }
        }
    }

    fun toLayout(ind: Individual): Layout {
        val placed = ArrayList<PlacedPiece>()
        val centers = ArrayList<PlacedCenter>()
        for (cell in 0 until cells) {
            val x = cell % GRID_WIDTH
            val y = cell / GRID_WIDTH
            when (ind.kind[cell]) {
                PIECE -> pieces[ind.value[cell]].let { placed.add(PlacedPiece(x, y, it.id, it.level)) }
                CENTER -> centers.add(PlacedCenter(x, y, ind.value[cell]))
            }
        }
        return Layout(placed, centers)
    }
}

private val ORDER = compareByDescending<Individual> { it.energy }.thenBy { it.centers }.thenBy { it.tie }

private fun better(a: Individual, b: Individual) = a.energy > b.energy || (a.energy == b.energy && a.centers < b.centers)

// mode: null là sáu kiểu thay đổi gốc, "local" và "centerlocal" là luật cục bộ (mutateLocal) có và không giới hạn
// refiner, amp vào ô kề.
private fun evolve(problem: EvolveProblem, generations: Int, changes: Int, seed: Long, mode: String?, log: (String) -> Unit): Individual {
    val rng = SplittableRandom(seed)
    var population = List(PARENTS) { problem.random(rng) }.sortedWith(ORDER)
    val start = System.nanoTime()
    var improved = 0L
    var children = 0L
    val milestones = setOf(1, 10, 100, 1000) + (1..20).map { generations * it / 20 }.toSet()
    for (gen in 1..generations) {
        val next = ArrayList<Individual>(PARENTS * (COPIES + 1))
        for (parent in population) {
            next.add(parent)
            repeat(COPIES) {
                val child = parent.copy()
                repeat(changes) { if (mode == null) problem.mutate(child, rng) else problem.mutateLocal(child, rng, mode == "local") }
                child.energy = problem.energy(child)
                if (better(child, parent)) improved++
                children++
                next.add(child)
            }
        }
        for (ind in next) ind.tie = rng.nextDouble()
        next.sortWith(ORDER)
        population = next.subList(0, PARENTS).toList()
        if (gen in milestones) {
            val best = population[0]
            val distinct = population.map { it.key() }.toSet().size
            log("  m=$changes seed=$seed thế hệ $gen: ${best.energy}, ${best.centers} center, $distinct/$PARENTS khác nhau, " +
                "con tốt hơn cha ${"%.3f".format(100.0 * improved / children)}%,${"%.1f".format((System.nanoTime() - start) / 1e9)}s")
            improved = 0; children = 0
        }
    }
    return population[0]
}

fun evolveMain(args: List<String>) {
    val baseLevel = args[0].toInt()
    val generations = args[1].toInt()
    val changeList = args[2].split(",").map { it.toInt() }
    val seeds = args[3].toInt()
    val mode = args.getOrNull(4)?.also { require(it == "local" || it == "centerlocal") { "chế độ $it không có" } }
    val pieces = defaultPieces(baseLevel)
    val problem = EvolveProblem(pieces, baseLevel)
    val log: (String) -> Unit = { synchronized(System.out) { println(it) } }
    log("cấp $baseLevel: ${problem.refiners.size} refiner, ${problem.amps.size} amp, ${problem.openCells.size} ô đặt được, " +
        "$generations thế hệ x ${PARENTS * COPIES} bản sao = ${generations.toLong() * PARENTS * COPIES} lần đánh giá")

    val annealStart = System.nanoTime()
    val annealed = annealLayout(pieces, problem.board)
    val annealEval = evaluateLayout(annealed)
    log("anneal mặc định (4 lượt x 400000 vòng lặp): ${annealEval.energy}, ${annealed.centers.size} center, " +
        "${"%.1f".format((System.nanoTime() - annealStart) / 1e9)}s")

    val pool = Executors.newFixedThreadPool(Runtime.getRuntime().availableProcessors())
    val jobs = changeList.flatMap { changes -> (0 until seeds).map { seed -> changes to seed.toLong() } }
    val results = jobs.map { (changes, seed) -> pool.submit<Pair<Int, Individual>> { changes to evolve(problem, generations, changes, seed, mode, log) } }
    for (future in results) {
        val (changes, best) = future.get()
        val check = evaluateLayout(problem.toLayout(best))
        log("kết quả m=$changes: ${best.energy}, ${best.centers} center (evaluateLayout: ${check.energy}, refiner tắt ${check.inactive})")
    }
    pool.shutdown()
}
