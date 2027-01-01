package ps.mgtik.hotspot.dbcenter

/**
 * كتالوج الجداول: مصدر الحقيقة الوحيد لدور كل جدول وحمايته وقواعد تنظيفه في مركز قاعدة البيانات.
 * كل اسم جدول/عمود هنا مطابق لكيانات Room الفعلية؛ ومع ذلك يتحقق [SqliteInspector.verifyRule] وقت التشغيل من وجود الجدول والأعمدة
 * قبل استخدام أي قاعدة (انحراف المخطط ⇒ تُعطَّل القاعدة ويُبلَّغ عنها، ولا يُنفَّذ SQL على عمود غير موجود).
 * الجداول غير المسجلة هنا تُعامل كـ«غير معروفة» ومحمية بالكامل.
 */
data class TableProfile(
    val db: DbId,
    val table: String,
    val dataClass: DataClass,
    val protection: Protection,
    val title: LText,
    val role: LText,
    /** عمود الزمن المعتمد للتصفية الزمنية في التصدير/الاحتفاظ (null = لا عمود رقمي صالح). */
    val timeColumn: String? = null,
    val timeUnit: TimeUnit = TimeUnit.MILLIS,
    /** أعمدة تحوي أسراراً (كلمات مرور…): لا تُصدَّر إلا بطلب صريح. */
    val sensitiveColumns: List<String> = emptyList(),
    /** مفتاح طبيعي لاكتشاف التكرار (قراءة فقط؛ لا حذف تلقائي للمكررات). */
    val naturalKey: List<String> = emptyList()
)

/** نوع القاعدة: بالعمر، أو إبقاء آخر N صفاً. */
enum class RuleMode { AGE, KEEP_LAST }

/**
 * قالب تنظيف جاهز. الـ SQL مبني من ثوابت فقط (لا نص مستخدم)؛ القيمة الوحيدة المتغيرة [days]/[keep] تُربط كمعامل.
 * [guardSql] شروط الأمان الثابتة (حالات نهائية، غير حرج، متزامن…) وهي جزء لا يتجزأ من القاعدة ولا تُعطَّل من الواجهة.
 */
data class CleanupRule(
    val id: String,
    val db: DbId,
    val table: String,
    val mode: RuleMode,
    val title: LText,
    val why: LText,
    val impact: LText,
    /** AGE: عمود الزمن ووحدته. KEEP_LAST: عمود الترتيب التنازلي (غالباً id). */
    val column: String,
    val unit: TimeUnit = TimeUnit.MILLIS,
    val guardSql: String? = null,
    val defaultDays: Int = 30,
    val minDays: Int = 1,
    val defaultKeep: Int = 500,
    val minKeep: Int = 50,
    /** جداول أبناء تُحذف تبعاً بالـ CASCADE (لحساب الأثر الحقيقي في المعاينة). */
    val cascadeTables: List<String> = emptyList(),
    /** أعمدة العرض في عينة المعاينة (أقدم المستهدفات). */
    val sampleColumns: List<String> = emptyList(),
    val risk: Severity = Severity.INFO,
    /** تُنشأ نسخة أمان قبل التنفيذ لهذه القاعدة (قاعدة غير قابلة لإعادة البناء). */
    val safetyBackup: Boolean = false
)

object TableCatalog {

    private fun t(
        db: DbId, table: String, c: DataClass, p: Protection, ar: String, en: String, roleAr: String, roleEn: String,
        time: String? = null, unit: TimeUnit = TimeUnit.MILLIS, sensitive: List<String> = emptyList(), key: List<String> = emptyList()
    ) = TableProfile(db, table, c, p, LText(ar, en), LText(roleAr, roleEn), time, unit, sensitive, key)

    private val M = DataClass.REBUILDABLE_MIRROR
    private val L = DataClass.TRANSIENT_LOG
    private val H = DataClass.OPERATIONAL_HISTORY
    private val W = DataClass.PENDING_WORK
    private val I = DataClass.IRREPLACEABLE
    private val P = Protection.PROTECTED
    private val G = Protection.GUARDED
    private val F = Protection.FREE
    private val CA = DbId.CACHE
    private val CO = DbId.CORE
    private val OP = DbId.OPS
    private val NW = DbId.NETWORK
    private val TE = DbId.TETHERING
    private val AC = DbId.ACCESS

