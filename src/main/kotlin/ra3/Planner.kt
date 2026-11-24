// Quản lý lượt chạy: nhận lệnh chạy, tạm dừng, tiếp tục, dừng; đẩy tiến độ cho các client SSE; lưu bố
// cục tốt nhất của mỗi cấu hình vào .local/results/<khoá>.json, khoá theo resultKey (bộ công trình cùng bản đồ).
package ra3

import kotlinx.coroutines.channels.Channel
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlin.math.abs

private const val DATA_SOURCE =
    "Arknights CN gamedata (Kengxxiao/ArknightsGameData), topic sandbox_2; English names from ArknightsAssets/ArknightsGamedata"
private const val SOLVER_STACK_BYTES = 256L shl 20

private val ISO_MILLIS = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC)
private fun isoNow(): String = ISO_MILLIS.format(Instant.now())

private fun round6(x: Double): Double = Math.round(x * 1e6) / 1e6

class BestLayout(val energy: Double, val layout: Layout, val source: String, val evaluation: Evaluation) {
    fun toJson() = buildJsonObject {
        put("energy", num(energy)); put("layout", layout.toJson()); put("source", source); put("evaluation", evaluation.toJson())
    }
}

class Run(
    val key: String,
    val input: Input,
    val control: SolverControl,
    val ceiling: Double,
    val baseEnergy: Double,
    var proven: Boolean,
    var provenBy: String?,
    var upperBound: Double,
    var upperBoundSource: String,
) {
    var thread: Thread? = null
    var detached = false   // đã bị dừng: bỏ qua mọi message solver còn gửi về
    var status = "running"
    var phase = "seed"
    var progress: JsonObject? = null
    var best: BestLayout? = null
    var boundTimedOut: Boolean? = null
    var error: String? = null
    val startedAt = isoNow()

    fun toJson() = buildJsonObject {
        put("key", key)
        put("input", input.toJson())
        put("status", status)
        put("phase", phase)
        put("progress", progress ?: JsonNull)
        put("best", best?.toJson() ?: JsonNull)
        put("ceiling", num(ceiling))
        put("baseEnergy", num(baseEnergy))
        put("proven", proven)
        put("provenBy", provenBy?.let(::JsonPrimitive) ?: JsonNull)
        put("upperBound", num(upperBound))
        put("upperBoundSource", upperBoundSource)
        put("startedAt", startedAt)
        boundTimedOut?.let { put("boundTimedOut", it) }
        error?.let { put("error", it) }
    }
}

// seedsDir: thư mục chứa bố cục mồi <khoá>.json (dạng {"layout": ...}), ví dụ bố cục do src/experiments tìm ra.
// layoutsDir: bố cục mẫu có track trong git (layouts/, sinh bằng lệnh layouts của src/experiments), dùng làm bố cục mồi
// khi seedsDir không có bố cục của khoá đó, để máy chưa có kết quả đã lưu cũng ra ngay bố cục tốt nhất đã biết.
class Planner(private val resultsDir: File, private val seedsDir: File? = null, private val layoutsDir: File? = null) {
    private val lock = Any()          // giữ trạng thái run và danh sách client
    private val controlLock = Any()   // xếp hàng các lệnh chạy, tạm dừng, tiếp tục, dừng
    private val saveLock = Any()      // xếp hàng các lần ghi file
    private val clients = LinkedHashSet<Channel<String>>()
    private var run: Run? = null

    private fun event(name: String, data: JsonElement) = "event: $name\ndata: ${compactJson.encodeToString(JsonElement.serializer(), data)}\n\n"

    private fun broadcast(name: String, data: JsonElement) {
        val payload = event(name, data)
        synchronized(lock) { for (client in clients) client.trySend(payload) }
    }

    fun snapshot(): JsonElement = synchronized(lock) { run?.toJson() ?: JsonNull }

    // Client SSE mới nhận ngay trạng thái hiện tại, rồi mọi sự kiện sau đó.
    fun subscribe(): Channel<String> = synchronized(lock) {
        val channel = Channel<String>(Channel.UNLIMITED)
        channel.trySend(event("state", run?.toJson() ?: JsonNull))
        run?.best?.let { channel.trySend(event("best", it.toJson())) }
        run?.progress?.let { channel.trySend(event("progress", it)) }
        clients.add(channel)
        channel
    }

    fun unsubscribe(channel: Channel<String>) {
        synchronized(lock) { clients.remove(channel) }
        channel.close()
    }

