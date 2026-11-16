package ra3

import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import java.io.File
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.time.Duration
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

// Server thật trên một cổng trống, phục vụ public/ của project và ghi kết quả vào thư mục tạm.
class ServerTest {
    private val dir: File = Files.createTempDirectory("ra3-server").toFile()
    private val planner = Planner(File(dir, "results"), File(dir, "seeds"))
    private val server = embeddedServer(CIO, port = 0, host = "127.0.0.1") { plannerModule(planner, File("public"), 0) }.start(wait = false)
    private val base = "http://127.0.0.1:${runBlocking { server.engine.resolvedConnectors().first().port }}"
    private val client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()

    @AfterTest
    fun cleanUp() {
        planner.stopRun()
        server.stop(0, 1000)
        dir.deleteRecursively()
    }

    private fun get(path: String) = client.send(HttpRequest.newBuilder(URI("$base$path")).build(), HttpResponse.BodyHandlers.ofString())

    private fun post(path: String, body: String = "") = client.send(
        HttpRequest.newBuilder(URI("$base$path")).POST(HttpRequest.BodyPublishers.ofString(body)).build(),
        HttpResponse.BodyHandlers.ofString(),
    )

    private fun json(response: HttpResponse<String>): JsonElement = compactJson.parseToJsonElement(response.body())

    @Test
    fun servesPage() {
        val page = get("/")
        assertEquals(200, page.statusCode())
        assertTrue("<html" in page.body().lowercase())
    }

    // Cấu hình lỗi trả 400 kèm thông báo; lệnh điều khiển khi chưa có lượt nào trả trạng thái null.
    @Test
    fun rejectsInvalidInput() {
        val response = post("/api/start", compactJson.encodeToString(JsonElement.serializer(), rawInput(10, "wood" to 1, stage = 0)))
        assertEquals(400, response.statusCode())
        assertEquals("Căn cứ cấp 10 cần đã qua RA-19", json(response).jsonObject.string("error"))
        for (command in listOf("pause", "resume", "stop")) {
            val r = post("/api/$command")
            assertEquals(200, r.statusCode(), command)
            assertEquals(JsonNull, json(r), command)
        }
    }

    // Chạy ca nhỏ qua API, rồi đọc kết quả: danh sách, từng kết quả kèm cách tính năng lượng, khoá không hợp lệ thì 404.
    @Test
    fun runsAndServesResults() {
        val raw = rawInput(6, "wood" to 3, "amp" to 1)
        val key = resultKey(parseInput(raw))
        val started = post("/api/start", compactJson.encodeToString(JsonElement.serializer(), raw))
        assertEquals(200, started.statusCode())
        assertEquals(key, json(started).jsonObject.string("key"))
        val deadline = System.currentTimeMillis() + 60_000
        while (planner.snapshot().jsonObject.string("status") != "done") {
            if (System.currentTimeMillis() > deadline) fail("hết 60 giây vẫn chưa xong lượt")
            Thread.sleep(50)
        }

        val list = json(get("/api/results")).jsonArray
        assertEquals(listOf(key), list.map { it.jsonObject.string("key") })
        val result = get("/api/results/$key")
        assertEquals(200, result.statusCode())
        val body = json(result).jsonObject
        assertEquals(54.0, body.double("energy")!!, 1e-9)
        assertEquals(54.0, body["evaluation"]!!.jsonObject.double("energy")!!, 1e-9)
        assertEquals(404, get("/api/results/missing").statusCode())
        assertEquals(404, get("/api/results/a%20b").statusCode())
    }

    // Client SSE mới nhận ngay sự kiện state.
    @Test
    fun eventsSendStateFirst() {
        val response = client.send(HttpRequest.newBuilder(URI("$base/events")).build(), HttpResponse.BodyHandlers.ofInputStream())
        assertEquals(200, response.statusCode())
        response.body().bufferedReader().use { reader ->
            assertEquals("event: state", reader.readLine())
            assertEquals("data: null", reader.readLine())
        }
    }
}
