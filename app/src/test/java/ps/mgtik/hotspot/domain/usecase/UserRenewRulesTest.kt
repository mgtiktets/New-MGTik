package ps.mgtik.hotspot.domain.usecase

import kotlinx.serialization.SerializationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import ps.mgtik.hotspot.data.offline.CommandCodec
import ps.mgtik.hotspot.data.offline.UserRenewPayload
import ps.mgtik.hotspot.domain.model.RenewTarget
import ps.mgtik.hotspot.domain.model.UserRecordStatus

/** قواعد تجديد مستخدم NORMAL: حسم الباقة الحالية، الحالة بعد التجديد، وصيغة حمولة الطابور (تشمل الأوامر القديمة). */
class UserRenewRulesTest {

    // ── الباقة الحالية (سيناريوهات 1 و3 و4 و5: بنفس الباقة) ──

    @Test fun `running package on the router wins over everything else`() =
        assertEquals("gold", UserRenewRules.currentPackage("gold", "silver", "bronze"))

    @Test fun `expired or not-started user on v6 has no running package so last renewal is used`() =
        assertEquals("silver", UserRenewRules.currentPackage(null, "silver", "bronze"))

    @Test fun `blank router package is treated as missing`() =
        assertEquals("silver", UserRenewRules.currentPackage("  ", "silver", "bronze"))

    @Test fun `never renewed user falls back to the creation package`() =
        assertEquals("bronze", UserRenewRules.currentPackage(null, null, "bronze"))

    @Test fun `unknown current package is null so the caller asks for another package`() {
        assertNull(UserRenewRules.currentPackage(null, null, null))
        assertNull(UserRenewRules.currentPackage("", " ", ""))
    }

    // ── الحالة بعد التجديد (سيناريو 3 منتهٍ، 4 فعال مبكراً) ──

    @Test fun `expired user becomes active after a verified renewal`() =
        assertEquals(UserRecordStatus.ACTIVE, UserRenewRules.statusAfterRenew(UserRecordStatus.EXPIRED))

    @Test fun `active user stays active on early renewal`() =
        assertEquals(UserRecordStatus.ACTIVE, UserRenewRules.statusAfterRenew(UserRecordStatus.ACTIVE))

    @Test fun `disabled user stays disabled - enabling is a separate decision`() =
        assertEquals(UserRecordStatus.DISABLED, UserRenewRules.statusAfterRenew(UserRecordStatus.DISABLED))

    // ── حمولة الطابور (سيناريو 8: إعادة المحاولة بعد انقطاع الاتصال تنفّذ الأمر نفسه) ──

    @Test fun `payload with another package survives the queue round trip`() {
        val p = UserRenewPayload("rec-1", RenewTarget("p-9", "gold-1m"))
        assertEquals(p, CommandCodec.decode<UserRenewPayload>(CommandCodec.encode(p)))
    }

    @Test fun `payload for the current package carries no target`() {
        val back = CommandCodec.decode<UserRenewPayload>(CommandCodec.encode(UserRenewPayload("rec-1")))
        assertNull(back.target)
    }

    @Test fun `legacy queued command with a raw record uuid is not valid json so the dispatcher falls back to it`() {
        try {
            CommandCodec.decode<UserRenewPayload>("0b0f6c7e-1111-4a9a-8d6f-123456789abc")
            fail("a raw uuid must not decode as a payload")
        } catch (e: SerializationException) {
            assertTrue(true)
        }
    }

    @Test fun `error codes are distinct and stable`() {
        assertEquals("ERR_USER_RENEW_NO_CURRENT_PACKAGE", UserRenewRules.ERR_NO_CURRENT_PACKAGE)
        assertEquals("ERR_USER_RENEW_UNVERIFIED", UserRenewRules.ERR_UNVERIFIED)
    }
}
