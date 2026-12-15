# S06-B — Single-document route ownership

**Status:** Implemented in a review branch; runtime and CI gates remain.

## Dependency and boundary

S06-B depends on the S03 persisted document identity and S06-A adaptive shell, **not** on closing S04's deferred offline/lost-response/conflict recovery gates.

The current Room repository has one anchored document and global mutation methods, not document-ID-addressed operations. S06-B introduces *only* a typed application-level route for the anchored document. This is **not** multi-document navigation, full NavHost/back-stack, deep links, or Home/Library.

## Changes

- `AppRoot` owns the current route; `AppNavigationViewModel` resolves the existing persisted document ID and preserves that route through Activity recreation. Failures surface an explicit non-destructive retry state.
- The workspace composition and ViewModel key are bound to that document ID.
- The workspace ViewModel verifies that the document loaded from Room matches the requested route **before making it editable**. A mismatch shows an error rather than rendering another document.
- The selected pen/eraser tool uses `SavedStateHandle`, so Activity state restoration can restore it independently of the durable ink data. The existing `rememberSaveable` page-sidebar expansion remains UI-only.
- No changes to Room schema, sync sender/coordinator, HTTP API, revision semantics or ink events.

## Acceptance and non-claims

- JVM tests: route uses exactly the persisted ID, not a new random ID; load failure has an explicit non-destructive retry; mismatched route fails closed; tool state can restore from SavedStateHandle; route/load does not create edit revisions.
- Android CI: debug build, test compilation, JVM unit tests, lint.
- Runtime device gate: verify orientation/Activity recreation retains the same document and tool; no outbox/revision changes from layout navigation.
- The existing single-anchor `WorkspaceRepository` is **not safe for switching between different document IDs**. Before adding Home/Library, implement document-ID-scoped repository queries and writes (or a strictly bound repository) with transactional identity checks and lifecycle tests. Do not add a second route until that dependency is satisfied.
- No claim that Back navigation, multi-document switching, cloud sync reliability or math analysis is completed.
- S04 recovery remains deferred and not passed.
