package ps.mgtik.hotspot.dbcenter.portable

import kotlinx.coroutines.yield
import ps.mgtik.hotspot.dbcenter.*
import java.io.File
import java.util.zip.ZipFile

data class TreePlan(val root: String, val incomingFiles: Int, val incomingBytes: Long, val existingFiles: Int)

data class PortableRestorePlan(
    val manifest: PortableManifest,
    val groups: Set<DataGroup>,
    val dbPlans: List<DbRestorePlan>,
    val prefs: List<String>,
    val trees: List<TreePlan>,
    val umIncoming: Int,
    val umAlreadyPresent: Int,
    val blockers: List<LText>,
    val warnings: List<LText>,
    val needsAccountConfirm: Boolean,
    val queueRows: Long,
    val transfer: List<TransferLine>
) {
    val canRestore: Boolean get() = blockers.isEmpty() && (dbPlans.isNotEmpty() || prefs.isNotEmpty() || trees.isNotEmpty() || umIncoming > 0)
}

data class PortableRestoreResult(
    val restoredTables: Map<DbId, List<String>>, val rows: Long, val files: Int, val prefsFiles: Int, val umAdded: Int, val umSkipped: Int,
    val safetyBackupIds: List<String>, val durationMs: Long, val restartRecommended: Boolean
)

/**
 * استعادة النسخة المحمولة: «كما كانت» وبذرّية كلية على مستوى العملية:
 *  1. تخطيط كامل بلا أي تغيير (مخطط كل قاعدة، العلاقات، الحساب، الطابور، المساحة).
 *  2. نسخة حماية لكل قاعدة متأثرة.
 *  3. التطبيق بترتيب يجعل الخطوات الأرخص تراجعاً أولاً: الملفات (تبديل مجلد بإعادة تسمية) ← نسخ User Manager (إضافة فقط) ← التفضيلات ←
 *     قواعد البيانات (كل واحدة معاملة ذرّية). أي فشل ⇒ تراجع شامل: القواعد المطبّقة تُعاد من نسخ الحماية، والمجلدات تُعاد، والتفضيلات تُعاد.
 *  4. المعرّفات والعلاقات وحالات الصفوف والتواريخ تُنسخ حرفياً (INSERT…SELECT على الأعمدة نفسها بلا إعادة توليد).
 *  لا شيء يُحذف نهائياً فوراً: المجلدات القديمة تُنقل إلى مجلد الأمان 7 أيام.
 */
