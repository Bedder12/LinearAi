# Working agent handoff

Use this in the issue or PR. Link existing evidence instead of repeating it. Mark missing items explicitly.

| Field | Record |
|---|---|
| Task | Issue link, objective, approval and current state |
| Revision | Base branch and full baseline SHA, working branch, commit and PR links |
| Scope | Changed files and behavior, dependencies checked, deliberate exclusions and deviations |
| Risk | Effect on data, identities, outbox, security and migrations |

## Evidence at the reported commit

| Acceptance criterion | Exact command or steps and environment | Observed result, exit code, counts and evidence link |
|---|---|---|
| … | … | … |

For **runtime proof**, name the device/emulator, API, input, services and observed before/after state.
Link sanitized artifacts or explain why unavailable. Report **CI** jobs separately from local checks.
Distinguish compilation, execution, failures, skips and jobs not run.

## Stop point

List unverified cases, blockers and residual risks. State where work stopped, who reviews and which
decision is needed. Leave the PR unmerged.
