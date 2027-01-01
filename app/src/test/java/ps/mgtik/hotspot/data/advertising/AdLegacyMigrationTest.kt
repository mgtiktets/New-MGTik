package ps.mgtik.hotspot.data.advertising

import org.junit.Assert.*
import org.junit.Test
import ps.mgtik.hotspot.data.advertising.AdLegacyMigration.Row
import ps.mgtik.hotspot.domain.advertising.*

class AdLegacyMigrationTest {
    private val popupOnly = """{"popup":{"title":"عرض رمضان","text":"x","frequency":"ALWAYS","delaySeconds":1}}"""
    private val both = """{"popup":{"title":"P","text":"x","frequency":"ONCE_PER_SESSION","delaySeconds":1},"ticker":{"text":"news","direction":"RIGHT_TO_LEFT","speed":"NORMAL","position":"TOP","pauseOnHover":true}}"""
    private val tickerOnly = """{"ticker":{"text":"\nعاجل: صيانة","direction":"RIGHT_TO_LEFT","speed":"NORMAL","position":"TOP","pauseOnHover":true}}"""

    @Test fun `popup only is converted in place and named from its title`() {
        val p = AdLegacyMigration.plan(Row("r", "AD-1", popupOnly))!!
        assertEquals("AD-1", p.adId); assertEquals("عرض رمضان", p.name); assertTrue(p.extra.isEmpty())
        assertEquals(AdKind.POPUP, AdSpecJson.decode(p.configJson)!!.kind)
    }

    @Test fun `ticker only is named from its message`() {
        val p = AdLegacyMigration.plan(Row("r", "AD-1", tickerOnly))!!
        assertEquals("عاجل: صيانة", p.name); assertEquals(AdKind.TICKER, AdSpecJson.decode(p.configJson)!!.kind)
    }

    @Test fun `popup plus ticker splits into two records with a derived id and signature`() {
        val p = AdLegacyMigration.plan(Row("r", "AD-1", both))!!
        assertEquals(AdKind.POPUP, AdSpecJson.decode(p.configJson)!!.kind)
        val t = p.extra.single()
        assertEquals("AD-1-T", t.adId); assertTrue(AdBlockCodec.isValidId(t.adId))
        assertEquals(AdBlockCodec.startMarker("AD-1-T"), t.signature); assertEquals(AdKind.TICKER, AdSpecJson.decode(t.configJson)!!.kind)
    }

    @Test fun `current or corrupt rows are left alone and migration is idempotent`() {
        val v2 = AdSpecJson.encode(AdTemplates.find("builtin.popup_offer")!!.spec)
        assertNull(AdLegacyMigration.plan(Row("r", "AD-1", v2)))
        assertNull(AdLegacyMigration.plan(Row("r", "AD-1", "garbage")))
        assertNull(AdLegacyMigration.plan(Row("r", "AD-1", AdLegacyMigration.plan(Row("r", "AD-1", popupOnly))!!.configJson)))
    }

    @Test fun `long names are cut to the limit`() {
        val long = """{"popup":{"title":"${"ع".repeat(200)}","text":"x","frequency":"ALWAYS","delaySeconds":1}}"""
        assertEquals(AdLimits.MAX_NAME, AdLegacyMigration.plan(Row("r", "AD-1", long))!!.name.length)
    }
}
