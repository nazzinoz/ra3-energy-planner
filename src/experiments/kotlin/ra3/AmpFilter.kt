// Điều kiện cần, tính nhanh, để một cách đặt amp có bố cục với mọi refiner nằm trong vùng amp và dùng không quá
// maxCenters center. Mọi refiner phải hoạt động.
//
// Ô "dùng được" là ô trong vùng amp mà không phải amp. Gọi g(c) là số ô kề c không dùng được. Một center ở c có ít
// nhất g(c) cạnh không kề refiner. Tổng lãng phí (số cạnh của center không kề refiner cần đúng loại của nó, cộng
// số lần một refiner kề thừa center cùng loại) bằng 4 x số center - tổng nhu cầu, nên với N center thì
// budget = 4N - tổng nhu cầu, và tổng g trên các center không quá budget. Từ đó, với G0 là các ô có g = 0:
// - center có g >= 1 không quá budget cái, mỗi cái kích hoạt tối đa 3 refiner, nên G0 có ít nhất N - budget ô, và
//   số ô dùng được kề một ô G0 ít nhất (số refiner) - 3 x budget;
// - center ngoài vùng là ô G0 ngoài vùng (g0Out) hoặc có g >= 1, nên số ô dùng được ít nhất
//   (số refiner) + N - budget - g0Out;
// - ô "xấu" là ô dùng được, không thuộc G0, không kề ô G0 nào. Ô xấu chỉ có thể để trống, là center có g >= 1, hoặc
//   là refiner kề một center có g >= 1. Số ô trống không quá (số ô dùng được) - (số refiner) - N + g0Out + (số
//   center có g >= 1 nằm ngoài vùng). Bộ lọc tìm xem có chọn được các center có g >= 1, tổng g không quá budget,
//   cùng các ô trống trong giới hạn đó, phủ hết ô xấu hay không. Bước này tăng theo cấp số mũ, nên chỉ chạy khi
//   budget không quá coverLimit; coverLimit = -1 thì không bao giờ chạy.
package ra3

