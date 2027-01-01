package ps.mgtik.hotspot.data.advertising

import ps.mgtik.hotspot.domain.advertising.AdBlockCodec
import ps.mgtik.hotspot.domain.advertising.AdKind
import ps.mgtik.hotspot.domain.advertising.AdLegacy
import ps.mgtik.hotspot.domain.advertising.AdLimits
import ps.mgtik.hotspot.domain.advertising.AdSpec
import ps.mgtik.hotspot.domain.advertising.AdSpecJson

/**
 * ترحيل سجلات ما قبل إعادة التصميم (ad_record.config_json بصيغة {popup,ticker}) إلى AdSpec v2، دون SQL معقد وبمنطق يُختبر على JVM.
 *  - سجل قديم بنافذة فقط أو شريط فقط ⇒ يُحدَّث config_json والاسم في مكانه (حالة التركيب وبصماته كما هي: الـ Block على الراوتر لم يتغير).
 *  - سجل يجمع نافذة وشريطاً ⇒ يبقى السجل للنافذة، ويُضاف سجل جديد «<id>-T» للشريط غير مركّب (الإعلان الجديد نوع واحد).
 *    الـ Block المركّب حالياً على الراوتر يبقى بالاثنين إلى أن يُعاد نشر الإعلان، فعندها تُركَّب النافذة وحدها ويحتاج الشريط تركيباً مستقلاً.
 */
object AdLegacyMigration {
    class Row(val routerKey: String, val adId: String, val configJson: String)

    class NewRow(val adId: String, val configJson: String, val name: String, val signature: String)

    class Plan(val adId: String, val configJson: String, val name: String, val extra: List<NewRow>)

    /** null = ليس قديماً أو تالف: يُترك كما هو. */
    fun plan(row: Row): Plan? {
        if (!AdLegacy.isLegacy(row.configJson)) return null
        val up = AdLegacy.upgrade(row.configJson)
        if (up.isEmpty()) return null
        val first = up[0]
        val extra = up.drop(1).map {
            val id = row.adId + it.suffix
            NewRow(id, AdSpecJson.encode(it.spec), nameOf(it.spec), AdBlockCodec.startMarker(id))
        }
        return Plan(row.adId, AdSpecJson.encode(first.spec), nameOf(first.spec), extra)
    }

    fun nameOf(spec: AdSpec): String {
        val raw = if (spec.kind == AdKind.TICKER) spec.content.messages.firstOrNull().orEmpty() else spec.content.title.ifBlank { spec.content.text }
        return raw.trim().replace('\n', ' ').take(AdLimits.MAX_NAME)
    }
}
