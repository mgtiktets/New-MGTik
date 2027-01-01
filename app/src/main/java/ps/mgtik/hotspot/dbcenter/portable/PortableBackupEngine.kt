package ps.mgtik.hotspot.dbcenter.portable

import kotlinx.coroutines.yield
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import ps.mgtik.hotspot.dbcenter.*
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * النسخة الاحتياطية الشاملة والمحمولة (.mgpb): كل قواعد Room الثلاث + التفضيلات + ملفات التطبيق + نسخ User Manager،
 * في أرشيف ZIP واحد مشفّر بكلمة مرور المستخدم (انظر [PortableCrypto]) ولا يعتمد على Keystore الجهاز.
 *
 * قواعد البيانات تُلتقط بلقطة SQLite متسقة (نفس آلية [LocalBackupEngine.snapshotTo]) فتحفظ الجداول والفهارس والمعرّفات والعلاقات
 * وحالات الصفوف (Pending/Synced/Failed…) كما هي حرفياً. المانيفست الداخلي يسجّل بصمة كل مدخل وأعداد الصفوف وتقرير النقل.
 * بعد الإنشاء يُفتح الملف ويُتحقق منه كاملاً قبل إعلان النجاح.
 */
class PortableBackupEngine(
    private val dbs: ManagedDatabases,
    private val local: LocalBackupEngine,
    private val env: AppDataEnvironment,
    private val crypto: PortableCrypto,
    private val outDir: File,
    private val clock: () -> Long = { System.currentTimeMillis() }
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    init { outDir.mkdirs() }

    fun list(): List<PortableBackupInfo> = (outDir.listFiles { f -> f.name.endsWith(".${PortableCrypto.EXTENSION}") } ?: emptyArray())
        .mapNotNull { f -> runCatching { PortableBackupInfo(f, crypto.readHeader(f), f.length()) }.getOrNull() }
        .sortedByDescending { it.createdAt }

    /** يُدخل ملفاً قادماً من جهاز آخر إلى مخزن النسخ (يتحقق أنه نسخة محمولة صالحة الرأس). */
    fun importFile(source: File): PortableBackupInfo {
        val header = crypto.readHeader(source)
        val dest = File(outDir, uniqueName(source.name.takeIf { it.endsWith(".${PortableCrypto.EXTENSION}") } ?: "imported-${clock()}.${PortableCrypto.EXTENSION}"))
        source.copyTo(dest, overwrite = false)
        return PortableBackupInfo(dest, header, dest.length())
    }

    fun delete(info: PortableBackupInfo) { info.file.delete() }

    private fun uniqueName(n: String): String {
        var name = n.replace(Regex("[^A-Za-z0-9._-]"), "_"); var i = 1
        while (File(outDir, name).exists()) { name = n.substringBeforeLast('.') + "-${i++}." + n.substringAfterLast('.') }
        return name
    }

    private fun resolveTables(groups: Set<DataGroup>): Map<DbId, List<String>> {
        val out = LinkedHashMap<DbId, MutableList<String>>()
        groups.forEach { g -> g.tables.forEach { (db, t) -> out.getOrPut(db) { ArrayList() }.addAll(t) } }
        return out
    }

    suspend fun create(req: PortableRequest, report: (DbProgress) -> Unit = {}): PortableBackupInfo {
        if (req.groups.isEmpty()) throw DbCenterException(DbCenterException.Code.INVALID_REQUEST, "no data groups selected")
        if (req.password.size < PortableCrypto.MIN_PASSWORD_LENGTH) throw DbCenterException(DbCenterException.Code.INVALID_REQUEST, "password shorter than ${PortableCrypto.MIN_PASSWORD_LENGTH} characters")
        val work = File(env.workDir, "mgpb-${clock()}").apply { mkdirs() }
        val plainZip = File(work, "payload.zip")
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(clock()))
        val label = req.label?.trim()?.takeIf { it.isNotEmpty() }?.take(60)
        val finalFile = File(outDir, uniqueName("mgtik-backup-$stamp.${PortableCrypto.EXTENSION}"))
        try {
            val needFree = estimateBytes(req.groups) * 3 + 16L * 1024 * 1024
            if (work.usableSpace < needFree) throw DbCenterException(DbCenterException.Code.NO_SPACE, "need ~${needFree / 1024 / 1024} MB free")

            val dbEntries = ArrayList<ManifestDb>(); val prefsEntries = ArrayList<ManifestPrefs>(); val trees = ArrayList<ManifestTree>(); val umEntries = ArrayList<ManifestUm>()
            val schemas = LinkedHashMap<String, SchemaStamp>()
            ZipOutputStream(plainZip.outputStream().buffered()).use { zip ->
                zip.setLevel(6)
                // قواعد البيانات
                val allTables = resolveTables(req.groups)
                for ((db, tables) in allTables) {
                    val managed = dbs[db]
                    val complete = tables.toSet() == TableCatalog.profilesOf(db).map { it.table }.toSet()
                    val tmp = File(work, "${db.name}.sqlite")
                    val snap = local.snapshotTo(managed, tables, tmp) { report(it) }
                    val entry = EntryNames.db(db.name.lowercase())
                    putFile(zip, entry, tmp)
                    dbEntries += ManifestDb(db.name, entry, Hashing.sha256(tmp), tmp.length(), snap.userVersion, snap.identityHash, snap.rows, complete)
                    schemas[db.name] = SchemaStamp(snap.userVersion, snap.identityHash)
                    tmp.delete(); yield()
                }
                // التفضيلات
                val prefNames = req.groups.flatMap { it.prefs }.distinct()
                for (name in prefNames) {
                    if (!env.prefs.exists(name)) continue
                    val bytes = PrefsCodec.encode(env.prefs.dump(name)).toByteArray(Charsets.UTF_8)
                    val entry = EntryNames.prefs(name)
                    putBytes(zip, entry, bytes)
                    prefsEntries += ManifestPrefs(name, entry, Hashing.sha256(bytes), env.prefs.dump(name).size)
                }
                // ملفات التطبيق
                for (rootKey in req.groups.flatMap { it.fileRoots }.distinct()) {
                    val root = env.fileRoots[rootKey] ?: continue
                    if (!root.isDirectory) { trees += ManifestTree(rootKey, emptyList()); continue }
                    val files = ArrayList<ManifestFile>()
                    root.walkTopDown().filter { it.isFile }.forEach { f ->
                        val rel = f.relativeTo(root).invariantSeparatorsPath
                        if (!EntryNames.isSafeRelative(rel)) throw DbCenterException(DbCenterException.Code.UNSUPPORTED, "file name not portable: $rel")
                        putFile(zip, EntryNames.file(rootKey, rel), f)
                        files += ManifestFile(rel, Hashing.sha256(f), f.length())
                    }
                    trees += ManifestTree(rootKey, files.sortedBy { it.path }); yield()
                }
                // نسخ User Manager: تُفك بمفتاح هذا الجهاز وتُحمل صريحةً داخل الأرشيف المشفّر بكلمة المرور
                if (DataGroup.UM_BACKUPS in req.groups) env.umVault?.let { vault ->
                    vault.ids().forEachIndexed { i, id ->
                        val tmp = File(work, "um-$i.tmp")
                        val sha = vault.exportPlain(id, tmp)
                        putFile(zip, EntryNames.um(i), tmp)
                        val meta = vault.metaBytes(id)
                        if (meta != null) putBytes(zip, EntryNames.umMeta(i), meta)
                        umEntries += ManifestUm(id, EntryNames.um(i), if (meta != null) EntryNames.umMeta(i) else null, sha, tmp.length())
                        tmp.delete(); yield()
                    }
                }
                val manifest = PortableManifest(
                    FORMAT, clock(), env.appVersion(), env.currentAccountUid(), label, req.groups.map { it.name }.sorted(),
                    dbEntries, prefsEntries, trees, umEntries, transferReport(req.groups), PortablePolicy.secretTables().filter { t -> dbEntries.any { it.rows.containsKey(t) } }
                )
                putBytes(zip, EntryNames.MANIFEST, json.encodeToString(manifest).toByteArray(Charsets.UTF_8))
            }
            report(DbProgress("encrypt"))
            val template = PortableHeader(FORMAT, clock(), env.appVersion(), label, schemas, req.groups.map { it.name }.sorted(), iterations = 0, salt = "", verifier = "")
            val (header, digest) = crypto.seal(plainZip, template, req.password, finalFile)
            report(DbProgress("verify"))
            val (_, check) = crypto.verify(finalFile, req.password)
            if (check.sha256 != digest.sha256) { finalFile.delete(); throw DbCenterException(DbCenterException.Code.VERIFY_FAILED, "written archive does not match what was sealed") }
            return PortableBackupInfo(finalFile, header, finalFile.length())
        } catch (e: Exception) {
            if (e !is DbCenterException || e.code != DbCenterException.Code.VERIFY_FAILED) finalFile.delete()
            throw e
        } finally { work.deleteRecursively() }
    }

    private fun estimateBytes(groups: Set<DataGroup>): Long {
        var n = 0L
        resolveTables(groups).keys.forEach { n += dbs[it].file.length() }
        groups.flatMap { it.fileRoots }.distinct().forEach { k -> env.fileRoots[k]?.walkTopDown()?.filter { it.isFile }?.forEach { n += it.length() } }
        return n
    }

    private fun putFile(zip: ZipOutputStream, name: String, f: File) { zip.putNextEntry(ZipEntry(name)); f.inputStream().buffered().use { it.copyTo(zip) }; zip.closeEntry() }
    private fun putBytes(zip: ZipOutputStream, name: String, b: ByteArray) { zip.putNextEntry(ZipEntry(name)); zip.write(b); zip.closeEntry() }

    /** تقرير النقل: ما يُنقل فعلاً (حسب المجموعات المختارة) + ما لا يُنقل دائماً مع السبب. */
    fun transferReport(groups: Set<DataGroup>): List<TransferLine> {
        val lines = ArrayList<TransferLine>()
        groups.sortedBy { it.ordinal }.forEach { g ->
            val secrets = g.tables.values.flatten().any { it in PortablePolicy.secretTables() }
            lines += when {
                g.umVault -> TransferLine(g.name, g.title.ar, g.title.en, TransferClass.RESEALED_ON_RESTORE, "تُفك بمفتاح الجهاز المصدر وتُحمل داخل الأرشيف، ثم تُعاد تشفيرها بمفتاح الجهاز الجديد عند الاستعادة.", "Decrypted with the source device key, carried inside the archive, and re-sealed with the new device key on restore.", true)
                else -> TransferLine(g.name, g.title.ar, g.title.en, TransferClass.TRANSFERRED, if (secrets) "تُنقل كما هي بمعرّفاتها وحالاتها. تحوي كلمات مرور بنص صريح محمية بتشفير الأرشيف فقط." else "تُنقل كما هي بمعرّفاتها وحالاتها وتواريخها.", if (secrets) "Transferred as-is with IDs and states. Contains plaintext passwords protected only by the archive encryption." else "Transferred as-is with IDs, states and timestamps.", secrets)
            }
        }
        lines += PortablePolicy.EXCLUDED
        return lines
    }

    // ───── فتح نسخة (بعد كلمة المرور) ─────

    class Opened(val info: PortableBackupInfo, val manifest: PortableManifest, val zipFile: File, val work: File) {
        fun close() { work.deleteRecursively() }
    }

    /** يفك الأرشيف إلى مجلد عمل ويتحقق من بصمات المدخلات كلها. على المستدعي استدعاء [Opened.close]. */
    fun open(info: PortableBackupInfo, password: CharArray): Opened {
        val work = File(env.workDir, "mgpb-open-${clock()}").apply { mkdirs() }
        val zipFile = File(work, "payload.zip")
        try {
            if (work.usableSpace < info.sizeBytes * 3 + 16L * 1024 * 1024) throw DbCenterException(DbCenterException.Code.NO_SPACE, "not enough free space to open the backup")
            crypto.open(info.file, password, zipFile)
            val manifest = ZipFile(zipFile).use { z ->
                val e = z.getEntry(EntryNames.MANIFEST) ?: throw CorruptArchiveException("manifest missing")
                json.decodeFromString<PortableManifest>(z.getInputStream(e).readBytes().toString(Charsets.UTF_8))
            }
            if (manifest.format > FORMAT) throw DbCenterException(DbCenterException.Code.UNSUPPORTED, "backup format ${manifest.format} is newer than this app supports ($FORMAT)")
            verifyEntries(zipFile, manifest)
            return Opened(info, manifest, zipFile, work)
        } catch (e: Exception) { work.deleteRecursively(); throw e }
    }

    private fun verifyEntries(zipFile: File, m: PortableManifest) = ZipFile(zipFile).use { z ->
        fun check(entry: String, sha: String) {
            if (!EntryNames.isSafeRelative(entry)) throw CorruptArchiveException("unsafe entry name: $entry")
            val e = z.getEntry(entry) ?: throw CorruptArchiveException("entry missing: $entry")
            if (z.getInputStream(e).use { Hashing.sha256(it) } != sha) throw CorruptArchiveException("digest mismatch: $entry")
        }
        m.dbs.forEach { check(it.entry, it.sha256) }
        m.prefs.forEach { check(it.entry, it.sha256) }
        m.trees.forEach { t -> t.files.forEach { f -> if (!EntryNames.isSafeRelative(f.path)) throw CorruptArchiveException("unsafe file path: ${f.path}"); check(EntryNames.file(t.root, f.path), f.sha256) } }
        m.um.forEach { check(it.entry, it.sha256) }
    }

    companion object { const val FORMAT = 1 }
}
