// Cận trên "sức chứa vùng" và bước dựng bố cục bằng cách xếp các vùng amp rời nhau.
//
// Lập luận của cận: mỗi refiner được phủ gán cho amp có hệ số lớn nhất trong các amp phủ nó, nên năng
// lượng bằng tổng năng lượng gốc cộng tổng (hệ số - 1) x năng lượng gốc của các refiner gán cho từng amp.
// Refiner gán cho một amp nằm trong vùng hình thoi của amp đó và cần ít nhất một center kề. Coi mọi ô khác
// trong vùng là center, vành ngoài vùng cũng là center, thì số refiner gán cho amp không vượt quá sức chứa
// của vùng: số refiner tối đa đặt được trong vùng khi mỗi refiner chỉ cần một center kề. Sức chứa chỉ phụ
// thuộc bán kính. Vậy năng lượng không vượt quá cách xếp refiner giá trị cao nhất vào amp hệ số cao nhất,
// mỗi amp nhận tối đa bằng sức chứa vùng của nó.
//
// Bước dựng bố cục đặt các vùng amp cạnh nhau mà không chồng lên nhau, xếp refiner vào từng vùng bằng tìm
// kiếm quay lui, rồi đặt các refiner còn lại ra ngoài, mỗi cái kèm center nó cần. Bố cục dựng được chỉ dùng
// làm mốc; nếu nó chạm cận sức chứa vùng thì đó là tối ưu.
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

// Cận trên của năng lượng, hoặc null nếu không áp dụng được (không có amp, hay có refiner không cần center).
fun zoneCapacityBound(pieces: List<Piece>): Double? {
    val amps = pieces.filter { it.kind == Kind.AMP && it.value > 1.0 }.sortedByDescending { it.value }
    val refiners = pieces.filter { it.kind == Kind.REFINER }
    if (amps.isEmpty() || refiners.any { it.needMask == 0 }) return null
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

private class PackType(val id: String, val level: Int, val value: Double, val need: Int) {
    val needCount = popcount(need)
}

// Hộp vuông cạnh 2 x radius + 3 chứa vùng của một amp cùng vành ngoài; amp nằm ở giữa hộp.
private class ZoneBox(val amp: Piece, val ax: Int, val ay: Int, val x0: Int, val y0: Int, val size: Int)

private fun placeBoxes(amps: List<Piece>): List<ZoneBox>? {
    val boxes = ArrayList<ZoneBox>()
    var x = 0
    var y = 0
    var shelf = 0
    for (amp in amps.sortedByDescending { it.radius }) {
        val size = 2 * amp.radius + 3
        if (x + size > GRID_WIDTH) { x = 0; y += shelf; shelf = 0 }
        if (x + size > GRID_WIDTH || y + size > GRID_HEIGHT) return null
        boxes.add(ZoneBox(amp, x + amp.radius + 1, y + amp.radius + 1, x, y, size))
        x += size
        shelf = max(shelf, size)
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

// Dựng một bố cục: các vùng amp đặt rời nhau, refiner còn lại đặt ra ngoài. Trả về null nếu không xếp vừa
// lưới. nodeLimit giới hạn số nút quay lui cho mỗi nhóm amp cùng hệ số, ở mỗi lần thử.
fun packZones(pieces: List<Piece>, nodeLimit: Long = 2_000_000, checkpoint: () -> Unit = {}): Layout? {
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
    val boxes = placeBoxes(amps) ?: return null

    val width = GRID_WIDTH
    val pieceAt = HashMap<Int, PlacedPiece>()
    val centerAt = HashMap<Int, Int>()
    val inBox = BooleanArray(GRID_WIDTH * GRID_HEIGHT)
    for (box in boxes) {
        for (y in box.y0 until box.y0 + box.size) for (x in box.x0 until box.x0 + box.size) inBox[y * width + x] = true
        pieceAt[box.ay * width + box.ax] = PlacedPiece(box.ax, box.ay, box.amp.id, box.amp.level)
    }

    val groups = boxes.groupBy { it.amp.value }.toSortedMap(compareByDescending { it }).values
    for (group in groups) {
        if (group.first().amp.value <= 1.0) continue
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

    // Refiner còn lại: đặt ngoài các hộp, ô đầu tiên theo thứ tự hàng rồi cột còn đủ chỗ cho center nó thiếu.
    fun free(x: Int, y: Int): Boolean {
        if (x < 0 || y < 0 || x >= GRID_WIDTH || y >= GRID_HEIGHT) return false
        val cell = y * width + x
        return !inBox[cell] && cell !in pieceAt && cell !in centerAt
    }
    val rest = types.indices.flatMap { k -> List(left[k]) { types[k] } }.sortedByDescending { it.needCount }
    for (type in rest) {
        var done = false
        search@ for (y in 1 until GRID_HEIGHT - 1) for (x in 1 until GRID_WIDTH - 1) {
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

    // Bỏ center không kề refiner nào.
    val isRefiner = { cell: Int -> pieceAt[cell]?.let { BUILDING_BY_ID.getValue(it.id).kind == Kind.REFINER } == true }
    val centers = centerAt.entries.filter { (cell, _) ->
        val x = cell % width
        val y = cell / width
        STEPS.any { (dx, dy) ->
            val nx = x + dx
            val ny = y + dy
            nx in 0 until GRID_WIDTH && ny in 0 until GRID_HEIGHT && isRefiner(ny * width + nx)
        }
    }.map { (cell, type) -> PlacedCenter(cell % width, cell / width, type) }
    return Layout(pieceAt.values.toList(), centers)
}
