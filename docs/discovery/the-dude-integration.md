# The Dude integration boundary

## Compatibility status

MikroTik's current RouterOS manual classifies The Dude as a legacy product whose development has been discontinued. The manual documents how to run the server and its database directory, but does not document a supported read-only inventory/query API. MGTik must therefore not depend on undocumented database tables, private client protocols, or guessed `/dude/*` query paths.

The manual also documents a dynamic `dudes` service on UDP 514 while the server is running. This is not treated as a device-inventory API or as a generic webhook endpoint.

## Integration strategy

1. Keep RouterOS discovery authoritative for device inventory and topology.
2. Accept The Dude data only through a separately deployed, operator-controlled adapter:
   - a verified notification relay, if the installed Dude version and notification configuration can call it; or
   - a controlled export/import path with operator review.
3. Normalize incoming events into `ExternalDeviceObservation` and pass them through `ExternalMonitoringBoundary`.
4. Correlate automatically only on an exact normalized MAC address. IP-only matches remain review candidates because leases, NAT and address changes can reuse IPs.
5. Treat third-party vendor/model/type labels as inferred evidence. They cannot independently confirm identity, change live inventory, establish physical links, or trigger device-offline alerts.
6. Require transport authentication at the adapter boundary, timestamp validation, replay protection, bounded payload sizes, deduplication and explicit source health.
7. Keep external monitoring events and RouterOS observations in separate provenance streams. A future UI can show them side by side without silently merging their authority.

## Protocol policy

- Prefer RouterOS API-SSL or REST over HTTPS for authenticated RouterOS reads, with a dedicated least-privilege read-only account. **Current MGTik transport caveat:** `TrustRouterCertificate` and the REST hostname verifier currently accept self-signed certificates without chain/hostname verification. Traffic is encrypted, but this does not prevent an active man-in-the-middle. Add per-router certificate pinning or an explicit trusted-CA flow before describing this transport as fully authenticated TLS. Plain HTTP/API must not be used across untrusted networks.
- SNMPv3 with authentication and privacy is the preferred SNMP mode where supported. The current in-app `SnmpProbe` implements SNMPv2c GET only; it does not yet implement SNMPv3, table walks or traps. Do not represent it as SNMPv3-capable.
- LLDP/MNDP/CDP neighbor announcements, bridge forwarding-database observations and VLAN data are distinct evidence types. They must not be collapsed into an assumed physical cable graph.
- SNMPv1/v2c communities are secrets sent without encryption. If legacy v2c is unavoidable, use a read-only community restricted to the collector's trusted source addresses and keep UDP/161 off untrusted networks.
- Any future trap receiver must validate sender/source policy and retain the original OID, timestamp and source address.

## Current code boundary

`discovery/integration/ExternalMonitoring.kt` defines the provider-neutral input contract, validation, freshness checks, deduplication and conservative correlation rules. Its identity facts are deliberately marked `INFERRED` and use the existing low-reliability `EXTERNAL` evidence source. An adapter is still required to obtain and authenticate actual The Dude events; this file does not claim that a live The Dude connection exists.

## Acceptance requirements before enabling a live adapter

- Confirm the actual The Dude version, host platform and notification/export capabilities.
- Demonstrate authenticated event delivery and replay rejection.
- Verify that stale or missing events never mark devices offline.
- Verify MAC changes, IP reuse, duplicate events and clock skew.
- Demonstrate source outage/recovery without deleting or hiding RouterOS inventory.
- Keep all write operations disabled; the integration is read-only.
