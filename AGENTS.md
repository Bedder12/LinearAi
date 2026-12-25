# Linear AI working instructions

Linear AI is an Android-first handwriting workspace for mathematics students. Step-by-step
math feedback is a future goal.
The [feature map](docs/development/FEATURE_MAP.md) covers the single-page app available today.

## Decide what governs the task

1. **Permission** comes from the owner's instructions and one explicitly approved GitHub Issue.
   Read the issue and comments. An open issue, a chat transcript or a roadmap “Next” line alone grants no authority.
2. **Current behavior** comes from the checked-out source and tests at the recorded SHA.
   Start with the [dated status and merged evidence](docs/ux-redesign/PROGRESS.md#current-status).
   Only observed results support runtime claims. The README, [architecture overview](docs/ARCHITECTURE.md)
   and [learning plan](docs/ENGINEERING_LEARNING_PLAN.md) predate the Room-backed workspace.
3. **Design and dependencies** come from [S01](docs/ux-redesign/research/ux-spec.md)
   and the [S02 handoff and ADR index](docs/ux-redesign/research/architecture/S02-implementation-handoff.md).
   Read the relevant decisions, prerequisites and test gates. S00–S19 is a dependency plan.
   Proposals and provisional decisions grant no schema, API or security approval.

If a conflict leaves scope, safety or approval unclear, stop and ask orchestration to resolve it.

## Protect student work

- Keep document, page, work-session and stroke IDs stable. Commit content, revision and ordered outbox
  events together in Room. Never replace unreadable work with an empty document.
- Retry exact committed batches. Acknowledge only the sent snapshot, preserving later edits.
  Keep pending history on failure, gaps or conflict. Never silently reset or overwrite it.
- V1 `POST /analysis/check` acknowledges ink revisions only. It provides neither math analysis nor
  authenticated backup. A UUID grants no authorization. Keep automatic uploads debug-only.

## Work on one issue

Follow the [workflow](docs/development/WORKFLOW.md). Inspect branch and local changes, record the
baseline, isolate the work and give a short plan before editing. Run the applicable checks and report
exact results, skips and risks. Android test compilation alone proves no device behavior.

Open one focused PR against `main` when authorized. **Stop for independent review and orchestration.**
Do not self-approve, merge, deploy or start another issue.

## Code Review Rules

Follow the [independent review procedure](docs/development/REVIEW.md). Read the linked,
explicitly approved issue and comments. Record the base and head SHAs. Compare the full diff
and changed paths with the approved scope, acceptance criteria and unresolved design decisions.

- Check correctness and regressions against [student work safeguards](#protect-student-work).
  Preserve identities, atomic Room writes, ordered delivery and exact acknowledgment. Never
  silently drop, overwrite or recreate unreadable work. Flag UUID-based access, sync presented
  as math analysis and claims about unimplemented or unverified roadmap features.
- Inspect existing and new tests and the CI evidence for this head. Flag weakened assertions,
  suppressed failures and bypasses. Report missing, insufficient, failed or inconclusive checks.
  Passing CI grants no product acceptance, security approval or merge authority.
