// Điều kiện cần cho cấu hình mà mọi vùng amp phải đầy (cấp 8 ở 4212): vùng nào cũng chứa đúng sức chứa của nó,
// và không refiner nào nằm trong hai vùng.
//
// Một vùng đầy chỉ có vài cách chọn ô không phải refiner ("mẫu"): duyệt mọi tập ô có số phần tử bằng (số ô) -
// (sức chứa) sao cho ô còn lại nào cũng kề một ô không phải refiner hoặc kề ô ngoài vùng. Với mỗi tổ hợp mẫu của
// các vùng, tập ô refiner R là cố định. Một center ở ô c có ít nhất w(c) = 4 - |N(c) giao R| cạnh lãng phí, và
// kích hoạt tối đa 4 - w(c) cặp (refiner, loại). Chia w(c) cho các cặp đó thì mỗi cặp gánh ít nhất
// w(c) / (4 - w(c)). Refiner cần k loại thì dùng k center khác nhau, nên gánh ít nhất tổng k phần nhỏ nhất trong
// các ô kề nó. Cận dưới lãng phí = tổng phần thứ nhất của mọi refiner + các phần thứ hai nhỏ nhất của số refiner
// cần từ 2 loại trở lên + các phần thứ ba nhỏ nhất của số refiner cần 3 loại.
package ra3.experiments

import kotlin.math.abs

class FullZoneFilter(
    private val radii: IntArray,
    private val capacity: Map<Int, Int>,
    private val needTwoOrMore: Int,
    private val needThree: Int,
    private val wasteBudget: Int,
) {
    // Mẫu của từng bán kính: danh sách tập độ lệch (dx, dy) không phải refiner, không gồm ô amp.
    private val patterns: Map<Int, List<List<Pair<Int, Int>>>> = capacity.keys.associateWith { r -> patternsFor(r, capacity.getValue(r)) }

    fun patternCount(radius: Int) = patterns.getValue(radius).size

    private fun patternsFor(radius: Int, cap: Int): List<List<Pair<Int, Int>>> {
        val cells = ArrayList<Pair<Int, Int>>()
        for (dx in -radius..radius) for (dy in -radius..radius) {
            if (abs(dx) + abs(dy) in 1..radius) cells.add(dx to dy)
        }
        val free = cells.size - cap
        val result = ArrayList<List<Pair<Int, Int>>>()
        val pick = IntArray(free)
        fun valid(): Boolean {
            val non = pick.map { cells[it] }.toSet()
            for (c in cells) {
                if (c in non) continue
                val ok = listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1).any { (ox, oy) ->
                    val n = (c.first + ox) to (c.second + oy)
                    n in non || abs(n.first) + abs(n.second) > radius
                }
                if (!ok) return false
            }
            return true
        }
        fun rec(i: Int, start: Int) {
            if (i == free) { if (valid()) result.add(pick.map { cells[it] }); return }
            for (s in start until cells.size) { pick[i] = s; rec(i + 1, s + 1) }
        }
        rec(0, 0)
        return result
    }

    var bestBound = Int.MAX_VALUE; private set

    // Cận dưới lãng phí nhỏ nhất (đơn vị 1/6) qua mọi tổ hợp mẫu; qua khi không lớn hơn budget.
    fun passes(spots: Array<AmpSpot>): Boolean {
        bestBound = Int.MAX_VALUE
        val choices = spots.map { patterns.getValue(radii[it.type]) }
        val index = IntArray(spots.size)
        while (true) {
            val bound = boundFor(spots, IntArray(spots.size) { index[it] }.let { idx -> spots.indices.map { choices[it][idx[it]] } })
            if (bound < bestBound) bestBound = bound
            if (bestBound <= 6 * wasteBudget) return true
            var k = 0
            while (k < spots.size) {
                index[k]++
                if (index[k] < choices[k].size) break
                index[k] = 0
                k++
            }
            if (k == spots.size) return false
        }
    }

    private fun key(x: Int, y: Int) = (x + 1000) * 4096 + (y + 1000)

    private fun boundFor(spots: Array<AmpSpot>, chosen: List<List<Pair<Int, Int>>>): Int {
        val ampCells = HashSet<Int>()
        for (s in spots) ampCells.add(key(s.x, s.y))
        val refiner = HashSet<Int>()
        val nonRefiner = HashSet<Int>()
        for ((i, s) in spots.withIndex()) {
            val r = radii[s.type]
            val non = chosen[i].map { key(s.x + it.first, s.y + it.second) }.toSet()
            for (dx in -r..r) for (dy in -r..r) {
                if (abs(dx) + abs(dy) !in 1..r) continue
                val c = key(s.x + dx, s.y + dy)
                if (c in non) nonRefiner.add(c) else {
                    // Ô này phải là refiner của vùng i; amp khác nằm ở đây thì mẫu không hợp.
                    if (c in ampCells) return Int.MAX_VALUE
                    refiner.add(c)
                }
            }
        }
        // Ô là refiner theo một vùng nhưng không phải refiner theo vùng khác: mâu thuẫn (refiner không nằm trong hai vùng).
        for (c in refiner) if (c in nonRefiner) return Int.MAX_VALUE
        // Ô nằm trong hai vùng đều là refiner thì cũng không hợp, vì refiner đó thuộc cả hai vùng.
        val owners = HashMap<Int, Int>()
        for (s in spots) {
            val r = radii[s.type]
            for (dx in -r..r) for (dy in -r..r) {
                if (abs(dx) + abs(dy) !in 1..r) continue
                val c = key(s.x + dx, s.y + dy)
                if (c in refiner) owners.merge(c, 1, Int::plus)
            }
        }
        if (owners.values.any { it > 1 }) return Int.MAX_VALUE

        fun share(c: Int): Int {
            if (c in refiner || c in ampCells) return Int.MAX_VALUE
            var adjacent = 0
            for (n in intArrayOf(c + 4096, c - 4096, c + 1, c - 1)) if (n in refiner) adjacent++
            return when (4 - adjacent) { 0 -> 0; 1 -> 2; 2 -> 6; 3 -> 18; else -> Int.MAX_VALUE }
        }
        val first = ArrayList<Long>()
        val second = ArrayList<Long>()
        val third = ArrayList<Long>()
        for (x in refiner) {
            val s = intArrayOf(x + 4096, x - 4096, x + 1, x - 1).map { share(it).toLong() }.sorted()
            first.add(s[0]); second.add(s[1]); third.add(s[2])
        }
        second.sort()
        third.sort()
        var total = first.sum()
        for (i in 0 until needTwoOrMore) total += second[i]
        for (i in 0 until needThree) total += third[i]
        return if (total >= Int.MAX_VALUE) Int.MAX_VALUE else total.toInt()
    }
}