    // Bố cục trong layoutsDir có khoá kết quả bằng key. Mỗi file ghi các cấp căn cứ (levels) và bộ công trình, nên khoá
    // tính lại từ cấp đầu tiên và bộ công trình đó.
    private fun sampleLayout(key: String): Layout? =
        layoutsDir?.listFiles { f -> f.isFile && f.name.endsWith(".json") }.orEmpty().sortedBy { it.name }.firstNotNullOfOrNull { file ->
            runCatching {
                val json = compactJson.parseToJsonElement(file.readText()).jsonObject
                val level = (json["levels"] as JsonArray).first().jsonPrimitive.int
                val input = parseInput(buildJsonObject { put("baseLevel", level); put("buildings", json["buildings"]!!) })
                if (resultKey(input) == key) parseLayout(json["layout"]!!) else null
            }.getOrNull()
        }

    fun readResult(key: String): JsonObject? = try {
        val file = File(resultsDir, "$key.json")
        if (file.isFile) compactJson.parseToJsonElement(file.readText()).jsonObject else null
    } catch (_: Exception) {
        null
    }

    // Ghi kết quả của lượt. Không ghi đè một kết quả đã lưu có năng lượng cao hơn; giữ cờ proven nếu file
    // cũ đã chứng minh cùng mức năng lượng.
    private fun saveResult(current: Run): Unit = synchronized(saveLock) {
        val best: BestLayout
        val runProven: Boolean
        val runProvenBy: String?
        val progress: JsonObject?
        val upperBound: Double
        val upperBoundSource: String
        synchronized(lock) {
            best = current.best ?: return
            runProven = current.proven
            runProvenBy = current.provenBy
            progress = current.progress
            upperBound = current.upperBound
            upperBoundSource = current.upperBoundSource
        }
        val previous = readResult(current.key)
        val previousEnergy = previous?.double("energy")
        if (previousEnergy != null && previousEnergy > best.energy + 1e-9) return
        // Cùng năng lượng mà bố cục đã lưu cần ít center hơn thì giữ bố cục đã lưu, chỉ cập nhật các trường khác.
        val previousLayout = previous?.get("layout")?.let { runCatching { parseLayout(it) }.getOrNull() }
            ?.takeIf { it.fits(boardFor(current.input.baseLevel)) }
        val layout = if (previousEnergy != null && abs(previousEnergy - best.energy) < 1e-9 &&
            previousLayout != null && previousLayout.centers.size < best.layout.centers.size) previousLayout else best.layout
        val proven = runProven || (previous?.boolean("proven") == true && previousEnergy != null && abs(previousEnergy - best.energy) < 1e-9)
        val provenBy = if (proven) runProvenBy ?: previous?.string("provenBy") else null
        val centersLowerBound = centerLowerBound(current.input, best.energy)
        val centersProven = evaluateLayout(layout).inactive == 0 && layout.centers.size == centersLowerBound
        val result = buildJsonObject {
            put("key", current.key)
            put("buildings", buildJsonArray {
                for (b in current.input.buildings) add(buildJsonObject {
                    put("id", b.id); put("count", b.count); put("level", b.level); put("name", BUILDING_BY_ID.getValue(b.id).name)
                })
            })
            put("baseLevel", current.input.baseLevel)
            put("energy", num(round6(best.energy)))
            put("baseEnergy", num(round6(current.baseEnergy)))
            put("ceiling", num(round6(current.ceiling)))
            put("upperBound", num(round6(upperBound)))
            put("upperBoundSource", upperBoundSource)
            put("gap", num(round6(upperBound - best.energy)))
            put("proven", proven)
            put("provenBy", provenBy?.let(::JsonPrimitive) ?: JsonNull)
            put("centers", layout.centers.size)
            put("centersLowerBound", centersLowerBound)
            put("centersProven", centersProven)
            put("layout", layout.toJson())
            put("layoutText", JsonArray(layoutToText(layout).map(::JsonPrimitive)))
            put("search", buildJsonObject {
                put("nodes", progress?.get("nodes") ?: JsonPrimitive(0))
                put("doneLog10", progress?.get("doneLog") ?: JsonNull)
                put("totalLog10", progress?.get("totalLog") ?: JsonNull)
            })
            put("assumptions", JsonArray(ASSUMPTIONS.map(::JsonPrimitive)))
            put("dataSource", DATA_SOURCE)
            put("updatedAt", isoNow())
        }
        resultsDir.mkdirs()
        val file = File(resultsDir, "${current.key}.json")
        val temp = File(resultsDir, "${current.key}.json.tmp")
        temp.writeText(prettyJson.encodeToString(JsonObject.serializer(), result))
        Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        broadcast("saved", buildJsonObject { put("key", current.key) })
    }

