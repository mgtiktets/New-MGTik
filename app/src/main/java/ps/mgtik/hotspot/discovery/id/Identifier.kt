package ps.mgtik.hotspot.discovery.id

import ps.mgtik.hotspot.discovery.core.MergedDevice
import ps.mgtik.hotspot.discovery.vendor.VendorLookup

data class IdentificationReport(
    val deviceKey: String,
    val facts: List<Fact>,
    val probes: List<ProbeResult>,
    val classification: Classification,
    val assessment: IdentityAssessment,
    val explanation: Explanation
)

/**
 * تعرّف على جهاز واحد: أدلة محلية ← محاولات البروتوكولات (كل وحدة معزولة؛ فشل واحدة لا يوقف غيرها) ← تصنيف ← ثقة ← تفسير.
 * blocking: يستدعيه المنسّق على خيط خلفي. الاستراتيجية الذكية الاختيارية (المرحلة 3) ليست هنا بعد.
 */
class DeviceIdentifier(
    private val probes: List<IdentificationProbe> = listOf(SnmpV3Probe(), SnmpProbe(), SsdpProbe(), MdnsProbe(), HttpProbe(), PortProbe()),
    private val classifier: Classifier = Classifier(),
    private val engine: ConfidenceEngine = ConfidenceEngine()
) {
    fun identify(device: MergedDevice, vendor: VendorLookup, target: ProbeTarget?, now: Long = System.currentTimeMillis(), extra: List<Fact> = emptyList()): IdentificationReport {
        val local = LocalEvidence.fromDevice(device, vendor, now)
        val results = ArrayList<ProbeResult>()
        for (pr in probes) {
            results += when {
                target == null -> ProbeResult(pr.protocol, EvSource.RULE, Outcome.SKIPPED, detail = "no reachable ip")
                else -> try { pr.probe(target) }
                    catch (e: InterruptedException) { Thread.currentThread().interrupt(); throw e }
                    catch (e: Exception) { ProbeResult(pr.protocol, EvSource.RULE, Outcome.ERROR, detail = e.javaClass.simpleName + (e.message?.let { ": $it" } ?: "")) }
            }
        }
        val stamped = results.flatMap { r -> r.facts.map { if (it.observedAtMillis == 0L) it.copy(observedAtMillis = now) else it } }
        val base = local + stamped + extra
        val cls = classifier.classify(base)
        val facts = base + cls.facts().map { it.copy(observedAtMillis = now) }
        val a = engine.assess(facts)
        val ex = Explainer.explain(a, results, device.macClass, hasHostname = device.dhcpHostname != null || device.neighborIdentity != null || a.hostname.value != null)
        return IdentificationReport(device.key, facts, results, cls, a, ex)
    }
}
