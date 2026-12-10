// Giảm số process center của một bố cục mà không đổi năng lượng: giữ nguyên chỗ của refiner và amp, chọn
// lại center sao cho refiner nào cũng vẫn có đủ loại center nó cần ở 4 ô kề, với số center ít nhất.
//
// Mỗi cặp (refiner, loại center nó cần) là một yêu cầu. Mỗi cặp (ô trống kề refiner, loại center) là một
// ứng viên, đáp ứng mọi yêu cầu cùng loại của các refiner kề ô đó; mỗi ô chỉ chọn được một loại. Bài toán
// là chọn ít ứng viên nhất để đáp ứng mọi yêu cầu. Các yêu cầu tách thành từng cụm không chung ô ứng viên
// nào, mỗi cụm giải riêng bằng nhánh cận. Mốc ban đầu của mỗi cụm là các center sẵn có của bố cục, nên
// hết giới hạn số nút thì kết quả vẫn không nhiều center hơn bản gốc.
package ra3

import kotlin.math.max

private const val NODE_LIMIT_PER_CLUSTER = 200_000L
private val NEIGHBORS = listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1)

// Cận dưới cho số center của mọi bố cục có tất cả refiner hoạt động: mỗi center kề tối đa 4 refiner, nên
// với mỗi loại center cần ít nhất (số refiner cần loại đó) / 4 center, làm tròn lên.
fun centerLowerBound(pieces: List<Piece>): Int = CENTER_LABELS.indices.sumOf { type ->
    val needing = pieces.count { it.kind == Kind.REFINER && (it.needMask shr type) and 1 == 1 }
    (needing + 3) / 4
}

// Cận dưới số center đã chứng minh riêng cho một cấu hình bằng máy (src/experiments, docs/min-centers.md):
// cấp 6 và cấp 7 bằng mô hình theo độ lệch hai amp; cấp 8, cấp 10, cấu hình 6510 (refiner tối đa căn cứ cấp 10, 3
// Energy Amp cấp 2, 2 Efficient Energy Amp cấp 5) và các cấu hình mặc định đã qua RA-8 (căn cứ cấp 2 tới 5) hay RA-15
// (căn cứ cấp 6, 7) bằng cách duyệt mọi cách đặt amp. Cận chỉ đúng với bố cục có năng lượng không thấp hơn energy.
private class ProvenCenterBound(val energy: Double, val centers: Int)

private val PROVEN_CENTER_BOUNDS = mapOf(
    "wood-4x1_amp-1x1" to ProvenCenterBound(72.0, 2),
    "wood-8x2_stone-4x2_amp-1x1" to ProvenCenterBound(295.2, 6),
    "wood-8x2_stone-4x2_iron-4x2_amp-1x2" to ProvenCenterBound(468.0, 6),
    "wood-12x3_stone-8x3_iron-8x3_woodStone-4x3_stoneIron-4x3_amp-2x3_effAmp-1x1" to ProvenCenterBound(1746.4, 16),
    "wood-12x3_stone-8x3_iron-8x3_woodStone-4x3_stoneIron-4x3_efficient-4x3_amp-2x3_effAmp-1x1" to ProvenCenterBound(2280.4, 27),
    "wood-12x3_stone-8x3_iron-8x3_woodStone-4x3_stoneIron-4x3_amp-2x3" to ProvenCenterBound(1672.0, 14),
    "wood-12x3_stone-8x3_iron-8x3_woodStone-4x3_stoneIron-4x3_efficient-4x3_amp-2x3" to ProvenCenterBound(2182.0, 20),
    "wood-12x4_stone-12x4_iron-12x4_woodStone-6x4_stoneIron-6x4_efficient-6x4_amp-3x4_effAmp-1x4" to ProvenCenterBound(4212.0, 27),
    "wood-12x5_stone-12x5_iron-12x5_woodStone-8x5_stoneIron-8x5_efficient-8x5_amp-3x5_effAmp-2x5" to ProvenCenterBound(6690.0, 24),
    "wood-12x5_stone-12x5_iron-12x5_woodStone-8x5_stoneIron-8x5_efficient-8x5_amp-3x2_effAmp-2x5" to ProvenCenterBound(6510.0, 31),
)

