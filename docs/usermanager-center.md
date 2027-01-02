# User Manager Center — Technical Audit

Last reviewed: 2027-01-02
Branch: `main`

## Scope and architecture

The User Manager center is a RouterOS-backed subsystem, not a local subscriber database. The center is registered through `NavigationCatalog.userManagerMain`, `userManagerPackages`, and `userManagerMaintenance`, and its home entry is `UserManHomeScreen`.

The current implementation is distributed across these layers:

- **UI:** `ui/screens/modules/UserManHomeScreen.kt`, `UmUsersScreen.kt`, the User Manager profile/limitation/generation/archive/setup/cleanup screens, and shared active-session and usage screens.
- **ViewModels:** `UserManHomeViewModel`, `UmUsersViewModel`, `UserManViewModel`, plus the focused ViewModels for user detail, generation, sessions, workspace and archive.
- **Data:** `data/userman/UserManSource.kt` coordinates reads, writes, cache invalidation, capability detection and dialect selection.
- **RouterOS dialects:** `UserManV6Dialect` and `UserManV7Dialect` isolate the different menu paths, fields and operation semantics.
- **Domain:** User Manager models, use cases, status/renewal/edit/bulk rules and the shared assignment/usage engine.
- **Tests:** extensive focused tests under `app/src/test/java/ps/mgtik/hotspot/data/userman` and `domain/usecase`.

## Functions currently present

### Accounts
- List, search, filter and page through RouterOS User Manager users.
- Create accounts, edit password/comment, enable and disable accounts.
- Select visible users and perform sequential bulk enable/disable with per-account verification and partial-result reporting.
- Read account usage, sessions, profile assignments and related status through shared data services.

### Packages and policy
- List, create, edit, rename and remove packages/profiles and limitations.
- Link and unlink profile limitations, inspect package assignments and verify package changes.
- Apply package activation and renewal operations.
- Categories and classifications are separate adjacent screens and are part of the center navigation.

### Sessions, history and usage
- Open User Manager-scoped active sessions and user workspace.
- Read session history and usage summaries.
- Use assignment aggregation to derive subscription states and expose filters such as active, waiting, used, expired, no profile and needs review.

### Generation, archive and maintenance
- Generate accounts in batches and verify created users.
- Browse/restore archived records and run cleanup workflows.
- Check service availability, inspect RADIUS runtime counters, inspect RouterOS capabilities, audit schema/logging/read sources, back up the User Manager database, optimize it where supported, and scan/remove orphan limitations.

## RouterOS compatibility and operational behavior

- The source selects a dialect from the detected RouterOS generation and supports distinct v6 and v7 command paths.
- The v6 dialect documents the legacy `/tool/user-manager` customer model and the v7 dialect uses `/user-manager` resources.
- Capability-dependent optimizations are gated by evidence from router probes. An inconclusive probe is not treated as support.
- User list pages are pages over a shared in-memory snapshot. They are **not server-side RouterOS pagination**: the source must read the full users table before slicing it into pages. This is the main known scale limitation for very large installations.
- Some destructive operations refuse to proceed when the assignment inventory is incomplete or required RouterOS IDs are missing. This is safer than deleting users while leaving unknown profile assignments behind.
- Router commands and live RADIUS behavior still require validation on representative RouterOS v6 and v7 routers. Repository code and unit tests alone cannot certify field compatibility, permissions, or production behavior on every router build.

## Findings and fixes in this review

