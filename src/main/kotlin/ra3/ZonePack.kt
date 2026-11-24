// Cận trên "sức chứa vùng" và bước dựng bố cục bằng cách xếp các vùng amp rời nhau.
//
// Lập luận của cận: mỗi refiner được phủ gán cho amp có hệ số lớn nhất trong các amp phủ nó, nên năng
// lượng bằng tổng năng lượng gốc cộng tổng (hệ số - 1) x năng lượng gốc của các refiner gán cho từng amp.
// Refiner gán cho một amp nằm trong vùng hình thoi của amp đó, và refiner cần c loại center thì kề ít nhất c
// center. Gọi C là tập ô center trong vùng; coi vành ngoài vùng toàn center. Mỗi ô không thuộc C có số
// center kề tính được từ C, và các refiner gán cho amp phải đặt được vào những ô đó, mỗi refiner một ô có đủ
// số center kề. Duyệt mọi C cho ra những tổ hợp (số refiner cần 1, 2, 3 loại center) mà một vùng có thể
// nhận; chỉ phụ thuộc bán kính. Cận là tổng lớn nhất khi chia refiner cho các amp theo ràng buộc đó.
//
// Bước dựng bố cục đặt các vùng amp cạnh nhau mà không chồng lên nhau, xếp refiner vào từng vùng (trước hết
// theo cách chia kho cho từng vùng, không được thì quay lui theo từng ô), rồi đặt các refiner còn lại ra
// ngoài, mỗi cái kèm center nó cần. Bố cục dựng được chỉ dùng làm mốc; nếu nó chạm cận sức chứa vùng thì đó
// là tối ưu.
package ra3

import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

private val STEPS = arrayOf(intArrayOf(1, 0), intArrayOf(-1, 0), intArrayOf(0, 1), intArrayOf(0, -1))

private val capacityCache = ConcurrentHashMap<Int, Int>()

// Số refiner tối đa trong vùng bán kính radius, khi vành ngoài toàn center và mỗi refiner chỉ cần một
// center kề. Ô của amp ở giữa không phải center.
fun zoneCapacity(radius: Int): Int = capacityCache.computeIfAbsent(radius) { computeCapacity(it) }

private fun computeCapacity(radius: Int): Int {
    val xs = ArrayList<Int>()
    val ys = ArrayList<Int>()
    for (y in -radius..radius) for (x in -radius..radius) {
        if (abs(x) + abs(y) in 1..radius) { xs.add(x); ys.add(y) }
    }
    val n = xs.size
    val index = HashMap<Pair<Int, Int>, Int>()
    for (i in 0 until n) index[xs[i] to ys[i]] = i
    val touchesRing = BooleanArray(n)
    val neighbors = Array(n) { i ->
        STEPS.mapNotNull { (dx, dy) ->
            val x = xs[i] + dx
            val y = ys[i] + dy
            if (abs(x) + abs(y) == radius + 1) touchesRing[i] = true
            index[x to y]
        }.toIntArray()
    }
    val role = IntArray(n)   // 0 chưa quyết, 1 refiner, 2 center
    var best = 0

    fun ok(c: Int): Boolean {
        if (role[c] != 1 || touchesRing[c]) return true
        for (nb in neighbors[c]) if (role[nb] != 1) return true
        return false
    }

    fun search(pos: Int, count: Int) {
        if (count + n - pos <= best) return
        if (pos == n) { best = count; return }
        for (r in 1..2) {
            role[pos] = r
            if (ok(pos) && neighbors[pos].all { ok(it) }) search(pos + 1, if (r == 1) count + 1 else count)
        }
        role[pos] = 0
    }
    search(0, 0)
    return best
}

private val degreeCache = ConcurrentHashMap<Int, Array<IntArray>>()

// most[b2][b3]: số ô refiner tối đa trong vùng bán kính radius (ô không phải center và kề ít nhất một center),
// xét các cách chọn tập center C có ít nhất b2 ô kề từ 2 center trở lên và ít nhất b3 ô kề từ 3 center trở lên;
// -1 nếu không có C nào như vậy. Vành ngoài vùng tính là center, ô của amp thì không.
private fun degreeTable(radius: Int): Array<IntArray> = degreeCache.computeIfAbsent(radius) { computeDegreeTable(it) }

private const val DEGREE_TABLE_MAX_CELLS = 24

private fun computeDegreeTable(radius: Int): Array<IntArray> {
    val shape = zoneShape(radius)
    val n = shape.n
    val nearMask = IntArray(n) { i -> shape.zoneNeighbors[i].fold(0) { m, j -> m or (1 shl j) } }
    val ringDegree = IntArray(n) { shape.ringNeighbors[it].size }
    val most = Array(n + 2) { IntArray(n + 2) { -1 } }
    for (centers in 0 until (1 shl n)) {
        var a1 = 0
        var a2 = 0
        var a3 = 0
        for (j in 0 until n) {
            if ((centers shr j) and 1 != 0) continue
            val d = ringDegree[j] + Integer.bitCount(centers and nearMask[j])
            if (d >= 1) a1++
            if (d >= 2) a2++
            if (d >= 3) a3++
        }
        if (a1 > most[a2][a3]) most[a2][a3] = a1
    }
    for (b2 in n downTo 0) for (b3 in n downTo 0) {
        most[b2][b3] = max(most[b2][b3], max(most[b2 + 1][b3], most[b2][b3 + 1]))
    }
    return most
}

private const val BOUND_DP_LIMIT = 200_000_000L

