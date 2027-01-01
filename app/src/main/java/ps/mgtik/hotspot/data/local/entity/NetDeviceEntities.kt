package ps.mgtik.hotspot.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Smart Network Discovery — سجل هوية الجهاز (الحالة الحالية + الهوية المستنتجة + ما أدخله المستخدم).
 * في القاعدة الدائمة لأن تأكيدات/أسماء/ملاحظات المستخدم وسجل التغيّر لا يُعاد بناؤها من الراوتر.
 * المفتاح `routerId|MAC`: لا دمج بين راوترين ولا اعتماد على IP.
 * الفصل: هذا الجدول = هوية + اتصال حالي (يُحدَّث ولا يُكرَّر)، `nd_evidence` = أدلة التعرف، `nd_event` = تغيّرات فعلية فقط، `nd_run` = تاريخ الجولات.
 */
@Entity(tableName = "nd_device", indices = [Index(value = ["router_id"])])
data class NetDeviceEntity(
    @PrimaryKey @ColumnInfo(name = "device_key") val deviceKey: String,
    @ColumnInfo(name = "router_id") val routerId: String,
    @ColumnInfo(name = "mac") val mac: String,
    @ColumnInfo(name = "mac_class") val macClass: String,
    @ColumnInfo(name = "primary_ip") val primaryIp: String?,
    /** عناوين IP الحالية والسابقة المرصودة (مفصولة بفاصلة، محدودة العدد). */
    @ColumnInfo(name = "ips") val ips: String,
    @ColumnInfo(name = "l3_interface") val l3Interface: String?,
    @ColumnInfo(name = "port") val port: String?,
    @ColumnInfo(name = "dhcp_hostname") val dhcpHostname: String?,
    @ColumnInfo(name = "neighbor_identity") val neighborIdentity: String?,
    @ColumnInfo(name = "client_id") val clientId: String?,
    @ColumnInfo(name = "sources") val sources: String,
    @ColumnInfo(name = "ip_conflict") val ipConflict: Boolean,
    @ColumnInfo(name = "first_seen") val firstSeen: Long,
    @ColumnInfo(name = "last_seen") val lastSeen: Long,
    @ColumnInfo(name = "missing_count") val missingCount: Int,
    /** PRESENT | DISAPPEARED */
    @ColumnInfo(name = "presence") val presence: String,
    @ColumnInfo(name = "vendor") val vendor: String?,
    @ColumnInfo(name = "vendor_level") val vendorLevel: String,
    @ColumnInfo(name = "model") val model: String?,
    @ColumnInfo(name = "model_level") val modelLevel: String,
    @ColumnInfo(name = "kind") val kind: String?,
    @ColumnInfo(name = "kind_level") val kindLevel: String,
    @ColumnInfo(name = "has_conflict") val hasConflict: Boolean,
    @ColumnInfo(name = "identified_at") val identifiedAt: Long,
    @ColumnInfo(name = "user_name") val userName: String?,
    @ColumnInfo(name = "user_kind") val userKind: String?,
    @ColumnInfo(name = "user_note") val userNote: String?,
    @ColumnInfo(name = "updated_at") val updatedAt: Long
)

@Entity(
    tableName = "nd_evidence",
    foreignKeys = [ForeignKey(entity = NetDeviceEntity::class, parentColumns = ["device_key"], childColumns = ["device_key"], onDelete = ForeignKey.CASCADE)],
    indices = [Index(value = ["device_key"])]
)
data class NetEvidenceEntity(
    @PrimaryKey(autoGenerate = true) @ColumnInfo(name = "id") val id: Long = 0,
    @ColumnInfo(name = "device_key") val deviceKey: String,
    @ColumnInfo(name = "field") val field: String,
    @ColumnInfo(name = "source") val source: String,
    @ColumnInfo(name = "value") val value: String?,
    @ColumnInfo(name = "status") val status: String,
    @ColumnInfo(name = "strength") val strength: Double,
    @ColumnInfo(name = "observed_at") val observedAt: Long,
    @ColumnInfo(name = "raw") val raw: String?
)

/** تغيّر فعلي واحد (ظهور/تغيّر IP/اختفاء/عودة/تغيّر هوية/تعارض). بلا FK ليبقى بعد حذف الجهاز. */
@Entity(tableName = "nd_event", indices = [Index(value = ["router_id", "at"]), Index(value = ["device_key", "at"])])
data class NetEventEntity(
    @PrimaryKey(autoGenerate = true) @ColumnInfo(name = "id") val id: Long = 0,
    @ColumnInfo(name = "router_id") val routerId: String,
    @ColumnInfo(name = "device_key") val deviceKey: String,
    @ColumnInfo(name = "type") val type: String,
    @ColumnInfo(name = "field") val field: String?,
    @ColumnInfo(name = "from_value") val fromValue: String?,
    @ColumnInfo(name = "to_value") val toValue: String?,
    @ColumnInfo(name = "at") val at: Long
)

