# Network Center audit and operating boundaries

## Scope and ownership

The Network Center is the operator workspace for the configured MikroTik router's live network state and controlled network operations. It owns WAN/LAN health, interface and routing visibility, provider checks, DNS/speed diagnostics, network event history, and guarded network actions.

It is not the owner of every network-related feature in the app:

- **Network Center**: live router network snapshot, WAN state, interfaces, LAN summary, provider/DNS/speed checks, network changes and safe operational actions.
- **Network Discovery Center**: device inventory, identity evidence, discovery protocol health, registration/adoption, presence monitoring and evidence-led topology.
- **Network Services Center**: service configuration workflows such as DHCP/Hotspot services and address/service setup. The Network Center links to it rather than duplicating those editors.
- **Switch Manager**: switch-specific management and switching workflows.
- **Queue Center**: bandwidth/queue policy management.
- **Firewall and Routing Centers**: advanced policy and route administration.

Navigation is declared in NavigationCatalog.network and NavigationCatalog.advanced; the center home cards route to these dedicated destinations. Avoid adding a second editor for an operation already owned by one of those centers.

## Current functional inventory

| Area | Implemented behavior | Boundary / limitation |
|---|---|---|
| Overview | Aggregates latest router snapshot, WAN states, findings, LAN device counts and event history shortcuts. | Values are only as current as the last successful router read. |
| WAN monitoring | Analyzes WAN links, gateway/internet probes, state transitions, outages and recovery events. | A failed/unknown probe is not proof that a link is physically down. |
| Interfaces | Reads interface state/rates and supports guarded enable/disable actions. | Management-interface protection depends on a fresh, complete snapshot. |
| LAN | Reads DHCP leases, ARP, Bridge Host, Neighbor, pools, DNS, Hotspot active/cookie state and groups devices by learned port. Per-table read failures are preserved as unavailable-source evidence and shown as partial data. | DHCP bound leases are not sufficient proof of current presence; a Bridge Host port is a learned MAC location, not a direct cable map. Failed or rejected tables are never silently presented as a complete empty LAN snapshot. |
| Provider checks | Per-WAN identity and reachability checks; DNS and speed test state are exposed separately. | ISP identity and path attribution are best-effort observations and can be unavailable or ambiguous. |
| Speed test | Measures download/upload and latency and restores temporarily changed interface state with verification and watchdog support. | Must be validated on real multi-WAN and RouterOS v6/v7 devices before production use. |
| Network history | Persists meaningful network events and forwards selected operational events to Operations. | Retention and local database growth need field validation at larger event volumes. |
| Auto-heal | Optional, disabled by default; changes only exclusions recorded as MGTik-managed and applies cooldowns. | Requires real multi-WAN/Hotspot validation and an operator-approved rollback procedure. |
| Device discovery | Dedicated center performs RouterOS table collection, identification probes, registration and presence monitoring. | Not a substitute for AP controller telemetry or complete managed-switch inventory. |
| Topology | Shows evidence-backed RouterOS-to-device observations and keeps unlinked devices visible. | Does not claim a physical cable graph or intermediary-switch path without evidence. |

## Architecture

- UI: S47_NetworkCenterScreen, S47_NetworkLanTab, and discovery screens under ui/screens/discovery.
- State/action orchestration: NetworkCenterViewModel, DiscoveryLiveViewModel, and their dedicated ViewModels.
- Network data access: NetworkCenterSource and NetworkDeviceSource, both using the shared router connection/read coordination infrastructure.
- Live network aggregation and history: NetworkEngine with Room-backed event/device storage.
- Discovery pipeline: NetworkDiscoveryService → source collection and device merge → identity orchestrator → Room evidence/history.
- Device registration and presence: NetworkRegistryService and DeviceMonitorService.
- Evidence topology: EvidenceTopologyBuilder; it differentiates L2 learned location, L3 ARP resolution and Neighbor Discovery adjacency.

The same configured router connection is the source of truth. Do not create a parallel connection manager or a second polling loop for the same router tables.

## Evidence and correctness rules

- Keep discovered, recently observed, registered and confirmed-neighbor states distinct.
- A DHCP lease can remain bound after a client leaves; it is not a live-presence signal by itself.
- ARP resolution is an L3 observation, not proof of a physical adjacency.
- Bridge Host identifies where a MAC was learned; the device may be behind an AP or downstream switch.
- Neighbor Discovery is a protocol announcement, not proof of a direct physical cable.
- Failed source reads must not turn all devices from that source into offline devices. Cached observations are explicitly degraded, not live success.
- A missing/failed source is not equivalent to an empty table. Preserve last-known inventory and show source health/partial state.
- External NMS/The Dude events remain a separate provenance stream and cannot override RouterOS presence.
- AP classification does not imply Wi-Fi radio/client telemetry. Such telemetry needs a supported controller/API/SNMP implementation on the actual device.

## Integration contracts

- The Network Center links to Services, Switches, Queues, Firewall, Routing, Operations and Discovery rather than duplicating their workflows.
- LAN entries may deep-link to Hotspot user details and device logs; these are navigation links, not a second owner of those records.
- Meaningful network events flow through NetworkOpsMapper into the Operations Center.
- Device identity and presence are keyed by router identity plus normalized MAC; IP changes do not create a new device identity.
- Network Discovery reads RouterOS ARP, DHCP lease, Bridge Host and Neighbor tables. Identification protocols include SNMPv3 GET, optional operator-supplied SNMPv2c, SSDP, mDNS, HTTP and TCP management-port probes. SNMP table walks, SET and trap reception are not implemented.
- The Dude integration currently provides a verified-observation ingress boundary, not an undocumented Dude API/database reader or a built-in listener.

