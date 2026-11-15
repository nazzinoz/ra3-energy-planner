package ra3

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BoardTest {
    // Số ô đặt được đếm từ data game; ô đặt được của cấp thấp đều đặt được ở cấp cao.
    @Test
    fun openCellCounts() {
        assertEquals(listOf(139, 255, 370, 478), BOARDS.map { b -> b.open.count { it } })
        for (i in 0 until BOARDS.size - 1) {
            assertTrue(BOARDS[i].open.indices.all { !BOARDS[i].open[it] || BOARDS[i + 1].open[it] }, BOARDS[i].name)
        }
        assertEquals(listOf("base2", "base2", "base4", "base4", "base6", "base6", "base8", "base8", "base8", "base8", "base8"),
            (2..12).map { boardFor(it).name })
    }

    // Bố cục nằm trên ô bị chặn được dời, xoay hoặc lật lên chỗ đặt được, năng lượng giữ nguyên; bố cục không cách
    // nào nằm gọn thì trả về null.
    @Test
    fun fitMovesLayoutOntoBoard() {
        val layout = Layout(
            listOf(PlacedPiece(1, 1, "wood", 1), PlacedPiece(2, 1, "amp", 1)),
            listOf(PlacedCenter(1, 0, 0)),
        )
        val board = boardFor(10)
        assertTrue(!layout.fits(board))
        val fitted = assertNotNull(fitToBoard(layout, board))
        assertTrue(fitted.fits(board))
        assertEquals(evaluateLayout(layout).energy, evaluateLayout(fitted).energy, 1e-9)
        // Khối 31 x 4 không nằm gọn: chỉ hàng 3 tới 5 trống hết cả hàng.
        val wide = Layout(List(GRID_WIDTH * 4) { PlacedPiece(it % GRID_WIDTH, it / GRID_WIDTH, "wood", 1) }, emptyList())
        assertNull(fitToBoard(wide, board))
    }
}