// Cận dưới cho số center của mọi bố cục có tất cả refiner hoạt động và năng lượng không thấp hơn energy: cận
// đã chứng minh riêng cho cấu hình nếu có và áp dụng được, không thì cận đơn giản.
fun centerLowerBound(input: Input, energy: Double): Int {
    val simple = centerLowerBound(toPieces(input))
    val proven = PROVEN_CENTER_BOUNDS[inputKey(input)]?.takeIf { energy >= it.energy - 1e-9 } ?: return simple
    return max(simple, proven.centers)
}

// Bố cục phải có mọi refiner hoạt động; nếu không thì trả lại nguyên bố cục. Center chỉ đặt trên ô đặt được của board.
fun minimizeCenters(layout: Layout, board: Board, nodeLimit: Long = NODE_LIMIT_PER_CLUSTER): Layout {
    if (evaluateLayout(layout).inactive > 0) return layout
    val types = CENTER_LABELS.size
    fun cellOf(x: Int, y: Int) = y * GRID_WIDTH + x
    val occupied = layout.pieces.mapTo(HashSet()) { cellOf(it.x, it.y) }

    val candidateOf = HashMap<Int, Int>()   // ô * types + loại -> chỉ số ứng viên
    val candidateCell = ArrayList<Int>()
    val candidateType = ArrayList<Int>()
    val candidateCovers = ArrayList<ArrayList<Int>>()
    val requirementOptions = ArrayList<ArrayList<Int>>()
    for (p in layout.pieces) {
        val building = BUILDING_BY_ID.getValue(p.id)
        if (building.kind != Kind.REFINER) continue
        for (type in building.needs) {
            val requirement = requirementOptions.size
            val options = ArrayList<Int>()
            for ((dx, dy) in NEIGHBORS) {
                val x = p.x + dx
                val y = p.y + dy
                if (!board.isOpen(x, y)) continue
                val cell = cellOf(x, y)
                if (cell in occupied) continue
                val candidate = candidateOf.getOrPut(cell * types + type) {
                    candidateCell.add(cell)
                    candidateType.add(type)
                    candidateCovers.add(ArrayList())
                    candidateCell.size - 1
                }
                candidateCovers[candidate].add(requirement)
                options.add(candidate)
            }
            requirementOptions.add(options)
        }
    }

    // Gom yêu cầu thành cụm: hai yêu cầu cùng cụm khi có ứng viên nằm chung một ô.
    val parent = IntArray(requirementOptions.size) { it }
    fun root(r: Int): Int {
        var x = r
        while (parent[x] != x) { parent[x] = parent[parent[x]]; x = parent[x] }
        return x
    }
    val firstAtCell = HashMap<Int, Int>()
    for (c in candidateCell.indices) for (r in candidateCovers[c]) {
        val first = firstAtCell.getOrPut(candidateCell[c]) { r }
        parent[root(r)] = root(first)
    }
    val clusters = LinkedHashMap<Int, ArrayList<Int>>()
    for (r in requirementOptions.indices) clusters.getOrPut(root(r)) { ArrayList() }.add(r)

    val existing = layout.centers.mapNotNull { candidateOf[cellOf(it.x, it.y) * types + it.type] }.toSet()
    val chosen = ArrayList<Int>()
    for (requirements in clusters.values) {
        val localRequirement = HashMap<Int, Int>()
        requirements.forEachIndexed { i, r -> localRequirement[r] = i }
        val candidates = requirements.flatMap { requirementOptions[it] }.distinct()
        val localCandidate = HashMap<Int, Int>()
        candidates.forEachIndexed { i, c -> localCandidate[c] = i }
        val localCell = HashMap<Int, Int>()
        val cellIndex = IntArray(candidates.size) { localCell.getOrPut(candidateCell[candidates[it]]) { localCell.size } }
        val search = CoverSearch(
            covers = Array(candidates.size) { i -> candidateCovers[candidates[i]].map { localRequirement.getValue(it) }.toIntArray() },
            options = Array(requirements.size) { i -> requirementOptions[requirements[i]].map { localCandidate.getValue(it) }.toIntArray() },
            cellIndex = cellIndex,
            cells = localCell.size,
            initial = candidates.indices.filter { candidates[it] in existing }.toIntArray(),
            nodeLimit = nodeLimit,
        )
        for (c in search.run()) chosen.add(candidates[c])
    }
    val centers = chosen.map { PlacedCenter(candidateCell[it] % GRID_WIDTH, candidateCell[it] / GRID_WIDTH, candidateType[it]) }
        .sortedWith(compareBy({ it.y }, { it.x }))
    return Layout(layout.pieces, centers)
}

