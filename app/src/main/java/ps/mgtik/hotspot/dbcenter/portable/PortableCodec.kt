package ps.mgtik.hotspot.dbcenter.portable

import kotlinx.serialization.json.*
import java.io.File
import java.io.InputStream
import java.security.MessageDigest

/** ترميز SharedPreferences بأنواعها الأصلية إلى JSON وبالعكس (حفظ الأنواع شرط لاستعادة «كما كانت»). */
object PrefsCodec {
    fun encode(values: Map<String, Any?>): String {
        val obj = buildJsonObject {
            values.toSortedMap().forEach { (k, v) ->
                when (v) {
                    null -> return@forEach
                    is String -> put(k, buildJsonObject { put("t", "s"); put("v", v) })
                    is Boolean -> put(k, buildJsonObject { put("t", "b"); put("v", v) })
                    is Int -> put(k, buildJsonObject { put("t", "i"); put("v", v) })
                    is Long -> put(k, buildJsonObject { put("t", "l"); put("v", v) })
                    is Float -> put(k, buildJsonObject { put("t", "f"); put("v", v.toDouble()) })
                    is Set<*> -> put(k, buildJsonObject { put("t", "ss"); put("v", buildJsonArray { v.map { it.toString() }.sorted().forEach { add(it) } }) })
                    else -> throw IllegalArgumentException("unsupported preference type for $k: ${v::class.simpleName}")
                }
            }
        }
        return Json.encodeToString(JsonObject.serializer(), obj)
    }

    fun decode(text: String): Map<String, Any?> {
        val obj = Json.parseToJsonElement(text).jsonObject
        return obj.mapValues { (k, e) ->
            val o = e.jsonObject; val v = o.getValue("v")
            when (o.getValue("t").jsonPrimitive.content) {
                "s" -> v.jsonPrimitive.content
                "b" -> v.jsonPrimitive.boolean
                "i" -> v.jsonPrimitive.int
                "l" -> v.jsonPrimitive.long
                "f" -> v.jsonPrimitive.float
                "ss" -> v.jsonArray.map { it.jsonPrimitive.content }.toSet()
                else -> throw IllegalArgumentException("unknown preference type for $k")
            }
        }
    }
}

object Hashing {
    fun sha256(file: File): String = file.inputStream().buffered().use { sha256(it) }
    fun sha256(input: InputStream): String {
        val md = MessageDigest.getInstance("SHA-256"); val buf = ByteArray(64 * 1024)
        while (true) { val n = input.read(buf); if (n < 0) break; md.update(buf, 0, n) }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
    fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}

/** أسماء مداخل ZIP: حماية صارمة ضد Zip-Slip (لا .. ولا مسارات مطلقة ولا شرطة عكسية ولا محارف تحكم)، وتسمح بالأسماء العربية. */
object EntryNames {
    fun isSafeRelative(path: String): Boolean = path.isNotEmpty() && path.length <= 400 && !path.startsWith("/") && !path.contains('\\') &&
        path.none { it.code < 0x20 || it == ':' } && path.split('/').all { it.isNotEmpty() && it != ".." && it != "." && it.toByteArray(Charsets.UTF_8).size <= 255 }
    fun db(db: String) = "db/$db.sqlite"
    fun prefs(name: String) = "prefs/$name.json"
    fun file(root: String, rel: String) = "files/$root/$rel"
    fun um(index: Int) = "um/u$index.umb"
    fun umMeta(index: Int) = "um/u$index.meta"
    const val MANIFEST = "manifest.json"

    /** يضمن أن [rel] داخل [root] فعلاً (بعد التطبيع)، وإلا يرمي IllegalArgumentException. */
    fun resolveInside(root: java.io.File, rel: String): java.io.File {
        require(isSafeRelative(rel)) { "unsafe path: $rel" }
        val f = java.io.File(root, rel)
        require(f.canonicalPath.startsWith(root.canonicalPath + java.io.File.separator)) { "path escapes root: $rel" }
        return f
    }
}