class PortableRestoreEngine(
    private val dbs: ManagedDatabases,
    private val local: LocalBackupEngine,
    private val localRestore: LocalRestoreEngine,
    private val env: AppDataEnvironment,
    private val safetyRoot: File,
    private val upgraders: SchemaUpgraders = SchemaUpgraders.ADDITIVE,
    private val clock: () -> Long = { System.currentTimeMillis() }
) {
    private val inspector = SqliteInspector()
    private companion object { const val APP_PREFS = "mgtik_app_prefs"; const val LAST_UID_KEY = "last_signed_in_uid" }

    fun plan(opened: PortableBackupEngine.Opened, request: PortableRestoreRequest): PortableRestorePlan {
        val m = opened.manifest
        val blockers = ArrayList<LText>(); val warnings = ArrayList<LText>()
        val available = m.groups.mapNotNull { n -> DataGroup.entries.firstOrNull { it.name == n } }.toSet()
        val groups = request.groups.intersect(available)
        if (groups.isEmpty()) blockers += LText("لا توجد مجموعات مختارة موجودة في هذه النسخة.", "None of the selected groups exist in this backup.")

        val myUid = env.currentAccountUid()
        var needsAccount = false
        if (m.accountUid != null) {
            if (myUid == null) blockers += LText("سجّل الدخول إلى حسابك على هذا الجهاز قبل الاستعادة.", "Sign in on this device before restoring.")
            else if (myUid != m.accountUid) {
                needsAccount = true
                if (!request.allowOtherAccount) blockers += LText("هذه النسخة أُخذت من حساب سحابي مختلف عن الحساب الحالي؛ استعادتها قد تخلط بيانات حسابين. أكّد صراحةً إن كان ذلك مقصوداً.", "This backup comes from a different cloud account than the current one; restoring it may mix two accounts' data. Confirm explicitly if intended.")
                else warnings += LText("تستعيد بيانات حساب مختلف عن الحساب الحالي (مؤكَّد من المستخدم).", "Restoring data of a different account than the signed-in one (confirmed by the user).")
            }
        }
        if (m.appVersion != env.appVersion()) warnings += LText("أُنشئت بإصدار تطبيق ${m.appVersion} والحالي ${env.appVersion()}؛ يُحكم التوافق بمخطط كل قاعدة أدناه.", "Created with app version ${m.appVersion}; current is ${env.appVersion()}. Compatibility is decided per database schema below.")

        // قواعد البيانات
        val dbPlans = ArrayList<DbRestorePlan>()
        var queueRows = 0L
        var scheduleRows = 0L
        ZipFile(opened.zipFile).use { z ->
            for (md in m.dbs.sortedBy { restoreOrder(it.db) }) {
                val db = DbId.entries.first { it.name == md.db }
                val wanted = groups.flatMap { it.tables[db].orEmpty() }.filter { md.rows.containsKey(it) }
                if (wanted.isEmpty()) continue
                val tmp = File(opened.work, "plan-${md.db}.sqlite")
                z.getInputStream(z.getEntry(md.entry)).use { i -> tmp.outputStream().buffered().use { o -> i.copyTo(o) } }
                val src = SnapshotSource(db, tmp, md.rows, md.identityHash, md.userVersion, md.full && wanted.size == md.rows.size)
                dbPlans += localRestore.planFor(src, wanted, upgraders)
                tmp.delete()
                if (db == DbId.CORE) queueRows = md.rows["offline_command"] ?: 0L
                if (db == DbId.OPS) scheduleRows = md.rows["terminal_schedules"] ?: 0L
            }
        }
        dbPlans.forEach { p -> p.blockers.forEach { blockers += LText("${p.db.fileName}: ${it.ar}", "${p.db.fileName}: ${it.en}") }; p.warnings.forEach { warnings += LText("${p.db.fileName}: ${it.ar}", "${p.db.fileName}: ${it.en}") } }

        if (DataGroup.CORE_QUEUE in groups && queueRows > 0) warnings += LText(
            "الطابور يحوي $queueRows أمراً معلّقاً سيُنفَّذ من هذا الجهاز بعد الاستعادة. إن كان الجهاز القديم ما زال يعمل فقد تُنفَّذ الأوامر مرتين على الراوتر؛ عطّل الجهاز القديم أو أكّد أنك تقبل ذلك.",
            "The queue holds $queueRows pending commands that this device will execute after restore. If the old device is still running they could run twice on the router; stop the old device or confirm you accept this.")

        if (DataGroup.OPS_ALL in groups && scheduleRows > 0) warnings += LText(
            "النسخة تحوي $scheduleRows أمر Terminal مجدولاً؛ ما كان منها مفعّلاً سيعمل من هذا الجهاز على الراوتر بعد الاستعادة. راجع تبويب الجداول وعطّل ما لا تريده، وعطّل الجهاز القديم لتفادي التنفيذ المزدوج.",
            "The backup holds $scheduleRows scheduled terminal commands; enabled ones will run from this device against the router after restore. Review the schedules and disable what you do not want, and stop the old device to avoid double runs.")

        // الملفات والتفضيلات والنسخ
        val trees = m.trees.filter { t -> groups.any { t.root in it.fileRoots } }.map { t ->
            TreePlan(t.root, t.files.size, t.files.sumOf { it.bytes }, env.fileRoots[t.root]?.walkTopDown()?.count { it.isFile } ?: 0)
        }
        trees.filter { env.fileRoots[it.root] == null }.forEach { blockers += LText("مجلد غير معروف في هذا الإصدار: ${it.root}", "Folder unknown to this app version: ${it.root}") }
        val prefs = m.prefs.map { it.name }.filter { n -> groups.any { n in it.prefs } }
        val umGroup = DataGroup.UM_BACKUPS in groups && env.umVault != null
        val umPresent = if (umGroup) m.um.count { env.umVault!!.has(it.id) } else 0
        val umIncoming = if (umGroup) m.um.size - umPresent else 0
        if (umGroup && umPresent > 0) warnings += LText("$umPresent نسخة يوزر مانجر موجودة أصلاً على هذا الجهاز وستبقى كما هي (لا استبدال ولا حذف).", "$umPresent User Manager backups already exist on this device and are kept as they are (no overwrite, no delete).")

        if (trees.any { it.root == "broadband" }) warnings += LText(
            "بيانات مشتركي البرودباند تُدمج مع الموجود على هذا الجهاز ولا تستبدله. تواريخ الاشتراك تُؤخذ من الراوتر عند أول اتصال.",
            "Broadband subscriber data is merged with what is on this device, not replaced. Subscription dates are taken from the router on first connection.")

        // المساحة: نسخ حماية + مجلد عمل
        val need = dbPlans.sumOf { dbs[it.db].file.length() } * 2 + m.dbs.sumOf { it.bytes } * 2 + trees.sumOf { it.incomingBytes } * 2 + m.um.sumOf { it.bytes } + 32L * 1024 * 1024
        if (opened.work.usableSpace < need) blockers += LText("المساحة الحرة لا تكفي (يلزم نحو ${need / 1024 / 1024} MB).", "Not enough free space (about ${need / 1024 / 1024} MB needed).")

        return PortableRestorePlan(m, groups, dbPlans, prefs, trees, umIncoming, umPresent, blockers, warnings, needsAccount, queueRows, m.transfer)
    }

    private fun restoreOrder(db: String) = when (db) { "CORE" -> 0; "OPS" -> 1; else -> 2 }

    suspend fun execute(opened: PortableBackupEngine.Opened, plan: PortableRestorePlan, request: PortableRestoreRequest, report: (DbProgress) -> Unit = {}): PortableRestoreResult {
        if (!plan.canRestore) throw DbCenterException(DbCenterException.Code.BLOCKED_BY_POLICY, plan.blockers.firstOrNull()?.en ?: "nothing to restore")
        if (plan.queueRows > 0 && DataGroup.CORE_QUEUE in plan.groups && !request.confirmQueueReplay)
            throw DbCenterException(DbCenterException.Code.BLOCKED_BY_POLICY, "pending-queue replay not confirmed")
        val started = clock()
        val m = plan.manifest
        val safetyDir = File(safetyRoot, "restore-$started").apply { mkdirs() }

        // 1) نسخ الحماية للقواعد المتأثرة
        val safety = LinkedHashMap<DbId, LocalBackupRecord>()
        for (p in plan.dbPlans) {
            report(DbProgress("safety-backup", db = p.db))
            val tables = p.tables.filter { it.schemaCompatible }.map { it.table }
            try { safety[p.db] = local.create(p.db, BackupKind.SAFETY_BEFORE_RESTORE, tables, note = "before portable restore") }
            catch (e: Exception) { throw DbCenterException(DbCenterException.Code.BLOCKED_BY_POLICY, "safety backup failed, restore cancelled: ${e.message}", e) }
        }

        val swaps = ArrayList<Triple<File, File, File>>()          // root, oldAside, newDir
        val umAdded = ArrayList<String>()
        val prefsBefore = LinkedHashMap<String, Map<String, Any?>>()   // فقط ما طُبّق فعلاً (يُسجَّل بعد نجاح replace)
        val appliedDbs = ArrayList<DbRestorePlan>()
        var rows = 0L; var files = 0; var umSkipped = 0
        val restored = LinkedHashMap<DbId, List<String>>()
        try {
            ZipFile(opened.zipFile).use { z ->
                // 2) الملفات: تجهيز ثم تبديل
                for (t in plan.trees) {
                    report(DbProgress("restore:files:${t.root}", db = null))
                    val mt = m.trees.first { it.root == t.root }; val root = env.fileRoots.getValue(t.root)
                    val staged = File(root.path + ".restore_new"); staged.deleteRecursively(); staged.mkdirs()
                    for (f in mt.files) {
                        val dest = EntryNames.resolveInside(staged, f.path); dest.parentFile?.mkdirs()
                        z.getInputStream(z.getEntry(EntryNames.file(t.root, f.path))).use { i -> dest.outputStream().buffered().use { o -> i.copyTo(o) } }
                        if (Hashing.sha256(dest) != f.sha256) throw DbCenterException(DbCenterException.Code.VERIFY_FAILED, "staged file digest mismatch: ${f.path}")
                        files++
                    }
                    env.mergeStaged(t.root, root, staged)
                    val aside = File(root.path + ".restore_old"); aside.deleteRecursively()
                    if (root.exists() && !root.renameTo(aside)) throw DbCenterException(DbCenterException.Code.ROLLED_BACK, "could not move aside ${t.root}")
                    if (!staged.renameTo(root)) { if (aside.exists()) aside.renameTo(root); throw DbCenterException(DbCenterException.Code.ROLLED_BACK, "could not install ${t.root}") }
                    swaps += Triple(root, aside, staged); yield()
                }
                // 3) نسخ User Manager (إضافة فقط)
                if (DataGroup.UM_BACKUPS in plan.groups) env.umVault?.let { vault ->
                    for (u in m.um) {
                        if (vault.has(u.id)) { umSkipped++; continue }
                        val tmp = File(opened.work, "um-restore.tmp")
                        z.getInputStream(z.getEntry(u.entry)).use { i -> tmp.outputStream().buffered().use { o -> i.copyTo(o) } }
                        if (Hashing.sha256(tmp) != u.sha256) { tmp.delete(); throw DbCenterException(DbCenterException.Code.VERIFY_FAILED, "UM backup digest mismatch: ${u.id}") }
                        val meta = u.metaEntry?.let { me -> z.getInputStream(z.getEntry(me)).use { it.readBytes() } }
                        vault.importResealed(u.id, tmp, meta); umAdded += u.id; tmp.delete(); yield()
                    }
                }
                // 4) التفضيلات
                for (name in plan.prefs) {
                    val mp = m.prefs.first { it.name == name }
                    var incoming = PrefsCodec.decode(z.getInputStream(z.getEntry(mp.entry)).use { it.readBytes() }.toString(Charsets.UTF_8))
                    // الحساب الحالي هو مالك البيانات بعد الاستعادة: لا نترك «آخر حساب» القديم فيمسح التطبيق الكاش عند الدخول التالي
                    if (name == APP_PREFS) env.currentAccountUid()?.let { uid -> incoming = incoming + (LAST_UID_KEY to uid) }
                    val before = env.prefs.dump(name)
                    env.prefs.replace(name, incoming)
                    prefsBefore[name] = before
                    if (env.prefs.dump(name).keys != incoming.keys) throw DbCenterException(DbCenterException.Code.VERIFY_FAILED, "preferences verification failed for $name")
                }
                // 5) قواعد البيانات (كل قاعدة معاملة ذرّية)
                for (p in plan.dbPlans) {
                    val md = m.dbs.first { it.db == p.db.name }
                    val tables = p.tables.filter { it.schemaCompatible }.map { it.table }
                    val tmp = File(opened.work, "apply-${md.db}.sqlite")
                    z.getInputStream(z.getEntry(md.entry)).use { i -> tmp.outputStream().buffered().use { o -> i.copyTo(o) } }
                    try {
                        val applied = localRestore.applyAtomic(p.db, tmp, tables, md.rows, report)
                        rows += applied.rows; appliedDbs += p; restored[p.db] = tables
                    } finally { tmp.delete() }
                }
            }
        } catch (e: Exception) {
            val problems = rollback(appliedDbs, safety, swaps, umAdded, prefsBefore)
            val detail = if (problems.isEmpty()) "all changes were rolled back" else "ROLLBACK INCOMPLETE: ${problems.joinToString("; ")} — safety backups: ${safety.values.joinToString { it.id }}"
            if (e is kotlinx.coroutines.CancellationException) throw e
            throw DbCenterException(DbCenterException.Code.ROLLED_BACK, "restore failed: ${e.message}; $detail", e)
        }
        // اعتماد: المجلدات القديمة إلى مجلد الأمان (لا حذف فوري)
        swaps.forEach { (root, aside, _) -> if (aside.exists()) moveInto(aside, File(safetyDir, root.name)) }
        return PortableRestoreResult(restored, rows, files, plan.prefs.size, umAdded.size, umSkipped, safety.values.map { it.id }, clock() - started, restartRecommended = true)
    }

    private fun moveInto(src: File, dest: File) { if (!src.renameTo(dest)) { src.copyRecursively(dest, overwrite = true); src.deleteRecursively() } }

    /** تراجع شامل بأفضل جهد؛ يُرجع قائمة بما تعذّر (فارغة = نجح كل شيء). */
    private suspend fun rollback(
        appliedDbs: List<DbRestorePlan>, safety: Map<DbId, LocalBackupRecord>, swaps: List<Triple<File, File, File>>, umAdded: List<String>, prefsBefore: Map<String, Map<String, Any?>>
    ): List<String> {
        val problems = ArrayList<String>()
        for (p in appliedDbs.reversed()) {
            val rec = safety[p.db] ?: continue
            try {
                val plain = local.openPlain(rec)
                try { localRestore.applyAtomic(p.db, plain, p.tables.filter { it.schemaCompatible }.map { it.table }, rec.rowsByTable) } finally { local.shred(plain) }
            } catch (e: Exception) { problems += "db ${p.db.fileName}: ${e.message}" }
        }
        prefsBefore.forEach { (n, v) -> runCatching { env.prefs.replace(n, v) }.onFailure { problems += "prefs $n: ${it.message}" } }
        umAdded.forEach { id -> runCatching { env.umVault?.remove(id) }.onFailure { problems += "um $id: ${it.message}" } }
        for ((root, aside, staged) in swaps.reversed()) {
            try {
                root.deleteRecursively()
                if (aside.exists() && !aside.renameTo(root)) problems += "dir ${root.name}: could not restore previous folder"
                staged.deleteRecursively()
            } catch (e: Exception) { problems += "dir ${root.name}: ${e.message}" }
        }
        return problems
    }

    /** عند بدء التطبيق: إن قُتلت عملية بين إعادتي تسمية مجلد، يُعاد المجلد القديم إلى مكانه. */
    fun recoverFileSwaps() {
        env.fileRoots.values.forEach { root ->
            val aside = File(root.path + ".restore_old")
            if (aside.exists() && !root.exists()) aside.renameTo(root)
            File(root.path + ".restore_new").takeIf { it.exists() }?.deleteRecursively()
        }
    }

    /** يحذف مجلدات الأمان الأقدم من [maxAgeMs] (7 أيام افتراضياً). */
    fun purgeSafety(maxAgeMs: Long = 7L * 86_400_000L) { safetyRoot.listFiles()?.filter { clock() - it.lastModified() > maxAgeMs }?.forEach { it.deleteRecursively() } }
}
