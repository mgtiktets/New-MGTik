package ps.mgtik.hotspot.data.advertising

import ps.mgtik.hotspot.domain.advertising.AdBackupStore
import ps.mgtik.hotspot.domain.advertising.AdBlockCodec
import ps.mgtik.hotspot.domain.advertising.OriginalBackup
import java.io.File

/**
 * النسخة الأصلية لصفحة Login: ملف محتوى + ملف وصف (المسار، البصمة، الوقت) يُكتب أخيراً، فلا تُعدّ النسخة موجودة إلا مكتملة.
 * لا تُستبدل أبداً بعد حفظها، ويُتحقق من بصمتها عند التحميل.
 */
class FileAdBackupStore(private val root: File, private val clockMs: () -> Long) : AdBackupStore {
    private fun dir(key: String) = File(root, key.replace(Regex("[^A-Za-z0-9._-]"), "_"))
    private fun data(key: String) = File(dir(key), "original.html")
    private fun meta(key: String) = File(dir(key), "original.meta")

    override fun hasOriginal(routerKey: String): Boolean = data(routerKey).isFile && meta(routerKey).isFile

    override fun saveOriginalIfAbsent(routerKey: String, path: String, bytes: ByteArray): Boolean {
        if (hasOriginal(routerKey)) return loadOriginal(routerKey) != null
        return try {
            val d = dir(routerKey)
            if (!d.isDirectory && !d.mkdirs()) return false
            val tmpData = File(d, "original.html.tmp")
            val tmpMeta = File(d, "original.meta.tmp")
            tmpData.writeBytes(bytes)
            tmpMeta.writeText(path + "\n" + AdBlockCodec.sha256Hex(String(bytes, Charsets.UTF_8)) + "\n" + clockMs() + "\n", Charsets.UTF_8)
            data(routerKey).delete(); meta(routerKey).delete()
            tmpData.renameTo(data(routerKey)) && tmpMeta.renameTo(meta(routerKey))
        } catch (e: Exception) { false }
    }

    override fun loadOriginal(routerKey: String): OriginalBackup? {
        if (!hasOriginal(routerKey)) return null
        return try {
            val lines = meta(routerKey).readLines(Charsets.UTF_8)
            val bytes = data(routerKey).readBytes()
            val sha = AdBlockCodec.sha256Hex(String(bytes, Charsets.UTF_8))
            if (lines.size < 3 || lines[1] != sha) null else OriginalBackup(lines[0], bytes, sha, lines[2].toLongOrNull() ?: 0L)
        } catch (e: Exception) { null }
    }
}
