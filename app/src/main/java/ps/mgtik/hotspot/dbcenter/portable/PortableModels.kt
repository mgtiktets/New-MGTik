package ps.mgtik.hotspot.dbcenter.portable

import kotlinx.serialization.Serializable
import ps.mgtik.hotspot.dbcenter.DbId
import ps.mgtik.hotspot.dbcenter.LText
import java.io.File

/**
 * مجموعات البيانات القابلة للاختيار في النسخ/الاستعادة الانتقائية. كل جدول Room في الكتالوج ينتمي لمجموعة واحدة بالضبط
 * (يفرضه اختبار) ⇒ لا بيانات مستثناة لمجرد أنها في الكاش أو العمليات.
 */
enum class DataGroup(
    val title: LText,
    val tables: Map<DbId, List<String>> = emptyMap(),
    val prefs: List<String> = emptyList(),
    val fileRoots: List<String> = emptyList(),
    val umVault: Boolean = false
) {
    CORE_ARCHIVE(LText("الأرشيف", "Archive"), mapOf(DbId.CORE to listOf("hotspot_archive", "user_archive_snapshots"))),
    CORE_BATCHES(LText("الدفعات والكروت المولّدة", "Batches & generated vouchers"), mapOf(DbId.CORE to listOf("batch", "batch_saga", "batch_item", "form_favorites"))),
    CORE_SUPPORT(LText("العملاء والدعم والردود", "Customers, support & replies"), mapOf(DbId.CORE to listOf(
        "customer", "customer_note", "customer_tag", "customer_ticket", "support_topic", "reply_category", "reply_template", "reply_template_variant", "support_event", "bulk_batch", "bulk_item"))),
    CORE_QUEUE(LText("طابور الأوامر المعلّقة", "Pending command queue"), mapOf(DbId.CORE to listOf("offline_command"))),
    CORE_USAGE(LText("الاستهلاك", "Usage metering"), mapOf(DbId.CORE to listOf("usage_checkpoint", "usage_bucket", "usage_state"))),
    CORE_ADS(LText("الإعلانات", "Advertising"), mapOf(DbId.CORE to listOf("ad_record", "ad_template")), fileRoots = listOf("ad_login_backups")),
    CORE_LOGS(LText("الإشعارات وسجلات التدقيق والعمليات", "Notifications, audit & operation logs"), mapOf(DbId.CORE to listOf("notification_event", "um_db_operation", "audit_log", "router_log_event", "cleanup_run", "cleanup_run_item", "hs_user_evidence"))),
    CORE_SWITCHING(LText("المسارات والمنافذ وتوثيقها", "Switching & port documentation"), mapOf(DbId.CORE to listOf("sw_port_doc", "sw_port_doc_history", "sw_event", "sw_mac"))),
    CORE_SCRIPTS(LText("مكتبة السكربتات", "Script library"), mapOf(DbId.CORE to listOf("router_script", "router_script_history"))),
    CORE_DISCOVERY(LText("اكتشاف الشبكة", "Network discovery"), mapOf(DbId.CORE to listOf("nd_device", "nd_evidence", "nd_event", "nd_run", "nd_registry", "nd_presence", "nd_outage")), fileRoots = listOf("oui")),
    NETWORK_ALL(LText("مركز الشبكة (الأحداث والأجهزة)", "Network center (events & devices)"), mapOf(DbId.NETWORK to listOf("net_event", "net_device"))),
    TETHERING_ALL(LText("مكافحة مشاركة الإنترنت", "Anti-tethering"), mapOf(DbId.TETHERING to listOf("tether_policy", "tether_policy_target", "tether_action_log", "tether_alert"))),
    ACCESS_ALL(LText("حظر الأجهزة", "Device access control"), mapOf(DbId.ACCESS to listOf("dac_device", "dac_block", "dac_log"))),
    OPS_ALL(LText("قاعدة العمليات والتشخيص", "Operations & diagnostics database"), mapOf(DbId.OPS to listOf(
        "ops_events", "terminal_history", "terminal_snippets", "terminal_schedules", "ops_issues", "ops_issue_versions", "ops_issue_timeline"))),
    CACHE_MIRRORS(LText("الكاش (المرايا المخزنة)", "Cache (stored mirrors)"), mapOf(DbId.CACHE to listOf(
        "cached_profiles", "cached_invoices", "cached_subscriptions", "local_users", "templates", "discovery_records", "router_user_snapshots"))),
    UM_BACKUPS(LText("نسخ يوزر مانجر (الفهرس والملفات)", "User Manager backups (index & files)"), mapOf(DbId.CACHE to listOf("um_backups")), umVault = true),
    SETTINGS(LText("الإعدادات والتفضيلات والجداول الزمنية", "Settings, preferences & schedules"), prefs = PortablePolicy.INCLUDED_PREFS),
    TEMPLATE_FILES(LText("ملفات القوالب", "Template files"), fileRoots = listOf("template_assets", "template_definitions")),
    WEBLOGIN_FILES(LText("نسخ صفحات Web Login", "Web Login page backups"), fileRoots = listOf("weblogin_backups")),
    BROADBAND(LText("مشتركو البرودباند (الأسماء والهواتف والاشتراكات والسجل)", "Broadband subscribers (names, phones, subscriptions & log)"), fileRoots = listOf("broadband"));
}

