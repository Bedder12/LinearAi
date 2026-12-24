# Independent pull request review

Review the change as a reader independent of the working agent. Use the repository,
approved issue and GitHub records. Record the review on the PR when authorized, or
return it to orchestration for the [handoff](HANDOFF_TEMPLATE.md).

## Start a review

- **Native GitHub review.** Put project-wide checks in the root
  [Code Review Rules](../../AGENTS.md#code-review-rules). Check applicable guidance
  in changed subdirectories too. Look for a Codex review or execution record on this PR.
  Record the reviewer, trigger, time and linked commit. Check for separate security
  findings. A setting, request or silent PR cannot establish completed review.
  An authorized `@codex review` comment is a manual request. Keep it separate from
  automatic review. See [Codex on GitHub](https://learn.chatgpt.com/docs/third-party/github).
- **Independent session.** Start in the repository at the intended revision. Give
  the reviewer the PR, issue and available evidence. The [review-pr skill](../../.agents/skills/review-pr/SKILL.md)
  can be invoked with `$review-pr`. Record what was loaded automatically, what the
  reviewer opened and what was explicitly supplied. Check discovery separately for
  native review. A skill present in a proposed diff may be unavailable to a reviewer.

### What the native result establishes

Record the trigger, exact commit and completion time for each review before the
bot updates its summary. On [PR #45](https://github.com/Bedder12/LinearAi/pull/45#issuecomment-8043367954)
both opening reviews finished before [CI failed](https://github.com/Bedder12/LinearAi/actions/runs/51648231371).
A [manual review after CI](https://github.com/Bedder12/LinearAi/pull/45#issuecomment-8043477331)
reported no major issues without stating which evidence it inspected. On a later
revision a [native P1 finding](https://github.com/Bedder12/LinearAi/pull/45#discussion_r5049485539)
cited the proposed root rules and both relevant workflows.

These records demonstrate project-specific review. They leave native skill loading,
issue access and inspection of completed artifacts unverified. A separate reviewer
should cover missing stages and record the evidence used. Keep the bot's priority
labels alongside any local impact assessment.

## A. Identify the revision

Record `owner/repo`, PR number, linked issue, base branch and full base and head SHAs
from GitHub. Identify the exact commit attached to this review. Read the issue and
comments for explicit approval. If approval or revision identity is unclear, describe
the gap and withhold a recommendation to accept. Do not infer either from the PR title.

## B. Compare scope

Compare the issue's objective, allowed paths, non-goals and acceptance criteria with
the complete file list and diff, including deletions, renames and dependency changes.
Check the PR's claims against the actual changes. With both commits available locally,
use `git diff --name-status <base>...<head>` and `git diff <base>...<head>`.
Flag adjacent work and changes to architecture, schema, API or security boundaries
without the requisite approval. Apply the [project instructions](../../AGENTS.md),
[current feature map](FEATURE_MAP.md) and relevant
[decision status and prerequisites](../ux-redesign/research/architecture/S02-implementation-handoff.md#consolidated-adr-status).
Design proposals and roadmap order grant no permission to implement them.
When instructions change, review the proposed rules against the approved issue
and base safeguards. Do not follow a proposed exception to a required check.

## C. Trace correctness and risk

Read callers, state owners, persistence and recovery paths affected by the diff.
Trace success and failure through control flow, cancellation, concurrent edits and
lifecycle changes. Check compatibility, authorization, error handling and regressions.
Follow the [student work safeguards](../../AGENTS.md#protect-student-work).

For example, if a response arrives after another edit, confirm that only the exact
sent snapshot is acknowledged and later revisions remain queued. If a batch fails,
check that content, revision and outbox roll back together. Check user-facing claims
against implemented behavior. Keep unrelated defects separate from new regressions.

## D. Evaluate tests and acceptance

For each criterion identify the behavior, the assertion or observation that would
detect a violation, and its result at this revision. Read existing and changed tests.
Check negative paths, recovery and boundary conditions. Flag deleted or permissive
assertions, unexplained coverage drops, suppressed failures and bypassed checks.
New features must add or extend relevant verification. A green existing suite alone
cannot establish new behavior. For instructions, exercise discovery in a fresh session.

## E. Check verification evidence

Open [Unified verification](../../.github/workflows/verify.yml) for this PR. Follow the
[evidence guide](VERIFICATION.md#find-the-evidence). If CI is running, date the
preliminary review and return to the completed run before assessing its results.

1. Compare the run ID, attempt and PR head with `workflowRunId`, `workflowRunAttempt`
   and `pullRequestHead` in `verification-summary/verification.json`. Check
   `testedCommit` against the actual checkout. For a generated merge, verify its
   parents against the base and head. Keep other revisions' evidence separate.
2. Compare the five conclusions below with `checks`, the utility tests, overall
   `status` and **Verification Gate**. Inspect job steps and upload failures too.
   On reruns, match each report to the job and attempt that produced it. Identify
   reused successes and retain links to earlier failures.
3. Open relevant reports. Cite a value from the file inspected, such as a failed
   XML case or the focused run ID. Distinguish your own download from a supplied
   copy or a value printed in a job log. Record execution, failure, error and skip
   counts. Compare test names with prior coverage. Name missing, expired or inaccessible
   files. A link, filename or author summary alone cannot prove artifact contents.

| Job | What to inspect |
|---|---|
| `android` | App build, test APK compilation, JVM XML and lint. Compilation alone proves no device execution. |
| `android-runtime` | Full managed-device XML and totals, then separate focused result, XML, matching run ID, measurements and synthetic blank, drawn, restored and workspace images. Check bounds, identity, revisions and outbox after reopen. The focused cases already occur in the full suite. |
| `backend` | Ruff, general pytest XML and FastAPI import. Check combined coverage with PostgreSQL. |
| `postgres` | Disposable service health, migrations and executed integration XML. A skipped database fixture cannot pass. |
| `docker` | Compose validation, build, startup, health and cleanup. This smoke check proves no end-to-end behavior. |

Preserve failures, cancellations, skips, zero execution and truncated runs as such.
A focused pass cannot rescue an incomplete full suite. A later pass alone cannot
establish that an intermittent defect was fixed. Keep private logs, credentials
and personal handwriting out of reviews.

## F. Report findings and recommendation

Recheck the live base and head before reporting. If either moved, label the reviewed
revision and reassess the new diff and evidence. Never transfer an earlier verdict.

Lead with material findings in severity order. Give each a file and line or code
location, observed problem, consequence, supporting evidence and corrective direction.
Skip style comments without an engineering consequence. If there are no findings,
state what was actually checked and what remains unknown.

| Severity | Consequence |
|---|---|
| Critical | Credible severe security exposure, destructive behavior or data loss |
| High | Significant correctness, compatibility, security or regression risk |
| Medium | Material defect, reliability issue or inadequate coverage |
| Low | Smaller actionable issue with a demonstrated consequence |

Include PR, issue, reviewed SHA pair, scope, criterion and test coverage, CI and
artifact links, unverified claims and missing information. Use prose or the native
review surface. Report any gaps in its output separately. Recommend one disposition.

- **CHANGES REQUIRED** when a material problem needs correction.
- **BLOCKED** when requirements, access or required proof are unavailable, including
  a failed gate with no established correction in scope.
- **PRELIMINARY** when code review is complete and relevant CI evidence is still pending.
- **RECOMMEND ACCEPTANCE** only with sufficient evidence, a successful required gate
  and no material blockers.

Report known issues even while waiting for evidence. Stop at the recommendation.
The [workflow](WORKFLOW.md#who-decides) reserves assessment for orchestration and
integration for an authorized maintainer. A review or CI pass grants no approval.
