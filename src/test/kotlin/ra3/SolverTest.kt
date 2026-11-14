package ra3

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SolverTest {
    private fun input(baseLevel: Int, vararg buildings: Triple<String, Int, Int>) =
        Input(baseLevel, defaultStage(baseLevel), buildings.map { (id, count, level) -> BuildingInput(id, count, level) })

    // Ca nhỏ: 3 Wood Refiner cấp 1 và 1 Energy Amp cấp 1. Không có mốc thì bộ duyệt phải duyệt hết cây
    // (k/N = 1) và ra 3 x 15 x 1,2 = 54.
    @Test
    fun smallCaseIsExhaustedAt54() {
        val pieces = toPieces(input(6, Triple("wood", 3, 1), Triple("amp", 1, 1)))
        var bestLayout: Layout? = null
        val result = Search(pieces, onBest = { _, layout -> bestLayout = layout }).run()
        assertTrue(result.completed)
        assertEquals(result.totalLog, result.doneLog, 1e-9)
        assertEquals(54.0, result.best, 1e-9)
        assertEquals(54.0, evaluateLayout(bestLayout!!).energy, 1e-9)
    }
}
