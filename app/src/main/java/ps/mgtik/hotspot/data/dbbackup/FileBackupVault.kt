package ps.mgtik.hotspot.data.dbbackup

import ps.mgtik.hotspot.domain.dbbackup.*
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.util.Properties

/**
 * التخزين المحلي الدائم: ملفات .umbx مشفّرة (AES-GCM مقاطع) في مجلد خاص بالتطبيق (ليس cacheDir فلا يُمسح تلقائياً، وليس تخزيناً
 * خارجياً فلا يقرؤه تطبيق آخر). كتابة ذرّية (ملف مؤقت ثم rename). بجانب كل نسخة ملف .meta (Properties) يتيح إعادة بناء الفهرس.
 * الملفات المؤقتة (نص صريح) في [tmpRoot] وتُمحى بالتصفير قبل الحذف.
 */
class FileBackupVault(private val root: File, private val tmpRoot: File, private val aead: ChunkedAead) : BackupVault {
    init { root.mkdirs(); tmpRoot.mkdirs() }

    private fun enc(id: String) = File(root, "${safe(id)}.umbx")
    private fun meta(id: String) = File(root, "${safe(id)}.meta")
    private fun safe(s: String) = s.replace(Regex("[^A-Za-z0-9._-]"), "_")

    override fun freeBytes(): Long = root.usableSpace
    override fun usedBytes(): Long = root.listFiles()?.filter { it.name.endsWith(".umbx") }?.sumOf { it.length() } ?: 0L
    override fun tempFile(key: String): File = File(tmpRoot, safe(key) + ".tmp")
    override fun exists(id: String) = enc(id).isFile

    override fun seal(id: String, plain: File): SealResult {
        val target = enc(id)
        val part = File(root, target.name + ".part")
        try {
            val d = FileInputStream(plain).use { input ->
                FileOutputStream(part).use { out ->
                    val r = aead.encrypt(input, out)
                    out.fd.sync()
                    r
                }
            }
            if (!part.renameTo(target)) throw IOException("rename failed")
            return SealResult(d.sha256, d.size)
        } catch (e: IOException) {
            part.delete()
            throw DbBackupException(DbErr.NO_SPACE_LOCAL, "could not store backup locally: ${e.message}", cause = e)
        }
    }

    override fun openToFile(id: String, dest: File): SealResult {
        val src = enc(id)
        if (!src.isFile) throw DbBackupException(DbErr.NOT_FOUND, "stored backup file is missing")
        return try {
            val d = FileInputStream(src).use { i -> FileOutputStream(dest).use { o -> aead.decrypt(i, o) } }
            SealResult(d.sha256, d.size)
        } catch (e: ChunkedAead.TamperedException) {
            shred(dest); throw DbBackupException(DbErr.CORRUPT, "stored backup failed authentication: ${e.message}", cause = e)
        } catch (e: IOException) {
            shred(dest); throw DbBackupException(DbErr.CORRUPT, "stored backup unreadable: ${e.message}", cause = e)
        }
    }

    override fun verify(id: String): SealResult {
        val src = enc(id)
        if (!src.isFile) throw DbBackupException(DbErr.NOT_FOUND, "stored backup file is missing")
        return try {
            val d = FileInputStream(src).use { aead.decrypt(it, object : OutputStream() {
                override fun write(b: Int) {}
                override fun write(b: ByteArray, off: Int, len: Int) {}
            }) }
            SealResult(d.sha256, d.size)
        } catch (e: ChunkedAead.TamperedException) {
            throw DbBackupException(DbErr.CORRUPT, "stored backup failed authentication: ${e.message}", cause = e)
        } catch (e: IOException) {
            throw DbBackupException(DbErr.CORRUPT, "stored backup unreadable: ${e.message}", cause = e)
        }
    }

    override fun delete(id: String) { enc(id).delete(); meta(id).delete() }

    override fun shred(f: File) {
        if (!f.exists()) return
        runCatching {
            java.io.RandomAccessFile(f, "rws").use { raf ->
                val zero = ByteArray(8192); var left = raf.length(); raf.seek(0)
                while (left > 0) { val n = minOf(left, zero.size.toLong()).toInt(); raf.write(zero, 0, n); left -= n }
            }
        }
        f.delete()
    }

    override fun writeManifest(r: BackupRecord) {
        val p = Properties()
        p["id"] = r.id; p["name"] = r.name; p["createdAt"] = r.createdAtMillis.toString(); p["type"] = r.type.name
        p["status"] = r.status.name; p["integrity"] = r.integrity.name; p["sha256"] = r.sha256; p["size"] = r.sizeBytes.toString()
        p["routerOs"] = r.routerOsVersion; r.generation?.let { p["generation"] = it.name }; p["host"] = r.deviceHost
        r.userCount?.let { p["users"] = it.toString() }; r.slotKey?.let { p["slot"] = it }
        val part = File(root, meta(r.id).name + ".part")
        FileOutputStream(part).use { p.store(it, null) }
        part.renameTo(meta(r.id))
    }

    override fun readManifests(): List<BackupRecord> =
        root.listFiles()?.filter { it.name.endsWith(".meta") }?.mapNotNull { f ->
            runCatching {
                val p = Properties().also { pr -> FileInputStream(f).use { pr.load(it) } }
                BackupRecord(
                    id = p.getProperty("id"), name = p.getProperty("name"), createdAtMillis = p.getProperty("createdAt").toLong(),
                    type = BackupType.valueOf(p.getProperty("type")), status = BackupStatus.valueOf(p.getProperty("status")),
                    integrity = IntegrityState.valueOf(p.getProperty("integrity")), sha256 = p.getProperty("sha256"), sizeBytes = p.getProperty("size").toLong(),
                    routerOsVersion = p.getProperty("routerOs").orEmpty(), generation = p.getProperty("generation")?.let { UmGen.valueOf(it) },
                    deviceHost = p.getProperty("host").orEmpty(), userCount = p.getProperty("users")?.toInt(), slotKey = p.getProperty("slot")
                )
            }.getOrNull()
        }.orEmpty()
}