1. **Filter/page race:** changing a search or filter while another list load was active could leave the filter applied only to the currently loaded page. The ViewModel now resumes full-snapshot loading after the active refresh/page operation finishes. The full-snapshot predicate is extracted and covered by a new unit test.
2. **Cancellation state:** list refresh, next-page loading and full-snapshot filtering now release their loading state in `finally`, while rethrowing coroutine cancellation. Unexpected read exceptions are surfaced as state errors.
3. **Bulk operation cancellation:** completed per-account enable/disable results are retained in UI state if the bulk operation is cancelled, and the saving state is released. This avoids presenting already changed router accounts as unchanged locally.
4. **Setup and maintenance cancellation:** status checks, read checks, schema/logging/capability probes, settings save and database maintenance now release their busy flags in `finally` blocks. Single-account enable/disable, details update and account creation also release the saving state when cancelled or when an unexpected exception occurs.
5. **Home localization:** the User Manager home RADIUS summary, no-server/error states, package-readiness label and package-management action now use Arabic/English string resources rather than hardcoded Arabic copy.
6. **Refresh diagnostics:** a failed assignment-aggregate read is now included in the user-list refresh error selection instead of silently disabling subscription-state filters without explaining why.
7. **Audit failure isolation:** a failed audit write no longer stops the remaining bulk account updates or falsely reports a successful RouterOS mutation as failed. The UI reports the audit-log failure separately from the router-side result.
8. **Missing router feedback:** list paging/filter continuation and single/bulk account actions now expose a clear state error when no router is configured instead of silently returning.
9. **Maintenance localization:** the RADIUS configuration evidence, runtime counters, unsupported/no-data states and orphan-list overflow marker now use Arabic/English resources.
10. **Account workflow localization:** user-list ViewModel messages for router availability, validation, paging/filter failures, single/bulk mutations, cancellation and audit failures now resolve through the application locale. Generation profile-load and local archive fallback errors also have Arabic/English resources. Raw RouterOS/domain errors remain unchanged so diagnostic details are not discarded.
11. **Design-system consistency:** user-list and profile limitation-selection checkboxes, primary extended action, generation form fields/chips/submit action, and archive search/navigation/export actions now use shared MGTik design-system controls where their APIs fit.
12. **Account audit events:** account creation and failed create/enable/disable/detail-update attempts now produce explicit audit actions; successful single and bulk mutations remain separately recorded. The ViewModel now inspects the returned `AppResult` from the audit repository instead of treating any non-throwing call as success. Audit failures are isolated from router writes and surfaced without pretending the router mutation was rolled back.
13. **Component operations audit/cancellation:** profile/limitation create/edit/clone/rename/delete/import/restore already record operation actions through the component service. The service now checks the audit repository result for component operations and imports, and writes a best-effort audit-failure marker to the component operation log instead of allowing a failed audit result to turn a successful router write into an exception. Refresh, operations and restore also release busy/loading state in `finally`, while preserving cancellation propagation. Restore exceptions are converted into the existing localized component error state.
14. **Generation and archive cancellation:** local generation always releases its submitting state, profile refresh always releases loading, and local archive reads now rethrow cancellation while clearing loading in `finally`.
15. **Cleanup audit outcomes:** cleanup now treats only `AppResult.Success` as a confirmed audit write. A failed start audit blocks deletion/clearing; failed batch/end audit writes for both per-item cleanup and whole-router-log clearing are recorded as `AUDIT_WARNING` entries in the local cleanup run record without changing verified router outcomes. The fallback local marker is best-effort.
16. **Renewal audit outcome:** direct User Manager renewal no longer treats an uninspected audit call as success. It checks the returned `AppResult`; if the router renewal succeeds but the final audit write fails, the local operation state is marked `SUCCESS_AUDIT_FAILED` while the router result remains successful.
17. **Account-list localization and filter consistency:** the visible/total account count now uses Arabic and English resources. If the assignment snapshot is unavailable after refresh, the subscription-state filter is reset to `ALL` so the UI does not silently retain a filter that cannot currently be evaluated.
18. **Ambiguous single-account creation:** if the RouterOS create request times out or the connection drops after sending, `UserManSource.createUser` now performs a read-back and confirms matching account attributes before reporting success. If verification is unavailable or does not match, the original error is retained; the app does not blindly resend the create command.
19. **Ambiguous single-account deletion:** `deleteAndVerify` now reads the account again after a timeout or connection loss. It reports deletion as successful only when the follow-up read confirms the account is absent; otherwise it preserves the original error for safe operator review.
20. **Package activation verification under concurrency:** RouterOS v7 activation now confirms that the number of assignments for the requested package increased, rather than accepting any increase in the user's assignment-row count. This prevents an unrelated concurrent package assignment from being mistaken for successful activation. A focused fake-router regression test covers that race.
21. **Package deletion guard at the dialect layer:** `BaseDialect.deletePackage` now checks the live user-to-package assignment map and refuses deletion while any user is assigned to that package. This protects both RouterOS v6 and v7 even when deletion is invoked outside the package screen; focused fake-router tests cover both dialects and verify that the profile, derived limitation, and link remain intact.