// Cận trên của năng lượng, hoặc null nếu không áp dụng được (không có amp, hay có refiner không cần center).
// Trong cùng một nhóm số loại center, đổi chỗ hai refiner giữa hai vùng không làm đổi ràng buộc, nên có một
// cách chia tối ưu mà amp hệ số cao nhận refiner giá trị cao hơn trong mỗi nhóm. Vì vậy duyệt amp theo hệ số
// giảm dần, mỗi amp lấy tiếp một đoạn đầu của phần còn lại trong mỗi nhóm, và quy hoạch động trên số refiner
// đã dùng của từng nhóm. Thêm refiner cần một loại center vào vùng không bao giờ làm giảm năng lượng, nên với
// mỗi (n2, n3) chỉ cần xét n1 lớn nhất.
fun zoneCapacityBound(pieces: List<Piece>): Double? {
    val amps = pieces.filter { it.kind == Kind.AMP && it.value > 1.0 }.sortedByDescending { it.value }
    val refiners = pieces.filter { it.kind == Kind.REFINER }
    if (amps.isEmpty() || refiners.any { it.needMask == 0 }) return null
    if (amps.any { zoneShape(it.radius).n > DEGREE_TABLE_MAX_CELLS }) return countOnlyBound(amps, refiners)

    val groups = (1..3).map { c -> refiners.filter { popcount(it.needMask) == c }.map { it.value }.sortedDescending() }
    val prefix = groups.map { list -> DoubleArray(list.size + 1).also { for (i in list.indices) it[i + 1] = it[i] + list[i] } }
    val totalCap = amps.sumOf { zoneCapacity(it.radius) }
    val l1 = min(groups[0].size, totalCap)
    val l2 = min(groups[1].size, totalCap)
    val l3 = min(groups[2].size, totalCap)
    val states = (l1 + 1).toLong() * (l2 + 1) * (l3 + 1)
    val work = states * amps.sumOf { (zoneCapacity(it.radius) + 1).toLong() * (zoneCapacity(it.radius) + 1) }
    if (work > BOUND_DP_LIMIT) return countOnlyBound(amps, refiners)

    fun index(u1: Int, u2: Int, u3: Int) = (u1 * (l2 + 1) + u2) * (l3 + 1) + u3
    var dp = DoubleArray(states.toInt()) { Double.NEGATIVE_INFINITY }
    dp[0] = 0.0
    for (amp in amps) {
        val most = degreeTable(amp.radius)
        val gain = amp.value - 1
        val next = DoubleArray(dp.size) { Double.NEGATIVE_INFINITY }
        for (u1 in 0..l1) for (u2 in 0..l2) for (u3 in 0..l3) {
            val from = dp[index(u1, u2, u3)]
            if (from == Double.NEGATIVE_INFINITY) continue
            for (n3 in 0..l3 - u3) for (n2 in 0..l2 - u2) {
                if (n2 + n3 >= most.size) break
                val total = most[n2 + n3][n3]
                if (total < n2 + n3) break
                val n1 = min(total - n2 - n3, l1 - u1)
                val value = from + gain * (
                    prefix[0][u1 + n1] - prefix[0][u1] + prefix[1][u2 + n2] - prefix[1][u2] + prefix[2][u3 + n3] - prefix[2][u3]
                    )
                val to = index(u1 + n1, u2 + n2, u3 + n3)
                if (value > next[to]) next[to] = value
            }
        }
        dp = next
    }
    return refiners.sumOf { it.value } + dp.max()
}

// Cận chỉ theo sức chứa vùng: refiner giá trị cao nhất vào amp hệ số cao nhất, mỗi amp nhận tối đa bằng sức
// chứa vùng. Lỏng hơn cận theo số center kề, dùng khi vùng quá lớn để duyệt hết tập center hoặc quy hoạch
// động quá lớn.
private fun countOnlyBound(amps: List<Piece>, refiners: List<Piece>): Double {
    val values = refiners.map { it.value }.sortedDescending()
    var bound = values.sum()
    var next = 0
    for (amp in amps) {
        val take = min(zoneCapacity(amp.radius), values.size - next)
        for (i in next until next + take) bound += values[i] * (amp.value - 1)
        next += take
    }
    return bound
}

// Phần bài toán mà mọi bố cục đạt cận sức chứa vùng phải chứa, dùng để chứng minh số center ít nhất (lệnh sweep và
// fixed trong src/experiments). Ở mọi bố cục có năng lượng energy, mỗi refiner trong refiners nằm trong vùng của một
// amp trong amps; khi fullZones thì vùng của mỗi amp chứa đúng sức chứa của nó trong số refiners. Rộng hơn, vùng của
// mỗi amp trong fullAmps chứa đúng sức chứa của nó, không vùng nào trong số đó có chung refiner, và trong các vùng đó
// có ít nhất fullTwo refiner cần từ hai loại center, fullThree refiner cần ba loại.
class CoveredAtBound(
    val energy: Double,
    val refiners: List<Piece>,
    val amps: List<Piece>,
    val fullZones: Boolean,
    val fullAmps: List<Piece> = if (fullZones) amps else emptyList(),
    val fullTwo: Int = if (fullZones) refiners.count { popcount(it.needMask) >= 2 } else 0,
    val fullThree: Int = if (fullZones) refiners.count { popcount(it.needMask) == 3 } else 0,
)

