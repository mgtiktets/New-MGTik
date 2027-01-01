package ps.mgtik.hotspot.dbcenter.portable

import android.content.Context
import ps.mgtik.hotspot.data.broadband.BroadbandStore
import ps.mgtik.hotspot.domain.dbbackup.BackupVault
import java.io.File

/** تنفيذ Android لبيئة البيانات: SharedPreferences الحقيقية، مجلدات التطبيق، ونسخ User Manager (مفتاح Keystore للجهاز الحالي). */
class AndroidAppDataEnvironment(
    private val context: Context,
    private val umBackups: BackupVault,
    private val umRoot: File,
    private val uidProvider: () -> String?,
    private val versionName: String
) : AppDataEnvironment {

    override val prefs: PrefsAccess = object : PrefsAccess {
        // لا نُنشئ ملفاً فارغاً لمجرد السؤال عن وجوده
        override fun exists(name: String) = File(context.applicationInfo.dataDir, "shared_prefs/$name.xml").isFile
        override fun dump(name: String): Map<String, Any?> = context.getSharedPreferences(name, Context.MODE_PRIVATE).all.toMap()
        override fun replace(name: String, values: Map<String, Any?>) {
            val e = context.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear()
            values.forEach { (k, v) ->
                when (v) {
                    is String -> e.putString(k, v); is Boolean -> e.putBoolean(k, v); is Int -> e.putInt(k, v)
                    is Long -> e.putLong(k, v); is Float -> e.putFloat(k, v)
                    is Set<*> -> e.putStringSet(k, v.map { it.toString() }.toSet())
                    else -> throw IllegalArgumentException("unsupported preference value for $k")
                }
            }
            check(e.commit()) { "could not commit preferences $name" }
        }
    }

    private val broadband = BroadbandStore(context.filesDir)

    override val fileRoots: Map<String, File> = mapOf(
        "template_assets" to File(context.filesDir, "template_assets"),
        "template_definitions" to File(context.filesDir, "template_definitions"),
        "weblogin_backups" to File(context.filesDir, "weblogin_backups"),
        "ad_login_backups" to File(context.noBackupFilesDir, "ad_login_backups"),
        "oui" to File(context.filesDir, "oui"),
        BroadbandStore.DIR to broadband.dir
    )

    init { broadband.migrateLegacy() }

    override fun mergeStaged(root: String, current: File, staged: File) {
        if (root == BroadbandStore.DIR) broadband.mergeInto(current, staged)
    }

    private fun safe(s: String) = s.replace(Regex("[^A-Za-z0-9._-]"), "_")

    override val umVault: UmVaultAccess = object : UmVaultAccess {
        override fun ids() = umBackups.readManifests().map { it.id }
        override fun metaBytes(id: String): ByteArray? = File(umRoot, safe(id) + ".meta").takeIf { it.isFile }?.readBytes()
        override fun has(id: String) = umBackups.exists(id)
        override fun exportPlain(id: String, dest: File): String = umBackups.openToFile(id, dest).sha256
        override fun importResealed(id: String, plain: File, meta: ByteArray?) {
            umBackups.seal(id, plain)
            if (meta != null) { umRoot.mkdirs(); File(umRoot, safe(id) + ".meta").writeBytes(meta) }
        }
        override fun remove(id: String) = umBackups.delete(id)
    }

    override fun currentAccountUid(): String? = uidProvider()
    override fun appVersion(): String = versionName
    override val workDir: File get() = File(context.noBackupFilesDir, "db_center/work").apply { mkdirs() }
}