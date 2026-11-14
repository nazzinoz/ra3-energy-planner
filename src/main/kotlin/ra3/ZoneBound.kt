// Cận trên "chia kho cho các vùng", dùng khi mọi amp giống hệt nhau (cùng loại, cùng cấp).
//
// Lập luận: mỗi refiner được phủ gán cho một amp phủ nó. Phần gán cho một amp không vượt được tối ưu của
// bài "một vùng amp riêng lẻ": vùng hình thoi quanh amp, vành ngoài toàn center, ô trong vùng là refiner
// hoặc center. Bài đó dễ hơn thực tế, vì ô nào trong thực tế là refiner của vùng khác hay amp khác thì
// ở đây được coi là center. Các vùng dùng chung kho refiner, nên tổng giá trị được phủ không vượt tối ưu
// của bài chia kho cho m vùng.
//
// Kiểm "có cách chia nào vượt T không": nếu có thì một vùng phải vượt T/m. Liệt kê mọi tập refiner mà
// một vùng chứa được với giá trị > T/m, rồi với mỗi tập, kiểm đệ quy m - 1 vùng còn lại với phần kho còn
// lại và mốc T - giá trị tập đó.
package ra3

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

class BoundTimeout : RuntimeException("Hết giờ tính cận chia kho theo vùng")

class ZoneSplitResult(val upperBound: Double, val covered: Double)

private class ZoneCell(val x: Int, val y: Int, val inZone: Boolean) {
    var neighbors = IntArray(0)
}

private class Zone(val cells: List<ZoneCell>, val ringLinks: Int, val zoneCells: IntArray)

private class RefinerGroup(val value: Double, val need: Int)

private fun buildZone(radius: Int): Zone {
    val cells = ArrayList<ZoneCell>()
    for (y in -radius - 1..radius + 1) {
        for (x in -radius - 1..radius + 1) {
            val d = abs(x) + abs(y)
            if (d == 0 || d > radius + 1) continue
            cells.add(ZoneCell(x, y, d <= radius))
        }
    }
    val index = HashMap<Pair<Int, Int>, Int>()
    cells.forEachIndexed { i, c -> index[c.x to c.y] = i }
    for (c in cells) {
        c.neighbors = listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1)
            .mapNotNull { (dx, dy) -> index[(c.x + dx) to (c.y + dy)] }.toIntArray()
    }
    var ringLinks = 0
    for (c in cells) if (!c.inZone) ringLinks += c.neighbors.count { cells[it].inZone }
    return Zone(cells, ringLinks, cells.indices.filter { cells[it].inZone }.toIntArray())
}

// Quay lui một vùng. types sắp giá trị giảm dần; counts: số lượng mỗi loại.
// Không có collect: trả về giá trị lớn nhất > above, hoặc null nếu không có.
// Có collect: ghi mọi tập khả thi có giá trị > above (khoá = counts còn lại) rồi trả về null.
private fun solveZone(
    zone: Zone,
    types: List<RefinerGroup>,
    counts: IntArray,
    above: Double,
    tick: () -> Unit,
    collect: LinkedHashMap<String, Double>? = null,
): Double? {
    val cells = zone.cells
    val zoneCells = zone.zoneCells
    val n = cells.size
    val left = counts.copyOf()
    val role = IntArray(n) { if (cells[it].inZone) -1 else -2 }   // -1 chưa quyết, -2 center, k >= 0 refiner loại k
    val needCount = IntArray(types.size) { popcount(types[it].need) }
    val byRatio = types.indices.sortedByDescending { types[it].value / (needCount[it] + 4) }
    var best = above
    var found: Double? = null
    var placedNeed = 0
    var zoneCenters = 0

    fun upperBound(slots: Int): Double {
        var byCount = 0.0
        var rest = slots
        var k = 0
        while (k < types.size && rest > 0) {
            val take = min(rest, left[k])
            byCount += take * types[k].value
            rest -= take
            k++
        }
        var capacity = (zone.ringLinks + 4 * (zoneCenters + slots) - placedNeed).toDouble()
        var byLinks = 0.0
        for (r in byRatio) {
            if (capacity <= 0) break
            val weight = needCount[r] + 4
            val take = min(left[r].toDouble(), capacity / weight)
            byLinks += take * types[r].value
            capacity -= take * weight
        }
        return min(byCount, byLinks)
    }

    fun roomOk(c: Int): Boolean {
        if (role[c] < 0) return true
        var room = 0
        for (nb in cells[c].neighbors) if (role[nb] < 0) room++
        return needCount[role[c]] <= room
    }

    fun checkAround(c: Int): Boolean {
        if (!roomOk(c)) return false
        for (nb in cells[c].neighbors) if (!roomOk(nb)) return false
        return true
    }

    fun assignCenters(): Boolean {
        val refiners = (0 until n).filter { role[it] >= 0 }.sortedByDescending { needCount[role[it]] }
        val centerType = IntArray(n) { -1 }
        fun satisfy(ri: Int): Boolean {
            if (ri == refiners.size) return true
            val c = refiners[ri]
            val need = types[role[c]].need
            var have = 0
            val free = ArrayList<Int>(4)
            for (nb in cells[c].neighbors) {
                if (role[nb] >= 0) continue
                if (centerType[nb] >= 0) have = have or (1 shl centerType[nb]) else free.add(nb)
            }
            val missing = need and have.inv()
            if (missing == 0) return satisfy(ri + 1)
            if (popcount(missing) > free.size) return false
            val t = (0 until 3).first { (missing and (1 shl it)) != 0 }
            for (cell in free) {
                centerType[cell] = t
                if (satisfy(ri)) return true
                centerType[cell] = -1
            }
            return false
        }
        return satisfy(0)
    }

    fun search(pos: Int, value: Double) {
        tick()
        if (value + upperBound(zoneCells.size - pos) <= best + 1e-9) return
        if (pos == zoneCells.size) {
            if (collect != null) {
                val key = left.joinToString(",")
                if (key !in collect && assignCenters()) collect[key] = value
            } else if (assignCenters()) {
                best = value
                found = value
            }
            return
        }
        val c = zoneCells[pos]
        for (k in types.indices) {
            if (left[k] == 0) continue
            role[c] = k; left[k]--; placedNeed += needCount[k]
            if (checkAround(c)) search(pos + 1, value + types[k].value)
            left[k]++; placedNeed -= needCount[k]
        }
        role[c] = -2; zoneCenters++
        if (checkAround(c)) search(pos + 1, value)
        role[c] = -1; zoneCenters--
    }

    search(0, 0.0)
    return found
}

