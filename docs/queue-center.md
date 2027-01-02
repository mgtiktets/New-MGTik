# Speed & Queues Center

## Purpose and ownership

The Speed & Queues Center is the operational owner for RouterOS queue configuration and live queue diagnostics. It is not the owner of subscriber package definitions or User Manager credentials. It reads those systems to explain where a subscriber's effective speed comes from and applies queue policy only through the shared router connection layer.

## Current implementation map

| Layer | Files | Responsibility |
|---|---|---|
| Presentation | `QueueCenterScreen.kt`, `QueueCenterPages.kt`, `QueueCenterQueues.kt` | Center dashboard, pages, queue lists, edits, bulk actions and comparison |
| Policy UI | `QueuePlanSection.kt`, `UnifiedSpeedSection.kt` | Queue plan preview, profile linking and shared caps |
| Data access | `data/network/QueueSource.kt` | RouterOS reads/writes, rollback, audit records |
| Domain | `QueueDiagnostics.kt` | Static checks for invalid, duplicate, shadowed, FastTrack, PCQ, packet-mark provenance and Queue Tree counters |
| Domain | `QueueMetrics.kt` | Rate parsing, utilization, queue totals and top consumers |
| Domain | `QueueTemplates.kt` | Simple, PCQ, service hierarchy, QoS and congestion templates |
| Domain | `SpeedSources.kt` | Active Hotspot/PPPoE subscriber-to-queue source analysis |
| Quality | `QualityMonitorSection.kt` and `data/quality` | Router-side ping, interface traffic samples, trend analysis and alerts |

Router operations go through `RouterConnectionManager`. Queue mutations are recorded through `AuditLogDao`. UI components are expected to follow `docs/DESIGN_SYSTEM.md`.

## Existing operational flows

1. Read Simple Queue, Queue Tree, Queue Types, Mangle and Filter state from the selected router.
2. Read optional Hotspot profiles, PPP profiles, User Manager limitation/profile-limitation data, active Hotspot/PPPoE sessions and system resources.
3. Analyze queue conflicts and estimate the active speed source for each currently connected subscriber.
4. Preview a generated plan before writing it to RouterOS.
5. Verify newly created rows and remove only the rows created by a failed multi-step plan.
6. Link selected Hotspot/PPP profiles to a shared queue without overwriting their existing rate-limit.
7. Place selected static Simple Queues under a common parent to share a total cap.
8. Capture a before snapshot and compare queue rates, drops and router CPU after a change.
9. Collect quality samples, retain bounded history, derive alerts and export a CSV report.

## Important limitations to keep visible

- Subscriber source analysis is based on currently active Hotspot and PPPoE sessions. It is not a complete inventory of offline subscribers, and the RADIUS indicator must not be treated as authoritative unless the router response actually supplies it.
- User Manager limitations and packages are read-only in this center. Package editing and package-to-subscriber lifecycle remain owned by the User Manager/services-and-packages centers.
- Queue diagnostics are conservative heuristics, not a full RouterOS packet-flow simulator. In particular, overlapping Simple Queue targets, queue order, dynamic queues, packet marks, interface parents and FastTrack interactions need additional topology-aware validation before an automatic repair can be offered.
- The presence of both Simple Queue and Queue Tree is a review signal, not proof that the configuration is wrong.
- QoS and service templates create Mangle rules and Queue Tree objects. They must not be applied blindly over an existing production Mangle design; the current guard rejects some pre-existing packet-mark rules rather than merging policies.
- RouterOS v6/v7 behavior and property availability differ. Every read/write path and generated attribute must be capability-checked against the connected router version before claiming broad compatibility.
- Quality monitoring is an on-demand / screen-lifetime sampling flow. It is not a background SLA collector and does not prove end-to-end customer experience.
- A before/after snapshot is a point-in-time comparison, not a controlled causal measurement.
- Some labels and messages are still hard-coded in Arabic in Compose source. The queue-center resource file currently has no matching English resource file, so localization and RTL/LTR review remain incomplete.
- QueueSource has domain tests for pure calculations, but no dedicated router-source integration tests or end-to-end UI tests were found in the queue test package.

## Follow-up work required before production sign-off

1. Introduce a version/capability-aware RouterOS adapter for v6/v7 queue, PPP, Hotspot, RADIUS and User Manager paths.
2. Normalize all speed sources into one subscriber policy model with provenance, confidence, precedence and an explanation of the effective rate.
3. Expand diagnostics to understand queue order, target overlap, parent/child constraints, interface direction, packet-mark provenance, FastTrack exceptions and dynamic queue precedence.
4. Add a dry-run planner that simulates the resulting policy graph and displays affected subscribers before any write.
5. Make multi-step apply, undo and rollback identity-safe and concurrency-aware; verify the post-write state for every mutation.
6. Add explicit operations for Queue Tree/Mangle lifecycle, with safe ownership markers and rollback that never removes user-authored rules.
7. Separate router telemetry from queue telemetry; do not label the sum of top-level Simple Queues as WAN throughput.
8. Add paging/limits and bounded refresh for large routers, plus stale-data timestamps and per-source availability states.
9. Move user-facing strings to Android resources and add translations for supported locales.
10. Add tests for RouterOS v6/v7 fixtures, source precedence, RADIUS overrides, overlapping CIDRs, queue ordering, failed writes, partial rollback, stale snapshots and UI critical paths.

## Change log

- Hardened Queue Center refresh so exceptions cannot leave the screen permanently busy; a failed read retains the last successful snapshot and reports that it may be stale.
- Corrected active static/dynamic queue counts so disabled queues are counted separately.
- Corrected subscriber target matching for plain IPv4 host targets without an explicit `/32`.
- Added undo behavior for an individual queue enable/disable operation.
- Hardened the quality-measurement busy lifecycle so measurement exceptions do not leave its UI stuck.


- Subscriber speed-source matching now handles comma-separated targets, whitespace, host targets without a CIDR suffix, IPv4 CIDR ranges, and RouterOS `true/yes` flags. The subscriber view displays matched direct queues and broader group queues as evidence; a RADIUS session marker is no longer presented as proof that the account is specifically managed by User Manager.
- Queue metrics and diagnostics normalize RouterOS boolean flag values and trim queue target entries before matching.

- Read-only QoS diagnostics now compare active `mark-packet` rules with Queue Tree packet marks, flag a mark reused across different Mangle chains as a direction-review warning, and report Queue Tree entries whose RouterOS byte and packet counters are both explicitly zero. Missing counters are treated as unknown, not as zero.
- These findings are review signals only: shared packet marks across chains can be intentional, and zero counters are only a snapshot. The analyzer does not infer upload/download correctness from interface names and does not modify Mangle, FastTrack, or Queue Tree configuration.

- Unified-profile and shared-cap rollback now re-check current parent relationships before detaching children. They refuse to overwrite a profile/queue that has since been moved elsewhere, detach only rows still owned by the policy being removed, and retain a parent/type resource while other objects still reference it. Partial unified-profile linking failure attempts identity-checked cleanup of the selected profiles.

## Validation status

The changes above were applied directly to `main`. Automated tests and Android builds have not been run in this work session; production readiness is therefore not certified.
