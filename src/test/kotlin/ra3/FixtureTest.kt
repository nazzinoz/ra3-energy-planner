package ra3

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

// Fixture dùng chung với web/test/Model.test.ts: hai bản mô hình phải cho cùng kết quả. Ca nào lệch thì bên đó sai,
// hoặc hai bản đã lệch nhau.
class FixtureTest {
    private val fixture = compactJson.parseToJsonElement(File("fixtures/model.json").readText()).jsonObject

    @Test
    fun boards() {
        val boards = fixture["boards"]!!.jsonObject
        for ((name, count) in boards["openCounts"]!!.jsonObject) {
            assertEquals(count.jsonPrimitive.int, BOARDS.first { it.name == name }.open.count { it }, name)
        }
        for ((level, name) in boards["boardFor"]!!.jsonObject) assertEquals(name.jsonPrimitive.content, boardFor(level.toInt()).name)
    }

    @Test
    fun inputs() {
        for (case in fixture["inputs"]!!.jsonArray.map { it.jsonObject }) {
            val note = case.string("note")
            val input = parseInput(case["raw"]!!.jsonObject)
            assertEquals(case["stage"]!!.jsonPrimitive.int, input.stage, note)
            assertEquals(case.string("inputKey"), inputKey(input), note)
            assertEquals(case.string("resultKey"), resultKey(input), note)
            assertEquals(case["errors"]!!.jsonArray.map { it.jsonPrimitive.content }, validateInput(input), note)
        }
    }

    @Test
    fun evaluations() {
        for (case in fixture["evaluations"]!!.jsonArray.map { it.jsonObject }) {
            val evaluation = evaluateLayout(parseLayout(case["layout"]!!))
            assertEquals(case.double("energy")!!, evaluation.energy, 1e-9)
            assertEquals(case["inactive"]!!.jsonPrimitive.int, evaluation.inactive)
            assertEquals(case["uncovered"]!!.jsonPrimitive.int, evaluation.uncovered)
            val expected = case["details"]!!.jsonArray.map { it.jsonObject }
            assertEquals(expected.size, evaluation.details.size)
            for ((e, d) in expected.zip(evaluation.details)) {
                assertEquals(e["x"]!!.jsonPrimitive.int, d.x)
                assertEquals(e["y"]!!.jsonPrimitive.int, d.y)
                assertEquals(e["active"]!!.jsonPrimitive.boolean, d.active)
                assertEquals(e["factor"]!!.jsonPrimitive.double, d.factor, 1e-9)
                assertEquals(e["energy"]!!.jsonPrimitive.double, d.energy, 1e-9)
            }
        }
        for (case in fixture["layoutText"]!!.jsonArray.map { it.jsonObject }) {
            assertEquals(case["text"]!!.jsonArray.map { it.jsonPrimitive.content }, layoutToText(parseLayout(case["layout"]!!)))
        }
    }

    @Test
    fun fitToBoardCases() {
        for (case in fixture["fitToBoard"]!!.jsonArray.map { it.jsonObject }) {
            val layout = case["layout"]?.let(::parseLayout) ?: fullRows(case["fullRows"]!!.jsonPrimitive.int)
            val fitted = fitToBoard(layout, boardFor(case["baseLevel"]!!.jsonPrimitive.int))
            if (case["fitted"] is JsonNull) assertNull(fitted, case.string("note"))
            else assertEquals(parseLayout(case["fitted"]!!).toJson(), fitted!!.toJson(), case.string("note"))
        }
    }

    // Mỗi file trong layouts/ là bố cục của cấu hình mặc định: bộ công trình phải khớp cấu hình mặc định của mọi cấp
    // trong file, và đánh giá lại phải ra đúng năng lượng, không refiner nào tắt, nằm gọn trên bản đồ.
    @Test
    fun savedLayouts() {
        val files = File("layouts").listFiles { f -> f.extension == "json" }!!.sorted()
        assertTrue(files.isNotEmpty())
        for (file in files) {
            val saved = compactJson.parseToJsonElement(file.readText()).jsonObject
            val layout = parseLayout(saved["layout"]!!)
            for (level in saved["levels"]!!.jsonArray.map { it.jsonPrimitive.int }) {
                assertEquals(buildingTriples(saved), defaultInput(level).buildings.map { Triple(it.id, it.count, it.level) }, file.name)
                assertEquals(saved.string("board"), boardFor(level).name, file.name)
                assertTrue(layout.fits(boardFor(level)), file.name)
            }
            val evaluation = evaluateLayout(layout)
            assertEquals(saved.double("energy")!!, evaluation.energy, 1e-9, file.name)
            assertEquals(0, evaluation.inactive, file.name)
            assertEquals(saved["centers"]!!.jsonPrimitive.int, layout.centers.size, file.name)
        }
    }

    private fun buildingTriples(saved: JsonObject) = saved["buildings"]!!.jsonArray.map {
        val b = it.jsonObject
        Triple(b.string("id")!!, b["count"]!!.jsonPrimitive.int, b["level"]!!.jsonPrimitive.int)
    }

    private fun defaultInput(level: Int): Input {
        val stage = defaultStage(level)
        return Input(level, stage, BUILDINGS.filter { isUnlocked(it, level, stage) }
            .map { BuildingInput(it.id, deployLimit(it, level), maxBuildingLevel(it, level)) })
    }

    private fun fullRows(rows: Int) = Layout(List(GRID_WIDTH * rows) { PlacedPiece(it % GRID_WIDTH, it / GRID_WIDTH, "wood", 1) }, emptyList())
}