22. **Independent Limitation deletion guard:** direct deletion now refuses while any Profile↔Limitation reference exists; it no longer silently detaches links. Bulk orphan cleanup applies the same reference check and skips linked limitations even when their names carry the application prefix.
23. **Limitation rename integrity:** rename snapshots every referencing Profile and its schedule, creates any missing new-name links with the original `from-time`/`till-time`/`weekdays`, verifies the complete replacement set, and only then removes stale old-name links. Same-name rename is a no-op and occupied target names are rejected. If link verification fails, the operation attempts to restore the original limitation name, links and schedules before rethrowing. Fake-router tests cover multiple schedules and a failed replacement.

24. **Shared Limitation write guard:** direct `updateLimitation` and package-managed writes now refuse to change a Limitation that is also linked to another Profile. The error identifies the shared-reference condition instead of silently changing every consumer. A regression test confirms a rejected edit leaves the router value untouched; to customize one consumer, create a separate Limitation and relink that Profile.

25. **Bulk Profile↔Limitation update rollback:** `setProfileLimitations` now snapshots the complete existing link rows (including schedules), applies additions/removals, and verifies the resulting set. If a step fails, it attempts to restore the original links and schedules, verifies the restored snapshot, and preserves the original operation error while attaching any rollback failure. Restoration runs in `NonCancellable` so cancellation does not immediately prevent cleanup. A fake-router regression test covers a removal failure after a new link was added; it has not been executed.

26. **Profile deletion guard and rollback:** الحذف المباشر لـ Profile يرفض الآن التنفيذ إذا كان هناك مستخدمون مسندون إليه، كما يحفظ روابطه وجداولها ويتحقق من إزالة الروابط قبل حذف Profile. إذا فشل الحذف وبقي Profile موجوداً يعيد الروابط والجداول ويتحقق منها. أضيف اختبار يحاكي فشل حذف Profile بعد إزالة الروابط؛ الاختبار لم يُشغّل.

27. **Profile rename integrity:** إعادة تسمية Profile تحفظ لقطة الروابط وجداولها، تنشئ الروابط بالاسم الجديد، تتحقق منها قبل إزالة القديمة، وتحاول التراجع إلى الاسم والروابط السابقة عند فشل الخطوات. أضيف اختبار يؤكد بقاء جدول الرابط كما هو بعد إعادة التسمية؛ لم يُشغّل.

## Remaining risks and work

