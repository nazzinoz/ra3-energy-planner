// layouts: chép bố cục của cấu hình mặc định mọi cấp căn cứ từ .local/results/ sang layouts/ (có track trong git).
// Các cấp có cùng khoá kết quả (cùng bộ công trình, cùng bản đồ) dùng chung một file JSON; layouts/README.md có bảng
// tóm tắt và bản vẽ từng bố cục trên cả bản đồ. Thiếu kết quả của nhóm nào, hoặc bố cục đánh giá lại không ra đúng
// năng lượng đã lưu, thì báo và không ghi gì.
package ra3.experiments

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import ra3.BUILDINGS
import ra3.BUILDING_BY_ID
import ra3.CENTER_TOKENS
import ra3.GRID_HEIGHT
import ra3.GRID_WIDTH
import ra3.Layout
import ra3.boardFor
import ra3.boolean
import ra3.compactJson
import ra3.double
import ra3.evaluateLayout
import ra3.parseLayout
import ra3.prettyJson
import ra3.resultKey
import ra3.string
import java.io.File
import kotlin.math.abs

private val CENTER_NAMES = listOf("gỗ", "đá", "quặng sắt")

private class LayoutGroup(val levels: List<Int>, val key: String, val result: JsonObject, val layout: Layout) {
    val fileName = "level-" + (if (levels.size == 1) "%02d".format(levels[0]) else "%02d-%02d".format(levels.first(), levels.last())) + ".json"
    val energy = result.double("energy")!!
    val centers = layout.centers.size
    val centersProven = result.boolean("centersProven") == true
    val buildings = result["buildings"] as JsonArray
}

// Vẽ bố cục trên cả bản đồ của cấp căn cứ, mỗi ô 2 ký tự như layoutToText; ô không đặt được là "#".
private fun boardText(layout: Layout, baseLevel: Int): List<String> {
    val board = boardFor(baseLevel)
    val rows = List(GRID_HEIGHT) { y -> Array(GRID_WIDTH) { x -> if (board.isOpen(x, y)) ". " else "# " } }
    for (p in layout.pieces) rows[p.y][p.x] = BUILDING_BY_ID.getValue(p.id).token
    for (c in layout.centers) rows[c.y][c.x] = CENTER_TOKENS[c.type]
    return rows.map { it.joinToString(" ").trimEnd() }
}

private fun formatNumber(x: Double): String =
    if (abs(x - Math.rint(x)) < 1e-9) Math.rint(x).toLong().toString() else x.toString().replace('.', ',')

private fun levelsText(levels: List<Int>): String = levels.joinToString(", ")

private fun buildingsText(buildings: JsonArray): String = buildings.joinToString(", ") {
    val b = it.jsonObject
    "${formatNumber(b.double("count")!!)} ${b.string("name")} cấp ${formatNumber(b.double("level")!!)}"
}

fun layoutsMain() {
    val groups = (2..12).groupBy { resultKey(defaultInput(it)) }
    val loaded = groups.map { (key, levels) ->
        val file = File(".local/results/$key.json")
        if (!file.isFile) { println("thiếu kết quả của cấp ${levelsText(levels)}: ${file.path}"); return }
        val result = compactJson.parseToJsonElement(file.readText()).jsonObject
        val layout = parseLayout(result["layout"]!!)
        val check = evaluateLayout(layout)
        val saved = result.double("energy")!!
        if (abs(check.energy - saved) > 1e-6 || check.inactive > 0) {
            println("bố cục cấp ${levelsText(levels)} đánh giá lại ra ${check.energy}, ${check.inactive} refiner tắt, khác $saved đã lưu")
            return
        }
        LayoutGroup(levels, key, result, layout)
    }
    val dir = File("layouts")
    dir.mkdirs()
    for (g in loaded) {
        val json = buildJsonObject {
            put("levels", JsonArray(g.levels.map(::JsonPrimitive)))
            put("board", boardFor(g.levels[0]).name)
            put("buildings", g.buildings)
            put("energy", g.result["energy"]!!)
            put("provenBy", g.result["provenBy"]!!)
            put("centers", g.centers)
            put("centersProven", g.centersProven)
            put("layout", g.result["layout"]!!)
            put("boardText", JsonArray(boardText(g.layout, g.levels[0]).map(::JsonPrimitive)))
        }
        File(dir, g.fileName).writeText(prettyJson.encodeToString(JsonObject.serializer(), json) + "\n")
    }
    val legend = BUILDINGS.joinToString(", ") { "`${it.token.trim()}` là ${it.name}" }
    val centerLegend = CENTER_TOKENS.indices.joinToString(", ") { "`${CENTER_TOKENS[it].trim()}` là ${CENTER_NAMES[it]}" }
    val readme = buildString {
        appendLine("# Bố cục mẫu")
        appendLine()
        appendLine("Đây là các bố cục cho ra nhiều năng lượng nhất ở cấu hình mặc định của từng cấp căn cứ. Cấu hình mặc định gồm")
        appendLine("mọi công trình đã mở bán, loại nào cũng đặt đủ số lượng tối đa và nâng lên cấp tối đa, và đã qua đúng màn RA")
        appendLine("cần để lên cấp căn cứ đó. Các cấp căn cứ có cùng cấu hình và cùng bản đồ dùng chung một bố cục.")
        appendLine()
        appendLine("Năng lượng của bố cục nào cũng đã được chứng minh là tối ưu. Dòng nào trong bảng ghi \"ít nhất\" thì số process")
        appendLine("center ở dòng đó cũng đã được chứng minh là ít nhất.")
        appendLine()
        appendLine("Các file trong thư mục này do lệnh `.\\gradlew.bat experiment --args=\"layouts\"` sinh ra từ `.local/results/`,")
        appendLine("nên chỗ nào sửa tay thì lần chạy sau sẽ bị ghi đè.")
        appendLine()
        appendLine("| Cấp căn cứ | Năng lượng | Process center | File |")
        appendLine("| --- | --- | --- | --- |")
        for (g in loaded) {
            appendLine("| ${levelsText(g.levels)} | ${formatNumber(g.energy)} | ${g.centers}${if (g.centersProven) ", ít nhất" else ""} | [${g.fileName}](${g.fileName}) |")
        }
        appendLine()
        appendLine("Trong bản vẽ, mỗi ô ghi một ký hiệu. Công trình: $legend. Process center: $centerLegend. Ô trống đặt được")
        appendLine("ghi `.`, ô không đặt được ghi `#`. Trong file JSON, toạ độ (x, y) tính từ góc trên bên trái của bản đồ, x là cột.")
        for (g in loaded) {
            appendLine()
            appendLine("## Cấp căn cứ ${levelsText(g.levels)}")
            appendLine()
            appendLine("${buildingsText(g.buildings)}. Năng lượng ${formatNumber(g.energy)}, ${g.centers} process center.")
            appendLine()
            appendLine("```text")
            boardText(g.layout, g.levels[0]).forEach(::appendLine)
            appendLine("```")
        }
    }
    File(dir, "README.md").writeText(readme)
    println("đã ghi ${loaded.size} file JSON và README.md vào ${dir.path}")
}
