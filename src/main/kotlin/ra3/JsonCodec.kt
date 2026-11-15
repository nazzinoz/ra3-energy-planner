// Chuyển các kiểu của mô hình sang JSON và ngược lại. Số nguyên in không có phần ".0", số vô hạn in
// thành null.
package ra3

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.math.abs
import kotlin.math.round

val compactJson = Json
@OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
val prettyJson = Json { prettyPrint = true; prettyPrintIndent = "  " }

fun num(x: Double): JsonElement = when {
    x.isNaN() || x.isInfinite() -> JsonNull
    x == round(x) && abs(x) < 1e15 -> JsonPrimitive(x.toLong())
    else -> JsonPrimitive(x)
}

fun JsonObject.double(key: String): Double? = (this[key] as? JsonPrimitive)?.let { it.doubleOrNull ?: it.content.trim().toDoubleOrNull() }
fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
fun JsonObject.boolean(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull

fun Input.toJson(): JsonObject = buildJsonObject {
    put("baseLevel", baseLevel)
    put("stage", stage)
    put("buildings", buildJsonArray {
        for (b in buildings) add(buildJsonObject { put("id", b.id); put("count", b.count); put("level", b.level) })
    })
}

fun parseInput(raw: JsonObject): Input {
    val buildings = (raw["buildings"] as? JsonArray).orEmpty().mapNotNull { element ->
        val b = element as? JsonObject ?: return@mapNotNull null
        RawBuilding(b.string("id"), b.double("count"), b.double("level"))
    }
    return normalizeInput(raw.double("baseLevel"), raw.double("stage"), buildings)
}

// Lỗi của cấu hình theo validateInput, để trang báo ngay khi người dùng nhập.
fun validationJson(raw: JsonObject): JsonObject = buildJsonObject {
    put("errors", JsonArray(validateInput(parseInput(raw)).map(::JsonPrimitive)))
}

fun Layout.toJson(): JsonObject = buildJsonObject {
    put("pieces", buildJsonArray {
        for (p in pieces) add(buildJsonObject { put("x", p.x); put("y", p.y); put("id", p.id); put("level", p.level) })
    })
    put("centers", buildJsonArray {
        for (c in centers) add(buildJsonObject { put("x", c.x); put("y", c.y); put("type", c.type) })
    })
}

fun parseLayout(element: JsonElement): Layout {
    val obj = element.jsonObject
    val pieces = obj["pieces"]!!.jsonArray.map {
        val p = it.jsonObject
        PlacedPiece(p["x"]!!.jsonPrimitive.int, p["y"]!!.jsonPrimitive.int, p["id"]!!.jsonPrimitive.content, p["level"]!!.jsonPrimitive.int)
    }
    val centers = obj["centers"]!!.jsonArray.map {
        val c = it.jsonObject
        PlacedCenter(c["x"]!!.jsonPrimitive.int, c["y"]!!.jsonPrimitive.int, c["type"]!!.jsonPrimitive.int)
    }
    return Layout(pieces, centers)
}

fun Evaluation.toJson(): JsonObject = buildJsonObject {
    put("energy", num(energy))
    put("inactive", inactive)
    put("uncovered", uncovered)
    put("details", buildJsonArray {
        for (d in details) add(buildJsonObject {
            put("x", d.x); put("y", d.y); put("active", d.active); put("factor", num(d.factor)); put("energy", num(d.energy))
        })
    })
}

// Dữ liệu công trình cho trang web.
fun modelJson(): JsonObject = buildJsonObject {
    put("gridWidth", GRID_WIDTH)
    put("gridHeight", GRID_HEIGHT)
    put("centerLabels", JsonArray(CENTER_LABELS.map(::JsonPrimitive)))
    put("centerNames", JsonArray(CENTER_NAMES.map(::JsonPrimitive)))
    put("buildings", buildJsonArray {
        for (b in BUILDINGS) add(buildJsonObject {
            put("id", b.id)
            put("kind", b.kind.json)
            put("name", b.name)
            put("label", b.label)
            put("color", b.color)
            put("needs", JsonArray(b.needs.map(::JsonPrimitive)))
            put("values", JsonArray(b.values.map(::num)))
            put("radius", b.radius)
            put("buy", buildJsonObject {
                b.buy.level?.let { put("level", it) }
                b.buy.stage?.let { put("stage", it) }
            })
        })
    })
}

// Giới hạn của từng công trình theo cấp căn cứ và màn RA; stage null thì lấy màn bắt buộc của cấp đó.
fun limitsJson(baseLevel: Int, stage: Int?): JsonObject {
    val effectiveStage = stage ?: defaultStage(baseLevel)
    return buildJsonObject {
        put("baseLevel", baseLevel)
        put("stage", effectiveStage)
        put("buildings", buildJsonArray {
            for (b in BUILDINGS) add(buildJsonObject {
                put("id", b.id)
                put("unlocked", isUnlocked(b, baseLevel, effectiveStage))
                put("limit", deployLimit(b, baseLevel))
                put("maxLevel", maxBuildingLevel(b, baseLevel))
            })
        })
    }
}
