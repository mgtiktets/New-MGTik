package ps.mgtik.hotspot.domain.cleanup

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** قالب فلتر محفوظ: الشروط وقواعد الحماية فقط. لا يحفظ نتائج ولا بيانات من الراوتر. */
@Serializable
data class CleanupTemplate(
    val name: String,
    val target: CleanupTarget,
    val filter: FilterGroup,
    val protectedUsernames: String = "",
    val protectedProfiles: String = ""
)

/** ترميز/فك ترميز قائمة القوالب. فك الترميز متسامح: نص تالف أو حقل مجهول = قائمة فارغة/تجاهل، لا انهيار. */
object CleanupTemplateCodec {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun encode(list: List<CleanupTemplate>): String = json.encodeToString(kotlinx.serialization.builtins.ListSerializer(CleanupTemplate.serializer()), list)

    fun decode(raw: String?): List<CleanupTemplate> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            json.decodeFromString(kotlinx.serialization.builtins.ListSerializer(CleanupTemplate.serializer()), raw)
        } catch (e: kotlinx.serialization.SerializationException) {
            emptyList()
        } catch (e: IllegalArgumentException) {
            emptyList()
        }
    }

    /** الاسم يُميّز القالب داخل النوع؛ الحفظ بالاسم نفسه يستبدل القديم. */
    fun upsert(list: List<CleanupTemplate>, t: CleanupTemplate): List<CleanupTemplate> =
        list.filterNot { it.target == t.target && it.name.equals(t.name, ignoreCase = true) } + t

    fun remove(list: List<CleanupTemplate>, target: CleanupTarget, name: String): List<CleanupTemplate> =
        list.filterNot { it.target == target && it.name.equals(name, ignoreCase = true) }
}