// Null nếu không áp dụng được. Khi amp khác hệ số mà các amp hệ số lớn nhất không phủ được mọi refiner (energy dưới
// mức trần) thì dùng coveredByRemoval; khi chúng phủ được mọi refiner (energy là mức trần) thì chỉ giữ các amp đó,
// vì amp hệ số thấp hơn không góp gì vào năng lượng.
//
// Lập luận: khi chỉ có một hệ số f, năng lượng bằng tổng năng lượng gốc cộng (f - 1) x tổng giá trị các refiner được
// phủ. Bố cục thật nào cũng cho ra một cách chia thoả ràng buộc của cận sức chứa vùng với cùng năng lượng, nên ở năng
// lượng bằng cận, số refiner được phủ trong mỗi nhóm số loại center không nhỏ hơn số nhỏ nhất k trong các cách chia
// đạt cận. Trong một nhóm, refiner được phủ luôn là những refiner giá trị cao nhất: đổi một refiner được phủ lấy một
// refiner giá trị cao hơn chưa được phủ thì năng lượng vượt cận. Vì vậy refiner có giá trị lớn hơn giá trị thứ k
// chắc chắn được phủ. Với các refiner có giá trị bằng đúng giá trị thứ k thì chỉ biết tổng số được phủ, nên mỗi loại
// chỉ tính phần vẫn phải được phủ khi các loại khác cùng giá trị được phủ hết.
fun coveredAtBound(pieces: List<Piece>): CoveredAtBound? {
    val boosting = pieces.filter { it.kind == Kind.AMP && it.value > 1.0 }
    val refiners = pieces.filter { it.kind == Kind.REFINER }
    if (boosting.isEmpty() || refiners.isEmpty() || refiners.any { it.needMask == 0 }) return null
    val factor = boosting.maxOf { it.value }
    val amps = boosting.filter { it.value == factor }

    val groups = (1..3).map { c -> refiners.filter { popcount(it.needMask) == c }.sortedByDescending { it.value } }
    val prefix = groups.map { list -> DoubleArray(list.size + 1).also { for (i in list.indices) it[i + 1] = it[i] + list[i].value } }
    val totalCap = amps.sumOf { zoneCapacity(it.radius) }
    val l1 = min(groups[0].size, totalCap)
    val l2 = min(groups[1].size, totalCap)
    val l3 = min(groups[2].size, totalCap)

    // reach[u2][u3]: số refiner cần một loại center được phủ nhiều nhất khi có u2, u3 refiner cần hai, ba loại được
    // phủ; -1 nếu không chia được. Mọi số nhỏ hơn cũng chia được, vì vùng nhận ít refiner cần một loại hơn vẫn hợp.
    var reach = Array(l2 + 1) { IntArray(l3 + 1) { -1 } }
    reach[0][0] = 0
    for (amp in amps) {
        val cap = zoneCapacity(amp.radius)
        val table = if (zoneShape(amp.radius).n <= DEGREE_TABLE_MAX_CELLS) degreeTable(amp.radius) else null
        // Như degreeTable; vùng quá lớn để duyệt tập center thì chỉ giới hạn theo sức chứa.
        fun most(b2: Int, b3: Int): Int = when {
            table == null -> if (b2 <= cap) cap else -1
            b2 < table.size -> table[b2][b3]
            else -> -1
        }
        val next = Array(l2 + 1) { IntArray(l3 + 1) { -1 } }
        for (u2 in 0..l2) for (u3 in 0..l3) {
            val from = reach[u2][u3]
            if (from < 0) continue
            for (n3 in 0..l3 - u3) for (n2 in 0..l2 - u2) {
                val total = most(n2 + n3, n3)
                if (total < n2 + n3) break
                val u1 = min(l1, from + total - n2 - n3)
                if (u1 > next[u2 + n2][u3 + n3]) next[u2 + n2][u3 + n3] = u1
            }
        }
        reach = next
    }

    var best = Double.NEGATIVE_INFINITY
    for (u2 in 0..l2) for (u3 in 0..l3) {
        val m = reach[u2][u3]
        if (m >= 0) best = max(best, prefix[0][m] + prefix[1][u2] + prefix[2][u3])
    }
    val least = IntArray(3) { groups[it].size }
    for (u2 in 0..l2) for (u3 in 0..l3) for (u1 in 0..reach[u2][u3]) {
        if (prefix[0][u1] + prefix[1][u2] + prefix[2][u3] < best - COVERED_EPS) continue
        least[0] = min(least[0], u1)
        least[1] = min(least[1], u2)
        least[2] = min(least[2], u3)
    }
    if (amps.size < boosting.size && (0..2).any { least[it] < groups[it].size }) return coveredByRemoval(pieces, boosting)

    val covered = ArrayList<Piece>()
    for (g in 0..2) {
        val k = least[g]
        if (k == 0) continue
        val cut = groups[g][k - 1].value
        val above = groups[g].filter { it.value > cut }
        covered.addAll(above)
        val tied = groups[g].filter { it.value == cut }
        for (same in tied.groupBy { it.id to it.level }.values) {
            val sure = k - above.size - (tied.size - same.size)
            if (sure > 0) covered.addAll(same.take(sure))
        }
    }
    return CoveredAtBound(baseEnergyOf(pieces) + (factor - 1) * best, covered, amps, covered.size == totalCap)
}

// Amp khác hệ số, energy dưới mức trần. Gọi B là cận sức chứa vùng của pieces. Ở một bố cục có refiner loại k (giá
// trị v) không nằm trong vùng amp nào, bỏ refiner đó đi thì các refiner khác vẫn hoạt động như cũ và là một bố cục
// của bộ công trình bớt một refiner loại k, nên năng lượng không quá B' + v, với B' là cận của bộ đó; refiner đó bị
// tắt thì không quá B'. Vì vậy khi B' + v < B, ở năng lượng B mọi refiner loại k đều hoạt động và nằm trong vùng của
// một amp. Không biết refiner nằm trong vùng của amp nào, nên giữ mọi amp hệ số lớn hơn 1.
//
// Vùng của các amp hệ số lớn nhất f1 (tổng sức chứa C) có thể phải đầy. Ở năng lượng B mọi refiner hoạt động, nên
// phần cộng thêm B - (tổng giá trị gốc) bằng (f1 - 1) x tổng S + phần của refiner ngoài S, với S là các refiner nằm
// trong các vùng đó; refiner ngoài S nhận hệ số không quá f2, hệ số lớn thứ hai. S có tối đa C refiner. Nếu S chỉ có
// C - 1 refiner thì phần cộng thêm không quá (f1 - 1) x (tổng C - 1 giá trị cao nhất) + (f2 - 1) x (phần còn lại);
// nhỏ hơn mức cần thì S có đúng C refiner, nên mỗi vùng chứa đúng sức chứa và không vùng nào có chung refiner.
// Khi đó tổng S ít nhất là X = (mức cần - (f2 - 1) x tổng mọi giá trị) / (f1 - f2). S có C refiner, tổng không dưới
// X, nên số refiner cần từ hai loại center trong S ít nhất là t nhỏ nhất mà t refiner như vậy giá trị cao nhất cộng
// C - t refiner còn lại giá trị cao nhất đạt X; tương tự với ba loại.
private fun coveredByRemoval(pieces: List<Piece>, boosting: List<Piece>): CoveredAtBound? {
    val bound = zoneCapacityBound(pieces) ?: return null
    val refiners = pieces.filter { it.kind == Kind.REFINER }
    val covered = ArrayList<Piece>()
    for (same in refiners.groupBy { it.id to it.level }.values) {
        val without = zoneCapacityBound(pieces - same[0]) ?: continue
        if (without + same[0].value < bound - COVERED_EPS) covered.addAll(same)
    }

    val f1 = boosting.maxOf { it.value }
    val f2 = boosting.filter { it.value < f1 }.maxOf { it.value }
    val top = boosting.filter { it.value == f1 }
    val capacity = top.sumOf { zoneCapacity(it.radius) }
    val values = refiners.map { it.value }.sortedDescending()
    val total = values.sum()
    val need = bound - total
    // Bài toán của sweep bỏ refiner ngoài covered, nên vùng chỉ còn đầy trong bài toán đó khi covered là mọi refiner.
    if (covered.size < refiners.size || capacity > values.size) return CoveredAtBound(bound, covered, boosting, false)
    val shortTop = values.take(capacity - 1).sum()
    if ((f1 - 1) * shortTop + (f2 - 1) * (total - shortTop) >= need - COVERED_EPS) return CoveredAtBound(bound, covered, boosting, false)

    val least = (need - (f2 - 1) * total) / (f1 - f2)
    fun fewest(inGroup: (Piece) -> Boolean): Int {
        val group = refiners.filter(inGroup).map { it.value }.sortedDescending()
        val rest = refiners.filterNot(inGroup).map { it.value }.sortedDescending()
        for (t in 0..minOf(capacity, group.size)) {
            if (capacity - t > rest.size) continue
            if (group.take(t).sum() + rest.take(capacity - t).sum() >= least - COVERED_EPS) return t
        }
        return 0
    }
    return CoveredAtBound(bound, covered, boosting, false, top,
        fewest { popcount(it.needMask) >= 2 }, fewest { popcount(it.needMask) == 3 })
}

