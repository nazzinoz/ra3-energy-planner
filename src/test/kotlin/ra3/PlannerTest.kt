package ra3

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.test.fail

// Planner chạy với thư mục kết quả tạm, không đụng tới .local/results/.
class PlannerTest {
    private val dir: File = Files.createTempDirectory("ra3-planner").toFile()
    private val resultsDir = File(dir, "results")
    private val planner = Planner(resultsDir, File(dir, "seeds"))

    @AfterTest
    fun cleanUp() {
        planner.stopRun()
        dir.deleteRecursively()
    }

    private fun state(): JsonObject? = planner.snapshot().let { if (it is JsonNull) null else it.jsonObject }

    private fun waitFor(what: String, timeoutMs: Long, condition: (JsonObject?) -> Boolean): JsonObject? {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val s = state()
            if (condition(s)) return s
            Thread.sleep(50)
        }
        fail("hết ${timeoutMs / 1000} giây vẫn chưa $what, trạng thái: ${state()?.get("status")}")
    }

    // Chờ sự kiện state báo lượt đã xong. Planner gửi sự kiện này sau lần ghi file cuối, còn trạng thái trong snapshot
    // đổi thành done trước lần ghi đó, nên phải chờ sự kiện thì file mới là bản cuối.
    private fun awaitDone(events: Channel<String>, timeoutMs: Long): JsonObject = runBlocking {
        withTimeout(timeoutMs) {
            for (payload in events) {
                if (!payload.startsWith("event: state\n")) continue
                val data = compactJson.parseToJsonElement(payload.substringAfter("data: ").trim())
                if (data is JsonObject && data.string("status") == "done") return@withTimeout data
            }
            fail("kênh sự kiện đóng trước khi xong lượt")
        }
    }

    private fun readSaved(key: String) = compactJson.parseToJsonElement(File(resultsDir, "$key.json").readText()).jsonObject

    // Ca nhỏ: mức trần 54, packZones chạm mức trần nên lượt kết thúc ngay.
    private val small = rawInput(6, "wood" to 3, "amp" to 1)
    private val smallKey = resultKey(parseInput(small))

    // Lượt chạy xong thì ghi kết quả vào thư mục kết quả bằng file tạm rồi đổi tên, listResults và readResult đọc lại được.
    @Test
    fun finishedRunIsSaved() {
        val events = planner.subscribe()
        planner.startRun(small)
        val done = awaitDone(events, 60_000)
        assertEquals(true, done.boolean("proven"))
        assertEquals("ceiling", done.string("provenBy"))
        val saved = readSaved(smallKey)
        assertEquals(54.0, saved.double("energy")!!, 1e-9)
        assertEquals(true, saved.boolean("proven"))
        assertEquals(listOf("$smallKey.json"), resultsDir.list()!!.toList())
        assertEquals(listOf(smallKey), planner.listResults().map { it.jsonObject.string("key") })
        assertEquals(54.0, planner.readResult(smallKey)!!.double("energy")!!, 1e-9)
    }

    // Kết quả đã lưu có năng lượng cao hơn thì không bị ghi đè.
    @Test
    fun higherSavedEnergyIsKept() {
        resultsDir.mkdirs()
        File(resultsDir, "$smallKey.json").writeText("""{"key":"$smallKey","energy":999}""")
        val events = planner.subscribe()
        planner.startRun(small)
        awaitDone(events, 60_000)
        assertEquals(999.0, readSaved(smallKey).double("energy")!!, 1e-9)
    }

    // Không có kết quả đã lưu hay bố cục mồi thì lấy bố cục mẫu trong layouts/ của repo: cấp 10 mặc định ra ngay 24
    // center ở 6690, điều mà bước thử cách đặt amp tự chạy không làm được.
    @Test
    fun sampleLayoutIsUsedAsSeed() {
        val withLayouts = Planner(resultsDir, File(dir, "seeds"), File("layouts"))
        val raw = defaultRaw(10)
        val key = resultKey(parseInput(raw))
        val events = withLayouts.subscribe()
        try {
            withLayouts.startRun(raw)
            val done = awaitDone(events, 300_000)
            assertEquals(true, done.boolean("proven"))
        } finally {
            withLayouts.stopRun()
        }
        val saved = readSaved(key)
        assertEquals(6690.0, saved.double("energy")!!, 1e-9)
        assertEquals(24.0, saved.double("centers")!!, 1e-9)
        assertEquals(true, saved.boolean("centersProven"))
    }

    private fun defaultRaw(baseLevel: Int): JsonObject {
        val stage = defaultStage(baseLevel)
        val buildings = BUILDINGS.filter { isUnlocked(it, baseLevel, stage) }.map { it.id to deployLimit(it, baseLevel) }
        return rawInput(baseLevel, *buildings.toTypedArray(), levels = BUILDINGS.associate { it.id to maxBuildingLevel(it, baseLevel) })
    }

    // Vòng đời một lượt dài (cấp 10 mặc định): cấu hình lỗi không làm dừng lượt đang chạy, tạm dừng thì ghi bố cục tốt
    // nhất, tiếp tục, rồi dừng ngay cả khi đang tạm dừng.
    @Test
    fun pauseResumeStop() {
        val stage = defaultStage(10)
        val buildings = BUILDINGS.filter { isUnlocked(it, 10, stage) }.map { it.id to deployLimit(it, 10) }
        val raw = rawInput(10, *buildings.toTypedArray(), levels = BUILDINGS.associate { it.id to maxBuildingLevel(it, 10) })
        val key = resultKey(parseInput(raw))
        planner.startRun(raw)
        waitFor("có bố cục tốt nhất", 120_000) { s -> s?.get("best").let { it != null && it !is JsonNull } }

        assertFailsWith<InvalidInputException> { planner.startRun(rawInput(10, "wood" to 1, stage = 0)) }
        assertEquals(key, state()!!.string("key"))
        assertEquals("running", state()!!.string("status"))

        planner.pause()
        assertEquals("paused", state()!!.string("status"))
        val best = state()!!["best"]!!.jsonObject.double("energy")!!
        assertEquals(best, readSaved(key).double("energy")!!, 1e-9)

        planner.resume()
        assertEquals("running", state()!!.string("status"))

        planner.pause()
        val stopper = Thread { planner.stopRun() }.apply { start(); join(30_000) }
        assertTrue(!stopper.isAlive, "dừng lượt đang tạm dừng mà 30 giây chưa xong")
        assertEquals("stopped", state()!!.string("status"))
        // Lệnh tạm dừng, tiếp tục khi không còn lượt chạy thì không làm gì.
        planner.pause()
        planner.resume()
        assertEquals("stopped", state()!!.string("status"))
    }
}

fun rawInput(baseLevel: Int, vararg counts: Pair<String, Int>, stage: Int? = null, levels: Map<String, Int> = emptyMap()) =
    buildJsonObject {
        put("baseLevel", baseLevel)
        stage?.let { put("stage", it) }
        putJsonArray("buildings") {
            for ((id, count) in counts) add(buildJsonObject { put("id", id); put("count", count); put("level", levels[id] ?: 1) })
        }
    }
