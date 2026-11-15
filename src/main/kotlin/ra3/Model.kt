// Mô hình dùng chung cho server, solver và trang web (qua API): dữ liệu công trình năng lượng của New R.I
// (RA3), giá trị mặc định theo cấp căn cứ và cách tính năng lượng của một bố cục.
//
// Số liệu lấy từ data bản CN của Arknights, chủ đề sandbox_2 (Relaunch Anchor): sandbox_perm_table.json
// (giá, giới hạn đặt, điều kiện nâng cấp), skill_table.json (năng lượng, hệ số amp), range_table.json
// (phạm vi). Tên công trình theo bản Global.
package ra3

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

const val GRID_WIDTH = 31
const val GRID_HEIGHT = 19

val CENTER_LABELS = listOf("W", "S", "I")
val CENTER_NAMES = listOf("Wood Process Center", "Stone Process Center", "Iron Ore Process Center")
val CENTER_TOKENS = listOf("w ", "s ", "i ")

enum class Kind(val json: String) { REFINER("refiner"), AMP("amp") }

// Điều kiện mở bán: theo cấp căn cứ (level) hoặc màn RA đã qua (stage), chỉ một trong hai.
class Unlock(val level: Int? = null, val stage: Int? = null)

// needs: các loại process center phải nằm ở 4 ô kề cạnh refiner (0 = gỗ, 1 = đá, 2 = quặng sắt).
// values: năng lượng (refiner) hoặc hệ số nhân (amp) từ cấp 1 tới cấp 5.
// upgradeAt: cấp căn cứ cần để nâng lên cấp 2, 3, 4, 5.
// limits: (cấp căn cứ, số lượng tối đa) kể từ cấp đó.
// token: ký hiệu 2 ký tự dùng trong bản vẽ chữ của bố cục.
class Building(
    val id: String,
    val kind: Kind,
    val name: String,
    val label: String,
    val token: String,
    val color: String,
    val needs: List<Int>,
    val values: List<Double>,
    val buy: Unlock,
    val upgradeAt: List<Int>,
    val limits: List<Pair<Int, Int>>,
    val radius: Int = 0,
) {
    val needMask: Int = needs.fold(0) { mask, type -> mask or (1 shl type) }
}

private fun values(vararg v: Number) = v.map { it.toDouble() }

val BUILDINGS = listOf(
    Building("wood", Kind.REFINER, "Wood Refiner", "R-W", "W ", "#b7793f", listOf(0),
        values(15, 18, 21, 24, 30), Unlock(stage = 3), listOf(4, 6, 8, 10), listOf(2 to 4, 4 to 8, 6 to 12)),
    Building("stone", Kind.REFINER, "Stone Refiner", "R-S", "S ", "#84878d", listOf(1),
        values(22, 27, 30, 38, 45), Unlock(level = 4), listOf(4, 6, 8, 10), listOf(4 to 4, 6 to 8, 8 to 12)),
    Building("iron", Kind.REFINER, "Iron Ore Refiner", "R-I", "I ", "#4f7fa8", listOf(2),
        values(30, 36, 42, 48, 60), Unlock(level = 5), listOf(5, 6, 8, 10), listOf(5 to 4, 6 to 8, 8 to 12)),
    Building("woodStone", Kind.REFINER, "Wood-Stone Refiner", "R-WS", "WS", "#9a7f45", listOf(0, 1),
        values(38, 45, 54, 68, 85), Unlock(level = 6), listOf(6, 6, 8, 10), listOf(6 to 4, 8 to 6, 10 to 8)),
    Building("stoneIron", Kind.REFINER, "Stone-Iron Refiner", "R-SI", "SI", "#4f8a83", listOf(1, 2),
        values(60, 68, 82, 98, 120), Unlock(level = 6), listOf(6, 6, 8, 10), listOf(6 to 4, 8 to 6, 10 to 8)),
    Building("efficient", Kind.REFINER, "Efficient Refiner", "R-E", "E ", "#c9950c", listOf(0, 1, 2),
        values(75, 90, 105, 120, 150), Unlock(level = 7), listOf(7, 7, 8, 10), listOf(7 to 4, 8 to 6, 10 to 8)),
    Building("amp", Kind.AMP, "Energy Amp", "Amp", "A ", "#8a5cc7", emptyList(),
        values(1.2, 1.25, 1.3, 1.4, 1.5), Unlock(stage = 8), listOf(5, 6, 8, 10), listOf(2 to 1, 6 to 2, 8 to 3), radius = 2),
    Building("effAmp", Kind.AMP, "Efficient Energy Amp", "Amp+", "A+", "#c2410c", emptyList(),
        values(1.2, 1.25, 1.3, 1.4, 1.5), Unlock(stage = 15), listOf(8, 8, 8, 10), listOf(2 to 1, 10 to 2), radius = 3),
)
val BUILDING_BY_ID: Map<String, Building> = BUILDINGS.associateBy { it.id }

