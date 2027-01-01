package ps.mgtik.hotspot.ops.export

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.ops.core.OpsEvent
import ps.mgtik.hotspot.ops.core.OpsKind
import ps.mgtik.hotspot.ops.core.OpsSeverity
import ps.mgtik.hotspot.ops.core.OpsSource
import ps.mgtik.hotspot.ops.core.OpsStatus
import ps.mgtik.hotspot.ops.diagnostics.IssueCategory
import ps.mgtik.hotspot.ops.diagnostics.IssueStatus
import ps.mgtik.hotspot.ops.diagnostics.IssueSummary

class DiagnosticPackageTest {
    private val meta = PackageMeta("1.2.3", 34, "Pixel", 1_700_000_000_000, "last 24h")

    private fun ev(id: Long, t: Long, body: String? = null, fp: String? = null, op: String = "api:/system/resource print") = OpsEvent(
        id = id, timestampMs = t, source = OpsSource.ROUTEROS, kind = OpsKind.REQUEST, severity = if (fp != null) OpsSeverity.ERROR else OpsSeverity.INFO,
        status = if (fp != null) OpsStatus.FAILED else OpsStatus.SUCCESS, correlationId = "c$id", operation = op, requestBody = body, responseBody = body,
        errorCode = if (fp != null) "timeout" else null, fingerprint = fp
    )

    private val issue = IssueSummary("fp1", "Timeout", IssueCategory.ROUTER_TIMEOUT, OpsSeverity.ERROR, OpsSource.ROUTEROS, 1, 2, 3, IssueStatus.NEW, "password=hunter22", 2, "token=abcdef123456")

    @Test fun jsonIsValidAndRedactsSecretsEvenIfStoredRaw() {
        val raw = ev(1, 10, body = """{"password":"hunter22","name":"x"} Authorization: Bearer abcdefghijkl1234""")
        val r = DiagnosticPackage.json(meta, listOf(issue), listOf(raw))
        assertFalse(r.content.contains("hunter22")); assertFalse(r.content.contains("abcdefghijkl1234")); assertFalse(r.content.contains("abcdef123456"))
        val root = Json.parseToJsonElement(r.content).jsonObject
        assertEquals(1, root["formatVersion"]!!.jsonPrimitive.content.toInt())
        assertEquals(1, root["events"]!!.jsonArray.size)
        assertEquals(1, r.eventsIncluded)
    }

    @Test fun bodiesCanBeExcluded() {
        val e = ev(1, 10, body = "SECRETISH_BODY_TEXT")
        assertFalse(DiagnosticPackage.json(meta, emptyList(), listOf(e), PackageOptions(includeBodies = false)).content.contains("SECRETISH_BODY_TEXT"))
        assertFalse(DiagnosticPackage.text(meta, emptyList(), listOf(e), PackageOptions(includeBodies = false)).content.contains("SECRETISH_BODY_TEXT"))
        assertTrue(DiagnosticPackage.text(meta, emptyList(), listOf(e)).content.contains("SECRETISH_BODY_TEXT"))
    }

    @Test fun sizeCapKeepsNewestAndRecordsOmitted() {
        val big = "x".repeat(2000)
        val events = (1..50L).map { ev(it, it * 1000, body = big) }
        val r = DiagnosticPackage.json(meta, emptyList(), events, PackageOptions(maxChars = 30_000))
        assertTrue(r.eventsOmitted > 0); assertEquals(50, r.eventsIncluded + r.eventsOmitted)
        assertTrue(r.content.length <= 30_000 + 8_000)
        val root = Json.parseToJsonElement(r.content).jsonObject
        assertEquals(r.eventsOmitted, root["counts"]!!.jsonObject["omittedOldest"]!!.jsonPrimitive.content.toInt())
        val ids = root["events"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content.toLong() }
        assertTrue(ids.contains(50L)); assertFalse(ids.contains(1L)); assertEquals(ids.sorted(), ids)
        val t = DiagnosticPackage.text(meta, emptyList(), events, PackageOptions(maxChars = 30_000))
        assertTrue(t.content.contains("omitted: size cap"))
    }

    @Test fun firstEventAlwaysIncludedEvenOverBudget() {
        val r = DiagnosticPackage.json(meta, emptyList(), listOf(ev(1, 1, body = "y".repeat(50_000))), PackageOptions(maxChars = 100))
        assertEquals(1, r.eventsIncluded); assertEquals(0, r.eventsOmitted)
    }

    @Test fun diagnosisCarriesConfidenceAndEvidenceForIssueEvents() {
        val r = DiagnosticPackage.json(meta, listOf(issue), listOf(ev(1, 1, fp = "fp1")))
        val e = Json.parseToJsonElement(r.content).jsonObject["events"]!!.jsonArray[0].jsonObject
        val d = e["diagnosis"]!!.jsonObject
        assertTrue(d["confidence"]!!.jsonPrimitive.content in setOf("CONFIRMED", "PROBABLE", "POSSIBLE"))
        assertTrue(d["cause"]!!.jsonPrimitive.content.isNotEmpty())
        assertTrue(DiagnosticPackage.text(meta, listOf(issue), listOf(ev(1, 1, fp = "fp1"))).content.contains("diagnosis:"))
    }

    @Test fun plainEventsHaveNoDiagnosisAndEmptyInputIsValid() {
        val e = Json.parseToJsonElement(DiagnosticPackage.json(meta, emptyList(), listOf(ev(1, 1))).content).jsonObject["events"]!!.jsonArray[0].jsonObject
        assertFalse(e.containsKey("diagnosis"))
        val empty = DiagnosticPackage.json(meta, emptyList(), emptyList())
        assertEquals(0, Json.parseToJsonElement(empty.content).jsonObject["events"]!!.jsonArray.size)
        assertTrue(DiagnosticPackage.text(meta, emptyList(), emptyList()).content.startsWith("MGTik Diagnostic Package"))
    }

    @Test fun exportIsDeterministicAndDoesNotMutateInput() {
        val events = listOf(ev(2, 20, body = "b"), ev(1, 10, body = "a"))
        val a = DiagnosticPackage.json(meta, emptyList(), events).content
        assertEquals(a, DiagnosticPackage.json(meta, emptyList(), events).content)
        assertEquals(listOf(2L, 1L), events.map { it.id })
    }
}
