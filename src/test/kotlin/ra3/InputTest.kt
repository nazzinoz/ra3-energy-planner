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

    // Cấu hình mỗi loại một cấp giữ nguyên khoá bộ công trình như trước, nên PROVEN_CENTER_BOUNDS vẫn khớp; khoá kết
    // quả thêm tên bản đồ.
    @Test
    fun singleLevelKeyIsUnchanged() {
        val input = normalizeInput(6.0, 10.0, listOf(raw("amp", 1.0, 1.0), raw("wood", 3.0, 1.0)))
        assertEquals("wood-3x1_amp-1x1", inputKey(input))
        assertEquals("wood-3x1_amp-1x1_base6", resultKey(input))
        assertEquals("wood-3x1_amp-1x1_base8", resultKey(Input(12, 19, input.buildings)))
    }

    // Màn RA thiếu thì lấy màn bắt buộc của cấp căn cứ; màn ghi rõ thì giữ nguyên, kể cả màn 0.
    @Test
    fun missingStageUsesDefaultStage() {
        assertEquals(15, normalizeInput(8.0, null, emptyList()).stage)
        assertEquals(0, normalizeInput(8.0, 0.0, emptyList()).stage)
    }

    // Cấu hình trang tự điền (mỗi công trình đã mở bán lấy đủ giới hạn ở cấp tối đa) phải hợp lệ ở mọi cấp căn cứ.
    @Test
    fun defaultConfigsAreValid() {
        for (base in 2..12) {
            val stage = defaultStage(base)
            val buildings = BUILDINGS.filter { isUnlocked(it, base, stage) }
                .map { raw(it.id, deployLimit(it, base).toDouble(), maxBuildingLevel(it, base).toDouble()) }
            assertEquals(emptyList(), validateInput(normalizeInput(base.toDouble(), stage.toDouble(), buildings)), "căn cứ cấp $base")
        }
    }

    // Mỗi loại lỗi chặn đúng công trình bị lỗi.
    @Test
    fun rejectsInvalidConfigs() {
        fun errors(base: Double, stage: Double?, vararg rows: RawBuilding) = validateInput(normalizeInput(base, stage, rows.toList()))
        // Tổng các cấp tính chung: 8 + 6 Wood Refiner vượt giới hạn 12.
        val overLimit = errors(10.0, 19.0, raw("wood", 8.0, 2.0), raw("wood", 6.0, 5.0), raw("stone", 12.0, 5.0))
        assertEquals(1, overLimit.size)
        assertEquals(true, overLimit[0].startsWith("Wood Refiner"))
        // Efficient Energy Amp mở khi qua RA-15; căn cứ cấp 6 mặc định mới qua RA-10.
        val locked = errors(6.0, null, raw("effAmp", 1.0, 1.0))
        assertEquals(1, locked.size)
        assertEquals(true, locked[0].startsWith("Efficient Energy Amp"))
        // Căn cứ cấp 8 chỉ nâng Wood Refiner tới cấp 4.
        assertEquals(1, errors(8.0, null, raw("wood", 1.0, 5.0)).size)
        assertEquals(emptyList(), errors(8.0, null, raw("wood", 1.0, 4.0)))
        // Căn cứ cấp 10 cần đã qua RA-19. Màn thấp hơn chỉ báo đúng một lỗi, kể cả khi Wood Refiner
        // (mở khi qua RA-3) theo màn đó sẽ bị coi là chưa mở bán.
        assertEquals(listOf("Căn cứ cấp 10 cần đã qua RA-19"), errors(10.0, 0.0, raw("wood", 1.0, 1.0)))
        assertEquals(1, errors(10.0, 18.0).size)
        assertEquals(emptyList(), errors(10.0, 19.0))
    }
}
