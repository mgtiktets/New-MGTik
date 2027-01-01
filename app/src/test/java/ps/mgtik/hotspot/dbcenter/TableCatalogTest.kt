package ps.mgtik.hotspot.dbcenter

import org.junit.Assert.*
import org.junit.Test
import java.io.File

/**
 * يربط الكتالوج بالكود الفعلي: كل جدول Room مسجّل، وكل عمود تستعمله قاعدة تنظيف موجود فعلاً في كيانه،
 * ولا قاعدة تنظيف تصل إلى جدول محمي أو أرشيفي أو عمل معلّق.
 */
class TableCatalogTest {
    private val srcRoot = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
    private val entitySources: Map<String, String> by lazy {
        val tableRe = Regex("""tableName\s*=\s*"(\w+)"""")
        val files = srcRoot.walkTopDown().filter { it.isFile && it.extension == "kt" && (it.path.contains("/entity/") || it.name == "OpsEntities.kt" || it.name == "NetworkDatabase.kt" || it.name == "TetheringDatabase.kt" || it.name == "AccessDatabase.kt") }
        val out = HashMap<String, String>()
        files.forEach { f -> val text = f.readText(); tableRe.findAll(text).forEach { m ->
            // نص الكيان فقط: من @Entity الحالي حتى @Entity التالي
            val start = text.lastIndexOf("@Entity", m.range.first).coerceAtLeast(0)
            val next = text.indexOf("@Entity", m.range.last).let { if (it < 0) text.length else it }
            out[m.groupValues[1]] = text.substring(start, next)
        } }
        out
    }

    @Test fun everyRoomTableIsInCatalogAndViceVersa() {
        val catalog = TableCatalog.profiles.map { it.table }.toSet()
        assertEquals(entitySources.keys, catalog)
        assertEquals(TableCatalog.profiles.size, catalog.size)
    }

    @Test fun catalogDatabaseMatchesEntityLocation() {
        val ops = entitySources.keys.filter { TableCatalog.profiles.first { p -> p.table == it }.db == DbId.OPS }
        assertTrue(ops.all { it.startsWith("ops_") || it.startsWith("terminal_") })
        assertEquals(7, ops.size)
    }

    @Test fun rulesReferenceOnlyExistingColumns() {
        TableCatalog.rules.forEach { r ->
            val src = entitySources[r.table] ?: throw AssertionError("no entity for ${r.table}")
            val cols = HashSet<String>().apply { add(r.column); addAll(r.sampleColumns); addAll(SqliteInspector.guardColumns(r.guardSql)) }
            cols.filter { it != "rowid" }.forEach { c -> assertTrue("${r.id}: column $c not found in entity of ${r.table}", src.contains("\"$c\"") || src.contains("val ${snakeToCamel(c)}")) }
        }
    }

    @Test fun rulesNeverTouchProtectedOrIrreplaceableData() {
        TableCatalog.rules.forEach { r ->
            val p = TableCatalog.profile(r.db, r.table)!!
            assertNotEquals("${r.id} targets a protected table", Protection.PROTECTED, p.protection)
            assertFalse("${r.id} targets irreplaceable data", p.dataClass == DataClass.IRREPLACEABLE)
            assertFalse("${r.id} targets pending work", p.dataClass == DataClass.PENDING_WORK)
            assertEquals("rule db must match table db", r.db, p.db)
        }
    }

    @Test fun archiveCustomersAndQueueAreProtected() {
        listOf("hotspot_archive", "user_archive_snapshots", "customer", "offline_command", "form_favorites", "reply_template").forEach { t ->
            assertEquals(t, Protection.PROTECTED, TableCatalog.profiles.first { it.table == t }.protection)
        }
    }

    @Test fun ruleIdsUniqueAndBoundsSane() {
        assertEquals(TableCatalog.rules.size, TableCatalog.rules.map { it.id }.toSet().size)
        TableCatalog.rules.forEach { r ->
            assertTrue(r.minDays >= 1); assertTrue(r.defaultDays >= r.minDays); assertTrue(r.defaultKeep >= r.minKeep)
        }
    }

    @Test fun guardsOfDestructiveRulesKeepSafetyConditions() {
        assertTrue(TableCatalog.rule("core.notifications_done")!!.guardSql!!.contains("synced = 1"))
        assertTrue(TableCatalog.rule("core.notifications_done")!!.guardSql!!.contains("CRITICAL"))
        assertTrue(TableCatalog.rule("cache.local_users_stale")!!.guardSql!!.contains("SYNCED"))
        assertTrue(TableCatalog.rule("core.batches_finished")!!.guardSql!!.contains("COMPLETED"))
        assertFalse(TableCatalog.rule("core.batches_finished")!!.guardSql!!.contains("RUNNING"))
        assertTrue(TableCatalog.rule("core.usage_checkpoints")!!.guardSql!!.contains("settled = 1"))
    }

    @Test fun guardColumnsExtraction() {
        assertEquals(setOf("level", "synced"), SqliteInspector.guardColumns("level != 'CRITICAL' AND synced = 1"))
        assertEquals(setOf("run_status"), SqliteInspector.guardColumns("run_status IN ('COMPLETED', 'FAILED')"))
        assertEquals(setOf("severity"), SqliteInspector.guardColumns("severity < 3"))
        assertTrue(SqliteInspector.guardColumns(null).isEmpty())
    }

    @Test fun cutoffUsesColumnUnit() {
        val now = 10L * 86_400_000L
        assertEquals(now - 2 * 86_400_000L, TableCatalog.cutoff(TimeUnit.MILLIS, 2, now))
        assertEquals((now - 2 * 86_400_000L) / 1000, TableCatalog.cutoff(TimeUnit.EPOCH_SECONDS, 2, now))
        assertEquals(8L, TableCatalog.cutoff(TimeUnit.DAY_NUMBER, 2, now))
    }

    @Test fun dbFileNamesAreTheRealOnes() {
        assertEquals("mgtik_local_cache.db", DbId.CACHE.fileName); assertEquals("mgtik_core.db", DbId.CORE.fileName); assertEquals("mgtik_ops.db", DbId.OPS.fileName)
        assertTrue(DbId.CACHE.rebuildable); assertFalse(DbId.CORE.rebuildable); assertFalse(DbId.OPS.rebuildable)
        assertEquals(DbId.CORE, DbId.fromFileName("mgtik_core.db"))
    }

    private fun snakeToCamel(s: String) = s.split('_').mapIndexed { i, p -> if (i == 0) p else p.replaceFirstChar { it.uppercase() } }.joinToString("")
}