## UI, localization and accessibility

- Main center navigation uses the shared NavigationCatalog; the center home is composed with the shared center-card patterns.
- Network Center and its LAN tab now use shared MGTik components for action buttons, filter chips, dropdowns, confirmation/rename dialogs, search and text inputs. Native Material controls remain only where they represent dedicated controls such as switches, progress indicators, layout and scaffold primitives.
- Discovery uses shared MGTik design components for loading, offline, error and common form states, while some complex Material components remain.
- The topology screen had Arabic-only literal labels despite an English resource set. These labels are now resource-backed in both Arabic and English, including device-type labels.
- A full visual RTL/LTR pass is still required for long evidence strings, horizontal controls, tables and mixed Arabic/English technical values.
- The LAN tab search, filter chips and rename form now use shared MGTik design-system components. Other direct Material3 controls remain in the center and discovery dialogs; full design-system convergence is incomplete.

## Error handling and performance

- Network reads use the shared router read coordinator and request tags; the LAN tables use a slower cadence than the main interface/WAN snapshot.
- The engine retains the last main and LAN snapshots on failed reads and marks them stale; the LAN tab explicitly labels failed/partial reads. It must never present cached values as live.
- Failed LAN collection attempts are throttled using the LAN refresh interval instead of retrying on every foreground monitor tick.
- Provider checks are scoped to the router host that started them; results from an older router session are not written into a newer session. Previous provider identity/site results are cleared when a fresh check begins.
- Network action confirmation re-reads state and checks that the target router has not changed before applying the operation.
- The action busy flag is now released in finally, including cancellation and unexpected exceptions.
- An AppResult.Loading from a monitor read is now treated as an incomplete/stale refresh instead of leaving the previous loading state unresolved.
- Device discovery bounds identification parallelism and per-device timeouts, and source health is tracked independently.
- Large inventories, event retention, repeated full-table reads and long-running monitoring still require measurements on representative routers.

## Existing automated test coverage

Relevant test sources currently present include:

- data/network/NetworkIntegrationTest.kt
- domain/network/LanAnalyzerTest.kt (unavailable source propagation and DHCP-only presence semantics)
- domain/network/NetworkDomainTest.kt, NetworkPlansTest.kt, NetworkServicesTest.kt, WanChecksTest.kt, WanDiscoveryTest.kt, WanTrafficTest.kt, and related domain tests.
- discovery/OrchestratorTest.kt, DeviceMergerTest.kt, PresenceTrackerTest.kt, DiscoveryHealthAndSpecificityTest.kt, HistoryAndReportTest.kt, AccessAdoptionTest.kt, and related parser/probe tests.
- core/network/RouterConnectionManagerInFlightTest.kt and router API contract tests.

These files establish meaningful pure/domain coverage, but they do not prove complete router integration or UI lifecycle correctness. NetworkCenterViewModel action cancellation/error tests, NetworkEngine cycle/read-failure tests, full end-to-end RouterOS tests and performance tests remain gaps.

## Production-readiness checklist

Do not label the Network Center production-ready until all of the following are verified:

1. Test RouterOS v6 and v7 on real devices with read-only and restricted accounts; confirm command availability, response shapes and permission-denied behavior for each source.
2. Validate WAN attribution and failover with multiple real WANs, routing tables, PCC/load balancing, recursive routes and partial ISP outages.
3. Validate auto-heal only in a controlled lab, including manual exclusions, app/process restarts, router disconnects, rollback and recovery.
4. Validate LAN presence against real clients, random/private MACs, static ARP, bridged APs and downstream switches.
5. Test AP and switch identification/management on supported vendor hardware; do not infer client counts or radio health where no supported telemetry exists.
6. Test large device inventories and event histories for memory, latency, database growth and UI responsiveness.
7. Complete Arabic/English RTL/LTR and accessibility review across every tab and dialog.
8. Add ViewModel/engine coroutine tests for cancellation, thrown exceptions, stale snapshots, router switching during confirmation, and partial source failures.
9. Verify notifications, Operations event delivery and history retention over prolonged foreground/background runs.
10. Validate the complete navigation hand-offs between Network, Services, Switches, Queues, Firewall, Routing, Discovery and Operations centers.

## Change log

- Network Center action confirmation now clears its busy state in finally; cancellation is rethrown and unexpected exceptions produce the existing localized failure state.
- LAN collection now carries rejected RouterOS table paths through LanRaw/LanSnapshot, labels partial data in Arabic and English, preserves cached LAN data as stale after a failed collection, and throttles retries.
- Provider checks now clear old per-WAN results at the start and refuse to write results into a different router session; identity-probe exceptions are reported as unavailable rather than escaping the monitoring coroutine.
- Network Engine no longer treats AppResult.Loading as a silent no-op: the previous snapshot is retained but marked stale and the loading flag is cleared. Unexpected cycle exceptions also retain the last snapshot and mark it stale.
- Network Discovery topology static labels now use Arabic/English string resources, including localized device-kind labels.
- Network Center and LAN action buttons, filters, dropdowns and dialogs now use shared MGTik design-system components; direct Material action-button/dialog variants were removed from these two screens.

No Build, unit tests, instrumentation tests or CI workflows were run as part of this audit.
