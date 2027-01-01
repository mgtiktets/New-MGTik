package ps.mgtik.hotspot.data.governance

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import ps.mgtik.hotspot.domain.governance.config.ConfigItem
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** عناصر القسم كـ JSON مضغوط. الأسرار مستبدلة ببصمتها قبل الوصول إلى هنا. */
object SnapshotCodec {
    fun encode(items: List<ConfigItem>): ByteArray {
        val json = buildJsonArray {
            items.forEach { item ->
                add(buildJsonObject {
                    put("k", JsonPrimitive(item.key))
                    put("f", item.fields.toJson())
                    put("o", item.original.toJson())
                    put("a", JsonPrimitive(item.ambiguous))
                })
            }
        }
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { it.write(json.toString().toByteArray()) }
        return out.toByteArray()
    }

    fun decode(bytes: ByteArray): List<ConfigItem> {
        val text = GZIPInputStream(bytes.inputStream()).use { String(it.readBytes()) }
        return Json.parseToJsonElement(text).jsonArray.map { element ->
            val o = element.jsonObject
            ConfigItem(
                key = o.getValue("k").jsonPrimitive.content,
                fields = o.getValue("f").jsonObject.toStringMap(),
                original = o.getValue("o").jsonObject.toStringMap(),
                ambiguous = o.getValue("a").jsonPrimitive.content == "true"
            )
        }
    }

    private fun Map<String, String>.toJson() = JsonObject(mapValues { JsonPrimitive(it.value) })
    private fun JsonObject.toStringMap() = mapValues { it.value.jsonPrimitive.content }
}