- **Server-side pagination:** not available through the currently used RouterOS API adapters. Large user tables still require a full read for each fresh snapshot. Do not describe this as backend paging.
- **Very large datasets:** memory use and first-load latency should be measured against real routers with large user and session inventories.
- **UI localization/RTL:** the home, maintenance RADIUS diagnostics and account-list ViewModel messages now use Arabic/English resources. The complete User Manager screen family (including setup, packages, generation, archive, cleanup, dialogs and secondary actions) still needs a full RTL/LTR visual pass. Raw RouterOS/domain error strings remain unmodified. The account list, generation form and archive screen now use shared components for their primary controls. Remaining screen-specific controls and complex dropdown/dialog fields need a component-by-component design-system review.
- **Lifecycle coverage:** cancellation cleanup is now implemented across user list, setup/maintenance, component management, local generation and local archive reads. Dedicated coroutine/ViewModel tests for cancellation and concurrent-filter paths are still needed; the new pure filtering tests are not a substitute for those integration tests.
- **Router compatibility:** run controlled validation on supported v6 and v7 versions, including permissions, missing package, customer configuration, profile/limitation relationships, session history, RADIUS and interrupted writes.
- **Cross-center ownership:** User Manager users are distinct from local subscriber records and Hotspot users. Navigation intentionally exposes related subscriber, session, usage, package and archive services; integrations must preserve source ownership and must not silently treat these records as interchangeable.
- **Audit coverage:** user create, enable/disable, bulk enable/disable and detail-update success/failure paths emit explicit action identifiers and separate audit-write failures from RouterOS results. Component create/edit/clone/rename/delete/import/restore paths also record actions and preserve a fallback operation-log marker if the audit repository rejects a write. Per-item cleanup and whole-router-log clearing now block on a failed start audit and record best-effort local markers for failed batch/end audit writes. Direct renewal now records a local audit-failure outcome. Generation and archive restore still need an end-to-end actor/target/outcome matrix review; queued renewals and the cloud-managed renewal path need broader integration coverage.

## Tests

The repository already contains 31 focused User Manager data tests and 16 related user-domain/use-case test files for dialect behavior, reads, paging, sessions, capabilities, limits, package/profile assignment, setup, operation verification and domain rules. This review added:

- `ui/viewmodel/UmUsersFilteringTest.kt`: confirms when full-snapshot loading is required for text/status/profile/subscription filters.
- `ui/viewmodel/UmUsersUiStateTest.kt`: covers case-insensitive username/comment/profile search, combined status/profile filters, subscription aggregation filtering and behavior when subscription data is unavailable.
- `data/cleanup/CleanupDataTest.kt`: covers visibility of local audit-warning markers in cleanup run history.

The maintenance RADIUS diagnostics and user-list ViewModel now use matching Arabic and English string resources. The list checkbox is routed through the shared MGTik design-system component. New regression tests also cover referenced Limitation deletion, schedule-preserving Limitation rename and rejection of shared-Limitation edits; they have not been executed.

No Build, unit test, integration test, PR, CI workflow or GitHub Action was run as part of this review. Test source presence does not imply that the current branch passes those tests.

## Production-readiness assessment

The center is substantially beyond a UI prototype: it has real RouterOS-backed operations, v6/v7 dialect separation, shared reads, cache invalidation, capability probes, guarded destructive paths, verification and a meaningful unit-test base.

It is **not yet certified production-ready**. The outstanding blockers are real-router validation, very-large-dataset performance evidence, complete UI localization/RTL review, ViewModel concurrency/cancellation tests, and a complete audit-coverage review.
- Package rename now migrates every RouterOS v7 `user-profile` assignment (including historical periods) and verifies that no assignment remains under the old profile name; a failed partial migration attempts to restore only the rows changed by that operation. On v6, rename is refused while any user's `actual-profile` points to the package because that generation does not expose a verified writable assignment table. Fake-router regression tests cover both behaviors; they have not been executed.
- Package rename now snapshots existing Profile↔Limitation links, preserves each link's `from-time`/`till-time`/`weekdays` schedule, verifies the complete new link set before deleting stale links under the old Profile name, and attempts best-effort rollback of assignments, links, and component names on failure. Regression coverage checks stale-link cleanup and that a Limitation shared by another Profile is not renamed or detached. Tests remain unexecuted.


28. **Package upsert link integrity:** package updates now preserve the complete prior schedule of every explicitly removed Profile↔Limitation link in their rollback actions, rather than recreating a default all-day link. They also re-read and verify the final link set (exact equality for explicit limitation lists) and requested schedules. A mismatch fails the operation and invokes the existing reverse-order rollback. This change is source-reviewed only; tests and builds were not run.
