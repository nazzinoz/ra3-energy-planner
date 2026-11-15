package ra3

import kotlin.test.Test
import kotlin.test.assertEquals

class InputTest {
    private fun raw(id: String?, count: Double?, level: Double?) = RawBuilding(id, count, level)

    // Một loại có nhiều dòng: dòng cùng cấp cộng lại, dòng số lượng 0 và id lạ bị bỏ, kết quả sắp theo thứ tự
    // BUILDINGS rồi tới cấp.
    @Test
    fun mergesRowsByIdAndLevel() {
        val input = normalizeInput(
            10.0, 19.0,
            listOf(
                raw("amp", 1.0, 5.0), raw("wood", 3.0, 5.0), raw("wood", 8.0, 2.0), raw("unknown", 4.0, 1.0),
                raw("wood", 3.0, 5.0), raw("stone", 4.0, 3.0), raw("amp", 1.0, 1.0), raw("iron", 0.0, 3.0),
            ),
        )
        assertEquals("wood-8x2_wood-6x5_stone-4x3_amp-1x1_amp-1x5", inputKey(input))
    }

    // Cấu hình mỗi loại một cấp giữ nguyên khoá như trước, nên file cũ trong .local/results/ vẫn khớp.
    @Test
    fun singleLevelKeyIsUnchanged() {
        val input = normalizeInput(6.0, 10.0, listOf(raw("amp", 1.0, 1.0), raw("wood", 3.0, 1.0)))
        assertEquals("wood-3x1_amp-1x1", inputKey(input))
    }
}