private const val COVERED_EPS = 1e-6

private class PackType(val id: String, val level: Int, val value: Double, val need: Int) {
    val needCount = popcount(need)
}

// Vùng của một amp đặt ở (ax, ay) cùng vành ngoài: hình thoi bán kính radius + 1.
private class ZoneBox(val amp: Piece, val ax: Int, val ay: Int)

// Đặt hình thoi vùng cùng vành ngoài của từng amp (bán kính lớn trước) vào chỗ đầu tiên theo thứ tự hàng rồi cột mà
// mọi ô của hình thoi đều đặt được và chưa thuộc hình thoi nào khác. Mọi ô kề một ô trong vùng đều thuộc hình thoi,
// nên các vùng xếp riêng được. Đánh dấu các ô đã dùng vào taken; trả về null nếu không đặt đủ.
private fun placeBoxes(amps: List<Piece>, board: Board, taken: BooleanArray): List<ZoneBox>? {
    val boxes = ArrayList<ZoneBox>()
    for (amp in amps.sortedByDescending { it.radius }) {
        val reach = amp.radius + 1
        var placed: ZoneBox? = null
        search@ for (ay in 0 until GRID_HEIGHT) for (ax in 0 until GRID_WIDTH) {
            var ok = true
            check@ for (dy in -reach..reach) for (dx in -reach..reach) {
                if (abs(dx) + abs(dy) > reach) continue
                val x = ax + dx
                val y = ay + dy
                if (!board.isOpen(x, y) || taken[y * GRID_WIDTH + x]) { ok = false; break@check }
            }
            if (ok) { placed = ZoneBox(amp, ax, ay); break@search }
        }
        val box = placed ?: return null
        for (dy in -reach..reach) for (dx in -reach..reach) {
            if (abs(dx) + abs(dy) <= reach) taken[(box.ay + dy) * GRID_WIDTH + box.ax + dx] = true
        }
        boxes.add(box)
    }
    return boxes
}

private class PackStop : RuntimeException(null, null, false, false)

private const val UNDECIDED = -2
private const val CENTER = -1
private const val COLORING_LIMIT = 100_000

