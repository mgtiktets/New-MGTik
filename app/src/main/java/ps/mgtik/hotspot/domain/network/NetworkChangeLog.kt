package ps.mgtik.hotspot.domain.network

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import ps.mgtik.hotspot.domain.network.NetworkPlans.Step

/** سجل عمليات مركز خدمات الشبكة: سطر JSON لكل حالة، وآخر سطر للمعرّف نفسه هو المعتمد. */
object NetworkChangeLog {
    /** PENDING بعد إعادة فتح التطبيق = انقطعت العملية ونتيجتها غير معروفة. */
    enum class Status { PENDING, OK, FAILED, INFO }

    /** SESSION: خطوات التراجع تحوي سراً فتبقى في الذاكرة ولا تُكتب على القرص. */
    enum class Undo { NONE, AVAILABLE, SESSION, DONE }

    data class Entry(
        val id: Long, val atMs: Long, val host: String, val version: String, val operator: String,
        val title: String, val lines: List<String>, val status: Status, val message: String,
        val rollbackFailed: List<String> = emptyList(), val undo: Undo = Undo.NONE,
        val steps: List<Step> = emptyList(), val revertOf: Long? = null,
        /** هوية الجهاز نفسه (الرقم التسلسلي أو software-id): العنوان وحده يتكرر بين الشبكات. */
        val router: String = ""
    )

    fun hasSecret(steps: List<Step>): Boolean = steps.any { s ->
        val keys = when (s) {
            is Step.Add -> s.values.keys
            is Step.Set -> s.values.keys
            else -> emptySet()
        }
        keys.any { it in NetworkPlans.SENSITIVE }
    }

    fun encode(e: Entry): String {
        val steps = if (e.undo == Undo.AVAILABLE && !hasSecret(e.steps)) e.steps else emptyList()
        return JsonObject(mapOf(
            "id" to JsonPrimitive(e.id), "at" to JsonPrimitive(e.atMs), "host" to JsonPrimitive(e.host),
            "version" to JsonPrimitive(e.version), "operator" to JsonPrimitive(e.operator), "title" to JsonPrimitive(e.title),
            "lines" to strings(e.lines), "status" to JsonPrimitive(e.status.name), "message" to JsonPrimitive(e.message),
            "rollbackFailed" to strings(e.rollbackFailed), "undo" to JsonPrimitive(e.undo.name),
            "steps" to JsonArray(steps.mapNotNull(::step)),
            "revertOf" to (e.revertOf?.let(::JsonPrimitive) ?: JsonNull), "router" to JsonPrimitive(e.router)
        )).toString()
    }

    /** السطر المعطوب (كتابة انقطعت) يُتجاوز. */
    fun decode(line: String): Entry? = runCatching {
        val o = Json.parseToJsonElement(line) as JsonObject
        Entry(
            id = o.text("id").toLong(), atMs = o.text("at").toLong(), host = o.text("host"), version = o.text("version"),
            operator = o.text("operator"), title = o.text("title"), lines = o.list("lines"),
            status = Status.valueOf(o.text("status")), message = o.text("message"), rollbackFailed = o.list("rollbackFailed"),
            undo = Undo.valueOf(o.text("undo")), steps = (o["steps"] as JsonArray).map { step(it as JsonObject) },
            revertOf = o.text("revertOf").toLongOrNull(), router = o.text("router")
        )
    }.getOrNull()

    /** الأحدث أولاً. */
    fun fold(lines: Sequence<String>): List<Entry> {
        val latest = LinkedHashMap<Long, Entry>()
        lines.forEach { line -> decode(line)?.let { latest[it.id] = it } }
        return latest.values.sortedByDescending { it.id }
    }

    private fun strings(list: List<String>) = JsonArray(list.map(::JsonPrimitive))
    private fun map(values: Map<String, String>) = JsonObject(values.mapValues { JsonPrimitive(it.value) })

    private fun step(s: Step): JsonElement? {
        val fields: Map<String, JsonElement> = when (s) {
            is Step.Add -> mapOf("op" to JsonPrimitive("add"), "values" to map(s.values), "key" to strings(s.key))
            is Step.Set -> mapOf("op" to JsonPrimitive("set"), "id" to (s.id?.let(::JsonPrimitive) ?: JsonNull),
                "values" to map(s.values), "expect" to map(s.expect))
            is Step.Remove -> mapOf("op" to JsonPrimitive("remove"), "id" to JsonPrimitive(s.id), "expect" to map(s.expect))
            is Step.MakeStatic -> return null
        }
        return JsonObject(fields + ("path" to JsonPrimitive(s.path)))
    }

    private fun step(o: JsonObject): Step {
        val path = o.text("path")
        fun values(key: String) = (o[key] as JsonObject).mapValues { (it.value as JsonPrimitive).content }
        return when (o.text("op")) {
            "add" -> Step.Add(path, values("values"), o.list("key"))
            "set" -> Step.Set(path, o["id"].takeIf { it !is JsonNull }?.let { (it as JsonPrimitive).content }, values("values"), values("expect"))
            "remove" -> Step.Remove(path, o.text("id"), values("expect"))
            else -> error("op")
        }
    }

    private fun JsonObject.text(key: String): String {
        val v = get(key)
        return if (v == null || v is JsonNull) "" else (v as JsonPrimitive).content
    }

    private fun JsonObject.list(key: String) = (get(key) as JsonArray).map { (it as JsonPrimitive).content }
}
