## Issue and scope

Link the approved issue. Give the baseline SHA, outcome, changed paths and exclusions.

## Evidence

| Criterion | Exact command or steps | Observed result and evidence link |
|---|---|---|
| Local checks | | |
| Device or emulator (model, API, input) | | |
| CI at this head | | |

Include executed counts, failures and skips. Mark filtered jobs **not run** and explain any N/A.
List unverified cases, remaining risks and the decision needed from review.

## Independent reviewer checklist

- [ ] The diff fits the approved issue and satisfies its acceptance tests.
- [ ] Data integrity is accounted for, including IDs, ink, revisions and the outbox on failure or retry.
- [ ] Security, ownership, schema, migration and compatibility impacts are addressed or explained as N/A.
- [ ] Runtime claims have device/emulator or integration evidence. AndroidTest compilation is reported separately from execution.
- [ ] Skips and gaps are visible. Approval, merge and follow-up work remain separate decisions.