// Xếp refiner vào các vùng cùng hệ số bằng quay lui. Mỗi ô trong vùng nhận một loại refiner hoặc làm
// center; ô ở vành ngoài luôn là center. Loại của từng center không chọn lúc quay lui: mỗi bước chỉ thu hẹp
// tập loại còn dùng được của các center (dom) theo những gì refiner kề cần, tới lá mới chọn hẳn.
private class GroupSearch(
    boxes: List<ZoneBox>,
    val types: List<PackType>,
    val left: IntArray,
    val nodeLimit: Long,
    val checkpoint: () -> Unit,
) {
    val gx = ArrayList<Int>()
    val gy = ArrayList<Int>()
    private val inZone = ArrayList<Boolean>()
    private val zoneOf = ArrayList<Int>()
    private val neighbors: Array<IntArray>
    private val order: IntArray                  // các ô trong vùng, theo thứ tự quay lui
    private val caps = boxes.map { zoneCapacity(it.amp.radius) }.toIntArray()
    private val capAfter = IntArray(boxes.size)
    private val restInZone: IntArray             // số ô trong vùng từ vị trí pos tới hết vùng đó
    val n: Int
    private val role: IntArray                   // UNDECIDED, CENTER hoặc chỉ số loại refiner
    private val dom: IntArray
    private val placed = IntArray(boxes.size)
    private var nodes = 0L
    private var best = 0.0
    private var stopAtFirst = false
    var solution: Pair<IntArray, IntArray>? = null   // (role, loại center hoặc -1)

    init {
        boxes.forEachIndexed { z, box ->
            val r = box.amp.radius
            for (dy in -r - 1..r + 1) for (dx in -r - 1..r + 1) {
                val d = abs(dx) + abs(dy)
                if (d == 0 || d > r + 1) continue
                gx.add(box.ax + dx); gy.add(box.ay + dy); inZone.add(d <= r); zoneOf.add(z)
            }
        }
        n = gx.size
        val index = HashMap<Pair<Int, Int>, Int>()
        for (i in 0 until n) index[gx[i] to gy[i]] = i
        neighbors = Array(n) { i -> STEPS.mapNotNull { (dx, dy) -> index[(gx[i] + dx) to (gy[i] + dy)] }.toIntArray() }
        order = (0 until n).filter { inZone[it] }.toIntArray()
        for (z in boxes.indices.reversed()) capAfter[z] = if (z + 1 < boxes.size) capAfter[z + 1] + caps[z + 1] else 0
        restInZone = IntArray(order.size + 1)
        for (i in order.size - 1 downTo 0) {
            val sameZoneNext = i + 1 < order.size && zoneOf[order[i + 1]] == zoneOf[order[i]]
            restInZone[i] = (if (sameZoneNext) restInZone[i + 1] else 0) + 1
        }
        role = IntArray(n) { if (inZone[it]) UNDECIDED else CENTER }
        dom = IntArray(n)
    }

    // Năng lượng gốc lớn nhất còn có thể thêm từ vị trí pos trở đi: số chỗ còn lại theo sức chứa từng vùng,
    // lấp bằng refiner giá trị cao nhất còn trong kho.
    private fun optimistic(pos: Int): Double {
        if (pos == order.size) return 0.0
        val z = zoneOf[order[pos]]
        var slots = min(caps[z] - placed[z], restInZone[pos]) + capAfter[z]
        var sum = 0.0
        for (k in types.indices) {
            if (slots == 0) break
            val take = min(slots, left[k])
            sum += take * types[k].value
            slots -= take
        }
        return sum
    }

    // Tính lại dom của mọi center. Với mỗi refiner và mỗi loại nó cần, phải còn ít nhất một ô kề có thể cấp
    // loại đó (center có loại đó trong dom, hoặc ô chưa quyết); nếu chỉ còn đúng một center thì center đó
    // buộc phải là loại này. Trả về false khi có mâu thuẫn.
    private fun propagate(): Boolean {
        for (c in 0 until n) dom[c] = if (role[c] == CENTER) 7 else 0
        var changed = true
        while (changed) {
            changed = false
            for (c in 0 until n) {
                val k = role[c]
                if (k < 0) continue
                val need = types[k].need
                var open = 0
                var centers = 0
                for (nb in neighbors[c]) {
                    if (role[nb] == UNDECIDED) open++ else if (role[nb] == CENTER) centers++
                }
                if (types[k].needCount > open + centers) return false
                for (t in 0 until 3) {
                    val bit = 1 shl t
                    if ((need and bit) == 0) continue
                    var providers = open
                    var only = -1
                    for (nb in neighbors[c]) {
                        if (role[nb] == CENTER && (dom[nb] and bit) != 0) { providers++; only = nb }
                    }
                    if (providers == 0) return false
                    if (providers == 1 && only >= 0 && dom[only] != bit) {
                        dom[only] = bit
                        changed = true
                    }
                }
            }
        }
        return true
    }

    // Chọn hẳn loại cho các center kề refiner. Trả về mảng loại center (-1 với ô không phải center kề
    // refiner), hoặc null nếu không chọn được.
    private fun colorAll(): IntArray? {
        val color = IntArray(n) { -1 }
        val list = (0 until n).filter { c -> role[c] == CENTER && neighbors[c].any { role[it] >= 0 } }
        var steps = 0

        fun satisfied(r: Int): Boolean {
            var have = 0
            for (nb in neighbors[r]) {
                if (role[nb] != CENTER) continue
                if (color[nb] < 0) return true
                have = have or (1 shl color[nb])
            }
            return (types[role[r]].need and have.inv()) == 0
        }

        fun assign(i: Int): Boolean {
            if (i == list.size) return true
            if (++steps > COLORING_LIMIT) return false
            tick()
            val c = list[i]
            for (t in 0 until 3) {
                if ((dom[c] and (1 shl t)) == 0) continue
                color[c] = t
                if (neighbors[c].all { role[it] < 0 || satisfied(it) } && assign(i + 1)) return true
            }
            color[c] = -1
            return false
        }
        return if (assign(0)) color else null
    }

    // Đếm một nút; bước chọn loại center ở lá cũng tính vào giới hạn số nút.
    private fun tick() {
        if ((++nodes and 4095L) == 0L) {
            checkpoint()
            if (nodes > nodeLimit) throw PackStop()
        }
    }

    private fun search(pos: Int, value: Double) {
        tick()
        if (value + optimistic(pos) <= best + 1e-9) return
        if (pos == order.size) {
            val color = colorAll() ?: return
            best = value
            solution = role.copyOf() to color
            if (stopAtFirst) throw PackStop()
            return
        }
        val c = order[pos]
        val z = zoneOf[c]
        if (placed[z] < caps[z]) {
            for (k in types.indices) {
                if (left[k] == 0 || types[k].needCount > neighbors[c].size) continue
                role[c] = k; left[k]--; placed[z]++
                if (propagate()) search(pos + 1, value + types[k].value)
                role[c] = UNDECIDED; left[k]++; placed[z]--
            }
        }
        role[c] = CENTER
        if (propagate()) search(pos + 1, value)
        role[c] = UNDECIDED
    }

    // Trước hết tìm cách xếp chạm cận (lấp đầy mọi vùng bằng refiner giá trị cao nhất); không thấy thì lấy
    // cách xếp tốt nhất tìm được trong giới hạn số nút. PackStop thoát khỏi quay lui mà không hoàn tác, nên
    // mỗi lần thử bắt đầu lại từ trạng thái sạch.
    fun run() {
        val target = optimistic(0)
        val leftAtStart = left.copyOf()
        for (reach in listOf(true, false)) {
            stopAtFirst = reach
            best = if (reach) target - 1e-6 else -1.0
            nodes = 0
            try {
                search(0, 0.0)
            } catch (_: PackStop) {
            }
            leftAtStart.copyInto(left)
            for (c in 0 until n) role[c] = if (inZone[c]) UNDECIDED else CENTER
            placed.fill(0)
            if (solution != null) return
        }
    }
}

