# Verification Gate

[Unified verification](../../.github/workflows/verify.yml) runs on PRs into `main` or
`develop`, including new commits, and pushes to either branch. Each run calls
all five local workflows in parallel. There are no path filters on this workflow. A newer
revision cancels an older run in the same event and PR or ref group. A manual diagnostic
run uses `workflow_dispatch` once the workflow is on the default branch.

## What runs

| Job | Required evidence | Artifact |
|---|---|---|
| [android](../../.github/workflows/android.yml) | Debug app build, test APK compilation, executed JVM cases, lint | `android-results` |
| [android-runtime](../../.github/workflows/android-runtime.yml) | Complete managed-device suite followed by a separate [ink check](../../.agents/skills/verify-ink/SKILL.md) | `android-runtime-results` |
| [backend](../../.github/workflows/backend.yml) | Ruff, executed non-integration pytest cases and FastAPI import | `backend-results` |
| [postgres](../../.github/workflows/postgres.yml) | Healthy disposable PostgreSQL 17 service, Alembic upgrade and executed integration cases | `postgres-results` |
| [docker](../../.github/workflows/docker.yml) | Compose configuration, build/start and HTTP health response | Step outcomes in the job summary |

**Verification Gate** runs after all five conclusions, including failures. It runs the
[verification](../../scripts/ci/test_verification.py) and
[diagnostic tests](../../scripts/ci/test_runtime_diagnostics.py) and passes the
[dependency results](https://docs.github.com/en/actions/reference/workflows-and-actions/contexts#needs-context)
to the [validator](../../scripts/ci/verification.py). Only five explicit successes, a
successful nonempty utility test run and matching checkout metadata can pass.
Failures, skips, cancellations, missing or invalid results block acceptance. A run
interrupted before it can publish evidence provides no pass.

## Find the evidence

Open the PR's **Unified verification** run. Check its attempt, the gate job summary
and the artifacts at the bottom of the run. Download artifacts within **14 days**.
Compare the PR head with the revision under review. GitHub normally
[checks out a generated merge commit](https://docs.github.com/en/actions/reference/workflows-and-actions/events-that-trigger-workflows#pull_request).
Rerunning failed jobs can reuse successful jobs from an earlier attempt of the same
run. Match each report's run ID, attempt and tested commit to the job that produced
it. Keep the original failure and rerun links. Use **Re-run all jobs** when you need
fresh evidence from all five jobs in one attempt.

- `verification-summary/verification.json` records schema version 1, workflow run ID,
  attempt, actual `testedCommit`, `pullRequestHead` (null outside PRs), status,
  per-job checks, cancellation and utility test outcome. `utility-tests.txt` contains
  the test names and result. Read the actual job conclusions too, including upload errors.
- Each JUnit check stages XML and `results.json` with run metadata, case totals,
  executed count, failures, errors, skipped count and report problems. The Android
  build artifact also includes lint XML and HTML. Test APK compilation proves packaging only.
- Runtime `verification/full/` preserves full instrumentation XML, counts and available
  synthetic ink captures before Gradle can overwrite them. `verify-ink/<uuid>/` contains `result.json`, `tests.xml`,
  `measurements.json` and the synthetic `workspace.png`, `blank.png`, `drawn.png` and
  `restored.png` where produced. `verification/focused/results.json` validates the focused XML.
  Check the UUID against the measurements and compare stroke IDs, outbox and bounds flags.
- Uploads run after failures where possible. Keep raw Gradle logs, logcat, secrets,
  personal data and actual student work out of artifacts. Generated evidence stays out of Git.

Use a fresh checkout and empty report locations for each run. Hosted jobs use isolated
runner directories, fresh Gradle tasks and a new ink UUID. The JUnit command takes a
directory of XML reports and a **new** evidence directory. It counts individual cases,
checks suite totals, and returns 1 for missing, empty, malformed, inconsistent, failed,
errored, skipped or zero-execution results. A process or reporting error also fails the
job. Compare counts and names with the previous good revision and investigate reductions
before accepting a change. Totals can change as tests evolve.

## Reproduce a failure

Check out the tested commit in an isolated worktree. See [development setup](../DEVELOPMENT.md).
Run from the root unless stated otherwise. Use a fresh output directory for each example.

### Android

Use JDK 17 in CI and the checked-in wrapper. On Windows substitute `.\gradlew.bat`.

```bash
chmod +x gradlew
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest
./gradlew :app:testDebugUnitTest --rerun
python3 scripts/ci/verification.py junit app/build/test-results/testDebugUnitTest build/check-jvm
./gradlew :app:lintDebug --rerun
```

Runtime uses the existing [Pixel 5 AOSP API 35 device](../../app/build.gradle.kts).
On hosted Ubuntu the SDK, x86_64 image and usable KVM acceleration are prerequisites.

```bash
"$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager" \
  'platform-tools' 'platforms;android-37.0' 'build-tools;36.0.0' 'emulator' 'system-images;android-35;default;x86_64'
"$ANDROID_HOME/emulator/emulator" -accel-check
./gradlew :app:pixelApi35DebugAndroidTest --rerun --console=plain -Pandroid.testoptions.manageddevices.emulator.gpu=swiftshader
python3 scripts/ci/verification.py junit app/build/outputs/androidTest-results/managedDevice/debug/pixelApi35 build/check-full
pwsh -NoProfile -File scripts/verify-ink.ps1
```

Check SDK and [emulator acceleration](https://developer.android.com/studio/run/emulator-acceleration)
failures before diagnosing an assertion. Missing XML or zero cases means execution
is unproven, even with Gradle exit 0. Inspect the failed test's XML, then the captures.
The [runner](../../scripts/verify-ink.ps1) returns **0** for a pass with fresh matching
evidence, **1** for a failed assertion, **2** for inconclusive or incomplete execution.
Only 0 with matching evidence is acceptable. Keep the two focused cases separate from
the full count, which includes them. Never substitute a connected device or relax bounds.
An intermittent overshoot was [observed in OPS-002](https://github.com/Bedder12/LinearAi/pull/35).
A clean run cannot establish a fix.

During gate validation the full suite sometimes stopped early with an empty XML
failure or reported a closed SQLite database in a workspace UI test. Check the
last recorded case and compare the full report with a previous complete run.
Record an early stop as incomplete even if the focused check passes. Preserve
the failing report before investigating or rerunning the same revision.

### Failure-only Android diagnostics

If the full Gradle step or full report validation fails, the runtime workflow runs the
[collector](../../scripts/ci/runtime_diagnostics.py) before focused ink can replace the
managed-device outputs. An ordinary pass or a focused-only failure produces no diagnostic
upload. Check the original job and gate even if collection fails or focused tests pass.
Cancellation or loss of the runner can prevent collection.

Download `android-runtime-diagnostics-<run-id>-<attempt>` within 14 days. The pinned
upload action publishes just `build/verification/diagnostics/runtime-failure.json`.
Keep the first attempt's link and download before rerunning. The next attempt uses a
different name. Match schema v1's run ID, attempt, tested commit and PR head to
`verification.json`. Read the full step and validation outcomes separately from the
Gradle exit code and the managed test engine's `test-result-exit-code.txt` value
(`instrumentationExitCode`). Neither code establishes why an Android process stopped.

Use the same checkout and fresh full-suite outputs for local inspection, before running
focused tests. Supply the saved runner-local console file if available. Missing inputs
are allowed. The collector creates `build/verification/diagnostics` and refuses to
reuse it.

```bash
REPORTS=app/build/outputs/androidTest-results/managedDevice/debug/pixelApi35
python3 scripts/ci/runtime_diagnostics.py "$REPORTS" "$RUNNER_TEMP/full-gradle.log"
```

CI passes `FULL_OUTCOME`, `REPORT_OUTCOME`, `GRADLE_EXIT`, `PR_HEAD`, `GITHUB_RUN_ID`,
`GITHUB_RUN_ATTEMPT` and `GITHUB_SHA`. Omit unknown values locally. The CLI writes
evidence only. It cannot validate a run or change a failure into success.

- `TEST-pixelApi35.xml` supplies report status, recorded, failed and skipped counts,
  and the last recorded and failed cases in XML order. `expectedCases` and
  `missingCases` compare the checkout's conventional Kotlin `@Test fun` declarations
  with recorded identities. This reference can miss new test patterns and does not
  establish what the runner scheduled. Unmatched identities disable the comparison.
- Timestamped `TestRunner` events in matching per-test logcat files supply independent
  start and finish markers and can recover a failure when XML is absent. Only test
  names matched to source and recognized exception classes may appear. The collector
  reads up to 2 MiB of XML and 512 KiB tails of the console and up to 128 test logs.
- An explicit process death, transport error or incomplete stream takes precedence over
  a reported exception or report problem. An empty failure or a low count alone leaves
  the cause `unknown`. Check `unavailableEvidence` for missing fields and sources.
  A managed emulator may already be gone. There is no live device query or replacement
  emulator. Never attach raw logs, messages, file paths, dumps or database contents.

In the [observed early stop](https://github.com/Bedder12/LinearAi/issues/40#issuecomment-8058160068),
the last XML case also had the latest start marker. The previous case had the latest
finish marker. Record that sequence and the missing count. A missing finish marker
cannot establish which test or process caused the interruption.

### Backend and PostgreSQL

From `backend/` in a fresh Python 3.12 environment run the following commands.

```bash
python -m pip install -e ".[dev]"
ruff check .
pytest -q --ignore=tests/integration --junitxml=../build/pytest/tests.xml
python ../scripts/ci/verification.py junit ../build/pytest ../build/check-backend
python -c "from app.main import app; print(app.title)"
```

The [pytest configuration](../../backend/pyproject.toml) collects `tests/`. Backend
excludes exactly `tests/integration/`, which PostgreSQL selects explicitly. At
`b18fb54`, comparing node IDs from `pytest --collect-only -q` with the same command
using each selection gave 21 total, 14 general and 7 integration, with no gaps or overlap.
The database fixtures would otherwise skip without a URL. Both jobs reject every skip.

Only use a **disposable PostgreSQL test database**. In the PostgreSQL workflow the
service health check runs before steps. For a local reproduction set `DATABASE_URL`
to a separate disposable instance and confirm the target before running migrations.

```bash
alembic upgrade head
pytest -q tests/integration --junitxml=../build/pg/tests.xml
python ../scripts/ci/verification.py junit ../build/pg ../build/check-postgres
```

Inspect service initialization, migration output and XML separately. A healthy service
alone cannot establish database test execution.

### Docker and gate logic

In an isolated Compose project with port 8080 free, use the repository root.

```bash
docker compose config --quiet
docker compose up --build --wait -d
curl --fail --show-error --silent --retry 5 --retry-delay 2 http://127.0.0.1:8080/health
```

Expect HTTP success and `{"status":"ok"}`. Inspect `docker compose logs backend`
locally on failure and always run `docker compose down`. The workflow runs cleanup
even after failure. This is a startup and health smoke check.

```bash
python3 -m unittest discover -s scripts/ci -p "test_*.py" -v
```

The tests exercise the gate CLI, XML validator and diagnostic collector in temporary
directories, including negative cases. Hosted proof requires the actual workflow and
conclusions at the identified revision. Inspect the first failing job before retrying.
Record the original failure and any rerun. Missing evidence, unavailable infrastructure
or a cancelled run must remain visible.

## Review and migration

The four older workflows retain their standalone path-filtered triggers. Matching
changes temporarily run those jobs twice in distinct workflow runs. The gate uses
only its five direct dependencies. A filtered standalone job cannot substitute for them.

1. Independently review the diff and evidence from a PR opening, a controlled failure
   and a restored update. Confirm the stable **Verification Gate** check on the new head.
2. After approval, an authorized maintainer can add the gate to protection while
   retaining existing required checks. Verify the transition on another PR.
3. With separate approval, remove superseded required checks before removing their
   standalone triggers. Keep `workflow_call` on all five workflows. Verify another
   PR and push before relying on the new configuration alone.

No protection or merge settings are changed here. A pass covers the named checks at
one revision. Independent [review and handoff](WORKFLOW.md) still govern integration.
Physical stylus behavior, live Android-to-PostgreSQL sync and mathematical analysis
remain outside this gate.
