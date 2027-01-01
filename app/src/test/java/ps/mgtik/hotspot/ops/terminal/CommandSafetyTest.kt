package ps.mgtik.hotspot.ops.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CommandSafetyTest {
    private fun level(line: String) = CommandSafety.classify((RouterOsCommandParser.parse(line) as ParseResult.Ok).command)

    @Test fun printIsReadAndNeverNeedsConfirmation() {
        val s = level("/ip firewall filter print")
        assertEquals(SafetyLevel.READ, s.level)
        assertFalse(s.needsConfirmation)
    }

    @Test fun ordinaryWriteDoesNotNeedConfirmation() {
        val s = level("/ip hotspot user set u1 comment=x")
        assertEquals(SafetyLevel.WRITE, s.level)
        assertFalse(s.needsConfirmation)
    }

    @Test fun removeIsDestructive() {
        val s = level("/ip hotspot user remove u1")
        assertEquals(SafetyLevel.DESTRUCTIVE, s.level)
        assertTrue(SafetyReason.REMOVE in s.reasons)
    }

    @Test fun emptyFindSelectionIsBulkDestructive() {
        val s = level("/ip hotspot user disable [find]")
        assertEquals(SafetyLevel.DESTRUCTIVE, s.level)
        assertTrue(SafetyReason.BULK_SELECTION in s.reasons)
    }

    @Test fun conditionalFindSelectionNeedsConfirmation() {
        val s = level("/ip hotspot user disable [find profile=daily]")
        assertEquals(SafetyLevel.SENSITIVE, s.level)
        assertTrue(s.needsConfirmation)
        assertTrue(SafetyReason.BULK_SELECTION in s.reasons)
        assertTrue(level("/ip hotspot user set [find disabled=yes] comment=x").needsConfirmation)
    }

    @Test fun multipleExplicitRefsNeedConfirmationButSingleDoesNot() {
        val many = level("/ip hotspot user disable a,b,c")
        assertTrue(many.needsConfirmation)
        assertTrue(SafetyReason.BULK_SELECTION in many.reasons)
        assertFalse(level("/ip hotspot user disable a").needsConfirmation)
    }

    @Test fun readOnlySelectionNeverNeedsConfirmation() {
        assertFalse(level("/ip hotspot user print where profile=daily").needsConfirmation)
    }

    @Test fun rebootAndResetAreDisruptive() {
        assertTrue(SafetyReason.DISRUPTIVE_COMMAND in level("/system reboot").reasons)
        assertEquals(SafetyLevel.DESTRUCTIVE, level("/system reset-configuration").level)
    }

    @Test fun sensitivePathWriteNeedsConfirmation() {
        val s = level("/user set admin password=x")
        assertEquals(SafetyLevel.SENSITIVE, s.level)
        assertTrue(s.needsConfirmation)
        assertTrue(level("/ip firewall filter add chain=input action=drop").needsConfirmation)
    }

    @Test fun redactorMasksSecretValuesOnly() {
        assertEquals("/ip hotspot user add name=u1 password=*** comment=hi", CommandRedactor.redact("/ip hotspot user add name=u1 password=abc123 comment=hi"))
        assertEquals("/user add name=a password=*** group=full", CommandRedactor.redact("/user add name=a password=\"p w d\" group=full"))
        assertEquals("/interface wireless security-profiles set x wpa2-pre-shared-key=*** name=n", CommandRedactor.redact("/interface wireless security-profiles set x wpa2-pre-shared-key=secret name=n"))
        // مفتاح غير سري بقيمة تشبه كلمة مرور لا يُمسّ؛ والاسم المركّب الذي يحوي password لا يُلتقط خطأً
        assertEquals("/x set name=password", CommandRedactor.redact("/x set name=password"))
    }
}
