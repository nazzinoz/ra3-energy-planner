// Một lượt tìm kiếm cho một cấu hình, chạy trên thread riêng, theo ba giai đoạn:
// 1. seed: tính cận theo sức chứa vùng, lấy mốc ban đầu từ kết quả đã lưu, từ bố cục dựng theo vùng amp
//    (ZonePack.kt) và từ simulated annealing; mỗi bố cục này được dời refiner để bớt center (CenterReduce.kt);
// 2. bound: tính cận chia kho theo vùng (chỉ khi mọi amp giống nhau), có giới hạn thời gian;
// 3. search: duyệt theo phương pháp sinh.
// Dừng sớm và đánh dấu đã chứng minh khi bố cục tốt nhất chạm cận trên.
// Kết quả gửi về server qua callback post, dưới dạng SolverMessage.
package ra3

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

private const val EPS = 1e-9
private const val BOUND_TIME_LIMIT_MS = 120_000L
private const val CENTER_SWEEP_TIME_LIMIT_MS = 20 * 60_000L

sealed interface SolverMessage {
    class Progress(val phase: String, val data: JsonObject) : SolverMessage
    class Best(val energy: Double, val layout: Layout, val source: String) : SolverMessage
    class Bound(val upperBound: Double, val source: String, val timedOut: Boolean) : SolverMessage
    class Done(val proven: Boolean, val provenBy: String, val upperBound: Double) : SolverMessage
    class Error(val message: String) : SolverMessage
}

// Server dùng để tạm dừng hoặc huỷ lượt chạy. Solver gọi checkpoint() định kỳ: đang tạm dừng thì đứng
// chờ ở đó, đã huỷ thì checkpoint ném Cancelled.
class SolverControl {
    class Cancelled : RuntimeException(null, null, false, false)

    private val lock = ReentrantLock()
    private val changed = lock.newCondition()
    @Volatile private var paused = false
    @Volatile var cancelled = false
        private set

    fun pause() { paused = true }
    fun resume() = lock.withLock { paused = false; changed.signalAll() }
    fun cancel() = lock.withLock { cancelled = true; changed.signalAll() }

    // Trả về số mili giây đã đứng chờ, để giai đoạn có giới hạn thời gian không tính thời gian tạm dừng.
    fun checkpoint(): Long {
        if (cancelled) throw Cancelled()
        if (!paused) return 0
        val started = System.currentTimeMillis()
        lock.withLock { while (paused && !cancelled) changed.await(1, TimeUnit.SECONDS) }
        if (cancelled) throw Cancelled()
        return System.currentTimeMillis() - started
    }
}

private class ReachedBound : RuntimeException(null, null, false, false)

private fun progressJson(phase: String, build: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit) =
    SolverMessage.Progress(phase, buildJsonObject { put("type", "progress"); put("phase", phase); build() })

