package ra3

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class SolverTest {
    private fun input(baseLevel: Int, vararg buildings: Triple<String, Int, Int>) =
        Input(baseLevel, defaultStage(baseLevel), buildings.map { (id, count, level) -> BuildingInput(id, count, level) })

    // Không có mốc thì bộ duyệt phải duyệt hết cây (k/N = 1) và ra đúng năng lượng, dù chạy tuần tự hay song song.
    private fun assertExhausted(pieces: List<Piece>, expected: Double, parallelism: Int) {
        var bestLayout: Layout? = null
        val result = Search(pieces, boardFor(6), onBest = { _, layout -> bestLayout = layout }, parallelism = parallelism).run()
        assertTrue(result.completed)
        assertEquals(result.totalLog, result.doneLog, 1e-9)
        assertEquals(expected, result.best, 1e-9)
        assertEquals(expected, evaluateLayout(bestLayout!!).energy, 1e-9)
    }

    // Ca nhỏ: 3 Wood Refiner cấp 1 và 1 Energy Amp cấp 1, ra 3 x 15 x 1,2 = 54.
    @Test
    fun smallCaseIsExhaustedAt54() {
        val pieces = toPieces(input(6, Triple("wood", 3, 1), Triple("amp", 1, 1)))
        assertExhausted(pieces, 54.0, parallelism = 1)
        assertExhausted(pieces, 54.0, parallelism = 8)
    }

    // Ca vừa: 6 Wood-Stone Refiner cấp 1 và 1 Energy Amp cấp 1. Bản song song tách nhánh nhiều lần, nên
    // k/N = 1 kiểm được phần cộng dồn tiến độ giữa các nhánh.
    @Test
    fun mediumCaseMatchesSequential() {
        val pieces = toPieces(input(6, Triple("woodStone", 6, 1), Triple("amp", 1, 1)))
        assertExhausted(pieces, 273.6, parallelism = 1)
        assertExhausted(pieces, 273.6, parallelism = 8)
    }

    // Lỗi ném ra từ onTick ở một nhánh phải dừng mọi nhánh và tới được nơi gọi run().
    @Test
    fun errorFromCallbackStopsParallelSearch() {
        class Stop : RuntimeException()
        val pieces = toPieces(input(6, Triple("wood", 11, 1), Triple("amp", 1, 1)))
        val started = System.currentTimeMillis()
        assertFailsWith<Stop> {
            Search(pieces, boardFor(6), parallelism = 8, onTick = { if (it.nodes > 1_000_000) throw Stop() }).run()
        }
        assertTrue(System.currentTimeMillis() - started < 10_000)
    }
}