    private fun onMessage(current: Run, message: SolverMessage) {
        synchronized(lock) {
            if (run !== current || current.detached) return
            when (message) {
                is SolverMessage.Progress -> {
                    current.phase = message.phase
                    current.progress = message.data
                }
                is SolverMessage.Best ->
                    current.best = BestLayout(message.energy, message.layout, message.source, evaluateLayout(message.layout))
                is SolverMessage.Bound -> {
                    current.upperBound = message.upperBound
                    current.upperBoundSource = message.source
                    current.boundTimedOut = message.timedOut
                }
                is SolverMessage.Done -> {
                    current.status = "done"
                    current.proven = message.proven
                    current.provenBy = message.provenBy
                    current.upperBound = message.upperBound
                    current.thread = null
                }
                is SolverMessage.Error -> {
                    current.status = "error"
                    current.error = message.message
                }
            }
        }
        when (message) {
            is SolverMessage.Progress -> broadcast("progress", message.data)
            is SolverMessage.Best -> {
                broadcast("best", synchronized(lock) { current.best!!.toJson() })
                saveResult(current)
            }
            is SolverMessage.Done -> {
                saveResult(current)
                broadcast("state", snapshot())
            }
            is SolverMessage.Bound, is SolverMessage.Error -> broadcast("state", snapshot())
        }
    }

    private fun stopRunLocked(status: String) {
        val current: Run
        val thread: Thread
        synchronized(lock) {
            current = run ?: return
            thread = current.thread ?: return
            current.detached = true
        }
        current.control.cancel()
        thread.join()
        synchronized(lock) {
            current.thread = null
            if (current.status == "running" || current.status == "paused") current.status = status
        }
        saveResult(current)
        broadcast("state", snapshot())
    }

    fun stopRun(status: String = "stopped") = synchronized(controlLock) { stopRunLocked(status) }

    // Cấu hình không hợp lệ thì ném InvalidInputException, lượt đang chạy vẫn chạy tiếp.
    fun startRun(raw: JsonObject) = synchronized(controlLock) {
        val input = parseInput(raw)
        val errors = validateInput(input)
        if (errors.isNotEmpty()) throw InvalidInputException(errors.joinToString("; "))
        stopRunLocked("stopped")
        val key = resultKey(input)
        val pieces = toPieces(input)
        val saved = readResult(key)
        val savedLayout = saved?.get("layout")?.let { runCatching { parseLayout(it) }.getOrNull() }
        val savedProven = saved?.boolean("proven") == true
        val seedLayout = seedsDir?.let { File(it, "$key.json") }?.takeIf { it.isFile }?.let { file ->
            runCatching { compactJson.parseToJsonElement(file.readText()).jsonObject["layout"]?.let(::parseLayout) }.getOrNull()
        } ?: sampleLayout(key)
        val ceiling = ceilingOf(pieces)
        val control = SolverControl()
        val current = Run(
            key, input, control, ceiling, baseEnergyOf(pieces),
            proven = savedProven,
            provenBy = saved?.string("provenBy"),
            upperBound = if (savedProven) saved.double("upperBound") ?: ceiling else ceiling,
            upperBoundSource = if (savedProven) saved.string("upperBoundSource") ?: "ceiling" else "ceiling",
        )
        val thread = Thread(null, {
            try {
                runSolver(input, savedLayout, control, seedLayout, centerSweep = true) { onMessage(current, it) }
            } catch (_: SolverControl.Cancelled) {
                // Lượt bị dừng từ server.
            }
        }, "solver", SOLVER_STACK_BYTES)
        thread.isDaemon = true
        synchronized(lock) {
            current.thread = thread
            run = current
        }
        thread.start()
        broadcast("state", snapshot())
    }

    fun pause(): Unit = synchronized(controlLock) {
        val current = synchronized(lock) {
            val r = run
            if (r?.thread == null || r.status != "running") return
            r.control.pause()
            r.status = "paused"
            r
        }
        saveResult(current)
        broadcast("state", snapshot())
    }

    fun resume(): Unit = synchronized(controlLock) {
        synchronized(lock) {
            val r = run
            if (r?.thread == null || r.status != "paused") return
            r.status = "running"
            r.control.resume()
        }
        broadcast("state", snapshot())
    }

    fun listResults(): JsonArray {
        val files = resultsDir.listFiles { f -> f.isFile && f.name.endsWith(".json") }.orEmpty()
        val results = files.mapNotNull { readResult(it.name.removeSuffix(".json")) }
            .sortedWith(compareBy<JsonObject> { it.double("baseLevel") ?: 0.0 }.thenBy { it.string("key") ?: "" })
        return JsonArray(results.map { r ->
            buildJsonObject {
                for (field in listOf("key", "baseLevel", "energy", "upperBound", "proven", "provenBy",
                    "centers", "centersLowerBound", "centersProven", "updatedAt")) {
                    put(field, r[field] ?: JsonNull)
                }
            }
        })
    }
}
