package ra3

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class CentersTest {
    private fun defaultPieces(baseLevel: Int): List<Piece> {
        val stage = defaultStage(baseLevel)
        val buildings = BUILDINGS.filter { isUnlocked(it, baseLevel, stage) }
            .map { BuildingInput(it.id, deployLimit(it, baseLevel), maxBuildingLevel(it, baseLevel)) }
        return toPieces(Input(baseLevel, stage, buildings))
    }

    // Cận dưới cho số center tính riêng từng loại: 5 Wood Refiner cần 2 center gỗ, một Efficient Refiner cần
    // 3 center. Cấu hình mặc định cấp 6, 8, 10 ra 11, 20, 23.
    @Test
    fun centerLowerBoundPerType() {
        fun pieces(vararg buildings: Pair<String, Int>) = toPieces(Input(10, 19, buildings.map { BuildingInput(it.first, it.second, 1) }))
        assertEquals(2, centerLowerBound(pieces("wood" to 5, "amp" to 1)))
        assertEquals(3, centerLowerBound(pieces("efficient" to 1)))
        assertEquals(listOf(11, 20, 23), listOf(6, 8, 10).map { centerLowerBound(defaultPieces(it)) })
    }

    // Hai Wood Refiner cách nhau một ô, mỗi cái có center riêng: một center ở giữa là đủ.
    @Test
    fun sharedCenterReplacesTwo() {
        val layout = Layout(
            listOf(PlacedPiece(8, 4, "wood", 1), PlacedPiece(10, 4, "wood", 1)),
            listOf(PlacedCenter(8, 3, 0), PlacedCenter(10, 3, 0)),
        )
        val minimized = minimizeCenters(layout, boardFor(10))
        assertEquals(1, minimized.centers.size)
        assertEquals(Triple(9, 4, 0), minimized.centers.single().let { Triple(it.x, it.y, it.type) })
        assertEquals(evaluateLayout(layout).energy, evaluateLayout(minimized).energy, 1e-9)
    }

    // Bố cục dựng theo vùng amp ở cấp 6, 8, 10: giữ nguyên năng lượng, không thêm center, center không
    // đè lên công trình.
    @Test
    fun packLayoutsKeepEnergy() {
        for (level in listOf(6, 8, 10)) {
            val board = boardFor(level)
            val layout = assertNotNull(packZones(defaultPieces(level), board), "cấp $level")
            val started = System.currentTimeMillis()
            val minimized = minimizeCenters(layout, board)
            val evaluation = evaluateLayout(minimized)
            println("L$level centers ${layout.centers.size} -> ${minimized.centers.size} ms ${System.currentTimeMillis() - started}")
            assertTrue(minimized.fits(board))
            assertEquals(0, evaluation.inactive)
            assertEquals(evaluateLayout(layout).energy, evaluation.energy, 1e-9)
            assertTrue(minimized.centers.size <= layout.centers.size)
            val cells = minimized.pieces.map { it.x to it.y } + minimized.centers.map { it.x to it.y }
            assertEquals(cells.size, cells.toSet().size)
        }
    }

    // Cận đã chứng minh riêng cho cấp 6, 7, 8, 10 mặc định và cấu hình 6510 chỉ áp dụng khi năng lượng đạt mốc tối ưu;
    // dưới mốc đó là cận đơn giản.
    @Test
    fun provenCenterBounds() {
        fun input(level: Int): Input {
            val stage = defaultStage(level)
            return Input(level, stage, BUILDINGS.filter { isUnlocked(it, level, stage) }
                .map { BuildingInput(it.id, deployLimit(it, level), maxBuildingLevel(it, level)) })
        }
        assertEquals(14, centerLowerBound(input(6), 1672.0))
        assertEquals(11, centerLowerBound(input(6), 1600.0))
        assertEquals(20, centerLowerBound(input(7), 2182.0))
        assertEquals(centerLowerBound(toPieces(input(7))), centerLowerBound(input(7), 2100.0))
        assertEquals(27, centerLowerBound(input(8), 4212.0))
        assertEquals(20, centerLowerBound(input(8), 4200.0))
        assertEquals(24, centerLowerBound(input(10), 6690.0))
        val mixed = Input(10, defaultStage(10), listOf("wood" to 12, "stone" to 12, "iron" to 12, "woodStone" to 8,
            "stoneIron" to 8, "efficient" to 8).map { (id, count) -> BuildingInput(id, count, 5) } +
            BuildingInput("amp", 3, 2) + BuildingInput("effAmp", 2, 5))
        assertEquals(31, centerLowerBound(mixed, 6510.0))
        assertEquals(centerLowerBound(toPieces(mixed)), centerLowerBound(mixed, 6500.0))
    }

    // Dời refiner, amp và center để dùng chung center: bố cục dựng theo vùng amp ở cấp 6, 7, 8, 10 giữ nguyên năng
    // lượng, mọi refiner vẫn hoạt động, cấp 6 và cấp 7 xuống đúng 14 và 20 center (bằng cận đã chứng minh), cấp
    // 10 cần không quá 34 center (số center của kết quả đã lưu trước khi có bước này).
    @Test
    fun reduceCentersMovesRefiners() {
        for (level in listOf(6, 7, 8, 10)) {
            val board = boardFor(level)
            val layout = assertNotNull(packZones(defaultPieces(level), board), "cấp $level")
            val started = System.currentTimeMillis()
            val minimized = minimizeCenters(layout, board)
            val reduced = reduceCenters(layout, board)
            val evaluation = evaluateLayout(reduced)
            println("L$level centers ${minimized.centers.size} -> ${reduced.centers.size} ms ${System.currentTimeMillis() - started}")
            assertTrue(reduced.fits(board))
            assertEquals(0, evaluation.inactive)
            assertTrue(evaluation.energy >= evaluateLayout(layout).energy - 1e-9)
            assertTrue(reduced.centers.size <= minimized.centers.size)
            assertEquals(layout.pieces.size, reduced.pieces.size)
            val cells = reduced.pieces.map { it.x to it.y } + reduced.centers.map { it.x to it.y }
            assertEquals(cells.size, cells.toSet().size)
            if (level == 6) assertEquals(14, reduced.centers.size, "cấp 6")
            if (level == 7) assertEquals(20, reduced.centers.size, "cấp 7")
            if (level == 10) assertTrue(reduced.centers.size <= 34, "cấp 10 còn ${reduced.centers.size} center")
        }
    }

    // Anneal với amp đứng yên ở một cách đặt amp của cấp 10 mà CP-SAT đã cho biết đạt được 24 center trên lưới chữ
    // nhật: xuất phát từ center dày đặc, trên cùng lưới đó phải ra đúng 24 center ở mức trần 6690.
    @Test
    fun reduceAtFixedAmpsReaches24() {
        val pieces = defaultPieces(10)
        fun amp(id: String, x: Int, y: Int) = pieces.first { it.id == id }.let { PlacedPiece(x + 8, y + 4, it.id, it.level) }
        val amps = listOf(amp("effAmp", 0, 0), amp("amp", 4, 2), amp("amp", 1, 5), amp("amp", -2, 8), amp("effAmp", -4, 4))
        val layout = assertNotNull(reduceCentersAtAmps(pieces, RECTANGLE, amps, denseCenters(amps, RECTANGLE), 6690.0,
            iterations = 3_000_000, timeLimitMs = 600_000))
        val evaluation = evaluateLayout(layout)
        assertEquals(0, evaluation.inactive)
        assertEquals(6690.0, evaluation.energy, 1e-6)
        assertEquals(24, layout.centers.size)
        assertTrue(amps.all { a -> layout.pieces.any { it.id == a.id && it.x == a.x && it.y == a.y } })
    }
}