// Có cách chia kho cho m vùng với tổng giá trị > target không? Trả về một tổng như vậy, hoặc null.
private fun exceed(zone: Zone, types: List<RefinerGroup>, counts: IntArray, m: Int, target: Double, tick: () -> Unit): Double? {
    if (m == 0) return if (target < 0) 0.0 else null
    if (m == 1) return solveZone(zone, types, counts, target, tick)
    val sets = LinkedHashMap<String, Double>()
    solveZone(zone, types, counts, target / m, tick, sets)
    for ((key, value) in sets.entries.sortedByDescending { it.value }) {
        val rest = exceed(zone, types, key.split(',').map { it.toInt() }.toIntArray(), m - 1, target - value, tick)
        if (rest != null) return value + rest
    }
    return null
}

// Cận trên của năng lượng, hoặc null nếu không áp dụng được (không có amp, hay amp không giống nhau).
// coveredStart: tổng giá trị refiner được phủ của bố cục tốt nhất hiện có, dùng làm mốc đầu.
// Ném BoundTimeout khi isExpired() trả về true. onTick được gọi định kỳ (để tạm dừng).
fun zoneSplitBound(
    pieces: List<Piece>,
    coveredStart: Double,
    isExpired: () -> Boolean = { false },
    onTick: () -> Unit = {},
): ZoneSplitResult? {
    val amps = pieces.filter { it.kind == Kind.AMP }
    if (amps.isEmpty() || amps.any { it.id != amps[0].id || it.level != amps[0].level }) return null
    val radius = amps[0].radius
    val factor = amps[0].value
    val groups = LinkedHashMap<String, Pair<RefinerGroup, Int>>()
    for (p in pieces.filter { it.kind == Kind.REFINER }) {
        val key = "${p.value}:${p.needMask}"
        val (group, count) = groups[key] ?: (RefinerGroup(p.value, p.needMask) to 0)
        groups[key] = group to count + 1
    }
    val sorted = groups.values.sortedByDescending { it.first.value }
    val types = sorted.map { it.first }
    val counts = sorted.map { it.second }.toIntArray()
    val base = sorted.sumOf { it.first.value * it.second }
    val zone = buildZone(radius)
    var ticks = 0
    val tick = {
        if (++ticks % 4096 == 0) {
            onTick()
            if (isExpired()) throw BoundTimeout()
        }
    }
    // Nâng mốc cho tới khi không còn cách chia nào vượt: mốc cuối cùng là tối ưu của bài chia kho.
    var covered = max(0.0, coveredStart)
    while (true) {
        val higher = exceed(zone, types, counts, amps.size, covered, tick) ?: break
        covered = higher
    }
    return ZoneSplitResult(base + covered * (factor - 1), covered)
}