    val profiles: List<TableProfile> = listOf(
        t(AC, "dac_device", I, P, "أجهزة الوصول", "Access devices", "الأجهزة المرصودة وأسماؤها", "Seen devices and names", "lastSeenMs", sensitive = listOf("mac", "ip", "username")),
        t(AC, "dac_block", I, P, "حظر الأجهزة", "Device blocks", "الحظر المطلوب وأسبابه", "Requested blocks and reasons", "createdAtMs"),
        t(AC, "dac_log", H, P, "سجل الحظر", "Block log", "تاريخ الحظر والإلغاء", "Block and unblock history", "atMs"),
        t(TE, "tether_policy", I, P, "سياسات المشاركة", "Tethering policies", "سياسات أنشأها المشغل", "Operator-created policies", "createdAtMs"),
        t(TE, "tether_policy_target", I, P, "أهداف السياسات", "Policy targets", "المستخدمون والباقات المستهدفة", "Targeted users and profiles"),
        t(TE, "tether_action_log", H, P, "سجل مكافحة المشاركة", "Tethering log", "تاريخ القرارات", "Decision history", "atMs"),
        t(TE, "tether_alert", H, P, "حالات الاشتباه", "Suspected cases", "نتائج الفحص", "Scan results", "detectedAtMs"),
        // ── الكاش (mgtik_local_cache.db) ──
        t(CA, "cached_profiles", M, G, "باقات مخزنة", "Cached profiles", "مرآة باقات السرعة من السحابة", "Mirror of speed profiles from the cloud", "cached_at"),
        t(CA, "cached_invoices", M, G, "فواتير مخزنة", "Cached invoices", "مرآة الفواتير (المصدر Firestore)", "Mirror of invoices (source: Firestore)", "cached_at"),
        t(CA, "cached_subscriptions", M, G, "اشتراكات مخزنة", "Cached subscriptions", "مرآة الاشتراكات (المصدر Firestore)", "Mirror of subscriptions (source: Firestore)", "cached_at"),
        t(CA, "local_users", M, G, "مستخدمون محليون", "Local users", "مرآة سجلات المستخدمين؛ الصفوف غير المتزامنة (PENDING/FAILED) لا تُمس", "User record mirror; unsynced rows (PENDING/FAILED) are never touched", "cached_at"),
        t(CA, "templates", M, G, "قوالب الكروت", "Card templates", "مرآة قوالب الطباعة من السحابة", "Mirror of print templates from the cloud", "lastSyncAt"),
        t(CA, "discovery_records", M, G, "سجلات الاكتشاف", "Discovery records", "اكتشافات تُعاد من مقارنة الراوتر بالسحابة", "Findings rebuilt by comparing router vs cloud", "cached_at"),
        t(CA, "um_backups", M, P, "فهرس نسخ يوزر مانجر", "UM backup index", "فهرس يُعاد من ملفات manifest؛ حذفه يُخفي النسخ دون حذفها", "Index rebuilt from manifests; deleting it hides backups without deleting them", "created_at"),
        t(CA, "router_user_snapshots", M, F, "لقطات مستخدمي الراوتر", "Router user snapshots", "لقطات استهلاك تُعاد قراءتها من الراوتر", "Usage snapshots re-read from the router", "read_at"),

        // ── الدائمة (mgtik_core.db) ──
        t(CO, "hotspot_archive", I, P, "أرشيف الهوتسبوت", "Hotspot archive", "نسخة تاريخية للمستخدمين المحذوفين (لا تُعوَّض)", "Historical copy of deleted users (irreplaceable)", "archived_at", sensitive = listOf("password", "user_json"), key = listOf("router_key", "router_row_id")),
        t(CO, "user_archive_snapshots", I, P, "أرشيف يوزر مانجر", "UM archive snapshots", "لقطات تاريخية لمستخدمي يوزر مانجر (لا تُعوَّض)", "Historical snapshots of User Manager users (irreplaceable)", "archived_at", key = listOf("original_record_uuid", "archive_type")),
        t(CO, "batch", H, G, "الدفعات", "Batches", "سجل موحد لدفعات الهوتسبوت ويوزر مانجر", "Unified log of Hotspot and User Manager batches", "updated_at"),
        t(CO, "batch_saga", H, G, "ساغا التوليد", "Generation saga", "امتداد 1:1 للدفعة (مفتاح idempotency وحالة الخطوات)", "1:1 extension of a batch (idempotency key and step state)", "completed_at"),
        t(CO, "batch_item", H, G, "عناصر الدفعات", "Batch items", "الكروت المولدة داخل كل دفعة", "Vouchers generated in each batch", sensitive = listOf("password")),
        t(CO, "form_favorites", I, P, "مفضلات النماذج", "Form favorites", "إعدادات نماذج محفوظة من المستخدم", "User-saved form presets", "updated_at"),
        t(CO, "customer", I, P, "العملاء", "Customers", "ملفات العملاء", "Customer profiles"),
        t(CO, "customer_note", I, P, "ملاحظات العملاء", "Customer notes", "ملاحظات مرتبطة بالعميل", "Notes attached to customers"),
        t(CO, "customer_tag", I, P, "وسوم العملاء", "Customer tags", "وسوم مرتبطة بالعميل", "Tags attached to customers"),
        t(CO, "customer_ticket", I, P, "فهرس تذاكر العملاء", "Customer ticket index", "فهرس تذاكر الدعم (بلا FK عمداً)", "Support ticket index (intentionally no FK)", "last_message_at"),
        t(CO, "support_topic", I, P, "أنواع المشكلات", "Support topics", "أنواع مشكلات قابلة للتعديل", "Editable issue topics", "updated_at"),
        t(CO, "reply_category", I, P, "فئات الردود", "Reply categories", "تصنيف قوالب الردود", "Reply template categories"),
        t(CO, "reply_template", I, P, "قوالب الردود", "Reply templates", "قوالب ردود الدعم", "Support reply templates"),
        t(CO, "reply_template_variant", I, P, "صيغ القوالب", "Template variants", "صيغ بديلة لقالب الرد", "Alternative wording of reply templates"),
        t(CO, "support_event", H, P, "أحداث الدعم", "Support events", "أحداث استخدام أدوات الدعم", "Support tool usage events", "at"),
        t(CO, "bulk_batch", H, P, "رسائل جماعية", "Bulk message batches", "دفعات الإرسال الجماعي", "Bulk send batches", "created_at"),
        t(CO, "bulk_item", H, P, "عناصر الرسائل الجماعية", "Bulk message items", "عناصر الإرسال الجماعي", "Bulk send items"),
        t(CO, "offline_command", W, P, "طابور الأوامر دون اتصال", "Offline command queue", "أوامر لم تُرسل بعد: فقدها يضيّع عملاً حقيقياً", "Commands not yet sent: losing them loses real work", "created_at"),
        t(CO, "notification_event", L, G, "الإشعارات", "Notification events", "إشعارات التطبيق؛ غير المتزامنة والحرجة محمية", "App notifications; unsynced and critical ones are protected", "occurred_at"),
        t(CO, "usage_checkpoint", L, G, "نقاط قياس الاستهلاك", "Usage checkpoints", "نقاط مؤقتة لحساب الفرق بين القراءات", "Temporary checkpoints for delta computation", "last_seen_at"),
        t(CO, "usage_bucket", H, P, "تجميعات الاستهلاك", "Usage buckets", "تجميع ساعي/يومي؛ سياسته في UsageDao.applyCollection", "Hourly/daily aggregates; policy lives in UsageDao.applyCollection"),
        t(CO, "usage_state", W, P, "حالة جامع الاستهلاك", "Usage collector state", "صف حالة واحد للجامع", "Single state row for the collector"),
        t(CO, "ad_template", I, P, "قوالب الإعلانات", "Ad templates", "قوالب إعلانات أنشأها المستخدم (عامة لكل الرواترات)", "User-created ad templates (shared across routers)", "updated_at"),
        t(CO, "ad_record", I, P, "الإعلانات", "Ads", "إعدادات الإعلانات وحالة تثبيتها على الراوتر", "Ad config and install state on the router", "updated_at"),
        t(CO, "um_db_operation", H, G, "سجل عمليات يوزر مانجر", "UM operation log", "تاريخ نسخ/استعادة قاعدة يوزر مانجر على الراوتر", "History of router UM backup/restore operations", "started_at"),
        t(CO, "audit_log", L, G, "سجل التدقيق", "Audit log", "من فعل ماذا ومتى؛ WARNING وما فوق يُحتفظ به", "Who did what; WARNING and above are retained", "occurred_at"),
        t(CO, "cleanup_run", H, G, "عمليات التنظيف", "Cleanup runs", "سجل العمليات ونتائجها", "Cleanup history and results", "started_at"),
        t(CO, "cleanup_run_item", H, G, "عناصر التنظيف", "Cleanup run items", "نتيجة كل عنصر", "Per-item outcome", sensitive = listOf("label")),
        t(CO, "hs_user_evidence", H, G, "أدلة مستخدمي الهوتسبوت", "Hotspot user evidence", "تاريخ الإنشاء وآخر مشاهدة", "Creation and last-seen times", "last_seen_at", sensitive = listOf("username")),
        t(CO, "router_log_event", H, G, "أرشيف سجل الراوتر", "Router log archive", "سطور السجل قبل مسحها من الراوتر؛ المهمة محمية", "Router log lines saved before clearing; important ones are kept", "archived_at", sensitive = listOf("message")),
        t(CO, "sw_port_doc", I, P, "توثيق المنافذ", "Port documentation", "توثيق يدوي لمنافذ السويتش (لا يُعوَّض)", "Manual switch port documentation (irreplaceable)", "updated_at"),
        t(CO, "sw_port_doc_history", I, P, "سجل تغيير التوثيق", "Port documentation history", "تغييرات التوثيق اليدوي", "Changes to manual documentation", "at"),
        t(CO, "sw_event", H, P, "أحداث السويتش", "Switching events", "أحداث المنافذ وMAC وSTP؛ تُحفظ 30 يوماً", "Port, MAC and STP events; kept 30 days", "at"),
        t(CO, "sw_mac", H, P, "مواضع MAC", "MAC positions", "آخر منفذ لكل MAC؛ تُحفظ 90 يوماً", "Last port per MAC; kept 90 days", "last_seen"),
        t(CO, "nd_device", I, P, "الأجهزة المكتشفة", "Discovered devices", "اكتشاف الشبكة", "Network discovery", "last_seen", sensitive = listOf("mac", "primary_ip")),
        t(CO, "nd_evidence", H, G, "أدلة التعرف", "Identification evidence", "اكتشاف الشبكة", "Network discovery", "observed_at", sensitive = listOf("value", "raw")),
        t(CO, "nd_event", H, G, "تغيّرات الأجهزة", "Device changes", "اكتشاف الشبكة", "Network discovery", "at"),
        t(CO, "nd_run", H, G, "جولات الاكتشاف", "Discovery runs", "اكتشاف الشبكة", "Network discovery", "started_at"),
        t(CO, "nd_registry", I, P, "الأجهزة المسجلة", "Registered devices", "اكتشاف الشبكة", "Network discovery", "adopted_at"),
        t(CO, "nd_presence", H, G, "حضور الأجهزة", "Device presence", "اكتشاف الشبكة", "Network discovery", "updated_at"),
        t(CO, "nd_outage", H, G, "سجل الانقطاعات", "Outage history", "اكتشاف الشبكة", "Network discovery", "started_at"),

        t(CO, "router_script", I, P, "مكتبة السكربتات", "Script library", "سكربتات الراوتر وبياناتها المحلية", "Router scripts and their local metadata", "updated_at", sensitive = listOf("content", "router_content", "notes")),
        t(CO, "router_script_history", I, P, "سجل تعديل السكربتات", "Script history", "النسخ السابقة من المحتوى", "Previous script contents", "at", sensitive = listOf("content")),

        t(NW, "net_event", H, G, "أحداث الشبكة", "Network events", "انقطاعات WAN وإجراءات LAN والفحوص", "WAN outages, LAN actions and checks", "atMs"),
        t(NW, "net_device", H, G, "أجهزة الشبكة المحفوظة", "Saved network devices", "أول وآخر ظهور للأجهزة", "First and last seen devices", "lastSeenMs", sensitive = listOf("mac", "ip", "name")),

        // ── العمليات (mgtik_ops.db) ──
        t(OP, "ops_events", L, G, "أحداث التشخيص", "Diagnostic events", "أحداث التشخيص عالية الحجم", "High-volume diagnostic events", "timestamp_ms", sensitive = listOf("request_body", "response_body", "stack_trace")),
        t(OP, "terminal_history", L, F, "سجل Terminal", "Terminal history", "أوامر Terminal المنفذة", "Executed terminal commands", "started_at"),
        t(OP, "terminal_snippets", I, P, "مقتطفات Terminal", "Terminal snippets", "مقتطفات يحفظها المستخدم يدوياً", "Snippets saved by the user", "created_at"),
        t(OP, "terminal_schedules", I, P, "جداول أوامر Terminal", "Terminal schedules", "أوامر مجدولة أنشأها المستخدم (إعداد لا سجل)", "User-created scheduled commands (configuration, not a log)", "created_at"),
        t(OP, "ops_issues", H, G, "المشكلات المجمعة", "Grouped issues", "ملخصات المشكلات وحالتها (RESOLVED يحددها المطوّر يدوياً)", "Issue summaries and states (RESOLVED is set manually)", "last_seen_ms"),
        t(OP, "ops_issue_versions", H, G, "نسخ المشكلات", "Issue versions", "عدّاد ظهور المشكلة لكل إصدار تطبيق", "Per-app-version occurrence counts"),
        t(OP, "ops_issue_timeline", H, G, "خط زمن المشكلات", "Issue timeline", "تاريخ تغيّر حالات المشكلة", "Issue status change history", "timestamp_ms")
    )

