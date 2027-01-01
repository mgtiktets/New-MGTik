package ps.mgtik.hotspot.domain.notification

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** المرحلة 2: لا كلمات مرور/رموز/بيانات اتصال في تفاصيل الإشعار، ولا مساس بالنص التشخيصي المفيد. */
class NotificationSanitizerTest {

    private fun clean(s: String?) = NotificationSanitizer.sanitize(s)

    @Test fun nullAndBlankReturnNull() {
        assertNull(clean(null))
        assertNull(clean("   \n\t "))
    }

    @Test fun masksPasswordKeyValue() {
        assertEquals("login failed password=*** for admin", clean("login failed password=hunter2 for admin"))
    }

    @Test fun masksQuotedJsonSecretWithSpaces() {
        val out = clean("""{"password":"abc def","user":"x"}""")!!
        assertFalse(out.contains("abc def"))
        assertTrue(out.contains(NotificationSanitizer.MASK))
        assertTrue(out.contains("user"))
    }

    @Test fun masksBearerTokenInAuthorizationHeader() {
        val out = clean("Authorization: Bearer abcdef123456 end")!!
        assertFalse(out.contains("abcdef123456"))
        assertTrue(out.endsWith("end"))
    }

    @Test fun masksStandaloneBearer() {
        assertFalse(clean("sent Bearer abcdef123456 to server")!!.contains("abcdef123456"))
    }

    @Test fun masksUrlCredentialsAndRouterAddress() {
        val out = clean("connect http://admin:s3cret@192.168.88.1:8728/rest failed")!!
        assertFalse(out.contains("s3cret"))
        assertFalse(out.contains("192.168.88.1"))
        assertEquals("connect http://***@***/rest failed", out)
    }

    @Test fun masksPlainIpv4() {
        assertEquals("router *** unreachable", clean("router 192.168.88.1 unreachable"))
    }

    @Test fun keepsVersionNumbers() {
        assertEquals("RouterOS v6.49.23 ok", clean("RouterOS v6.49.23 ok"))
    }

    @Test fun shortensFileSystemPathsToFileName() {
        assertEquals("error at um_backup.db open", clean("error at /data/user/0/ps.mgtik.hotspot/files/um_backup.db open"))
    }

    @Test fun keepsRouterOsCommandPaths() {
        assertEquals("cmd /ip/hotspot/user/add failed", clean("cmd /ip/hotspot/user/add failed"))
    }

    @Test fun masksLongTokenWithDigitsButKeepsErrorCodes() {
        assertEquals("key *** here", clean("key a1b2c3d4e5f6a7b8c9d0e1f2a3b4c5d6e7f8 here"))
        assertEquals("ERR_SESSION_ROUTER_STILL_CONNECTED", clean("ERR_SESSION_ROUTER_STILL_CONNECTED"))
    }

    @Test fun doesNotMatchSecretWordInsideOtherWords() {
        assertEquals("compass=3 bypass: yes", clean("compass=3 bypass: yes"))
    }

    @Test fun replacesControlCharactersAndCollapsesSpaces() {
        assertEquals("a b", clean("a\u0000b"))
        assertEquals("x y", clean("x\u0007   y"))
    }

    @Test fun truncatesToMaxLengthWithEllipsis() {
        val out = clean("word ".repeat(200))!!
        assertEquals(NotificationSanitizer.MAX_DETAIL_LENGTH, out.length)
        assertTrue(out.endsWith("…"))
    }
}
