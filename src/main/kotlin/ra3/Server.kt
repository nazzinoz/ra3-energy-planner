// Server HTTP: phục vụ giao diện trong public/, cấp dữ liệu mô hình cho trang web, đẩy tiến độ tìm kiếm
// qua SSE (/events) và nhận lệnh chạy, tạm dừng, tiếp tục, dừng.
package ra3

import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.withCharset
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.ApplicationStarted
import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import io.ktor.server.http.content.staticFiles
import io.ktor.server.request.receiveText
import io.ktor.server.response.header
import io.ktor.server.response.respondText
import io.ktor.server.response.respondTextWriter
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.io.File

private val RESULT_KEY = Regex("^[\\w.-]+$")

private suspend fun ApplicationCall.respondJson(data: JsonElement, status: HttpStatusCode = HttpStatusCode.OK) =
    respondText(compactJson.encodeToString(JsonElement.serializer(), data), ContentType.Application.Json.withCharset(Charsets.UTF_8), status)

private suspend fun ApplicationCall.respondError(status: HttpStatusCode, message: String) =
    respondJson(buildJsonObject { put("error", message) }, status)

// Chạy block trên thread IO (các lệnh điều khiển có thể chờ solver dừng). Cấu hình không hợp lệ thì trả 400,
// lỗi khác thì trả 500, đều kèm thông báo.
private suspend fun ApplicationCall.handleJson(block: suspend () -> JsonElement?) {
    val result = try {
        withContext(Dispatchers.IO) { block() }
    } catch (error: CancellationException) {
        throw error
    } catch (error: InvalidInputException) {
        return respondError(HttpStatusCode.BadRequest, error.message.orEmpty())
    } catch (error: Exception) {
        return respondError(HttpStatusCode.InternalServerError, error.message ?: error.toString())
    }
    if (result == null) respondError(HttpStatusCode.NotFound, "not found") else respondJson(result)
}

fun Application.plannerModule(planner: Planner, publicDir: File, port: Int) {
    monitor.subscribe(ApplicationStarted) { println("RA3 Energy Planner: http://localhost:$port") }
    routing {
        get("/events") {
            call.response.header(HttpHeaders.CacheControl, "no-cache")
            call.respondTextWriter(ContentType.Text.EventStream) {
                val channel = planner.subscribe()
                try {
                    for (payload in channel) {
                        write(payload)
                        flush()
                    }
                } finally {
                    planner.unsubscribe(channel)
                }
            }
        }
        post("/api/start") {
            val text = call.receiveText()
            call.handleJson {
                val raw = if (text.isBlank()) JsonObject(emptyMap()) else compactJson.parseToJsonElement(text).jsonObject
                planner.startRun(raw)
                planner.snapshot()
            }
        }
        post("/api/validate") {
            val text = call.receiveText()
            call.handleJson {
                validationJson(if (text.isBlank()) JsonObject(emptyMap()) else compactJson.parseToJsonElement(text).jsonObject)
            }
        }
        post("/api/pause") { call.handleJson { planner.pause(); planner.snapshot() } }
        post("/api/resume") { call.handleJson { planner.resume(); planner.snapshot() } }
        post("/api/stop") { call.handleJson { planner.stopRun("stopped"); planner.snapshot() } }
        get("/api/results") { call.handleJson { planner.listResults() } }
        get("/api/results/{key}") {
            val key = call.parameters["key"].orEmpty()
            call.handleJson {
                val result = if (RESULT_KEY.matches(key)) planner.readResult(key) else null
                // Kèm cách tính năng lượng từng refiner để trang web vẽ bố cục.
                result?.let { r ->
                    val evaluation = r["layout"]?.let { evaluateLayout(parseLayout(it)).toJson() }
                    if (evaluation == null) r else JsonObject(r + ("evaluation" to evaluation))
                }
            }
        }
        get("/api/model") { call.handleJson { modelJson() } }
        get("/api/limits") {
            val baseLevel = call.request.queryParameters["baseLevel"]?.toIntOrNull()?.coerceIn(1, 12) ?: 1
            val stage = call.request.queryParameters["stage"]?.toIntOrNull()?.coerceIn(0, 19)
            call.handleJson { limitsJson(baseLevel, stage) }
        }
        staticFiles("/", publicDir)
    }
}

fun main() {
    val root = File(System.getProperty("user.dir"))
    val port = System.getenv("PORT")?.toIntOrNull()?.takeIf { it > 0 } ?: 4317
    val planner = Planner(File(root, ".local/results"), File(root, ".local/seeds"))
    // Lưu kết quả trước khi thoát bằng Ctrl+C.
    Runtime.getRuntime().addShutdownHook(Thread { planner.stopRun("stopped") })
    embeddedServer(CIO, port = port, host = "127.0.0.1") {
        plannerModule(planner, File(root, "public"), port)
    }.start(wait = true)
}
