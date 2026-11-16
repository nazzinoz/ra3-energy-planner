package ra3

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ZonePackTest {
    private fun defaultPieces(baseLevel: Int): List<Piece> {
        val stage = defaultStage(baseLevel)
        val buildings = BUILDINGS.filter { isUnlocked(it, baseLevel, stage) }
            .map { BuildingInput(it.id, deployLimit(it, baseLevel), maxBuildingLevel(it, baseLevel)) }
        return toPieces(Input(baseLevel, stage, buildings))
    }

    @Test
    fun zoneCapacities() {
        assertEquals(10, zoneCapacity(2))
        assertEquals(20, zoneCapacity(3))
    }

    // Cận không được thấp hơn đáp án đã biết: 54 ở ca nhỏ (đã duyệt hết), 1672 ở cấp 6 (cận chia kho theo
    // vùng), 6690 ở cấp 10 (mức trần).
    @Test
    fun boundsOfKnownCases() {
        val small = toPieces(Input(6, defaultStage(6), listOf(BuildingInput("wood", 3, 1), BuildingInput("amp", 1, 1))))
        assertEquals(54.0, zoneCapacityBound(small)!!, 1e-9)
        assertEquals(1672.0, zoneCapacityBound(defaultPieces(6))!!, 1e-9)
        assertEquals(4212.0, zoneCapacityBound(defaultPieces(8))!!, 1e-9)
        assertEquals(6690.0, zoneCapacityBound(defaultPieces(10))!!, 1e-9)
    }

    @Test
    fun packReachesBound() {
        for ((level, expected) in listOf(6 to 1672.0, 8 to 4212.0, 10 to 6690.0)) {
            val pieces = defaultPieces(level)
            val started = System.currentTimeMillis()
            val layout = assertNotNull(packZones(pieces, boardFor(level)), "cấp $level")
            val evaluation = evaluateLayout(layout)
            println("L$level pack ${evaluation.energy} inactive ${evaluation.inactive} ms ${System.currentTimeMillis() - started}")
            assertEquals(pieces.size, layout.pieces.size)
            val cells = layout.pieces.map { it.x to it.y } + layout.centers.map { it.x to it.y }
            assertEquals(cells.size, cells.toSet().size)
            assertTrue(layout.fits(boardFor(level)))
            assertEquals(0, evaluation.inactive)
            assertEquals(expected, evaluation.energy, 1e-9)
        }
    }

    // Amp khác hệ số: 3 Energy Amp cấp 2 (1,25) và 2 Efficient Energy Amp cấp 5 (1,5) với refiner tối đa ở
    // căn cứ cấp 10. Hai vùng Efficient Energy Amp phải nhận đủ 40 refiner giá trị cao nhất thì mới chạm cận
    // 6510; quay lui theo từng ô không tìm ra, còn xếp theo cách chia kho thì ra.
    @Test
    fun packReachesBoundWithMixedAmps() {
        val refiners = listOf("wood" to 12, "stone" to 12, "iron" to 12, "woodStone" to 8, "stoneIron" to 8, "efficient" to 8)
            .map { (id, count) -> BuildingInput(id, count, 5) }
        val pieces = toPieces(Input(10, defaultStage(10), refiners + BuildingInput("amp", 3, 2) + BuildingInput("effAmp", 2, 5)))
        assertEquals(6510.0, zoneCapacityBound(pieces)!!, 1e-9)
        val started = System.currentTimeMillis()
        val layout = assertNotNull(packZones(pieces, boardFor(10)))
        val evaluation = evaluateLayout(layout)
        println("mixed pack ${evaluation.energy} inactive ${evaluation.inactive} ms ${System.currentTimeMillis() - started}")
        assertEquals(pieces.size, layout.pieces.size)
        val cells = layout.pieces.map { it.x to it.y } + layout.centers.map { it.x to it.y }
        assertEquals(cells.size, cells.toSet().size)
        assertTrue(layout.fits(boardFor(10)))
        assertEquals(0, evaluation.inactive)
        assertEquals(6510.0, evaluation.energy, 1e-9)
    }

    // Cùng loại mà khác cấp: 6 Wood Refiner cấp 5 (30), 8 Wood Refiner cấp 2 (18), 4 Stone Refiner cấp 3 (30),
    // một Energy Amp cấp 5 (1,5) và một Energy Amp cấp 1 (1,2). Vùng amp cấp 5 nhận 10 refiner giá trị 30, vùng
    // amp cấp 1 nhận 8 refiner giá trị 18: 300 x 1,5 + 144 x 1,2 = 622,8. Hai amp khác cấp nên lượt chạy bỏ cận
    // chia kho theo vùng và chứng minh bằng cận theo sức chứa vùng.
    @Test
    fun mixedLevelsReachBound() {
        val buildings = listOf(
            BuildingInput("wood", 8, 2), BuildingInput("wood", 6, 5), BuildingInput("stone", 4, 3),
            BuildingInput("amp", 1, 1), BuildingInput("amp", 1, 5),
        )
        val input = Input(10, defaultStage(10), buildings)
        val pieces = toPieces(input)
        assertEquals(622.8, zoneCapacityBound(pieces)!!, 1e-9)
        val layout = assertNotNull(packZones(pieces, boardFor(10)))
        val evaluation = evaluateLayout(layout)
        assertEquals(pieces.size, layout.pieces.size)
        assertEquals(0, evaluation.inactive)
        assertEquals(622.8, evaluation.energy, 1e-9)

        val messages = ArrayList<SolverMessage>()
        runSolver(input, null, SolverControl()) { messages.add(it) }
        val done = messages.filterIsInstance<SolverMessage.Done>().single()
        assertTrue(done.proven)
        assertEquals("zone-capacity", done.provenBy)
        assertEquals(622.8, messages.filterIsInstance<SolverMessage.Best>().last().energy, 1e-9)
    }

    // Hai Energy Amp khác hệ số (cấp 1 và cấp 3) ở căn cứ cấp 6, Wood Refiner trộn cấp 2 và cấp 3. Chỉ xét sức
    // chứa thì vùng x1,3 nhận 4 Stone-Iron, 4 Wood-Stone và 2 Iron, ra 1610,8. Nhưng vùng bán kính 2 chứa 10
    // refiner thì 4 ô sát amp mỗi ô kề đúng một center, nên chỉ chứa tối đa 6 refiner cần hai loại center. Cận
    // tính theo số center kề ra 1608,4 và packZones chạm đúng mức đó.
    @Test
    fun boundCountsAdjacentCenters() {
        val buildings = listOf(
            BuildingInput("wood", 8, 2), BuildingInput("wood", 4, 3), BuildingInput("stone", 8, 3),
            BuildingInput("iron", 8, 3), BuildingInput("woodStone", 4, 3), BuildingInput("stoneIron", 4, 3),
            BuildingInput("amp", 1, 1), BuildingInput("amp", 1, 3),
        )
        val input = Input(6, defaultStage(6), buildings)
        val pieces = toPieces(input)
        assertEquals(1608.4, zoneCapacityBound(pieces)!!, 1e-9)
        val layout = assertNotNull(packZones(pieces, boardFor(6)))
        val evaluation = evaluateLayout(layout)
        assertEquals(0, evaluation.inactive)
        assertEquals(1608.4, evaluation.energy, 1e-9)

        val messages = ArrayList<SolverMessage>()
        runSolver(input, null, SolverControl()) { messages.add(it) }
        val done = messages.filterIsInstance<SolverMessage.Done>().single()
        assertTrue(done.proven)
        assertEquals("zone-capacity", done.provenBy)
    }

    // coveredAtBound: cấp 8 bỏ đúng 4 Wood Refiner và mọi vùng đầy, cấp 10 giữ mọi refiner; năng lượng bằng cận
    // zone-capacity. Amp khác hệ số dưới mức trần (6510) thì mọi refiner phải được phủ và giữ mọi amp; chạm mức trần thì
    // chỉ giữ amp hệ số lớn nhất.
    @Test
    fun coveredAtBoundOfKnownCases() {
        fun counts(list: List<Piece>) = list.groupingBy { "${it.id}x${it.level}" }.eachCount()
        for (level in listOf(6, 7, 8, 10)) {
            val pieces = defaultPieces(level)
            val cover = assertNotNull(coveredAtBound(pieces), "cấp $level")
            assertEquals(zoneCapacityBound(pieces)!!, cover.energy, 1e-9, "cấp $level")
            assertEquals(pieces.filter { it.kind == Kind.AMP }.size, cover.amps.size)
            println("L$level covered ${counts(cover.refiners)} full ${cover.fullZones}")
        }
        val level8 = defaultPieces(8)
        val cover8 = coveredAtBound(level8)!!
        val expected8 = counts(level8.filter { it.kind == Kind.REFINER }).toMutableMap()
        val wood = expected8.keys.single { it.startsWith("wood") && !it.startsWith("woodStone") }
        expected8[wood] = expected8.getValue(wood) - 4
        assertEquals(expected8, counts(cover8.refiners))
        assertTrue(cover8.fullZones)
        val level10 = defaultPieces(10)
        val cover10 = coveredAtBound(level10)!!
        assertEquals(level10.count { it.kind == Kind.REFINER }, cover10.refiners.size)
        assertEquals(6690.0, cover10.energy, 1e-9)

        val mixed = listOf("wood" to 12, "stone" to 12, "iron" to 12, "woodStone" to 8, "stoneIron" to 8, "efficient" to 8)
            .map { (id, count) -> BuildingInput(id, count, 5) } + BuildingInput("amp", 3, 2) + BuildingInput("effAmp", 2, 5)
        val mixedPieces = toPieces(Input(10, defaultStage(10), mixed))
        val coverMixed = assertNotNull(coveredAtBound(mixedPieces))
        assertEquals(6510.0, coverMixed.energy, 1e-9)
        assertEquals(60, coverMixed.refiners.size)
        assertEquals(5, coverMixed.amps.size)
        assertTrue(!coverMixed.fullZones)
        // 40 refiner giá trị cao nhất phải nằm trong hai vùng Efficient Energy Amp: 39 thì chỉ được 2038,75 < 2050.
        assertEquals(listOf("effAmp", "effAmp"), coverMixed.fullAmps.map { it.id })
        assertEquals(24, coverMixed.fullTwo)
        assertEquals(8, coverMixed.fullThree)
        assertEquals(4, cover8.fullAmps.size)
        assertEquals(0, cover10.fullAmps.size)
        val ceiling = toPieces(Input(6, defaultStage(6), listOf(BuildingInput("wood", 3, 1), BuildingInput("amp", 1, 1), BuildingInput("amp", 1, 5))))
        val coverCeiling = assertNotNull(coveredAtBound(ceiling))
        assertEquals(ceilingOf(ceiling), coverCeiling.energy, 1e-9)
        assertEquals(3, coverCeiling.refiners.size)
        assertEquals(listOf(5), coverCeiling.amps.map { it.level })
    }

    // Cấu hình 6510: chỉ vùng Efficient Energy Amp phải đầy. Cách đặt amp của bố cục 32 center server tìm ra phải qua
    // bộ lọc ở 32; hai vùng Efficient Energy Amp chồng lên nhau thì không thể cùng đầy.
    @Test
    fun fullZoneFilterWithSomeZonesFull() {
        val radii = intArrayOf(3, 2)
        val full = booleanArrayOf(true, false)
        fun filter(limit: Int) = FullZoneFilter(radii, mapOf(3 to zoneCapacity(3)), 24, 8, 4 * limit - 92, full)
        val known = arrayOf(AmpSpot(1, 23, 14), AmpSpot(0, 26, 11), AmpSpot(0, 22, 7), AmpSpot(1, 25, 3), AmpSpot(1, 28, 6))
        assertTrue(filter(32).passes(known))
        val overlapping = arrayOf(AmpSpot(0, 0, 0), AmpSpot(0, 2, 0), AmpSpot(1, 10, 0), AmpSpot(1, 15, 0), AmpSpot(1, 20, 0))
        assertTrue(!filter(40).passes(overlapping))
        println("6510 cận lãng phí ở cách đặt 32 center: ${filter(32).also { it.passes(known) }.bestBound / 6.0}")
    }

    // 7 Wood Refiner cấp 5 và 4 Stone Refiner cấp 3 cùng giá trị 30, một vùng chứa được 10: chỉ biết 10 trong 11
    // refiner đó được phủ, nên chắc chắn chỉ có 6 Wood và 3 Stone.
    @Test
    fun coveredAtBoundWithTiedValues() {
        val pieces = toPieces(Input(10, defaultStage(10), listOf(
            BuildingInput("wood", 2, 1), BuildingInput("wood", 7, 5), BuildingInput("stone", 4, 3), BuildingInput("amp", 1, 1),
        )))
        val cover = assertNotNull(coveredAtBound(pieces))
        assertEquals(mapOf("wood" to 6, "stone" to 3), cover.refiners.groupingBy { it.id }.eachCount())
        assertTrue(!cover.fullZones)
    }

    // Cả lượt chạy cấp 8 không có kết quả đã lưu: phải kết thúc ngay ở bước dựng bố cục, chứng minh 4212.
    @Test
    fun level8RunIsProvenByZoneCapacity() {
        val stage = defaultStage(8)
        val buildings = BUILDINGS.filter { isUnlocked(it, 8, stage) }
            .map { BuildingInput(it.id, deployLimit(it, 8), maxBuildingLevel(it, 8)) }
        val messages = ArrayList<SolverMessage>()
        runSolver(Input(8, stage, buildings), null, SolverControl()) { messages.add(it) }
        val done = messages.filterIsInstance<SolverMessage.Done>().single()
        val best = messages.filterIsInstance<SolverMessage.Best>().last()
        assertTrue(done.proven)
        assertEquals("zone-capacity", done.provenBy)
        assertEquals(4212.0, done.upperBound, 1e-9)
        assertEquals(4212.0, best.energy, 1e-9)
        assertEquals("zone-pack", best.source)
    }
}
