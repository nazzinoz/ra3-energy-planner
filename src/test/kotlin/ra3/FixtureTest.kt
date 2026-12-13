package ra3

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

// Fixture dùng chung với web/test/Model.test.ts và web/test/Solver.test.ts: hai bản mô hình phải cho cùng kết quả. Ca nào lệch thì bên đó sai,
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
            assertEquals(case["errors"]!!.jsonArray.toList(), validateInput(input).map(::errorJson), note)
        }
    }

    // Mã lỗi theo đúng hình dạng InputError của Model.ts.
    private fun errorJson(error: InputError): JsonObject = buildJsonObject {
        when (error) {
            is InputError.StageRequired -> {
                put("code", "stage-required")
                put("baseLevel", error.baseLevel)
                put("requiredStage", error.requiredStage)
            }
            is InputError.Locked -> {
                put("code", "locked")
                put("building", error.building)
                error.requiredBaseLevel?.let { put("requiredBaseLevel", it) }
                error.requiredStage?.let { put("requiredStage", it) }
            }
            is InputError.OverLimit -> {
                put("code", "over-limit")
                put("building", error.building)
                put("total", error.total)
                put("limit", error.limit)
                put("baseLevel", error.baseLevel)
            }
            is InputError.OverMaxLevel -> {
                put("code", "over-max-level")
                put("building", error.building)
                put("baseLevel", error.baseLevel)
                put("maxLevel", error.maxLevel)
            }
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

    // Mỗi file trong layouts/ là danh sách bố cục của cấu hình mặc định ở màn RA stage của file (không có stage thì là
    // màn RA cấp căn cứ yêu cầu): bộ công trình phải khớp cấu hình đó ở mọi cấp trong file, và bố cục nào đánh giá lại
    // cũng phải ra đúng năng lượng và số center, không refiner nào tắt, nằm gọn trên bản đồ. Không có hai bố cục trùng
    // nhau.
    @Test
    fun savedLayouts() {
        val files = File("layouts").listFiles { f -> f.extension == "json" }!!.sorted()
        assertTrue(files.isNotEmpty())
        for (file in files) {
            val saved = compactJson.parseToJsonElement(file.readText()).jsonObject
            val layouts = saved["layouts"]!!.jsonArray.map(::parseLayout)
            assertTrue(layouts.isNotEmpty(), file.name)
            val distinct = layouts.map { l ->
                l.pieces.map { "${it.x}:${it.y}:${it.id}:${it.level}" }.toSet() to l.centers.map { "${it.x}:${it.y}:${it.type}" }.toSet()
            }.toSet()
            assertEquals(layouts.size, distinct.size, file.name)
            for (level in saved["levels"]!!.jsonArray.map { it.jsonPrimitive.int }) {
                val input = saved["stage"]?.let { defaultInput(level, it.jsonPrimitive.int) } ?: defaultInput(level)
                assertEquals(buildingTriples(saved), input.buildings.map { Triple(it.id, it.count, it.level) }, file.name)
                assertEquals(saved.string("board"), boardFor(level).name, file.name)
                for ((index, layout) in layouts.withIndex()) assertTrue(layout.fits(boardFor(level)), "${file.name} #$index")
            }
            for ((index, layout) in layouts.withIndex()) {
                val evaluation = evaluateLayout(layout)
                assertEquals(saved.double("energy")!!, evaluation.energy, 1e-9, "${file.name} #$index")
                assertEquals(0, evaluation.inactive, "${file.name} #$index")
                assertEquals(saved["centers"]!!.jsonPrimitive.int, layout.centers.size, "${file.name} #$index")
            }
        }
    }

    private val solver = compactJson.parseToJsonElement(File("fixtures/solver.json").readText()).jsonObject

    // Ca của fixtures/solver.json cho cấu hình mặc định (defaultLevel) hoặc cấu hình ghi sẵn (input).
    private fun casePieces(case: JsonObject): List<Piece> =
        toPieces(case["defaultLevel"]?.let { defaultInput(it.jsonPrimitive.int) } ?: parseInput(case["input"]!!.jsonObject))

    private fun caseBoard(case: JsonObject): Board =
        boardFor(case["defaultLevel"]?.jsonPrimitive?.int ?: case["input"]!!.jsonObject["baseLevel"]!!.jsonPrimitive.int)

    @Test
    fun zoneCapacityBounds() {
        for ((radius, capacity) in solver["zoneCapacity"]!!.jsonObject) assertEquals(capacity.jsonPrimitive.int, zoneCapacity(radius.toInt()))
        for (case in solver["bounds"]!!.jsonArray.map { it.jsonObject }) {
            assertEquals(case.double("zoneCapacity")!!, zoneCapacityBound(casePieces(case))!!, 1e-9, case.string("note"))
        }
    }

    // packZones phải dựng được bố cục hợp lệ, đủ piece, không hai thứ chung ô, nằm gọn trên bản đồ, chạm đúng năng lượng.
    @Test
    fun packZonesCases() {
        for (case in solver["bounds"]!!.jsonArray.map { it.jsonObject }) {
            val note = case.string("note")
            val pieces = casePieces(case)
            val layout = packZones(pieces, caseBoard(case))!!
            val evaluation = evaluateLayout(layout)
            assertEquals(pieces.size, layout.pieces.size, note)
            val cells = layout.pieces.map { it.x to it.y } + layout.centers.map { it.x to it.y }
            assertEquals(cells.size, cells.toSet().size, note)
            assertTrue(layout.fits(caseBoard(case)), note)
            assertEquals(0, evaluation.inactive, note)
            assertEquals(case.double("pack")!!, evaluation.energy, 1e-9, note)
        }
    }

    @Test
    fun coveredAtBoundCases() {
        for (case in solver["covered"]!!.jsonArray.map { it.jsonObject }) {
            val note = case.string("note")
            val pieces = casePieces(case)
            val cover = coveredAtBound(pieces)!!
            case.double("energy")?.let { assertEquals(it, cover.energy, 1e-9, note) }
            assertEquals(zoneCapacityBound(pieces)!!, cover.energy, 1e-9, note)
            case["ampCount"]?.let { assertEquals(it.jsonPrimitive.int, cover.amps.size, note) }
            case["ampLevels"]?.let { levels -> assertEquals(levels.jsonArray.map { it.jsonPrimitive.int }, cover.amps.map { it.level }, note) }
            case.boolean("fullZones")?.let { assertEquals(it, cover.fullZones, note) }
            case["fullAmpCount"]?.let { assertEquals(it.jsonPrimitive.int, cover.fullAmps.size, note) }
            case["fullAmpIds"]?.let { ids -> assertEquals(ids.jsonArray.map { it.jsonPrimitive.content }, cover.fullAmps.map { it.id }, note) }
            case["fullTwo"]?.let { assertEquals(it.jsonPrimitive.int, cover.fullTwo, note) }
            case["fullThree"]?.let { assertEquals(it.jsonPrimitive.int, cover.fullThree, note) }
            case["refinerCounts"]?.let { counts ->
                assertEquals(
                    counts.jsonObject.mapValues { it.value.jsonPrimitive.int },
                    cover.refiners.groupingBy { "${it.id}@${it.level}" }.eachCount(),
                    note,
                )
            }
        }
    }

    private fun caseInput(case: JsonObject): Input =
        case["defaultLevel"]?.let { defaultInput(it.jsonPrimitive.int) } ?: parseInput(case["input"]!!.jsonObject)

    @Test
    fun centerLowerBoundCases() {
        for (case in solver["centerLowerBound"]!!.jsonArray.map { it.jsonObject }) {
            val note = case.string("note")
            assertEquals(case["simple"]!!.jsonPrimitive.int, centerLowerBound(casePieces(case)), note)
            for (pair in case["atEnergy"]?.jsonArray.orEmpty().map { it.jsonArray }) {
                assertEquals(pair[1].jsonPrimitive.int, centerLowerBound(caseInput(case), pair[0].jsonPrimitive.double), note)
            }
        }
    }

    @Test
    fun minimizeCentersCases() {
        for (case in solver["minimizeCenters"]!!.jsonArray.map { it.jsonObject }) {
            val layout = parseLayout(case["layout"]!!)
            val minimized = minimizeCenters(layout, boardFor(case["baseLevel"]!!.jsonPrimitive.int))
            val expected = case["centers"]!!.jsonArray.map {
                val c = it.jsonObject
                Triple(c["x"]!!.jsonPrimitive.int, c["y"]!!.jsonPrimitive.int, c["type"]!!.jsonPrimitive.int)
            }
            assertEquals(expected, minimized.centers.map { Triple(it.x, it.y, it.type) }, case.string("note"))
            assertEquals(evaluateLayout(layout).energy, evaluateLayout(minimized).energy, 1e-9)
        }
    }

    private fun spots(element: JsonElement) = element.jsonArray.map {
        val s = it.jsonObject
        AmpSpot(s["type"]!!.jsonPrimitive.int, s["x"]!!.jsonPrimitive.int, s["y"]!!.jsonPrimitive.int)
    }.toTypedArray()

    private fun ints(element: JsonElement) = element.jsonArray.map { it.jsonPrimitive.int }.toIntArray()

    @Test
    fun ampConfigCases() {
        for (case in solver["ampConfigs"]!!.jsonArray.map { it.jsonObject }) {
            val note = case.string("note")
            val configs = AtomicLong()
            val keys = ConcurrentHashMap.newKeySet<String>()
            val canonical = case["canonical"]?.jsonPrimitive?.int
            AmpConfigEnumerator(ints(case["radii"]!!), ints(case["counts"]!!)).forEach(1) {
                { spots ->
                    configs.incrementAndGet()
                    if (canonical != null) keys.add(canonicalKey(spots.map { AmpSpot(it.type, it.x, it.y) }))
                }
            }
            assertEquals(case["configs"]!!.jsonPrimitive.long, configs.get(), note)
            if (canonical != null) assertEquals(canonical, keys.size, note)
        }
        for (case in solver["canonicalKey"]!!.jsonArray.map { it.jsonObject }) {
            assertEquals(case.string("key"), canonicalKey(spots(case["spots"]!!).toList()))
        }
    }

    @Test
    fun ampFilterCases() {
        for (case in solver["ampFilter"]!!.jsonArray.map { it.jsonObject }) {
            val filter = AmpFilter(ints(case["radii"]!!), case["refiners"]!!.jsonPrimitive.int, case["limit"]!!.jsonPrimitive.int,
                case["demand"]!!.jsonPrimitive.int)
            assertEquals(case.boolean("passes"), filter.passes(spots(case["spots"]!!)), case.string("note"))
        }
        for (case in solver["fullZoneFilter"]!!.jsonArray.map { it.jsonObject }) {
            val capacity = case["capacity"]!!.jsonObject.entries.associate { (r, cap) -> r.toInt() to cap.jsonPrimitive.int }
            val full = case["full"]?.jsonArray?.map { it.jsonPrimitive.boolean }?.toBooleanArray()
            val filter = FullZoneFilter(ints(case["radii"]!!), capacity, case["needTwo"]!!.jsonPrimitive.int, case["needThree"]!!.jsonPrimitive.int,
                case["wasteBudget"]!!.jsonPrimitive.int, full)
            assertEquals(case.boolean("passes"), filter.passes(spots(case["spots"]!!)), case.string("note"))
        }
    }

    private fun buildingTriples(saved: JsonObject) = saved["buildings"]!!.jsonArray.map {
        val b = it.jsonObject
        Triple(b.string("id")!!, b["count"]!!.jsonPrimitive.int, b["level"]!!.jsonPrimitive.int)
    }

    private fun defaultInput(level: Int, stage: Int = defaultStage(level)): Input {
        return Input(level, stage, BUILDINGS.filter { isUnlocked(it, level, stage) }
            .map { BuildingInput(it.id, deployLimit(it, level), maxBuildingLevel(it, level)) })
    }

    private fun fullRows(rows: Int) = Layout(List(GRID_WIDTH * rows) { PlacedPiece(it % GRID_WIDTH, it / GRID_WIDTH, "wood", 1) }, emptyList())
}