// Các giả định của mô hình, ghi kèm mọi kết quả lưu ra file.
val ASSUMPTIONS = listOf(
    "Mỗi công trình chiếm 1 ô.",
    "Refiner hoạt động khi 4 ô kề cạnh có đủ các loại process center nó cần.",
    "Một process center kích hoạt được mọi refiner kề nó.",
    "Refiner trong vùng của nhiều amp chỉ lấy hệ số lớn nhất, không cộng dồn.",
    "Vùng amp là các ô cách amp không quá bán kính, tính theo số bước đi ngang dọc.",
)

// Màn RA bắt buộc phải qua để lên các cấp căn cứ này (basementUpdateDatas).
private val STAGE_REQUIRED_FOR_LEVEL = listOf(4 to 5, 6 to 10, 8 to 15, 10 to 19)

fun defaultStage(baseLevel: Int): Int {
    var stage = 3
    for ((level, required) in STAGE_REQUIRED_FOR_LEVEL) if (baseLevel >= level) stage = required
    return stage
}

// Trang có bản chép bằng JS (public/index.html).
fun isUnlocked(building: Building, baseLevel: Int, stage: Int): Boolean =
    building.buy.level?.let { baseLevel >= it } ?: (stage >= building.buy.stage!!)

fun deployLimit(building: Building, baseLevel: Int): Int {
    var count = 0
    for ((level, max) in building.limits) if (baseLevel >= level) count = max
    return count
}

fun maxBuildingLevel(building: Building, baseLevel: Int): Int = 1 + building.upgradeAt.count { baseLevel >= it }

class BuildingInput(val id: String, val count: Int, val level: Int)
class Input(val baseLevel: Int, val stage: Int, val buildings: List<BuildingInput>)

// Chuẩn hoá đầu vào từ client: một loại công trình có thể có nhiều dòng, mỗi dòng một cấp. Các dòng cùng
// loại và cùng cấp được cộng lại; giới hạn cấp 1..5 và số lượng 0..99 cho mỗi cặp loại, cấp; bỏ cặp số
// lượng 0. Kết quả sắp theo thứ tự BUILDINGS rồi tới cấp tăng dần. Giá trị thiếu hoặc không phải số thì
// lấy mặc định; màn RA thiếu thì lấy màn bắt buộc của cấp căn cứ.
class RawBuilding(val id: String?, val count: Double?, val level: Double?)

fun normalizeInput(baseLevel: Double?, stage: Double?, raw: List<RawBuilding>): Input {
    fun truncOr(x: Double?, fallback: Int): Int =
        if (x == null || x.isNaN() || x.toInt() == 0) fallback else x.toInt()
    val countByIdLevel = HashMap<Pair<String, Int>, Int>()
    for (entry in raw) {
        val id = entry.id ?: continue
        val count = min(99, max(0, truncOr(entry.count, 0)))
        val level = min(5, max(1, truncOr(entry.level, 1)))
        countByIdLevel.merge(id to level, count, Int::plus)
    }
    val buildings = BUILDINGS.flatMap { b ->
        (1..5).mapNotNull { level ->
            val count = min(99, countByIdLevel[b.id to level] ?: 0)
            if (count > 0) BuildingInput(b.id, count, level) else null
        }
    }
    val base = min(12, max(1, truncOr(baseLevel, 1)))
    return Input(
        baseLevel = base,
        stage = stage?.takeIf { !it.isNaN() }?.toInt()?.coerceIn(0, 19) ?: defaultStage(base),
        buildings = buildings,
    )
}

class InvalidInputException(message: String) : Exception(message)

// Lỗi khiến cấu hình không đặt được trong game: màn RA thấp hơn màn bắt buộc của cấp căn cứ, công trình chưa
// mở bán, tổng số lượng một loại vượt giới hạn đặt, hoặc cấp vượt cấp tối đa của căn cứ. Danh sách rỗng là hợp
// lệ. Màn RA sai thì chỉ báo lỗi đó, vì điều kiện mở bán tính theo màn. normalizeInput không gọi hàm này, vì
// test cần cả cấu hình vượt giới hạn. Trang có bản chép bằng JS (validate trong public/index.html), kể cả câu
// báo lỗi: sửa quy tắc ở bên nào thì sửa cả bên kia.
fun validateInput(input: Input): List<String> {
    val requiredStage = defaultStage(input.baseLevel)
    if (input.stage < requiredStage) return listOf("Căn cứ cấp ${input.baseLevel} cần đã qua RA-$requiredStage")
    return BUILDINGS.mapNotNull { b -> buildingError(input, b) }
}

