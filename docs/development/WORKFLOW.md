# From an approved issue to review

Start with [AGENTS.md](../../AGENTS.md). Keep the objective, decisions and blockers on the GitHub
Issue. Keep the diff, test evidence, review and outcome on its linked PR. Put material decisions
from chat there so another agent can resume without the transcript. Assignment is manual.
Opening or approving an issue does not dispatch Codex.

## Who decides

| Role | Responsibility |
|---|---|
| Product owner | Sets priorities, accepts product behavior and authorizes changes to scope or risk. |
| Orchestration | Checks dependencies, records approval and assigns one issue. Evaluates independent review and decides whether to return the work or recommend merge to the owner. |
| Working agent | Plans, implements and verifies only the assigned issue. Opens the PR and stops. |
| Independent reviewer | Compares the actual diff and evidence against each acceptance criterion. Reproduces risky claims and reports gaps or recommends acceptance. |
| CI | Reports results for triggered jobs at a particular commit. It cannot grant approval or prove unexecuted tests. |

## State and handoff

Record transitions in the issue or linked PR. No custom labels are required.

1. **Proposed → Approved.** Use the [task specification](TASK_SPEC_TEMPLATE.md).
   Orchestration confirms the owner's scope, dependencies, required proof and stop point.
2. **Approved → In progress.** The assigned agent reads the issue and comments, checks
   [current status](../ux-redesign/PROGRESS.md#current-status) and locates the relevant
   [S02 dependencies and acceptance tests](../ux-redesign/research/architecture/S02-implementation-handoff.md#dependency-ordered-implementation-plan).
   Record a short plan and baseline before editing.
3. **In progress → In review.** Inspect the full diff, run the applicable checks below and open
   one PR against `main` referencing the issue. Fill the [PR template](../../.github/pull_request_template.md)
   and use the [handoff](HANDOFF_TEMPLATE.md) to link evidence. Stop here.
4. **In review → In progress** only for requested in-scope revisions. Recheck the new head.
   **In review → Closed** after an authorized maintainer merges following review or the owner
   records why work ended without a merge. A merge grants no permission for the next task.

**Blocked** can interrupt any active state. Preserve the work, record the missing evidence,
decision or failing gate and resume only once resolved. Get explicit owner approval for scope
expansion, new dependencies, destructive actions, deployments or paid services. Obtain the relevant
architecture and security review before changing schemas, migrations, wire contracts, ownership,
backup, credentials or public access. Never publish secrets, personal ink or private logs.

## Isolate the change

- Inspect `git status --short --branch --untracked-files=all`, `git remote -v` and `git worktree list`.
  Leave unrelated staged, unstaged and untracked files intact.
- Refresh `origin/main` with `git fetch origin main` and record `git rev-parse origin/main`.
  Branch from that SHA using a name like `docs/ops-001-agent-harness`. For a busy checkout, use
  `git worktree add -b <branch> <new-directory> <baseline-sha>` with the recorded values.
- Stage only intended paths. Check `git diff --cached --check` and read `git diff --cached`.
  After committing, compare `git diff --name-status <baseline-sha>...HEAD` with the approved scope.
  Push only the issue branch. Never reset someone else's checkout or force-push shared history.

## Choose checks by impact

Use the issue's acceptance tests plus the relevant rows. Examples assume PowerShell at the repo
root unless marked `backend/`. See [environment setup](../DEVELOPMENT.md) and
[local full-stack setup](../LOCAL_DEVELOPMENT.md).

The [Verification Gate](VERIFICATION.md) runs five jobs for every PR targeting `main` or `develop`.
Review the tested commit, PR head, counts and artifacts. The [runtime workflow](../../.github/workflows/android-runtime.yml)
runs the full managed-device suite, saves its reports, then runs [verify-ink](../../.agents/skills/verify-ink/SKILL.md)
separately. Do not add the two focused cases to the full count.

| Impact | Minimum evidence for the claim |
|---|---|
| Every change | Run `git diff --check` and check the staged or committed diff too. Record exact commands, results, skips and remaining risks. |
| Documentation or instructions | Resolve relative links and anchors with exact case. Check claims against source, merged PRs and workflows. For instructions, start a fresh session without naming files. Ask what loaded, which single issue is authorized, what tests apply and where to stop. Record automatic discovery separately from manual reading. |
| Android | Run `.\gradlew.bat :app:assembleDebug :app:assembleDebugAndroidTest :app:testDebugUnitTest :app:lintDebug`. [Android CI](../../.github/workflows/android.yml) builds, packages instrumented tests, runs JVM tests and lints. It never runs those instrumented tests. |
| UI, Ink, lifecycle or Room | Run `.\gradlew.bat :app:pixelApi35DebugAndroidTest` or `.\gradlew.bat :app:connectedDebugAndroidTest` on an isolated test target. Report device, API, input, executed counts and observed journey. Check IDs, strokes, revision and outbox before and after. Separate recreation from force-stop and synthetic touch from physical stylus. |
| FastAPI | In `backend/` with the dev environment active, run `ruff check .`, `pytest -q --ignore=tests/integration` and `python -c "from app.main import app; print(app.title)"` per [Backend CI](../../.github/workflows/backend.yml). PostgreSQL runs the integration directory separately. |
| Storage or sync | Check affected migrations, rollback, replay, gaps, conflicts and preservation of newer edits. For server persistence, in `backend/` with `DATABASE_URL` pointing only to a disposable PostgreSQL test DB, run `alembic upgrade head` and `pytest -q tests/integration` per [PostgreSQL CI](../../.github/workflows/postgres.yml). Use the [live debug checklist](../ux-redesign/research/architecture/S04-C2-sync-verification.md) for Android-to-database claims. |

During migration the four standalone workflows retain their path filters, including
[Docker smoke CI](../../.github/workflows/docker.yml). Report filtered standalone checks as
**not run**. All five jobs are mandatory in the unified run. Zero executed tests, a skipped
database fixture or a health check cannot establish a runtime pass. Link sanitized reports
or captures for observed behavior. Independent review remains required.
