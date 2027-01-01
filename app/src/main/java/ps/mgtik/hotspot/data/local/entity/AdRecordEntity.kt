package ps.mgtik.hotspot.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import ps.mgtik.hotspot.domain.advertising.AdBlockCodec
import ps.mgtik.hotspot.domain.advertising.AdSpec
import ps.mgtik.hotspot.domain.advertising.AdSpecJson
import ps.mgtik.hotspot.domain.advertising.AdInstallStatus
import ps.mgtik.hotspot.domain.advertising.AdRecord
import ps.mgtik.hotspot.domain.advertising.StoredAd

/**
 * سجل إعلان محلي لكل راوتر. محلي بالكامل (لا Firestore). signature = علامة البداية الثابتة التي يُكتشف بها الـ Block،
 * installedHash = بصمة آخر محتوى تحقق منه التطبيق على الراوتر، installStatus = آخر حالة تركيب مكتشفة.
 */
@Entity(tableName = "ad_record", primaryKeys = ["router_key", "ad_id"])
data class AdRecordEntity(
    @ColumnInfo(name = "router_key") val routerKey: String,
    @ColumnInfo(name = "ad_id") val adId: String,
    val signature: String,
    @ColumnInfo(name = "config_json") val configJson: String,
    val enabled: Boolean,
    @ColumnInfo(name = "login_path") val loginPath: String?,
    @ColumnInfo(name = "installed_hash") val installedHash: String?,
    @ColumnInfo(name = "host_hash") val hostHash: String?,
    @ColumnInfo(name = "install_status") val installStatus: String,
    val revision: Int,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    @ColumnInfo(name = "installed_at") val installedAt: Long?,
    @ColumnInfo(name = "last_checked_at") val lastCheckedAt: Long?,
    /** اسم الإعلان الذي يضعه المالك (v3). */
    @ColumnInfo(name = "name", defaultValue = "''") val name: String = ""
) {
    /** null إن تلف نص الإعدادات (يُتجاهل السجل بدل إسقاط التطبيق). */
    fun toDomain(): StoredAd? {
        // config_json يحمل الآن AdSpec بإصدار 2؛ decodeAny يقبل أيضاً نصاً قديماً بقي بلا ترحيل (يُقرأ إعلانه الأول)
        val spec: AdSpec = AdSpecJson.decodeAny(configJson) ?: return null
        val status = AdInstallStatus.values().firstOrNull { it.name == installStatus } ?: AdInstallStatus.ERROR
        return StoredAd(
            AdRecord(adId, routerKey, name, spec, enabled, installedHash, hostHash, revision, createdAt, updatedAt, installedAt),
            status, loginPath, lastCheckedAt
        )
    }

    companion object {
        fun from(a: StoredAd): AdRecordEntity {
            val r = a.record
            return AdRecordEntity(
                r.routerId, r.id, AdBlockCodec.startMarker(r.id), AdSpecJson.encode(r.spec), r.enabled, a.loginPath,
                r.installedHash, r.hostHash, a.installStatus.name, r.revision, r.createdAt, r.updatedAt, r.installedAt, a.lastCheckedAt, r.name
            )
        }
    }
}
