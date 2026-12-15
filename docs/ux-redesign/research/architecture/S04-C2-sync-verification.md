# S04-C2 — Synchronization verification

**Status:** Integration test proposed in PR #26; device-to-backend validation remains a separate release gate.

## What is automated

`backend/tests/integration/test_foreground_v1_http_postgres.py` starts a loopback Uvicorn
server and sends the **existing Android v1 JSON wire format** over actual HTTP to FastAPI
and a real, migrated PostgreSQL database. The test verifies ordered multi-event commits,
exact replay after a simulated lost client acknowledgment, gap/conflict responses, and
all-or-nothing transaction rollback after a partly valid revision.

The GitHub workflow `PostgreSQL Integration` provisions PostgreSQL 17, runs
`alembic upgrade head`, and executes `pytest -q tests/integration`. A skipped test
because `DATABASE_URL` is missing **does not count** as successful PostgreSQL validation.

This test does **not** create Android ink through Room or run the emulator. Android
instrumentation/device testing remains necessary.

## Development-only Android → FastAPI → PostgreSQL manual gate

Use a disposable development database and **no real student data**. The current v1 API
has no authentication/ownership protection. Do not expose it to the public internet.

On Windows PowerShell, from the repository root:

```powershell
$env:POSTGRES_PASSWORD = "choose-a-local-development-only-password"
docker compose -f compose.yaml -f compose.postgres.yaml up -d --build db
docker compose -f compose.yaml -f compose.postgres.yaml run --rm backend alembic upgrade head
docker compose -f compose.yaml -f compose.postgres.yaml up -d --build backend
Invoke-RestMethod http://127.0.0.1:8080/health
```

Open the **debug** Android app in the emulator. It uses
`http://10.0.2.2:8080/` to reach the host's loopback-bound backend.
Release builds have automatic upload disabled.

1. Draw two or more strokes. The UI should first report a **local save** and show
   pending/uploading progress. Do not equate an empty queue with confirmed cloud
   persistence.
2. Wait for the distinct `Server-confirmed revision: N` readout; check that
   its number advances only after an accepted HTTP response and local Room checkpoint.
3. Inspect the same work session in PostgreSQL:

```powershell
docker compose -f compose.yaml -f compose.postgres.yaml exec -T db psql -U linear_ai -d linear_ai -c "SELECT id, accepted_revision FROM work_sessions ORDER BY created_at DESC LIMIT 10;"
docker compose -f compose.yaml -f compose.postgres.yaml exec -T db psql -U linear_ai -d linear_ai -c "SELECT work_session_id, revision, position, payload->>'type' AS event_type FROM ink_changes ORDER BY id DESC LIMIT 30;"
```

Compare the work session ID and revision to the Android Room database/debugger,
rather than inferring a match solely from whichever PostgreSQL row was created last.
Remember that several events may share one revision.

4. Stop only the backend (`docker compose -f compose.yaml -f compose.postgres.yaml stop backend`),
   make another edit, confirm it is **saved locally** while the remote revision
   remains unchanged. Restart (`docker compose -f compose.yaml -f compose.postgres.yaml start backend`)
   and return the app to the foreground. Confirm that the pending revision is eventually
   accepted without duplicated or lost events.
5. Force-stop and relaunch with a pending edit. Verify that Room retains the outbox
   and the **last server-confirmed revision** across process death.

Do not directly modify database rows to manufacture conflicts in a shared development
database. Conflict, revision-gap and lost-response simulations are exercised safely
by the isolated PostgreSQL integration test.

## Remaining before closing S04

- Run and report the device-to-backend checklist with actual observed revisions.
- Verify recovery after a real lost HTTP response, or clearly retain that as an
  unresolved fault-injection gate. Exact replay is currently covered by backend and
  coordinator-level tests separately.
- Decide how to persist a blocked/conflict state across process restarts without
  silently discarding offline work; do not claim that protection exists yet.
- Provide authentication/authorization before any public or multi-user deployment.
