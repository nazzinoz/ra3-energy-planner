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
//
// full cho biết loại amp nào phải đầy (null: mọi loại). Ô trong vùng không phải đầy, trừ ô amp và ô đã biết là không
// phải refiner, thì có thể là refiner: w(c) chỉ đếm ô kề chắc chắn không phải refiner nên không lớn hơn thật, và cận
// chỉ cộng phần gánh của refiner trong các vùng đầy (needTwoOrMore, needThree đếm trong các vùng đó), nên vẫn là cận
// dưới.
package ra3

import kotlin.math.abs

// Mẫu của vùng bán kính radius chứa đúng cap refiner: mọi tập độ lệch (dx, dy) không phải refiner, không gồm ô amp,
// có (số ô) - cap phần tử, sao cho ô còn lại nào cũng kề một ô trong tập hoặc kề ô ngoài vùng. Ở bố cục thật có vùng
// đầy, tập ô không phải refiner trong vùng luôn là một mẫu: refiner nào cũng kề một center, mà center là ô không phải
// refiner trong vùng hoặc ô ngoài vùng.
fun fullZonePatterns(radius: Int, cap: Int): List<List<Pair<Int, Int>>> {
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

class FullZoneFilter(
    private val radii: IntArray,
    private val capacity: Map<Int, Int>,
    private val needTwoOrMore: Int,
    private val needThree: Int,
    private val wasteBudget: Int,
    private val full: BooleanArray? = null,
) {
    // Mẫu của từng bán kính: danh sách tập độ lệch (dx, dy) không phải refiner, không gồm ô amp.
    private val patterns: Map<Int, List<List<Pair<Int, Int>>>> = capacity.keys.associateWith { r -> fullZonePatterns(r, capacity.getValue(r)) }

    private fun isFull(type: Int) = full == null || full[type]

    fun patternCount(radius: Int) = patterns.getValue(radius).size

    var bestBound = Int.MAX_VALUE; private set

    // Cận dưới lãng phí nhỏ nhất (đơn vị 1/6) qua mọi tổ hợp mẫu; qua khi không lớn hơn budget.
    fun passes(spots: Array<AmpSpot>): Boolean {
        bestBound = Int.MAX_VALUE
        // Vùng không phải đầy chỉ có một "mẫu" rỗng, không dùng tới. Vùng đầy chỉ giữ mẫu có mọi ô bắt buộc không phải
        // refiner trong số ô không phải refiner của mẫu; vùng nào không còn mẫu thì cách đặt không hợp.
        val choices = spots.map { s ->
            if (!isFull(s.type)) listOf(emptyList()) else {
                val forced = forcedNonRefiner(spots, s)
                patterns.getValue(radii[s.type]).filter { it.containsAll(forced) }
            }
        }
        if (choices.any { it.isEmpty() }) return false

        // Lưới cục bộ phủ mọi vùng cùng 2 vòng ô quanh vùng (ô kề của ô kề refiner).
        var minX = Int.MAX_VALUE; var maxX = Int.MIN_VALUE; var minY = Int.MAX_VALUE; var maxY = Int.MIN_VALUE
        for (s in spots) {
            val r = radii[s.type] + 2
            minX = minOf(minX, s.x - r); maxX = maxOf(maxX, s.x + r)
            minY = minOf(minY, s.y - r); maxY = maxOf(maxY, s.y + r)
        }
        gridX = minX; gridY = minY; gridW = maxX - minX + 1
        val size = gridW * (maxY - minY + 1)
        if (amp.size < size) {
            amp = BooleanArray(size); maybe = BooleanArray(size); refiner = BooleanArray(size); inFull = BooleanArray(size)
        } else {
            amp.fill(false, 0, size); maybe.fill(false, 0, size); inFull.fill(false, 0, size)
        }
        for (s in spots) amp[cell(s.x, s.y)] = true
        for (s in spots) if (isFull(s.type)) forZone(s) { inFull[it] = true }
        // Ô có thể là refiner của vùng không phải đầy: không có amp và không thuộc vùng đầy nào (ô trong vùng đầy là
        // refiner hay không là do mẫu quyết định).
        for (s in spots) if (!isFull(s.type)) forZone(s) { if (!amp[it] && !inFull[it]) maybe[it] = true }

        // Chỉ số các ô refiner của từng mẫu còn lại ở từng vùng đầy.
        val cells = spots.mapIndexed { i, s ->
            if (!isFull(s.type)) listOf(IntArray(0)) else {
                val r = radii[s.type]
                choices[i].map { pattern ->
                    val list = ArrayList<Int>()
                    for (dx in -r..r) for (dy in -r..r) {
                        if (abs(dx) + abs(dy) !in 1..r || (dx to dy) in pattern) continue
                        list.add(cell(s.x + dx, s.y + dy))
                    }
                    list.toIntArray()
                }
            }
        }
        val refinerCount = cells.sumOf { it[0].size }
        if (second.size < refinerCount) { second = IntArray(refinerCount); third = IntArray(refinerCount) }

        val index = IntArray(spots.size)
        while (true) {
            val bound = boundFor(cells, index)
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

    // Độ lệch các ô trong vùng của amp s chắc chắn không phải refiner: ô có amp khác, và ô nằm trong vùng đầy khác (refiner
    // ở đó sẽ thuộc hai vùng).
    private fun forcedNonRefiner(spots: Array<AmpSpot>, s: AmpSpot): List<Pair<Int, Int>> {
        val r = radii[s.type]
        val forced = ArrayList<Pair<Int, Int>>()
        for (dx in -r..r) for (dy in -r..r) {
            if (abs(dx) + abs(dy) !in 1..r) continue
            val x = s.x + dx
            val y = s.y + dy
            for (o in spots) {
                if (o === s) continue
                val d = abs(o.x - x) + abs(o.y - y)
                if (d == 0 || (isFull(o.type) && d <= radii[o.type])) { forced.add(dx to dy); break }
            }
        }
        return forced
    }

    // Lưới cục bộ của lần passes đang chạy, dùng lại giữa các lần gọi: ô (x, y) có chỉ số cell(x, y).
    private var gridX = 0
    private var gridY = 0
    private var gridW = 0
    private var amp = BooleanArray(0)
    private var maybe = BooleanArray(0)
    private var inFull = BooleanArray(0)
    private var refiner = BooleanArray(0)
    private var second = IntArray(0)
    private var third = IntArray(0)

    private fun cell(x: Int, y: Int) = (y - gridY) * gridW + (x - gridX)

    private inline fun forZone(s: AmpSpot, action: (Int) -> Unit) {
        val r = radii[s.type]
        for (dx in -r..r) for (dy in -r..r) if (abs(dx) + abs(dy) in 1..r) action(cell(s.x + dx, s.y + dy))
    }

    // Phần gánh của một center ở ô c, đơn vị 1/6; INF nếu c không đặt được center.
    private fun share(c: Int): Int {
        if (refiner[c] || amp[c]) return INF
        var adjacent = 0
        if (refiner[c + 1] || maybe[c + 1]) adjacent++
        if (refiner[c - 1] || maybe[c - 1]) adjacent++
        if (refiner[c + gridW] || maybe[c + gridW]) adjacent++
        if (refiner[c - gridW] || maybe[c - gridW]) adjacent++
        return when (4 - adjacent) { 0 -> 0; 1 -> 2; 2 -> 6; 3 -> 18; else -> INF }
    }

    // Cận dưới lãng phí với mẫu index[i] ở vùng i. Bước kiểm tra nhanh trong passes đã bảo đảm ô refiner của các mẫu
    // không trùng amp và không nằm trong hai vùng đầy.
    private fun boundFor(cells: List<List<IntArray>>, index: IntArray): Int {
        for (i in cells.indices) for (c in cells[i][index[i]]) refiner[c] = true
        var total = 0L
        var n = 0
        val s = IntArray(4)
        for (i in cells.indices) for (x in cells[i][index[i]]) {
            s[0] = share(x + 1); s[1] = share(x - 1); s[2] = share(x + gridW); s[3] = share(x - gridW)
            s.sort()
            total += s[0]
            second[n] = s[1]
            third[n] = s[2]
            n++
        }
        for (i in cells.indices) for (c in cells[i][index[i]]) refiner[c] = false
        java.util.Arrays.sort(second, 0, n)
        java.util.Arrays.sort(third, 0, n)
        for (i in 0 until minOf(needTwoOrMore, n)) total += second[i]
        for (i in 0 until minOf(needThree, n)) total += third[i]
        return if (total >= INF) Int.MAX_VALUE else total.toInt()
    }

    private companion object {
        // Lớn hơn mọi giới hạn lãng phí (đơn vị 1/6) có thể gặp.
        const val INF = 1_000_000
    }
}