/** تاريخ جولات الاكتشاف (Discovery Run). معرّف الجولة مرجع مشترك مع Smart Logs لاحقاً. */
@Entity(tableName = "nd_run", indices = [Index(value = ["router_id", "started_at"])])
data class NetRunEntity(
    @PrimaryKey(autoGenerate = true) @ColumnInfo(name = "id") val id: Long = 0,
    @ColumnInfo(name = "router_id") val routerId: String,
    @ColumnInfo(name = "started_at") val startedAt: Long,
    @ColumnInfo(name = "finished_at") val finishedAt: Long?,
    /** RUNNING | COMPLETED | PARTIAL | FAILED | CANCELLED */
    @ColumnInfo(name = "status") val status: String,
    @ColumnInfo(name = "total") val total: Int,
    @ColumnInfo(name = "identified") val identified: Int,
    @ColumnInfo(name = "partial") val partial: Int,
    @ColumnInfo(name = "unknown") val unknown: Int,
    @ColumnInfo(name = "failed") val failed: Int,
    @ColumnInfo(name = "skipped") val skipped: Int,
    /** ملخص نتيجة كل مصدر: `ARP=ok:14;DHCP_LEASE=err:ERR_X;...` */
    @ColumnInfo(name = "sources") val sources: String
)

/** تسجيل/اعتماد جهاز: ما يخص المستخدم (اسم، تصنيف، مراقبة، رابط إدارة) منفصل عن الهوية المستنتجة. الصف موجود = مسجَّل. */
@Entity(tableName = "nd_registry", indices = [Index(value = ["router_id"])])
data class NetRegistryEntity(
    @PrimaryKey @ColumnInfo(name = "device_key") val deviceKey: String,
    @ColumnInfo(name = "router_id") val routerId: String,
    @ColumnInfo(name = "display_name") val displayName: String?,
    /** تصنيف يختاره المستخدم (DeviceKind.name) أو null. */
    @ColumnInfo(name = "category") val category: String?,
    @ColumnInfo(name = "monitored") val monitored: Boolean,
    /** جهاز مهم: يُنبَّه عند أول انقطاع بلا انتظار إضافي. */
    @ColumnInfo(name = "critical") val critical: Boolean,
    /** MANUAL | AUTO */
    @ColumnInfo(name = "adoption") val adoption: String,
    @ColumnInfo(name = "adopted_at") val adoptedAt: Long,
    @ColumnInfo(name = "user_url") val userUrl: String?,
    /** منافذ الإدارة التي شوهدت مفتوحة (مفصولة بفاصلة) وتُستعمل كقناة فحص نشط خفيفة. */
    @ColumnInfo(name = "mgmt_ports") val mgmtPorts: String,
    @ColumnInfo(name = "notes") val notes: String?
)

/** حالة حضور جهاز مسجَّل (تُحدَّث ولا تتكرر). تعكس [ps.mgtik.hotspot.discovery.monitor.PresenceRecord]. */
@Entity(tableName = "nd_presence")
data class NetPresenceEntity(
    @PrimaryKey @ColumnInfo(name = "device_key") val deviceKey: String,
    @ColumnInfo(name = "state") val state: String,
    @ColumnInfo(name = "last_seen") val lastSeen: Long,
    @ColumnInfo(name = "last_ip") val lastIp: String?,
    @ColumnInfo(name = "misses") val misses: Int,
    @ColumnInfo(name = "offline_since") val offlineSince: Long?,
    @ColumnInfo(name = "offline_alert_sent") val offlineAlertSent: Boolean,
    @ColumnInfo(name = "last_offline_alert_at") val lastOfflineAlertAt: Long,
    @ColumnInfo(name = "transitions") val transitions: String,
    @ColumnInfo(name = "unstable_alerted") val unstableAlerted: Boolean,
    @ColumnInfo(name = "ignore_ticks") val ignoreTicks: Int,
    @ColumnInfo(name = "updated_at") val updatedAt: Long
)

/** تاريخ الانقطاعات: سجل واحد لكل انقطاع (يُغلق بالعودة). */
@Entity(tableName = "nd_outage", indices = [Index(value = ["device_key", "started_at"]), Index(value = ["router_id", "started_at"])])
data class NetOutageEntity(
    @PrimaryKey(autoGenerate = true) @ColumnInfo(name = "id") val id: Long = 0,
    @ColumnInfo(name = "device_key") val deviceKey: String,
    @ColumnInfo(name = "router_id") val routerId: String,
    /** آخر ظهور قبل الانقطاع = بداية الانقطاع المقدَّرة. */
    @ColumnInfo(name = "started_at") val startedAt: Long,
    @ColumnInfo(name = "detected_at") val detectedAt: Long,
    @ColumnInfo(name = "ended_at") val endedAt: Long?,
    @ColumnInfo(name = "last_ip") val lastIp: String?,
    @ColumnInfo(name = "alerted") val alerted: Boolean
)
