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

    // Hai Wood Refiner cách nhau một ô, mỗi cái có center riêng: một center ở giữa là đủ.
    @Test
    fun sharedCenterReplacesTwo() {
        val layout = Layout(
            listOf(PlacedPiece(2, 2, "wood", 1), PlacedPiece(4, 2, "wood", 1)),
            listOf(PlacedCenter(2, 1, 0), PlacedCenter(4, 1, 0)),
        )
        val minimized = minimizeCenters(layout)
        assertEquals(1, minimized.centers.size)
        assertEquals(Triple(3, 2, 0), minimized.centers.single().let { Triple(it.x, it.y, it.type) })
        assertEquals(evaluateLayout(layout).energy, evaluateLayout(minimized).energy, 1e-9)
    }

    // Bố cục dựng theo vùng amp ở cấp 6, 8, 10: giữ nguyên năng lượng, không thêm center, center không
    // đè lên công trình.
    @Test
    fun packLayoutsKeepEnergy() {
        for (level in listOf(6, 8, 10)) {
            val layout = assertNotNull(packZones(defaultPieces(level)), "cấp $level")
            val started = System.currentTimeMillis()
            val minimized = minimizeCenters(layout)
            val evaluation = evaluateLayout(minimized)
            println("L$level centers ${layout.centers.size} -> ${minimized.centers.size} ms ${System.currentTimeMillis() - started}")
            assertEquals(0, evaluation.inactive)
            assertEquals(evaluateLayout(layout).energy, evaluation.energy, 1e-9)
            assertTrue(minimized.centers.size <= layout.centers.size)
            val cells = minimized.pieces.map { it.x to it.y } + minimized.centers.map { it.x to it.y }
            assertEquals(cells.size, cells.toSet().size)
        }
    }

    // Dời refiner để dùng chung center: bố cục dựng theo vùng amp ở cấp 6, 8, 10 giữ nguyên năng lượng, mọi
    // refiner vẫn hoạt động, và cấp 10 cần không quá 34 center như kết quả đã lưu.
    @Test
    fun reduceCentersMovesRefiners() {
        for (level in listOf(6, 8, 10)) {
            val layout = assertNotNull(packZones(defaultPieces(level)), "cấp $level")
            val started = System.currentTimeMillis()
            val minimized = minimizeCenters(layout)
            val reduced = reduceCenters(layout)
            val evaluation = evaluateLayout(reduced)
            println("L$level centers ${minimized.centers.size} -> ${reduced.centers.size} ms ${System.currentTimeMillis() - started}")
            assertEquals(0, evaluation.inactive)
            assertTrue(evaluation.energy >= evaluateLayout(layout).energy - 1e-9)
            assertTrue(reduced.centers.size <= minimized.centers.size)
            assertEquals(layout.pieces.size, reduced.pieces.size)
            val cells = reduced.pieces.map { it.x to it.y } + reduced.centers.map { it.x to it.y }
            assertEquals(cells.size, cells.toSet().size)
            if (level == 10) assertTrue(reduced.centers.size <= 34, "cấp 10 còn ${reduced.centers.size} center")
        }
    }
}