enum class TransferClass {
    /** يُنقل كما هو داخل الأرشيف المشفّر بكلمة المرور. */
    TRANSFERRED,
    /** يُنقل، لكن يُعاد تشفيره عند الاستعادة بمفتاح الجهاز الجديد (نسخ User Manager). */
    RESEALED_ON_RESTORE,
    /** لا يُنسخ محلياً لأن مصدره السحابة/الراوتر؛ يعود بعد تسجيل الدخول أو إعادة الاكتشاف. */
    REDISCOVERED_AFTER_LOGIN,
    /** مرتبط بالجهاز (مفاتيح، رموز، حالة تشغيل): لا يُنقل عمداً ولا يصحّ نقله. */
    DEVICE_BOUND_EXCLUDED
}

/** سطر في «تقرير النقل»: ماذا يُنقل وماذا لا يُنقل ولماذا وما المطلوب من المستخدم. */
@Serializable
data class TransferLine(val id: String, val titleAr: String, val titleEn: String, val cls: TransferClass, val noteAr: String, val noteEn: String, val containsSecrets: Boolean = false) {
    fun title(ar: Boolean) = if (ar) titleAr else titleEn
    fun note(ar: Boolean) = if (ar) noteAr else noteEn
}

object PortablePolicy {
    /** ملفات SharedPreferences المُضمَّنة (إعدادات المستخدم وسياساته وسجلاته). */
    val INCLUDED_PREFS = listOf(
        "mgtik_app_prefs", "smart_logs_saved_filters", "hotspot_generation_favorites", "hotspot_generation_recents", "backup_policies", "cleanup_schedules",
        "um_db_backup", "weblogin_backup", "router_backup_log", "db_center_policy", "db_center_retention",
        "tethering_settings", "walled_apps", "hotspot_allowed_apps_profiles", "switch_manager", "nd_prefs", "nd_settings", "file_storage_monitor", "file_operations"
    )

    /** مستثناة عمداً مع بيان السبب (تظهر في التقرير ولا تُسقَط بصمت). */
    val EXCLUDED: List<TransferLine> = listOf(
        TransferLine("account", "حساب السحابة وجلسة الدخول", "Cloud account & session", TransferClass.REDISCOVERED_AFTER_LOGIN,
            "تسجّل الدخول على الجهاز الجديد قبل الاستعادة؛ النسخة تُربط بالحساب ولا تُستعاد على حساب مختلف إلا بتأكيد صريح.", "Sign in on the new device before restoring; the backup is bound to the account and is not restored onto a different account without explicit confirmation."),
        TransferLine("router_config", "بيانات الاتصال بالراوتر وإعداداته", "Router connection & settings", TransferClass.REDISCOVERED_AFTER_LOGIN,
            "محفوظة في السحابة (Firestore) لا في الجهاز، وتعود تلقائياً بعد تسجيل الدخول؛ لا توجد نسخة محلية منها لتُنقل. قد تحتاج إلى اختبار الاتصال بالراوتر من الشبكة الجديدة.", "Stored in the cloud (Firestore), not on the device, and returns automatically after sign-in; there is no local copy to transfer. You may need to re-test the router connection from the new network."),
        TransferLine("um_capabilities", "قدرات الراوتر المكتشفة", "Detected router capabilities", TransferClass.REDISCOVERED_AFTER_LOGIN,
            "كاش اكتشاف يخص راوتراً وإصداراً محددين؛ يُعاد اكتشافه عند أول اتصال.", "A discovery cache specific to a router/version; rediscovered on first connection."),
        TransferLine("keystore", "مفتاح Android Keystore وملفات النسخ المحلية القديمة", "Android Keystore key & old device-local backups", TransferClass.DEVICE_BOUND_EXCLUDED,
            "مفتاح الجهاز لا يغادر الجهاز بالتصميم. ما كان مشفّراً به (نسخ يوزر مانجر) يُفك على الجهاز المصدر ويُنقل داخل الأرشيف ثم يُعاد تشفيره بمفتاح الجهاز الجديد.", "The device key never leaves the device by design. Data sealed with it (User Manager backups) is decrypted on the source device, carried inside the archive and re-sealed with the new device's key."),
        TransferLine("runtime", "حالة التشغيل والأعطال ورموز الإشعارات", "Runtime state, crash reports & push tokens", TransferClass.DEVICE_BOUND_EXCLUDED,
            "أعلام التشغيل وتقارير الأعطال ومؤشرات الاستيراد ورمز الإشعارات خاصة بالتثبيت الحالي ولا معنى لنقلها.", "Runtime flags, crash reports, import markers and the push token belong to this installation only.")
    )
    val EXCLUDED_PREFS = listOf("mgtik_runtime_flags", "mgtik_ops_import", "um_capabilities", "ops_alert_state", "hotspot_allowed_apps_runtime")