// Nhánh cận cho một cụm. covers: ứng viên -> các yêu cầu nó đáp ứng; options: yêu cầu -> các ứng viên đáp
// ứng nó; cellIndex: ô của mỗi ứng viên. initial phải đáp ứng đủ mọi yêu cầu.
private class CoverSearch(
    private val covers: Array<IntArray>,
    private val options: Array<IntArray>,
    private val cellIndex: IntArray,
    cells: Int,
    initial: IntArray,
    private val nodeLimit: Long,
) {
    private var best = initial
    private val coverCount = IntArray(options.size)
    private var uncovered = options.size
    private val cellUsed = BooleanArray(cells)
    private val chosen = IntArray(options.size)
    private val mark = IntArray(covers.size)
    private var stamp = 0
    private var nodes = 0L
    private val byFewestOptions = options.indices.sortedBy { options[it].size }.toIntArray()

    fun run(): IntArray {
        search(0)
        return best
    }

    private fun available(c: Int) = !cellUsed[cellIndex[c]]

    // Cận dưới cho số center còn phải đặt: đếm các yêu cầu chưa đáp ứng mà tập ứng viên còn dùng được của
    // chúng đôi một rời nhau, vì mỗi yêu cầu như vậy cần một center riêng.
    private fun lowerBound(): Int {
        stamp++
        var bound = 0
        for (r in byFewestOptions) {
            if (coverCount[r] > 0) continue
            if (options[r].any { available(it) && mark[it] == stamp }) continue
            bound++
            for (c in options[r]) mark[c] = stamp
        }
        return bound
    }

    private fun choose(c: Int) {
        cellUsed[cellIndex[c]] = true
        for (r in covers[c]) if (coverCount[r]++ == 0) uncovered--
    }

    private fun unchoose(c: Int) {
        cellUsed[cellIndex[c]] = false
        for (r in covers[c]) if (--coverCount[r] == 0) uncovered++
    }

    private fun search(depth: Int) {
        nodes++
        if (uncovered == 0) {
            if (depth < best.size) best = chosen.copyOf(depth)
            return
        }
        if (depth + lowerBound() >= best.size) return
        // Rẽ nhánh theo yêu cầu chưa đáp ứng còn ít ứng viên dùng được nhất.
        var pick = -1
        var fewest = Int.MAX_VALUE
        for (r in options.indices) {
            if (coverCount[r] > 0) continue
            val count = options[r].count(::available)
            if (count < fewest) { fewest = count; pick = r }
        }
        if (fewest == 0) return
        val branches = options[pick].filter(::available).sortedByDescending { c -> covers[c].count { coverCount[it] == 0 } }
        for (c in branches) {
            if (nodes >= nodeLimit) return
            choose(c)
            chosen[depth] = c
            search(depth + 1)
            unchoose(c)
        }
    }
}
