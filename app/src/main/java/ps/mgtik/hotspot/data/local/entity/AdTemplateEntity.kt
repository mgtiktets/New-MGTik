package ps.mgtik.hotspot.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey
import ps.mgtik.hotspot.domain.advertising.AdSpecJson
import ps.mgtik.hotspot.domain.advertising.AdTemplate

/** قالب إعلان أنشأه المستخدم (عام لكل الرواترات). القوالب المدمجة في الكود ولا تُخزَّن. */
@Entity(tableName = "ad_template")
data class AdTemplateEntity(
    @PrimaryKey @ColumnInfo(name = "template_id") val templateId: String,
    val name: String,
    @ColumnInfo(name = "spec_json") val specJson: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long
) {
    /** null إن تلف النص (يُتجاهل القالب بدل إسقاط التطبيق). */
    fun toDomain(): AdTemplate? {
        val spec = AdSpecJson.decode(specJson) ?: return null
        return AdTemplate(templateId, false, name, null, spec, createdAt, updatedAt)
    }

    companion object {
        fun from(t: AdTemplate) = AdTemplateEntity(t.id, t.name, AdSpecJson.encode(t.spec), t.createdAt, t.updatedAt)
    }
}