    private val byKey = profiles.associateBy { it.db to it.table }

    fun profile(db: DbId, table: String): TableProfile? = byKey[db to table]
    fun profilesOf(db: DbId): List<TableProfile> = profiles.filter { it.db == db }

    private const val DAY = 24L * 60 * 60 * 1000
    /** ERROR=3 في OpsSeverity: ما دونه يخضع للاحتفاظ القصير (مطابق لـ OpsRetentionPolicy.keepLongFrom). */
    private const val OPS_KEEP_LONG_FROM = 3

    val rules: List<CleanupRule> = listOf(
        CleanupRule(
            "core.audit_info", CO, "audit_log", RuleMode.AGE,
            LText("سجل التدقيق الإعلامي القديم", "Old informational audit entries"),
            LText("سجلات بخطورة INFO تجاوزت مدة الاحتفاظ؛ التحذيرات والأخطاء تبقى.", "INFO entries past retention; warnings and errors stay."),
            LText("تقليص سجل التدقيق دون فقد أي حدث مهم.", "Shrinks the audit log without losing important events."),
            "occurred_at", guardSql = "severity = 'INFO'", defaultDays = 90, minDays = 7, sampleColumns = listOf("occurred_at", "action", "severity"), safetyBackup = true
        ),
        CleanupRule(
            "core.notifications_done", CO, "notification_event", RuleMode.AGE,
            LText("إشعارات قديمة متزامنة", "Old synced notifications"),
            LText("إشعارات غير حرجة تمت مزامنتها وتجاوزت مدة الاحتفاظ. غير المتزامنة تنتظر الرفع فلا تُحذف.", "Non-critical notifications already synced and past retention. Unsynced ones await upload and are kept."),
            LText("تحرير مساحة؛ لا أثر وظيفي.", "Frees space; no functional impact."),
            "occurred_at", guardSql = "level != 'CRITICAL' AND synced = 1", defaultDays = 30, minDays = 7, sampleColumns = listOf("occurred_at", "level", "title")
        ),
        CleanupRule(
            "core.usage_checkpoints", CO, "usage_checkpoint", RuleMode.AGE,
            LText("نقاط قياس مسوّاة", "Settled usage checkpoints"),
            LText("نقاط انتهى حسابها (settled) ولم تُشاهد منذ مدة.", "Checkpoints already settled and unseen for a while."),
            LText("لا أثر على الإحصاءات المجمّعة.", "No effect on aggregated statistics."),
            "last_seen_at", guardSql = "settled = 1", defaultDays = 2, minDays = 1, sampleColumns = listOf("last_seen_at", "username")
        ),
        CleanupRule(
            "core.router_log_normal", CO, "router_log_event", RuleMode.AGE,
            LText("سطور سجل راوتر عادية قديمة", "Old routine router log lines"),
            LText("السطور العادية في الأرشيف الأقدم من مدة الاحتفاظ. الأحداث المهمة لا تُمس.", "Routine archived lines past retention. Important events are never touched."),
            LText("تحرير مساحة؛ تُفقد السطور العادية القديمة.", "Frees space; old routine lines are lost."),
            "archived_at", guardSql = "importance = 'NORMAL'", defaultDays = 90, minDays = 30,
            sampleColumns = listOf("archived_at", "topics", "importance")
        ),
        CleanupRule(
            "core.batches_finished", CO, "batch", RuleMode.AGE,
            LText("دفعات منتهية قديمة", "Old finished batches"),
            LText("دفعات COMPLETED/FAILED/CANCELLED أقدم من مدة الاحتفاظ. الجارية لا تُمس. كروتها وساغاتها تُحذف معها (CASCADE).", "COMPLETED/FAILED/CANCELLED batches past retention. Running ones are untouched. Their items and sagas go with them (CASCADE)."),
            LText("تحرير مساحة؛ يفقد سجل الدفعات القديمة وكلمات مرور كروتها.", "Frees space; old batch history and voucher passwords are lost."),
            "updated_at", guardSql = "run_status IN ('COMPLETED', 'FAILED', 'CANCELLED')", defaultDays = 180, minDays = 30,
            cascadeTables = listOf("batch_saga", "batch_item"), sampleColumns = listOf("updated_at", "source", "profile", "run_status", "requested"),
            risk = Severity.WARNING, safetyBackup = true
        ),
        CleanupRule(
            "core.um_operations", CO, "um_db_operation", RuleMode.AGE,
            LText("سجل عمليات UM القديم", "Old UM operation log"),
            LText("سجل تاريخي لعمليات نسخ/استعادة قاعدة يوزر مانجر على الراوتر.", "History of router-side UM backup/restore operations."),
            LText("تقليص السجل؛ لا أثر على النسخ نفسها.", "Shrinks the log; backups themselves are unaffected."),
            "started_at", guardSql = "result != 'RUNNING'", defaultDays = 180, minDays = 30, sampleColumns = listOf("started_at", "type", "result")
        ),
        CleanupRule(
            "ops.events_old", OP, "ops_events", RuleMode.AGE,
            LText("أحداث تشخيص عادية قديمة", "Old normal diagnostic events"),
            LText("أحداث أقل من ERROR تجاوزت 7 أيام؛ الأخطاء والحرجة لها مدة أطول عبر OpsRetentionPolicy.", "Events below ERROR older than 7 days; errors and criticals keep longer via OpsRetentionPolicy."),
            LText("أكبر مصدر نمو عادةً؛ لا أثر وظيفي.", "Usually the biggest growth source; no functional impact."),
            "timestamp_ms", guardSql = "severity < $OPS_KEEP_LONG_FROM", defaultDays = 7, minDays = 1, sampleColumns = listOf("timestamp_ms", "source", "operation", "severity")
        ),
        CleanupRule(
            "ops.events_errors_old", OP, "ops_events", RuleMode.AGE,
            LText("أحداث الأخطاء القديمة", "Old error events"),
            LText("أحداث ERROR/CRITICAL تجاوزت مدة الاحتفاظ الطويلة.", "ERROR/CRITICAL events past long retention."),
            LText("تفقد تفاصيل أخطاء قديمة؛ ملخصات المشكلات تبقى.", "Loses old error details; issue summaries stay."),
            "timestamp_ms", guardSql = "severity >= $OPS_KEEP_LONG_FROM", defaultDays = 30, minDays = 14, sampleColumns = listOf("timestamp_ms", "operation", "error_code"), risk = Severity.WARNING
        ),
        CleanupRule(
            "ops.terminal_history", OP, "terminal_history", RuleMode.KEEP_LAST,
            LText("سجل Terminal الزائد", "Excess terminal history"),
            LText("يُبقي آخر N أمراً ويحذف الأقدم.", "Keeps the last N commands and drops older ones."),
            LText("لا أثر على المقتطفات المحفوظة.", "Saved snippets are unaffected."),
            "id", defaultKeep = 500, minKeep = 50, sampleColumns = listOf("started_at", "command", "status")
        ),
        CleanupRule(
            "ops.issues_resolved", OP, "ops_issues", RuleMode.AGE,
            LText("مشكلات محلولة قديمة", "Old resolved issues"),
            LText("مشكلات حالتها RESOLVED لم تظهر منذ مدة. الجديدة/المتكررة/قيد التحقيق لا تُمس.", "Issues in RESOLVED state not seen for a while. New/recurring/investigating ones are untouched."),
            LText("يفقد تاريخ المشكلة وملاحظاتها؛ تُحذف نسخها وخط زمنها اليتيم تبعاً.", "Loses issue history and notes; orphan versions and timeline are removed with it."),
            "last_seen_ms", guardSql = "status = 'RESOLVED'", defaultDays = 90, minDays = 30, sampleColumns = listOf("last_seen_ms", "title", "occurrences"), risk = Severity.WARNING
        ),
        CleanupRule(
            "cache.router_snapshots", CA, "router_user_snapshots", RuleMode.AGE,
            LText("لقطات راوتر قديمة", "Old router snapshots"),
            LText("لقطات تُعاد قراءتها من الراوتر؛ مطابقة لسياسة LocalCacheManager (30 يوماً).", "Re-read from the router; matches LocalCacheManager (30 days)."),
            LText("لا فقد: تُعاد عند القراءة التالية.", "No loss: refetched on next read."),
            "read_at", defaultDays = 30, minDays = 7, sampleColumns = listOf("read_at", "customer", "profile")
        ),
        CleanupRule(
            "cache.discovery_stale", CA, "discovery_records", RuleMode.AGE,
            LText("اكتشافات مخزنة قديمة", "Stale cached discoveries"),
            LText("سجلات اكتشاف تُعاد من المقارنة التالية.", "Discovery rows are recomputed by the next comparison."),
            LText("لا فقد بعد المزامنة التالية.", "No loss after the next sync."),
            "cached_at", defaultDays = 30, minDays = 7, sampleColumns = listOf("cached_at", "type", "status")
        ),
        CleanupRule(
            "cache.local_users_stale", CA, "local_users", RuleMode.AGE,
            LText("مستخدمون مخزنون قدامى (متزامنون)", "Stale cached users (synced)"),
            LText("صفوف مرآة متزامنة (SYNCED) لم تُحدَّث منذ مدة. PENDING/FAILED لا تُحذف أبداً لأنها قد تحوي كتابة لم تُرفع.", "Synced mirror rows not refreshed for a while. PENDING/FAILED are never deleted: they may hold unpushed writes."),
            LText("قد يتطلب عرضها دون اتصال مزامنة جديدة.", "Offline display may need a fresh sync."),
            "cached_at", guardSql = "sync_status = 'SYNCED'", defaultDays = 60, minDays = 14, sampleColumns = listOf("cached_at", "router_username", "status"), risk = Severity.WARNING
        )
    )

    private val ruleById = rules.associateBy { it.id }
    fun rule(id: String): CleanupRule? = ruleById[id]
    fun rulesOf(db: DbId): List<CleanupRule> = rules.filter { it.db == db }

    /** تحويل عدد الأيام إلى قيمة القطع بوحدة العمود. */
    fun cutoff(unit: TimeUnit, days: Int, nowMs: Long): Long = when (unit) {
        TimeUnit.MILLIS -> nowMs - days * DAY
        TimeUnit.EPOCH_SECONDS -> (nowMs - days * DAY) / 1000
        TimeUnit.DAY_NUMBER -> (nowMs - days * DAY) / DAY
    }
}
