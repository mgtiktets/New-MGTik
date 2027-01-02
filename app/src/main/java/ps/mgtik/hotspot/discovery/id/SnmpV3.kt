package ps.mgtik.hotspot.discovery.id

import org.snmp4j.PDU
import org.snmp4j.Snmp as SnmpSession
import org.snmp4j.ScopedPDU
import org.snmp4j.TransportMapping
import org.snmp4j.security.AuthHMAC192SHA256
import org.snmp4j.security.PrivAES128
import org.snmp4j.security.SecurityLevel
import org.snmp4j.security.SecurityModels
import org.snmp4j.security.SecurityProtocols
import org.snmp4j.security.USM
import org.snmp4j.security.UsmUser
import org.snmp4j.smi.GenericAddress
import org.snmp4j.smi.OID
import org.snmp4j.smi.OctetString
import org.snmp4j.smi.UdpAddress
import org.snmp4j.smi.VariableBinding
import org.snmp4j.transport.DefaultUdpTransportMapping

/**
 * SNMPv3 GET using USM authPriv (HMAC-SHA-256 + AES-128).
 * Credentials are supplied per discovery run only; no persistence, SET, or table walk.
 */
class SnmpV3Probe : IdentificationProbe {
    override val protocol = "SNMPv3"

    // SNMP4J 2.8 uses process-wide SecurityModels/USM registries; serialize setup and request
    // so parallel device identification cannot replace another request's active USM credentials.
    override fun probe(target: ProbeTarget): ProbeResult = synchronized(USM_LOCK) {
        guarded(protocol, EvSource.SNMP) {
        val credentials = target.snmpV3Credentials
            ?: return@guarded ProbeResult(protocol, EvSource.SNMP, Outcome.SKIPPED, detail = "no per-run SNMPv3 credentials")
        if (!credentials.valid) {
            return@guarded ProbeResult(protocol, EvSource.SNMP, Outcome.ERROR, detail = "invalid SNMPv3 credentials; username and both passphrases are required (8+ characters)")
        }

        var transport: TransportMapping<UdpAddress>? = null
        var session: SnmpSession? = null
        try {
            val protocols = SecurityProtocols.getInstance()
            protocols.addAuthenticationProtocol(AuthHMAC192SHA256())
            protocols.addPrivacyProtocol(PrivAES128())
            val udpTransport = DefaultUdpTransportMapping()
            transport = udpTransport
            val snmpSession = SnmpSession(udpTransport)
            session = snmpSession
            val localEngineId = OctetString((snmpSession.messageDispatcher.getMessageProcessingModel(org.snmp4j.mp.MPv3.ID) as org.snmp4j.mp.MPv3).localEngineID)
            val usm = USM(protocols, localEngineId, 0)
            SecurityModels.getInstance().addSecurityModel(usm)
            val securityName = OctetString(credentials.username)
            usm.addUser(securityName, UsmUser(
                securityName,
                AuthHMAC192SHA256.ID,
                OctetString(credentials.authPassphrase),
                PrivAES128.ID,
                OctetString(credentials.privacyPassphrase)
            ))
            udpTransport.listen()

            val remote = GenericAddress.parse("udp:${target.ip}/${target.snmpPort}")
                ?: return@guarded ProbeResult(protocol, EvSource.SNMP, Outcome.ERROR, detail = "invalid SNMP target address")
            val remoteTarget = org.snmp4j.UserTarget()
            remoteTarget.address = remote
            remoteTarget.version = org.snmp4j.mp.SnmpConstants.version3
            remoteTarget.securityLevel = SecurityLevel.AUTH_PRIV
            remoteTarget.securityName = securityName
            remoteTarget.timeout = target.timeoutMs.toLong()
            remoteTarget.retries = 0

            val request = ScopedPDU().apply {
                type = PDU.GET
                add(VariableBinding(OID(Snmp.SYS_DESCR)))
                add(VariableBinding(OID(Snmp.SYS_OBJECT_ID)))
                add(VariableBinding(OID(Snmp.SYS_NAME)))
            }
            val event = snmpSession.send(request, remoteTarget)
            val response = event?.response
                ?: return@guarded ProbeResult(protocol, EvSource.SNMP, Outcome.TIMEOUT, detail = "SNMPv3 authPriv request timed out")
            if (response.type == PDU.REPORT || response.errorStatus != PDU.noError) {
                return@guarded ProbeResult(protocol, EvSource.SNMP, Outcome.AUTH_REJECTED,
                    detail = "SNMPv3 security/report response; verify user, SHA-256 auth, AES-128 privacy and passphrases")
            }

            val values = response.variableBindings.associate { it.oid.toDottedString() to it.variable.toString() }
            val facts = buildList {
                values[Snmp.SYS_NAME]?.takeIf { it.isNotBlank() }?.let {
                    add(Fact(Field.HOSTNAME, it.take(253), FactStatus.DIRECT, EvSource.SNMP))
                }
                values[Snmp.SYS_DESCR]?.takeIf { it.isNotBlank() }?.let {
                    add(Fact(Field.FIRMWARE, it.lineSequence().first().take(200), FactStatus.DIRECT, EvSource.SNMP, raw = it.take(500)))
                }
                values[Snmp.SYS_OBJECT_ID]?.takeIf { it.isNotBlank() }?.let {
                    add(Fact(Field.SERVICES, "sysObjectID=$it", FactStatus.DIRECT, EvSource.SNMP))
                }
            }
            if (facts.isEmpty()) ProbeResult(protocol, EvSource.SNMP, Outcome.NOT_SUPPORTED, detail = "SNMPv3 system group returned no usable values")
            else ProbeResult(protocol, EvSource.SNMP, Outcome.SUCCESS, facts, detail = "SNMPv3 authPriv (SHA-256/AES-128)")
        } finally {
            runCatching { session?.close() }
            runCatching { transport?.close() }
        }
        }
    }

    private companion object {
        val USM_LOCK = Any()
    }
}
