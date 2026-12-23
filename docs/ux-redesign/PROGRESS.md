# Linear AI UX redesign — progress

## Current status

**2026-12-23** · Verified against `main` at [`195d4bcb65a9724c92023d8307b58f621e3edefa`](https://github.com/Bedder12/LinearAi/commit/195d4bcb65a9724c92023d8307b58f621e3edefa).
This overview supersedes older status and “Next” entries below. Those entries retain their original
evidence and approval states. At this baseline, [issue #33](https://github.com/Bedder12/LinearAi/issues/33)
authorizes only the OPS-001 documentation and templates. Check the live issue and assignment
before acting on any follow-up.

### Implemented on main

- S03 Room persistence and transactional outbox ([#21](https://github.com/Bedder12/LinearAi/pull/21), [#22](https://github.com/Bedder12/LinearAi/pull/22)) now back the running workspace.
  S04 adds debug-only foreground v1 ink sync and a durable server-confirmation checkpoint
  ([#24](https://github.com/Bedder12/LinearAi/pull/24), [#25](https://github.com/Bedder12/LinearAi/pull/25)). Room schema version 2 does not change the v1 wire protocol.
- The adaptive shell and single-document route ([#28](https://github.com/Bedder12/LinearAi/pull/28), [#29](https://github.com/Bedder12/LinearAi/pull/29)) host the
  [single-page journeys](../development/FEATURE_MAP.md). [#30](https://github.com/Bedder12/LinearAi/pull/30) added Clear confirmation and
  eraser deduplication. [#31](https://github.com/Bedder12/LinearAi/pull/31) added polite status announcements and recreation coverage.
  [#32](https://github.com/Bedder12/LinearAi/pull/32) moved Clear page and Sync details into More. These merges do not close every S06–S08 gate.

### Tested at the cited revisions

- [S03-B](research/architecture/S03-B-runtime-integration.md) records force-stop and reopen after a
  local commit on API 35. [#26](https://github.com/Bedder12/LinearAi/pull/26) reports seven migrated PostgreSQL integration tests, including
  HTTP replay with a simulated lost acknowledgment. [#28](https://github.com/Bedder12/LinearAi/pull/28) records a live debug run through revision 46.
- [#31](https://github.com/Bedder12/LinearAi/pull/31) reports 39 instrumented tests on a Medium Tablet API 35 emulator, including Activity
  recreation. [#32](https://github.com/Bedder12/LinearAi/pull/32) reports 58 JVM tests and 40 instrumented tests on a managed Pixel 5 API 35.
  These are prior results. [Android CI](../../.github/workflows/android.yml) compiles and packages
  instrumented tests without executing them.

### Decisions and gaps

[S01](research/ux-spec.md) remains the final design baseline.
[S02](research/architecture/S02-implementation-handoff.md#consolidated-adr-status) remains an architecture
handoff. Neither grants new schema, contract or security approval.

- **Provisional and proposed decisions** retain their original status. ADR-001 and ADR-002 are
  provisionally accepted for planning. ADR-003 and ADR-004 are reconciled proposals.
  ADR-005 through ADR-007 are proposed.
- **Deferred work** includes S04 live lost-response and conflict recovery, process death during upload,
  final UI checkpoint verification, S05/S09 authorization decisions and physical stylus verification.
- **Unverified cases** include actual rotation across window sizes, inset hit targets, manual TalkBack
  traversal and backup/restore. [S00](research/current-state-audit.md) remains partial. The reported
  black ink artifacts and unwritable area near the toolbar have no verified cause or fix.

## Historical entries

**S02 starting revision:** `86e5ecdd65bbc127f2da49c03c00732f9ca2b124`
**Reviewed checkout HEAD at orchestration start:** `35e006a81fb6ffc83f0cf95d5d19a7a94bcca4c0`
**Live completion review HEAD:** `f09ea86d2dd3429421e12d7be854be965166f016`
**Pre-existing untracked item preserved:** `backend/app/services/ink_state` (zero bytes; not included)
**Branch:** `docs/s02-architecture-design`
**Updated:** 2026-11-19

| Slice | Status | Evidence / blocker |
|---|---|---|
| S00 — Repository baseline and behavior audit | Partial | [Audit](research/current-state-audit.md) and emulator captures in [evidence/](research/evidence/). Android/backend checks ran; PostgreSQL-dependent tests and full E2E remain blocked by unavailable Docker engine. Exact eraser event trace and physical stylus behavior remain unverified. |
| S01 — UX specification and wireframes | Complete (design baseline) | [Final UX spec](research/ux-spec.md), [S01 instructions](slices/S01.md), component/navigation hierarchy, phone/tablet screen layouts, resolved interaction decisions, J01–J08 desk-check, accessibility targets, and S02 technical handoff recorded. No production code changed. User testing/runtime validation is not claimed. |
| S02 — Architecture and API contract decisions | Complete (architecture handoff; implementation gated) | [S02 instructions](slices/S02.md), [seven ADRs](research/architecture/), and [dependency-ordered implementation handoff](research/architecture/S02-implementation-handoff.md). A/B accepted provisionally; C/D reconciled proposals; E/F/G proposed. S03 local-only readiness is conditional on page profile, Ink serialization, and backup gates; cloud sync additionally requires authorization. No production code/API/database/dependency changes. |

### S03 implementation

| Slice | Status | Evidence / blocker |
|---|---|---|
| S03-A — Durable local persistence foundation | Implemented and validated on `feat/s03a-local-persistence-foundation`; runtime integration recorded separately | [S03-A handoff](research/architecture/S03-A-local-persistence-foundation.md). Room schema v1, local Ink codec, transactional repository/outbox, and focused tests are in place. Debug build, 29 unit tests, instrumented-test compilation, 26 Pixel API 35 instrumented tests, and lint passed. The S03-B handoff records integration into the live workspace and process-death/reopen evidence. |
| S03-B — Runtime integration and process-death recovery | Implemented and process-death validated on `feat/s03b-runtime-persistence`; PR pending | [S03-B handoff](research/architecture/S03-B-runtime-integration.md). The live workspace now loads and mutates through the Room repository; local save/error and pending-outbox status are distinct. Separate seed and recovery instrumentations passed across a verified force-stop/relaunch (PID 5663 to 5721). Full direct API 35 instrumentation passed 31 tests; build, JVM tests, instrumentation compilation, and lint passed. The managed-device task could not start its emulator and therefore ran 0 tests. Backup/restore policy, sync dispatch, and recovery UX remain open. |

S03 as a whole remains in progress; completion of S03-B's process-death gate does not imply later S03 slices are implemented. S00 is intentionally not marked complete. S01 is complete only as a design/planning baseline; it does not resolve S00's technical/E2E blockers or indicate that planned features exist. S02 is complete only as an architecture handoff; proposed/provisional decisions are not implementation or runtime validation. PostgreSQL/E2E, exact eraser tracing, and physical stylus verification remain open.


### December 2026 continuation (append-only; supersedes stale 2026-11-19 implementation status)

- **S03:** Local Room repository/outbox and process-death evidence recorded in S03 implementation notes; core persistence implemented. Backup/restore policy remains open.
- **S04:** Foreground sync, exact acknowledgment checkpoint, and instrumentation/HTTP/PostgreSQL test scaffolding implemented in merged PRs #23–#27. On 2026-12-15, user-observed Android log shows sequential acceptance through revision 46 and PostgreSQL `work_sessions.accepted_revision = 46` for the tested session. True live lost-response, conflict-recovery, process-death-during-upload and final UI checkpoint gate are **deferred by user**; never mark S04 recovery complete.
- **S06-A:** Adaptive available-width rules and safe-drawing padding landed in merged PR #28; Android CI green. Visual/device checks still open.
- **S06-B:** Typed single anchored-document route owner and document-keyed workspace ViewModel proposed in PR #29; pending CI and review. This does not constitute Home/Library, NavHost/back-stack, multi-document CRUD, or S06 completion.
- **Next:** Verify S06-B runtime route/lifecycle behavior; then continue S06 scoped navigation/adaptive accessibility work, before S07. S04 recovery remains on hold until revisited.
