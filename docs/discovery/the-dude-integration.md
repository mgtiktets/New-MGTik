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
- SNMPv3 authPriv is the preferred SNMP mode where supported. MGTik implements SNMPv3 GET using HMAC-SHA-256 and AES-128, plus optional SNMPv2c GET when the operator supplies a community. Neither implementation performs SET, table walks or trap reception.
- LLDP/MNDP/CDP neighbor announcements, bridge forwarding-database observations and VLAN data are distinct evidence types. They must not be collapsed into an assumed physical cable graph.
- SNMPv1/v2c communities are secrets sent without encryption. If legacy v2c is unavoidable, use a read-only community restricted to the collector's trusted source addresses and keep UDP/161 off untrusted networks.
- Any future trap receiver must validate sender/source policy and retain the original OID, timestamp and source address.

## Current code boundary

`discovery/integration/ExternalMonitoring.kt` defines the provider-neutral input contract, validation, freshness checks, deduplication and conservative correlation rules. `data/discovery/ExternalMonitoringEventService.kt` is the independent ingress-to-history boundary: it accepts only already-verified observations, writes exact-MAC matches into the device event history, and sends an app alert/operations event. IP-only matches are review-only; external UP/DOWN never changes RouterOS presence. A transport adapter is still required to obtain and authenticate actual The Dude events; this is not a live Dude socket/API client.

## Acceptance requirements before enabling a live adapter

- Confirm the actual The Dude version, host platform and notification/export capabilities.
- Demonstrate authenticated event delivery and replay rejection.
- Verify that stale or missing events never mark devices offline.
- Verify MAC changes, IP reuse, duplicate events and clock skew.
- Demonstrate source outage/recovery without deleting or hiding RouterOS inventory.
- Keep all write operations disabled; the integration is read-only.


## Current MGTik implementation status

- RouterOS source health is tracked independently for ARP, DHCP lease, Bridge Host and Neighbor Discovery. Each source reports last attempt, last live success, latency, row count, consecutive failures and whether the last usable response came from cache. A failed source does not mark devices offline.
- Identification protocol health is tracked independently for SNMPv3, SNMPv2c, SSDP, mDNS, HTTP and TCP management-port probes. A skipped probe does not count as a failure.
- SNMPv3 GET is implemented through SNMP4J 2.8.19 with USM authPriv (HMAC-SHA-256 authentication and AES-128 privacy). Credentials are supplied only for a discovery run and are not persisted by this feature. It reads the system group only; no SET, walk or trap receiver is implemented. SNMPv2c remains available only when an operator explicitly supplies a community.
- The device profile exposes per-field identity confidence and source-backed topology evidence. Topology observations distinguish L2 learned MAC location, L3 ARP resolution and Neighbor Discovery adjacency. Confidence labels describe evidence quality, not certainty of a physical cable.
- The external event ingress stores accepted The Dude / generic NMS UP/DOWN events in the device timeline and routes them to the app alert and operations log. It requires an external verified relay or operator import to call it; no undocumented Dude endpoint, private database schema, or built-in network listener is assumed.

### Security and operational limits

- The SNMPv3 passphrases are held only in the discovery screen's in-memory state for the active UI session and passed to the current discovery run. They are not written to preferences, Room, diagnostics, or operations logs.
- HMAC-SHA-256 and AES-128 are selected explicitly for authPriv. Devices that only support older SHA-1/DES configurations will not be silently downgraded by this probe.
- The protocol/source health dashboards are process-memory telemetry. They reset when the app process is recreated; device observations and accepted external events remain persisted separately.
- A live The Dude adapter still requires proof of a supported notification mechanism on the actual Dude installation and a separately authenticated relay. Until then, the ingress service is ready for an adapter but is not itself an inbound HTTP server.