// Mọi bố cục nằm trên bản đồ của cấp căn cứ (boardFor). seedLayout: bố cục mồi đọc từ ngoài (Planner), ở toạ độ bất
// kỳ, được đặt lên bản đồ bằng fitToBoard rồi đưa vào trước kết quả đã lưu. Nhờ vậy khi hai bố cục cùng năng lượng,
// bố cục mồi được nhận, và Planner giữ bố cục nào cần ít center hơn khi ghi file. Bố cục không nằm gọn trên bản đồ
// thì bị bỏ.
// centerSweep: khi năng lượng đã chứng minh tối ưu mà số center còn trên cận dưới, chạy thêm sweepCenters
// (CenterSweep.kt) trước khi kết thúc; mỗi bố cục ít center hơn được gửi bằng Best cùng năng lượng.
fun runSolver(
    input: Input,
    savedLayout: Layout?,
    control: SolverControl,
    seedLayout: Layout? = null,
    centerSweep: Boolean = false,
    post: (SolverMessage) -> Unit,
) {
    val pieces = toPieces(input)
    val board = boardFor(input.baseLevel)
    val ceiling = ceilingOf(pieces)
    val baseEnergy = baseEnergyOf(pieces)
    val amps = pieces.filter { it.kind == Kind.AMP }
    var bestEnergy = -1.0
    var bestLayout: Layout? = null
    var upperBound = ceiling
    var upperBoundSource = "ceiling"

    // Bố cục từ bộ duyệt có thể tới dồn dập nên chỉ chọn lại center; bố cục từ các nguồn khác được dời cả
    // refiner để bớt center (CenterReduce.kt), việc này có thể làm năng lượng tăng thêm.
    fun offerBest(layout: Layout, source: String): Boolean {
        if (!layout.fits(board)) return false
        val evaluation = evaluateLayout(layout)
        if (evaluation.inactive > 0 || evaluation.energy <= bestEnergy + EPS) return false
        val reduced = if (source == "search") {
            minimizeCenters(layout, board)
        } else {
            post(progressJson("reduce") { put("best", num(evaluation.energy)); put("ceiling", num(ceiling)); put("baseEnergy", num(baseEnergy)) })
            reduceCenters(layout, board, checkpoint = { control.checkpoint() })
        }
        bestEnergy = evaluateLayout(reduced).energy
        bestLayout = reduced
        post(SolverMessage.Best(bestEnergy, reduced, source))
        return true
    }

    fun sweepCentersPhase() {
        val layout = bestLayout ?: return
        val lowerBound = centerLowerBound(input, bestEnergy)
        if (layout.centers.size <= lowerBound) return
        sweepCenters(
            pieces, board, layout, lowerBound, CENTER_SWEEP_TIME_LIMIT_MS,
            checkpoint = { control.checkpoint() },
            onProgress = { p ->
                post(progressJson("centers") {
                    put("limit", p.limit); put("candidates", p.candidates); put("tried", p.tried); put("centers", p.centers)
                    put("lowerBound", p.lowerBound)
                    put("best", num(bestEnergy)); put("ceiling", num(ceiling)); put("baseEnergy", num(baseEnergy))
                })
            },
            onBetter = { better ->
                bestLayout = better
                post(SolverMessage.Best(evaluateLayout(better).energy, better, "center-sweep"))
            },
        )
    }

    fun finishIfReached(): Boolean {
        if (bestEnergy < upperBound - EPS) return false
        if (centerSweep) sweepCentersPhase()
        post(SolverMessage.Done(proven = true, provenBy = upperBoundSource, upperBound = upperBound))
        return true
    }

    try {
        // Giai đoạn 1: mốc ban đầu.
        seedLayout?.let { fitToBoard(it, board) }?.let { offerBest(it, "seed") }
        if (savedLayout != null) offerBest(savedLayout, "saved")
        val capacityBound = zoneCapacityBound(pieces)
        if (capacityBound != null && capacityBound < upperBound - EPS) {
            upperBound = capacityBound
            upperBoundSource = "zone-capacity"
            post(SolverMessage.Bound(upperBound, upperBoundSource, timedOut = false))
        }
        if (finishIfReached()) return
        post(progressJson("pack") { put("best", num(bestEnergy)); put("ceiling", num(ceiling)); put("baseEnergy", num(baseEnergy)) })
        packZones(pieces, board, checkpoint = { control.checkpoint() })?.let { offerBest(it, "zone-pack") }
        if (finishIfReached()) return
        fun seedProgress(run: Int, runs: Int) = progressJson("seed") {
            put("run", run); put("runs", runs); put("best", num(bestEnergy)); put("ceiling", num(ceiling)); put("baseEnergy", num(baseEnergy))
        }
        post(seedProgress(0, 8))
        val seeded = annealLayout(
            pieces,
            board,
            restarts = 8,
            iterations = 1_000_000,
            onRun = { run, runs -> post(seedProgress(run, runs)); control.checkpoint() },
            checkpoint = { control.checkpoint() },
        )
        offerBest(seeded, "anneal")
        if (finishIfReached()) return

        // Giai đoạn 2: cận chia kho theo vùng.
        if (amps.isNotEmpty() && amps.all { it.id == amps[0].id && it.level == amps[0].level }) {
            post(progressJson("bound") { put("best", num(bestEnergy)); put("ceiling", num(ceiling)); put("baseEnergy", num(baseEnergy)) })
            var deadline = System.currentTimeMillis() + BOUND_TIME_LIMIT_MS
            try {
                val covered = Math.round((bestEnergy - baseEnergy) / (amps[0].value - 1)).toDouble()
                val result = zoneSplitBound(
                    pieces, covered,
                    isExpired = { System.currentTimeMillis() > deadline },
                    onTick = { deadline += control.checkpoint() },
                )
                if (result != null && result.upperBound < upperBound) {
                    upperBound = result.upperBound
                    upperBoundSource = "zone-split"
                }
                post(SolverMessage.Bound(upperBound, upperBoundSource, timedOut = false))
            } catch (_: BoundTimeout) {
                post(SolverMessage.Bound(upperBound, upperBoundSource, timedOut = true))
            }
            if (finishIfReached()) return
        }

        // Giai đoạn 3: duyệt theo phương pháp sinh.
        var lastPost = 0L
        var lastNodes = 0L
        fun searchProgress(progress: SearchProgress, rate: Double) = progressJson("search") {
            put("nodes", progress.nodes); put("doneLog", num(progress.doneLog)); put("totalLog", num(progress.totalLog))
            put("ceiling", num(progress.ceiling))
            if (progress.completed) put("completed", true)
            put("best", num(bestEnergy)); put("baseEnergy", num(baseEnergy)); put("upperBound", num(upperBound)); put("rate", num(rate))
        }
        val search = Search(
            pieces,
            board,
            bestEnergy = bestEnergy,
            upperBound = upperBound,
            onBest = { _, layout ->
                offerBest(layout, "search")
                if (bestEnergy >= upperBound - EPS) throw ReachedBound()
            },
            onTick = { progress ->
                val now = System.currentTimeMillis()
                if (now - lastPost >= 300) {
                    val rate = if (lastPost > 0) (progress.nodes - lastNodes) / ((now - lastPost) / 1000.0) else 0.0
                    post(searchProgress(progress, rate))
                    lastPost = now
                    lastNodes = progress.nodes
                }
                control.checkpoint()
            },
        )
        try {
            val result = search.run()
            post(searchProgress(result, 0.0))
            if (!finishIfReached()) post(SolverMessage.Done(proven = true, provenBy = "exhaustive", upperBound = upperBound))
        } catch (_: ReachedBound) {
            finishIfReached()
        }
    } catch (cancelled: SolverControl.Cancelled) {
        throw cancelled
    } catch (error: Throwable) {
        post(SolverMessage.Error(error.stackTraceToString()))
    }
}
