package ps.mgtik.hotspot.discovery.vendor

import java.io.DataOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.charset.StandardCharsets

/**
 * فهرس IEEE ثنائي على القرص: بحث ثنائي بالمفتاح دون تحميل القاعدة في الذاكرة (يُقرأ بضعة بايتات لكل طلب).
 *
 * التخطيط (Big-endian):
 *   "OUI1" | version:int | 3 × (count:int, keysOffset:long) بترتيب MA_L, MA_M, MA_S | stringsOffset:long
 *   لكل سجل مفتاح: key:long (قيمة HEX للبادئة) + strOffset:int (12 بايت)، مرتبة تصاعدياً بالمفتاح
 *   جدول النصوص: len:short + UTF-8
 * يُبنى مرة واحدة عند الاستيراد/التحديث (قد يحتاج ذاكرة مؤقتة وقت البناء فقط)، ثم يُفتح للقراءة.
 */
class OuiIndex private constructor(private val file: RandomAccessFile, private val sections: List<Section>, private val stringsOffset: Long) : OuiLookup, AutoCloseable {
    internal data class Section(val count: Int, val offset: Long)

    override val counts: Map<OuiRegistry, Int> = OuiRegistry.entries.mapIndexed { i, r -> r to sections[i].count }.toMap()

    @Synchronized
    private fun find(reg: OuiRegistry, prefix: String): String? {
        val sec = sections[reg.ordinal]
        if (sec.count == 0) return null
        val key = prefix.toLongOrNull(16) ?: return null
        var lo = 0; var hi = sec.count - 1
        val buf = ByteArray(12)
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            file.seek(sec.offset + mid.toLong() * 12); file.readFully(buf)
            val k = java.nio.ByteBuffer.wrap(buf).long
            when {
                k < key -> lo = mid + 1
                k > key -> hi = mid - 1
                else -> {
                    val off = java.nio.ByteBuffer.wrap(buf, 8, 4).int
                    file.seek(stringsOffset + off); val len = file.readUnsignedShort()
                    val sb = ByteArray(len); file.readFully(sb); return String(sb, StandardCharsets.UTF_8)
                }
            }
        }
        return null
    }

    override fun lookup(mac: String?): VendorLookup = resolveOui(mac, size) { reg, p -> find(reg, p) }

    @Synchronized override fun close() { file.close() }

    companion object {
        private const val MAGIC = 0x4F554931 // "OUI1"
        private const val VERSION = 1

        /** يبني الفهرس إلى [out] (يكتب في ملف مؤقت ثم يعيد التسمية: لا فهرس نصف مكتوب أبداً). */
        fun build(entries: Iterable<OuiEntry>, out: File) {
            val per = OuiRegistry.entries.associateWith { java.util.TreeMap<Long, String>() }
            for (e in entries) e.prefix.toLongOrNull(16)?.let { per.getValue(e.registry)[it] = e.organization }
            val strings = java.io.ByteArrayOutputStream(); val offs = HashMap<String, Int>()
            val strOffsetOf = { s: String ->
                offs.getOrPut(s) {
                    val at = strings.size(); val b = s.toByteArray(StandardCharsets.UTF_8).let { if (it.size > 65535) it.copyOf(65535) else it }
                    strings.write(b.size shr 8); strings.write(b.size and 0xff); strings.write(b); at
                }
            }
            val headerSize = 4L + 4 + 3 * (4 + 8) + 8
            val tmp = File(out.parentFile, out.name + ".tmp")
            out.parentFile?.mkdirs()
            DataOutputStream(tmp.outputStream().buffered()).use { o ->
                var offset = headerSize
                val resolved = OuiRegistry.entries.map { r -> per.getValue(r).entries.map { (k, v) -> k to strOffsetOf(v) } }
                o.writeInt(MAGIC); o.writeInt(VERSION)
                for (list in resolved) { o.writeInt(list.size); o.writeLong(offset); offset += list.size * 12L }
                o.writeLong(offset) // stringsOffset
                for (list in resolved) for ((k, so) in list) { o.writeLong(k); o.writeInt(so) }
                strings.writeTo(o)
            }
            if (out.exists() && !out.delete()) { tmp.delete(); throw java.io.IOException("cannot replace ${out.name}") }
            if (!tmp.renameTo(out)) { tmp.delete(); throw java.io.IOException("rename failed") }
        }

        fun open(f: File): OuiIndex {
            val raf = RandomAccessFile(f, "r")
            try {
                if (raf.readInt() != MAGIC) throw java.io.IOException("not an OUI index")
                if (raf.readInt() != VERSION) throw java.io.IOException("unsupported index version")
                val secs = List(3) { Section(raf.readInt(), raf.readLong()) }
                val strings = raf.readLong()
                if (secs.any { it.count < 0 || it.offset + it.count * 12L > raf.length() } || strings > raf.length()) throw java.io.IOException("corrupt index")
                return OuiIndex(raf, secs, strings)
            } catch (e: Exception) { raf.close(); throw if (e is java.io.IOException) e else java.io.IOException("corrupt index", e) }
        }
    }
}