// Hình dạng vùng bán kính radius quanh amp ở (0, 0): các ô trong vùng, các ô vành ngoài, ô kề của từng ô
// trong vùng, và 8 phép đối xứng của lưới viết thành ánh xạ chỉ số ô.
private class ZoneShape(radius: Int) {
    val dx: IntArray
    val dy: IntArray
    val ringDx: IntArray
    val ringDy: IntArray
    val n: Int
    val zoneNeighbors: Array<IntArray>
    val ringNeighbors: Array<IntArray>
    val symmetries: List<IntArray>

    init {
        val cells = ArrayList<Pair<Int, Int>>()
        val ring = ArrayList<Pair<Int, Int>>()
        for (y in -radius - 1..radius + 1) for (x in -radius - 1..radius + 1) {
            when (abs(x) + abs(y)) {
                in 1..radius -> cells.add(x to y)
                radius + 1 -> ring.add(x to y)
            }
        }
        n = cells.size
        dx = IntArray(n) { cells[it].first }
        dy = IntArray(n) { cells[it].second }
        ringDx = IntArray(ring.size) { ring[it].first }
        ringDy = IntArray(ring.size) { ring[it].second }
        val cellIndex = cells.withIndex().associate { it.value to it.index }
        val ringIndex = ring.withIndex().associate { it.value to it.index }
        zoneNeighbors = Array(n) { i -> STEPS.mapNotNull { (sx, sy) -> cellIndex[(dx[i] + sx) to (dy[i] + sy)] }.toIntArray() }
        ringNeighbors = Array(n) { i -> STEPS.mapNotNull { (sx, sy) -> ringIndex[(dx[i] + sx) to (dy[i] + sy)] }.toIntArray() }
        symmetries = (1 until 8).map { t ->
            IntArray(n) { i ->
                var x = if ((t and 1) != 0) -dx[i] else dx[i]
                var y = if ((t and 2) != 0) -dy[i] else dy[i]
                if ((t and 4) != 0) { val s = x; x = y; y = s }
                cellIndex.getValue(x to y)
            }
        }
    }

    val ringSize get() = ringDx.size
}

private val shapeCache = ConcurrentHashMap<Int, ZoneShape>()

private fun zoneShape(radius: Int): ZoneShape = shapeCache.computeIfAbsent(radius) { ZoneShape(it) }

// Đếm nút cho bước xếp theo cách chia kho; quá giới hạn thì ném PackStop.
private class NodeBudget(val limit: Long, val checkpoint: () -> Unit) {
    var nodes = 0L
    fun tick() {
        if ((++nodes and 4095L) == 0L) {
            checkpoint()
            if (nodes > limit) throw PackStop()
        }
    }
}

// Cách xếp một vùng: mask nhu cầu center của refiner ở từng ô (0 nếu ô đó là center), loại center ở từng ô
// trong vùng và ở từng ô vành (-1 nếu center đó không kề refiner nào).
private class ZoneFill(val cellNeed: IntArray, val cellColor: IntArray, val ringColor: IntArray)

// Xếp đúng want[m] refiner có mask nhu cầu m (m từ 1 tới 7) vào một vùng; mọi ô khác trong vùng và mọi ô
// vành là center. Duyệt các tập ô center đã gộp theo đối xứng; với mỗi tập, chọn loại center bằng quay lui,
// cắt nhánh theo điều kiện Hall, rồi ghép refiner vào ô. Trả về null nếu không xếp được.
private fun fillZone(shape: ZoneShape, want: IntArray, budget: NodeBudget): ZoneFill? {
    val count = want.sum()
    val k = shape.n - count
    if (k < 0) return null
    val masks = (1..7).filter { want[it] > 0 }.toIntArray()
    val subset = IntArray(k) { it }
    while (true) {
        budget.tick()
        if (isCanonical(shape, subset)) tryCenters(shape, subset, want, masks, budget)?.let { return it }
        var i = k - 1
        while (i >= 0 && subset[i] == shape.n - k + i) i--
        if (i < 0) return null
        subset[i]++
        for (j in i + 1 until k) subset[j] = subset[j - 1] + 1
    }
}

// Tập ô (đã sắp tăng dần) có nhỏ nhất theo thứ tự từ điển trong các ảnh của nó qua phép đối xứng không.
private fun isCanonical(shape: ZoneShape, subset: IntArray): Boolean {
    val image = IntArray(subset.size)
    for (map in shape.symmetries) {
        for (j in subset.indices) image[j] = map[subset[j]]
        image.sort()
        for (j in subset.indices) {
            if (image[j] != subset[j]) {
                if (image[j] < subset[j]) return false
                break
            }
        }
    }
    return true
}