class AmpFilter(
    private val radii: IntArray,
    private val refiners: Int,
    private val maxCenters: Int,
    private val demand: Int,
    private val coverLimit: Int = 8,
) {
    // Đủ chỗ cho các nhóm amp đặt cách nhau 100 ô theo trục x (AmpSweep.kt).
    private val size = 640
    private val offset = 100
    private val zone = IntArray(size * size)
    private val amp = BooleanArray(size * size)
    private val touched = IntArray(size * size)
    private val g = IntArray(size * size)
    private val chosen = IntArray(16)
    private val badCells = IntArray(size * size)
    private var badCount = 0
    private var stamp = 0
    // Số center nhỏ nhất có thể: mỗi center kích hoạt tối đa 4 refiner (cận đơn giản không xét loại thì là
    // nhu cầu / 4).
    private val minCenters = (demand + 3) / 4

    var g0 = 0; private set
    var covered = 0; private set
    var cells = 0; private set
    var g0Out = 0; private set

    private fun usable(i: Int) = zone[i] == 1 && !amp[i]

    fun passes(spots: Array<AmpSpot>): Boolean {
        stamp++
        var minX = Int.MAX_VALUE; var maxX = Int.MIN_VALUE; var minY = Int.MAX_VALUE; var maxY = Int.MIN_VALUE
        for (s in spots) {
            val r = radii[s.type]
            minX = minOf(minX, s.x - r - 2); maxX = maxOf(maxX, s.x + r + 2)
            minY = minOf(minY, s.y - r - 2); maxY = maxOf(maxY, s.y + r + 2)
        }
        for (y in minY..maxY) for (x in minX..maxX) {
            val i = (y + offset) * size + x + offset
            zone[i] = 0; amp[i] = false
        }
        for (s in spots) {
            val r = radii[s.type]
            for (dx in -r..r) for (dy in -r..r) {
                if (Math.abs(dx) + Math.abs(dy) > r) continue
                zone[(s.y + dy + offset) * size + s.x + dx + offset] = 1
            }
        }
        for (s in spots) amp[(s.y + offset) * size + s.x + offset] = true
        g0 = 0; covered = 0; cells = 0; g0Out = 0
        for (y in minY + 1 until maxY) for (x in minX + 1 until maxX) {
            val i = (y + offset) * size + x + offset
            if (usable(i)) cells++
            if (amp[i]) { g[i] = 99; continue }
            var bad = 0
            if (!usable(i - 1)) bad++
            if (!usable(i + 1)) bad++
            if (!usable(i - size)) bad++
            if (!usable(i + size)) bad++
            g[i] = bad
            if (bad == 0) {
                g0++
                if (zone[i] == 0) g0Out++
                for (n in intArrayOf(i - 1, i + 1, i - size, i + size)) if (touched[n] != stamp) { touched[n] = stamp; covered++ }
            }
        }
        // Ô xấu: dùng được, g > 0 và không kề ô G0 nào. Ô ở mép khung không dùng được nên không cần xét.
        badCount = 0
        for (y in minY + 1 until maxY) for (x in minX + 1 until maxX) {
            val i = (y + offset) * size + x + offset
            if (!usable(i) || g[i] == 0 || touched[i] == stamp) continue
            badCells[badCount++] = i
        }
        shareBound = shareBound()
        for (n in minCenters..maxCenters) if (acceptsWithCover(n)) { passedAt = n; return true }
        return false
    }

    // Số center nhỏ nhất mà lần passes gần nhất (trả về true) chấp nhận.
    var passedAt = 0; private set

    // Cận dưới cho tổng lãng phí, đơn vị 1/6. Ô xấu x nếu là refiner thì kề một center c có g(c) >= 1, và c kích hoạt
    // tối đa 4 - g(c) refiner, nên chia g(c) cho các refiner đó thì x gánh ít nhất g(c) / (4 - g(c)). Có đúng
    // cells - refiners ô dùng được không phải refiner; bỏ đi chừng ấy ô xấu có phần gánh lớn nhất, cộng phần còn lại.
    var shareBound = 0; private set
    private val shares = IntArray(size * size)

    private fun shareBound(): Int {
        if (badCount == 0) return 0
        for (k in 0 until badCount) {
            val x = badCells[k]
            var best = Int.MAX_VALUE
            for (c in intArrayOf(x - 1, x + 1, x - size, x + size)) {
                if (amp[c]) continue
                val share = when (g[c]) { 1 -> 2; 2 -> 6; 3 -> 18; else -> Int.MAX_VALUE }
                if (share < best) best = share
            }
            shares[k] = best
        }
        java.util.Arrays.sort(shares, 0, badCount)
        val keep = badCount - maxOf(0, cells - refiners)
        var sum = 0L
        for (k in 0 until keep) sum += shares[k]
        return if (sum > Int.MAX_VALUE) Int.MAX_VALUE else sum.toInt()
    }

    // Chỉ dùng các số liệu cộng được (khi ghép các nhóm amp xa nhau).
    fun accepts(g0: Int, covered: Int, cells: Int, g0Out: Int): Boolean {
        for (n in minCenters..maxCenters) {
            val budget = 4 * n - demand
            if (budget < 0) continue
            if (g0 >= n - budget && covered >= refiners - 3 * budget && cells >= refiners &&
                cells + g0Out >= refiners + n - budget) return true
        }
        return false
    }

    private fun acceptsWithCover(n: Int): Boolean {
        val budget = 4 * n - demand
        if (budget < 0) return false
        if (!(g0 >= n - budget && covered >= refiners - 3 * budget && cells >= refiners &&
                cells + g0Out >= refiners + n - budget)) return false
        if (shareBound > 6 * budget) return false
        // Budget lớn thì bước phủ ô xấu chạy quá lâu mà cũng không loại được gì; bỏ qua.
        if (budget > coverLimit) return true
        val emptyBase = cells - refiners - n + g0Out
        return cover(0, 0, 0, 0, 0, budget, emptyBase)
    }

    // Phủ ô xấu thứ index trở đi. picked: số center đã chọn (chosen[0 until picked]); spent: tổng g đã dùng; empties:
    // số ô xấu để trống; outside: số center đã chọn nằm ngoài vùng. Số ô trống cho phép là emptyBase cộng số center
    // có g >= 1 nằm ngoài vùng; ngoài các center đã chọn, phần budget còn lại mua được thêm tối đa budget - spent
    // center như vậy (mỗi cái có g >= 1), nên giới hạn là emptyBase + outside + budget - spent.
    private fun cover(index: Int, picked: Int, spent: Int, empties: Int, outside: Int, budget: Int, emptyBase: Int): Boolean {
        var k = index
        while (k < badCount && isCovered(badCells[k], picked)) k++
        if (k == badCount) return empties <= emptyBase + outside + (budget - spent)
        val x = badCells[k]
        if (empties + 1 <= emptyBase + outside + (budget - spent) &&
            cover(k + 1, picked, spent, empties + 1, outside, budget, emptyBase)) return true
        for (c in intArrayOf(x, x - 1, x + 1, x - size, x + size)) {
            if (amp[c] || g[c] == 0 || spent + g[c] > budget) continue
            var dup = false
            for (j in 0 until picked) if (chosen[j] == c) { dup = true; break }
            if (dup) continue
            chosen[picked] = c
            val out = if (zone[c] == 0) 1 else 0
            if (cover(k + 1, picked + 1, spent + g[c], empties, outside + out, budget, emptyBase)) return true
        }
        return false
    }

    private fun isCovered(x: Int, picked: Int): Boolean {
        for (j in 0 until picked) {
            val c = chosen[j]
            if (c == x || c == x - 1 || c == x + 1 || c == x - size || c == x + size) return true
        }
        return false
    }
}