    /** أسماء الأعمدة السرّية لكل جدول (من الكتالوج) لتوضيح محتوى الأسرار في التقرير. */
    fun secretTables(): List<String> = ps.mgtik.hotspot.dbcenter.TableCatalog.profiles.filter { it.sensitiveColumns.isNotEmpty() }.map { it.table }
}

// ───────────── بيئة بيانات التطبيق خارج Room (قابلة للاستبدال في الاختبارات) ─────────────

interface PrefsAccess {
    fun exists(name: String): Boolean
    /** كل المفاتيح بأنواعها الأصلية (String/Int/Long/Float/Boolean/Set<String>). */
    fun dump(name: String): Map<String, Any?>
    /** استبدال كامل لمحتوى الملف (clear + put + commit). */
    fun replace(name: String, values: Map<String, Any?>)
}

interface UmVaultAccess {
    fun ids(): List<String>
    fun metaBytes(id: String): ByteArray?
    /** يفك نسخة User Manager (بمفتاح الجهاز الحالي) إلى [dest] ويُرجع بصمة SHA-256 للمحتوى الصريح. */
    fun exportPlain(id: String, dest: File): String
    fun has(id: String): Boolean
    /** يُعيد تشفير [plain] بمفتاح الجهاز الحالي ويكتب ملف الوصف. */
    fun importResealed(id: String, plain: File, meta: ByteArray?)
    fun remove(id: String)
}

interface AppDataEnvironment {
    val prefs: PrefsAccess
    /** مفتاح منطقي → مجلد فعلي. */
    val fileRoots: Map<String, File>
    val umVault: UmVaultAccess?
    /** مجلدات تُدمج عند الاستعادة بدل أن تُستبدل: يضيف ما في [current] إلى [staged]. */
    fun mergeStaged(root: String, current: File, staged: File) {}
    fun currentAccountUid(): String?
    fun appVersion(): String
    /** مجلد مؤقت قابل للكتابة لتجهيز الأرشيف/الاستعادة. */
    val workDir: File
}

// ───────────── المانيفست داخل الأرشيف (مشفّر) ─────────────

@Serializable data class ManifestDb(val db: String, val entry: String, val sha256: String, val bytes: Long, val userVersion: Int, val identityHash: String?, val rows: Map<String, Long>, val full: Boolean)
@Serializable data class ManifestPrefs(val name: String, val entry: String, val sha256: String, val keys: Int)
@Serializable data class ManifestFile(val path: String, val sha256: String, val bytes: Long)
@Serializable data class ManifestTree(val root: String, val files: List<ManifestFile>)
@Serializable data class ManifestUm(val id: String, val entry: String, val metaEntry: String?, val sha256: String, val bytes: Long)

@Serializable
data class PortableManifest(
    val format: Int,
    val createdAt: Long,
    val appVersion: String,
    val accountUid: String?,
    val label: String?,
    val groups: List<String>,
    val dbs: List<ManifestDb>,
    val prefs: List<ManifestPrefs>,
    val trees: List<ManifestTree>,
    val um: List<ManifestUm>,
    val transfer: List<TransferLine>,
    /** جداول تحوي أسراراً بنص صريح داخل الأرشيف (محمية بتشفير كلمة المرور فقط). */
    val secretTables: List<String>
) {
    val totalRows: Long get() = dbs.sumOf { it.rows.values.sum() }
    val totalFiles: Int get() = trees.sumOf { it.files.size }
}

data class PortableRequest(val password: CharArray, val groups: Set<DataGroup>, val label: String? = null)

data class PortableBackupInfo(
    val file: File,
    val header: PortableHeader,
    val sizeBytes: Long
) { val createdAt: Long get() = header.createdAt }

data class PortableRestoreRequest(val groups: Set<DataGroup>, val allowOtherAccount: Boolean = false, val confirmQueueReplay: Boolean = false)
