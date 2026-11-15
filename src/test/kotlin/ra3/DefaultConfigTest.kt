package ra3

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// Các ca kiểm tra với cấu hình mặc định, chạy thẳng solver mà không dùng kết quả đã lưu làm mốc.
class DefaultConfigTest {
    private fun defaultPieces(baseLevel: Int): List<Piece> {
        val stage = defaultStage(baseLevel)
        val buildings = BUILDINGS.filter { isUnlocked(it, baseLevel, stage) }
            .map { BuildingInput(it.id, deployLimit(it, baseLevel), maxBuildingLevel(it, baseLevel)) }
        return toPieces(Input(baseLevel, stage, buildings))
    }

    private fun anneal(pieces: List<Piece>, baseLevel: Int): Evaluation {
        val started = System.currentTimeMillis()
        val layout = annealLayout(pieces, boardFor(baseLevel), restarts = 8, iterations = 1_000_000)
        assertTrue(layout.fits(boardFor(baseLevel)))
        val evaluation = evaluateLayout(layout)
        println("anneal ${evaluation.energy} inactive ${evaluation.inactive} ms ${System.currentTimeMillis() - started}")
        return evaluation
    }

    @Test
    fun level6IsProvenByZoneSplitAt1672() {
        val pieces = defaultPieces(6)
        val evaluation = anneal(pieces, 6)
        val amp = pieces.first { it.kind == Kind.AMP }
        val started = System.currentTimeMillis()
        val bound = zoneSplitBound(pieces, Math.round((evaluation.energy - baseEnergyOf(pieces)) / (amp.value - 1)).toDouble())!!
        println("L6 zone-split ${bound.upperBound} ms ${System.currentTimeMillis() - started}")
        assertEquals(1672.0, bound.upperBound, 1e-9)
        assertEquals(1672.0, evaluation.energy, 1e-9)
    }

    @Test
    fun level10ReachesCeiling6690() {
        val pieces = defaultPieces(10)
        assertEquals(6690.0, ceilingOf(pieces), 1e-9)
        assertEquals(6690.0, anneal(pieces, 10).energy, 1e-9)
    }

    @Test
    fun level8SearchRate() {
        val pieces = defaultPieces(8)
        val started = System.currentTimeMillis()
        var nodes = 0L
        class Stop : RuntimeException()
        try {
            Search(pieces, boardFor(8), bestEnergy = 4192.8, onTick = {
                nodes = it.nodes
                if (System.currentTimeMillis() - started > 10_000) throw Stop()
            }).run()
        } catch (_: Stop) {
        }
        println("L8 search nodes/s ${nodes * 1000 / (System.currentTimeMillis() - started)}")
    }
}