private fun tryCenters(shape: ZoneShape, subset: IntArray, want: IntArray, masks: IntArray, budget: NodeBudget): ZoneFill? {
    val ringSize = shape.ringSize
    // Center đánh số: ô vành 0 until ringSize, ô center trong vùng ringSize + vị trí trong subset.
    val centerOf = IntArray(shape.n) { -1 }
    subset.forEachIndexed { j, c -> centerOf[c] = ringSize + j }
    val cells = (0 until shape.n).filter { centerOf[it] < 0 }.toIntArray()
    val adjacent = Array(cells.size) { i ->
        val c = cells[i]
        (shape.ringNeighbors[c].toList() + shape.zoneNeighbors[c].filter { centerOf[it] >= 0 }.map { centerOf[it] }).toIntArray()
    }
    if (adjacent.any { it.isEmpty() }) return null
    val centerCount = ringSize + subset.size
    val degree = IntArray(centerCount)
    for (list in adjacent) for (g in list) degree[g]++
    val order = (0 until centerCount).filter { degree[it] > 0 }.sortedByDescending { degree[it] }.toIntArray()
    val color = IntArray(centerCount) { -1 }
    val compatible = IntArray(cells.size)

    // Ô j nhận được mask m khi số loại m còn thiếu không vượt quá số center kề chưa chọn loại. Điều kiện
    // Hall: với mọi tập mask S, số ô nhận được ít nhất một mask trong S không nhỏ hơn số refiner của S.
    fun hall(): Boolean {
        for (j in cells.indices) {
            var known = 0
            var free = 0
            for (g in adjacent[j]) if (color[g] < 0) free++ else known = known or (1 shl color[g])
            var bits = 0
            for (p in masks.indices) if (Integer.bitCount(masks[p] and known.inv()) <= free) bits = bits or (1 shl p)
            compatible[j] = bits
        }
        for (s in 1 until (1 shl masks.size)) {
            var need = 0
            for (p in masks.indices) if ((s and (1 shl p)) != 0) need += want[masks[p]]
            var ok = 0
            for (bits in compatible) if ((bits and s) != 0) ok++
            if (ok < need) return false
        }
        return true
    }

    fun assign(i: Int): Boolean {
        budget.tick()
        if (i == order.size) return true
        val g = order[i]
        for (c in 0 until 3) {
            color[g] = c
            if (hall() && assign(i + 1)) return true
        }
        color[g] = -1
        return false
    }

    if (!hall() || !assign(0)) return null

    // Ghép refiner vào ô bằng đường tăng; điều kiện Hall đã thoả nên luôn ghép đủ.
    val slots = masks.flatMap { m -> List(want[m]) { m } }
    val slotOfCell = IntArray(cells.size) { -1 }
    val avail = IntArray(cells.size) { j -> adjacent[j].fold(0) { a, g -> a or (1 shl color[g]) } }
    fun augment(s: Int, seen: BooleanArray): Boolean {
        for (j in cells.indices) {
            if (seen[j] || (slots[s] and avail[j].inv()) != 0) continue
            seen[j] = true
            if (slotOfCell[j] < 0 || augment(slotOfCell[j], seen)) { slotOfCell[j] = s; return true }
        }
        return false
    }
    for (s in slots.indices) check(augment(s, BooleanArray(cells.size))) { "Hall thoả mà không ghép được" }

    val cellNeed = IntArray(shape.n)
    val cellColor = IntArray(shape.n) { -1 }
    cells.forEachIndexed { j, c -> if (slotOfCell[j] >= 0) cellNeed[c] = slots[slotOfCell[j]] }
    subset.forEach { c -> cellColor[c] = color[centerOf[c]] }
    return ZoneFill(cellNeed, cellColor, IntArray(ringSize) { color[it] })
}

// Xếp cho một nhóm amp cùng hệ số theo cách chia kho: chọn trước mỗi vùng nhận bao nhiêu refiner của mỗi
// mask nhu cầu, rồi xếp từng vùng bằng fillZone. Chỉ tìm cách xếp chạm cận, tức là đặt hết số refiner giá trị
// cao nhất lấp đầy sức chứa các vùng. Trả về danh sách {x, y, k}: k >= 0 là refiner loại types[k], k < 0 là
// center loại -1 - k; null nếu không tìm ra. Hết giới hạn số nút thì ném PackStop.
private fun splitPack(
    zones: List<ZoneBox>,
    types: List<PackType>,
    left: IntArray,
    nodeLimit: Long,
    checkpoint: () -> Unit,
): List<IntArray>? {
    if (types.any { it.need == 0 }) return null
    val caps = zones.map { zoneCapacity(it.amp.radius) }
    val capsAfter = IntArray(zones.size) { i -> caps.drop(i + 1).sum() }
    val take = IntArray(types.size)
    var slots = min(caps.sum(), left.sum())
    for (k in types.indices) { take[k] = min(slots, left[k]); slots -= take[k] }
    val want = IntArray(8)
    for (k in types.indices) want[types[k].need] += take[k]

    val budget = NodeBudget(nodeLimit, checkpoint)
    val memo = HashMap<String, ZoneFill?>()
    val chosen = arrayOfNulls<ZoneFill>(zones.size)

    // Các cách chia s refiner từ kho rem, cách gần với tỷ lệ của kho thử trước.
    fun splits(rem: IntArray, s: Int): List<IntArray> {
        val masks = (1..7).filter { rem[it] > 0 }
        val total = rem.sum().toDouble()
        val out = ArrayList<IntArray>()
        val v = IntArray(8)
        fun build(p: Int, left: Int) {
            budget.tick()
            if (p == masks.size) { if (left == 0) out.add(v.copyOf()); return }
            val m = masks[p]
            for (c in min(rem[m], left) downTo 0) { v[m] = c; build(p + 1, left - c) }
            v[m] = 0
        }
        build(0, s)
        return out.sortedBy { u -> (1..7).sumOf { abs(u[it] - rem[it] * s / total) } }
    }

    fun place(i: Int, rem: IntArray, remTotal: Int, prevCount: Int, prev: IntArray?): Boolean {
        if (i == zones.size) return remTotal == 0
        val radius = zones[i].amp.radius
        val sameAsPrev = i > 0 && zones[i - 1].amp.radius == radius
        for (s in min(caps[i], remTotal) downTo max(0, remTotal - capsAfter[i])) {
            // Hai vùng cùng bán kính đổi chỗ cho nhau được, nên chỉ xét (s, v) không lớn hơn của vùng trước.
            if (sameAsPrev && s > prevCount) continue
            for (v in splits(rem, s)) {
                if (sameAsPrev && s == prevCount && compareVectors(v, prev!!) > 0) continue
                val key = "$radius:${v.joinToString(",")}"
                val fill = if (key in memo) memo[key] else fillZone(zoneShape(radius), v, budget).also { memo[key] = it }
                if (fill == null) continue
                chosen[i] = fill
                if (place(i + 1, IntArray(8) { rem[it] - v[it] }, remTotal - s, s, v)) return true
            }
        }
        return false
    }

    if (!place(0, want, want.sum(), 0, null)) return null

    // Gán loại refiner cụ thể cho từng ô theo mask nhu cầu, lấy trong số đã chọn ở take.
    val out = ArrayList<IntArray>()
    zones.forEachIndexed { i, box ->
        val shape = zoneShape(box.amp.radius)
        val fill = chosen[i]!!
        for (c in 0 until shape.n) {
            val x = box.ax + shape.dx[c]
            val y = box.ay + shape.dy[c]
            if (fill.cellNeed[c] != 0) {
                val k = types.indices.first { types[it].need == fill.cellNeed[c] && take[it] > 0 }
                take[k]--
                out.add(intArrayOf(x, y, k))
            } else if (fill.cellColor[c] >= 0) {
                out.add(intArrayOf(x, y, -1 - fill.cellColor[c]))
            }
        }
        for (g in 0 until shape.ringSize) {
            if (fill.ringColor[g] >= 0) out.add(intArrayOf(box.ax + shape.ringDx[g], box.ay + shape.ringDy[g], -1 - fill.ringColor[g]))
        }
    }
    return out
}

