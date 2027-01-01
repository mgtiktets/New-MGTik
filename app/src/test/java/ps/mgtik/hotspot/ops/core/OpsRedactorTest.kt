package ps.mgtik.hotspot.ops.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OpsRedactorTest {

    @Test fun routerosAndBinaryApiWordsAreMasked() {
        assertEquals("/ip hotspot user add name=u1 password=*** comment=ok", OpsRedactor.redact("/ip hotspot user add name=u1 password=abc123 comment=ok"))
        assertEquals("=name=u1\n=password=***\n=profile=gold", OpsRedactor.redact("=name=u1\n=password=hunter2\n=profile=gold"))
        assertEquals("wpa2-pre-shared-key=***", OpsRedactor.redact("wpa2-pre-shared-key=\"my secret key\""))
    }

    @Test fun jsonSecretsAreMaskedIncludingCamelCaseAndNonStringValues() {
        val body = """{"name":"u1","password":"p\"w","apiKey":"AAA","accessToken":"t","count":5,"key":12345}"""
        val out = OpsRedactor.redact(body)
        assertTrue(out.contains(""""name":"u1""""))
        assertTrue(out.contains(""""count":5"""))
        assertFalse(out.contains("p\\\"w"))
        assertEquals(4, Regex("""\*\*\*""").findAll(out).count())
    }

    @Test fun authorizationHeadersAndUrlCredentialsAreMasked() {
        val raw = "GET /rest/system/resource\nAuthorization: Basic YWRtaW46c2VjcmV0cGFzcw==\nCookie: sid=abc; x=1\nhttp://admin:s3cr3t@10.0.0.1:8728/x"
        val out = OpsRedactor.redact(raw)
        assertFalse(out.contains("YWRtaW46"))
        assertFalse(out.contains("sid=abc"))
        assertFalse(out.contains("s3cr3t"))
        assertTrue(out.contains("10.0.0.1:8728"))
    }

    @Test fun knownTokenFormatsAreMaskedAnywhere() {
        val jwt = "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxMjM0NTYifQ.SflKxwRJSMeKKF2QT4fwpM"
        val out = OpsRedactor.redact("t=$jwt g=AIzaSyA1234567890abcdefghijklmnop o=ya29.a0AfH6SMBxyz Bearer abcdefghijkl12345")
        assertFalse(out.contains("eyJhbGci")); assertFalse(out.contains("AIzaSy")); assertFalse(out.contains("ya29.")); assertFalse(out.contains("abcdefghijkl12345"))
    }

    @Test fun nonSecretContentAndLookalikesAreUntouched() {
        val s = "name=password comment=\"the password is on the wall\" uptime=1h"
        assertEquals(s, OpsRedactor.redact(s))
    }

    @Test fun redactionIsIdempotent() {
        val once = OpsRedactor.redact("password=abc {\"token\":\"x\"} Authorization: Bearer abcdefghijkl")
        assertEquals(once, OpsRedactor.redact(once))
    }

    @Test fun capMarksTruncationAndKeepsShortTextIntact() {
        assertEquals("abc", OpsRedactor.cap("abc", 10))
        val c = OpsRedactor.cap("x".repeat(100), 10)
        assertTrue(c.startsWith("xxxxxxxxxx")); assertTrue(c.contains("truncated 90 chars"))
    }

    @Test fun cutThroughASecretDoesNotLeakItsPrefix() {
        val body = "a".repeat(OpsLimits.MAX_BODY_CHARS * OpsLimits.PRE_REDACT_FACTOR - 12) + " password=hunter2secret"
        val out = OpsRedactor.sanitizeBody(body, OpsLimits.MAX_BODY_CHARS)!!
        assertFalse(out.contains("hunter"))
    }

    @Test fun sanitizeEventCleansEveryFreeTextFieldAndCapsBodies() {
        val e = OpsEvent(
            timestampMs = 1, source = OpsSource.ROUTEROS, kind = OpsKind.REQUEST, severity = OpsSeverity.INFO,
            operation = "add password=op", requestBody = "password=req " + "x".repeat(OpsLimits.MAX_BODY_CHARS * 3),
            responseBody = "{\"password\":\"resp\"}", errorMessage = "token=err", stackTrace = "at x password=st"
        )
        val s = OpsRedactor.sanitize(e)
        for (t in listOf(s.operation, s.requestBody!!, s.responseBody!!, s.errorMessage!!, s.stackTrace!!)) {
            assertFalse(t, t.contains("req ") && t.contains("password=req"))
            assertFalse(Regex("password=(op|req|st)|token=err|\"resp\"").containsMatchIn(t))
        }
        assertTrue(s.requestBody!!.length <= OpsLimits.MAX_BODY_CHARS + 64)
    }
}