private fun buildingError(input: Input, b: Building): String? {
    val entries = input.buildings.filter { it.id == b.id }
    if (entries.isEmpty()) return null
    val total = entries.sumOf { it.count }
    val limit = deployLimit(b, input.baseLevel)
    val maxLevel = maxBuildingLevel(b, input.baseLevel)
    return when {
        !isUnlocked(b, input.baseLevel, input.stage) ->
            "${b.name} chưa mở bán (cần ${b.buy.level?.let { "căn cứ cấp $it" } ?: "qua RA-${b.buy.stage}"})"
        total > limit -> "${b.name}: $total cái, vượt giới hạn $limit của căn cứ cấp ${input.baseLevel}"
        entries.any { it.level > maxLevel } -> "${b.name}: căn cứ cấp ${input.baseLevel} chỉ nâng được tới cấp $maxLevel"
        else -> null
    }
}

// Khoá của một cấu hình: chỉ phụ thuộc số lượng và cấp công trình, vì cấp căn cứ không ảnh hưởng bài toán.
fun inputKey(input: Input): String =
    input.buildings.joinToString("_") { "${it.id}-${it.count}x${it.level}" }.ifEmpty { "empty" }

// Mỗi refiner hoặc amp là một piece.
class Piece(val id: String, val kind: Kind, val level: Int, val value: Double, val needMask: Int, val radius: Int)

fun toPieces(input: Input): List<Piece> = input.buildings.flatMap { entry ->
    val b = BUILDING_BY_ID.getValue(entry.id)
    List(entry.count) { Piece(b.id, b.kind, entry.level, b.values[entry.level - 1], b.needMask, b.radius) }
}

// Mức trần: mọi refiner đều hoạt động và được nhân hệ số amp lớn nhất có trong đầu vào.
fun ceilingOf(pieces: List<Piece>): Double {
    val factor = pieces.filter { it.kind == Kind.AMP }.maxOfOrNull { it.value }?.coerceAtLeast(1.0) ?: 1.0
    return pieces.filter { it.kind == Kind.REFINER }.sumOf { it.value * factor }
}

fun baseEnergyOf(pieces: List<Piece>): Double = pieces.filter { it.kind == Kind.REFINER }.sumOf { it.value }

// Bố cục trên lưới GRID_WIDTH x GRID_HEIGHT.
class PlacedPiece(val x: Int, val y: Int, val id: String, val level: Int)
class PlacedCenter(val x: Int, val y: Int, val type: Int)
class Layout(val pieces: List<PlacedPiece>, val centers: List<PlacedCenter>)

class RefinerDetail(val x: Int, val y: Int, val active: Boolean, val factor: Double, val energy: Double)
class Evaluation(val energy: Double, val inactive: Int, val uncovered: Int, val details: List<RefinerDetail>)

private val SIDES = listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1)

fun evaluateLayout(layout: Layout): Evaluation {
    val centerAt = HashMap<Pair<Int, Int>, Int>()
    for (c in layout.centers) centerAt[c.x to c.y] = c.type
    val amps = layout.pieces.filter { BUILDING_BY_ID.getValue(it.id).kind == Kind.AMP }
    var energy = 0.0
    var inactive = 0
    var uncovered = 0
    val details = ArrayList<RefinerDetail>()
    for (p in layout.pieces) {
        val b = BUILDING_BY_ID.getValue(p.id)
        if (b.kind != Kind.REFINER) continue
        var have = 0
        for ((dx, dy) in SIDES) {
            val type = centerAt[(p.x + dx) to (p.y + dy)]
            if (type != null) have = have or (1 shl type)
        }
        val need = b.needMask
        val active = (have and need) == need
        var factor = 1.0
        for (a in amps) {
            val ab = BUILDING_BY_ID.getValue(a.id)
            if (abs(a.x - p.x) + abs(a.y - p.y) <= ab.radius) factor = max(factor, ab.values[a.level - 1])
        }
        val value = b.values[p.level - 1]
        val gained = if (active) value * factor else 0.0
        if (!active) inactive++ else if (factor == 1.0) uncovered++
        energy += gained
        details.add(RefinerDetail(p.x, p.y, active, factor, gained))
    }
    return Evaluation(energy, inactive, uncovered, details)
}

// Bản vẽ chữ của bố cục, cắt theo khung bao, để chia sẻ.
fun layoutToText(layout: Layout): List<String> {
    val xs = layout.pieces.map { it.x } + layout.centers.map { it.x }
    val ys = layout.pieces.map { it.y } + layout.centers.map { it.y }
    if (xs.isEmpty()) return emptyList()
    val minX = xs.min()
    val minY = ys.min()
    val rows = List(ys.max() - minY + 1) { Array(xs.max() - minX + 1) { ". " } }
    for (p in layout.pieces) rows[p.y - minY][p.x - minX] = BUILDING_BY_ID.getValue(p.id).token
    for (c in layout.centers) rows[c.y - minY][c.x - minX] = CENTER_TOKENS[c.type]
    return rows.map { it.joinToString(" ").trimEnd() }
}