private fun compareVectors(a: IntArray, b: IntArray): Int {
    for (i in a.indices) if (a[i] != b[i]) return a[i].compareTo(b[i])
    return 0
}

// Dựng một bố cục: các vùng amp đặt rời nhau, refiner còn lại đặt ra ngoài. Trả về null nếu không xếp vừa
// bản đồ. Mỗi nhóm amp cùng hệ số thử xếp theo cách chia kho trước; không chạm cận thì quay lui theo từng ô.
// nodeLimit giới hạn số nút cho mỗi nhóm, ở mỗi cách thử.
fun packZones(pieces: List<Piece>, board: Board, nodeLimit: Long = 2_000_000, checkpoint: () -> Unit = {}): Layout? {
    val amps = pieces.filter { it.kind == Kind.AMP }
    if (amps.isEmpty()) return null
    val grouped = LinkedHashMap<String, Pair<PackType, Int>>()
    for (p in pieces.filter { it.kind == Kind.REFINER }) {
        val key = "${p.id}:${p.level}"
        val (type, count) = grouped[key] ?: (PackType(p.id, p.level, p.value, p.needMask) to 0)
        grouped[key] = type to count + 1
    }
    val sorted = grouped.values.sortedByDescending { it.first.value }
    val types = sorted.map { it.first }
    val left = sorted.map { it.second }.toIntArray()
    val inBox = BooleanArray(GRID_WIDTH * GRID_HEIGHT)
    val boxes = placeBoxes(amps, board, inBox) ?: return null

    val width = GRID_WIDTH
    val pieceAt = HashMap<Int, PlacedPiece>()
    val centerAt = HashMap<Int, Int>()
    for (box in boxes) pieceAt[box.ay * width + box.ax] = PlacedPiece(box.ax, box.ay, box.amp.id, box.amp.level)

    val groups = boxes.groupBy { it.amp.value }.toSortedMap(compareByDescending { it }).values
    for (group in groups) {
        if (group.first().amp.value <= 1.0) continue
        val split = try { splitPack(group.sortedBy { it.amp.radius }, types, left, nodeLimit, checkpoint) } catch (_: PackStop) { null }
        if (split != null) {
            for ((x, y, k) in split) {
                if (k >= 0) {
                    left[k]--
                    pieceAt[y * width + x] = PlacedPiece(x, y, types[k].id, types[k].level)
                } else {
                    centerAt[y * width + x] = -1 - k
                }
            }
            continue
        }
        val search = GroupSearch(group.sortedBy { it.amp.radius }, types, left, nodeLimit, checkpoint)
        search.run()
        val (role, color) = search.solution ?: continue
        for (c in 0 until search.n) {
            val cell = search.gy[c] * width + search.gx[c]
            if (role[c] >= 0) {
                val type = types[role[c]]
                left[role[c]]--
                pieceAt[cell] = PlacedPiece(search.gx[c], search.gy[c], type.id, type.level)
            } else if (color[c] >= 0) {
                centerAt[cell] = color[c]
            }
        }
    }

    // Refiner còn lại: đặt ngoài các vùng, ô đầu tiên theo thứ tự hàng rồi cột còn đủ chỗ cho center nó thiếu.
    fun free(x: Int, y: Int): Boolean {
        if (!board.isOpen(x, y)) return false
        val cell = y * width + x
        return !inBox[cell] && cell !in pieceAt && cell !in centerAt
    }
    val rest = types.indices.flatMap { k -> List(left[k]) { types[k] } }.sortedByDescending { it.needCount }
    for (type in rest) {
        var done = false
        search@ for (y in 0 until GRID_HEIGHT) for (x in 0 until GRID_WIDTH) {
            if (!free(x, y)) continue
            var have = 0
            val open = ArrayList<Int>(4)
            for ((dx, dy) in STEPS) {
                val nx = x + dx
                val ny = y + dy
                if (nx < 0 || ny < 0 || nx >= GRID_WIDTH || ny >= GRID_HEIGHT) continue
                centerAt[ny * width + nx]?.let { have = have or (1 shl it) }
                if (free(nx, ny)) open.add(ny * width + nx)
            }
            val missing = (0 until 3).filter { (type.need and have.inv() and (1 shl it)) != 0 }
            if (missing.size > open.size) continue
            pieceAt[y * width + x] = PlacedPiece(x, y, type.id, type.level)
            missing.forEachIndexed { i, t -> centerAt[open[i]] = t }
            done = true
            break@search
        }
        if (!done) return null
    }

    // Bỏ center không kề refiner nào. Piece và center trả về theo thứ tự ô (hàng rồi cột), giống bản TS: các bước giảm
    // center sau đó phụ thuộc thứ tự piece.
    val isRefiner = { cell: Int -> pieceAt[cell]?.let { BUILDING_BY_ID.getValue(it.id).kind == Kind.REFINER } == true }
    val centers = centerAt.toSortedMap().entries.filter { (cell, _) ->
        val x = cell % width
        val y = cell / width
        STEPS.any { (dx, dy) ->
            val nx = x + dx
            val ny = y + dy
            nx in 0 until GRID_WIDTH && ny in 0 until GRID_HEIGHT && isRefiner(ny * width + nx)
        }
    }.map { (cell, type) -> PlacedCenter(cell % width, cell / width, type) }
    return Layout(pieceAt.toSortedMap().values.toList(), centers)
}
