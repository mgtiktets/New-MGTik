package ps.mgtik.hotspot.domain.generation

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/** إعداد توليد Hotspot محفوظ باسم: كل خيارات النموذج كما هي ([HotspotGenerationPlanner.Options]) لاستعادتها كاملة. */
data class GenerationFavorite(val id: String, val name: String, val options: HotspotGenerationPlanner.Options, val savedAtMs: Long)

/** ترميز/فك المفضلات إلى JSON نصي واحد (تخزين محلي فقط). فك متسامح: عنصر تالف يُتخطّى، وحقل ناقص/غير معروف يأخذ قيمته الافتراضية. */
object GenerationFavoriteCodec {
    fun encode(list: List<GenerationFavorite>): String = buildJsonArray {
        list.forEach { f ->
            add(buildJsonObject {
                put("id", f.id); put("name", f.name); put("savedAt", f.savedAtMs)
                val o = f.options
                put("count", o.count); put("userType", o.userType.name); put("prefix", o.prefix)
                put("startSerial", o.startSerial); put("digits", o.digits); put("randomNumbers", o.randomNumbers)
                put("randomLength", o.randomLength); put("passwordMode", o.passwordMode.name); put("passwordType", o.passwordType.name)
                put("passwordLength", o.passwordLength); put("fixedPassword", o.fixedPassword); put("profile", o.profile)
                put("server", o.server); put("comment", o.comment); put("limitUptime", o.limitUptime); put("limitBytesTotal", o.limitBytesTotal)
            })
        }
    }.toString()

    fun decode(raw: String?): List<GenerationFavorite> {
        if (raw.isNullOrBlank()) return emptyList()
        val arr = try { Json.parseToJsonElement(raw).jsonArray } catch (e: Exception) { return emptyList() }
        return arr.mapNotNull { el -> try { parse(el.jsonObject) } catch (e: Exception) { null } }
    }

    private fun parse(j: JsonObject): GenerationFavorite? {
        val id = j.str("id")?.takeIf { it.isNotBlank() } ?: return null
        val name = j.str("name")?.takeIf { it.isNotBlank() } ?: return null
        val d = HotspotGenerationPlanner.Options()
        val o = d.copy(
            count = j.int("count") ?: d.count,
            userType = enumOf<HotspotGeneration.UserType>(j.str("userType")) ?: d.userType,
            prefix = j.str("prefix") ?: d.prefix,
            startSerial = j.long("startSerial") ?: d.startSerial,
            digits = j.int("digits") ?: d.digits,
            randomNumbers = (j["randomNumbers"] as? JsonPrimitive)?.booleanOrNull ?: d.randomNumbers,
            randomLength = j.int("randomLength") ?: d.randomLength,
            passwordMode = enumOf<HotspotGenerationPlanner.PasswordMode>(j.str("passwordMode")) ?: d.passwordMode,
            passwordType = enumOf<PasswordType>(j.str("passwordType")) ?: d.passwordType,
            passwordLength = j.int("passwordLength") ?: d.passwordLength,
            fixedPassword = j.str("fixedPassword") ?: d.fixedPassword,
            profile = j.str("profile") ?: d.profile,
            server = j.str("server") ?: d.server,
            comment = j.str("comment") ?: d.comment,
            limitUptime = j.str("limitUptime") ?: d.limitUptime,
            limitBytesTotal = j.str("limitBytesTotal") ?: d.limitBytesTotal
        )
        return GenerationFavorite(id, name, o, j.long("savedAt") ?: 0L)
    }

    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.int(k: String) = (this[k] as? JsonPrimitive)?.intOrNull
    private fun JsonObject.long(k: String) = (this[k] as? JsonPrimitive)?.longOrNull
    private inline fun <reified E : Enum<E>> enumOf(name: String?): E? = enumValues<E>().firstOrNull { it.name == name }
}

/** منطق الحفظ النقي: الاسم بلا مسافات زائدة وحتى [MAX_NAME]، تحديث بالمعرّف أو بنفس الاسم (غير حساس للحالة) وإلا إضافة. */
object GenerationFavorites {
    const val MAX_NAME = 40

    fun normalizeName(name: String): String = name.trim().take(MAX_NAME)

    fun upsert(
        current: List<GenerationFavorite>, name: String, options: HotspotGenerationPlanner.Options, nowMs: Long,
        id: String? = null, newId: () -> String = { java.util.UUID.randomUUID().toString() }
    ): List<GenerationFavorite> {
        val n = normalizeName(name)
        if (n.isEmpty()) return current
        val target = current.firstOrNull { it.id == id } ?: current.firstOrNull { it.name.equals(n, ignoreCase = true) }
        return if (target != null) current.map { if (it.id == target.id) it.copy(name = n, options = options, savedAtMs = nowMs) else it }
        else current + GenerationFavorite(newId(), n, options, nowMs)
    }
}
