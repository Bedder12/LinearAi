"""Real HTTP -> FastAPI -> migrated PostgreSQL regression for the Android v1 outbox wire.

Unlike TestClient tests, requests cross an actual loopback TCP socket through Uvicorn.
This does not run an Android emulator or use Room; Android transport tests remain separate.
"""
import asyncio
import os
import socket
import threading
import time
from uuid import uuid4

import httpx
import pytest
import uvicorn
from sqlalchemy import create_engine, select
from sqlalchemy.orm import Session

from app.db.models import InkChange, WorkSession
from app.main import app


@pytest.fixture(scope="module")
def live_postgres_api():
    database_url = os.getenv("DATABASE_URL")
    if not database_url:
        pytest.skip("Requires DATABASE_URL pointing to an already migrated PostgreSQL database")

    listener = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    listener.bind(("127.0.0.1", 0))
    listener.listen(128)
    port = listener.getsockname()[1]
    server = uvicorn.Server(uvicorn.Config(app, log_level="error", lifespan="on"))
    runner = threading.Thread(
        target=lambda: asyncio.run(server.serve(sockets=[listener])),
        daemon=True,
    )
    runner.start()
    try:
        deadline = time.monotonic() + 10
        while not server.started and runner.is_alive() and time.monotonic() < deadline:
            time.sleep(0.01)
        assert server.started, "Local Uvicorn integration server did not start"
        with httpx.Client(base_url=f"http://127.0.0.1:{port}", timeout=5.0) as client:
            # Uses the normal FastAPI dependency/connection factory, not a TestClient override.
            assert client.get("/health").json() == {"status": "ok"}
            yield client, database_url
    finally:
        server.should_exit = True
        runner.join(timeout=10)
        listener.close()
        assert not runner.is_alive(), "Uvicorn integration test server did not shut down"


def add(stroke_id: str) -> dict:
    return {
        "type": "stroke_added",
        "stroke": {
            "id": stroke_id,
            "toolType": "STYLUS",
            "points": [
                {"x": 12.25, "y": 8.5, "elapsedTimeMillis": 0},
                {"x": 15.75, "y": 11.5, "elapsedTimeMillis": 17},
            ],
        },
    }


def request(session_id: str, revision: int, changes: list[dict]) -> dict:
    # Matches the existing Android AnalysisRequestPayload wire fields.
    return {
        "workSessionId": session_id,
        "revision": revision,
        "changes": [{"revision": revision, "change": change} for change in changes],
    }


def database_history(database_url: str, session_id: str):
    engine = create_engine(database_url)
    try:
        with Session(engine) as db:
            session = db.get(WorkSession, session_id)
            events = db.scalars(
                select(InkChange)
                .where(InkChange.work_session_id == session_id)
                .order_by(InkChange.revision, InkChange.position)
            ).all()
            return (
                None if session is None else session.accepted_revision,
                [(event.revision, event.position, event.payload) for event in events],
            )
    finally:
        engine.dispose()


def test_v1_real_http_lost_reply_replay_and_gap_conflict_recovery(live_postgres_api):
    client, database_url = live_postgres_api
    session_id = str(uuid4())

    # One Room-style committed revision can contain multiple ordered stroke events.
    revision_one = request(session_id, 1, [add("a"), add("b")])
    first = client.post("/analysis/check", json=revision_one)
    assert first.status_code == 200
    assert first.json() == {"acceptedRevision": 1, "status": "accepted"}

    # Simulated lost response: deliberately do not update a client-side ack checkpoint.
    # Retry the exact immutable payload as though the response had been lost.
    replay = client.post("/analysis/check", json=revision_one)
    assert replay.status_code == 200
    assert replay.json() == first.json()

    accepted, history = database_history(database_url, session_id)
    assert accepted == 1
    assert len(history) == 2  # The replay did not duplicate the committed events.
    assert [(rev, position) for rev, position, _ in history] == [(1, 0), (1, 1)]
    assert [payload["stroke"]["id"] for _, _, payload in history] == ["a", "b"]

    revision_two = request(session_id, 2, [
        {"type": "stroke_removed", "strokeId": "a"},
    ])
    second = client.post("/analysis/check", json=revision_two)
    assert second.status_code == 200
    assert second.json()["acceptedRevision"] == 2

    # Out-of-order delivery must not cause the server to skip revision 3.
    premature_four = request(session_id, 4, [{"type": "document_cleared"}])
    gap = client.post("/analysis/check", json=premature_four)
    assert gap.status_code == 409
    assert gap.json()["type"] == "/problems/revision-gap"
    assert gap.json()["acceptedRevision"] == 2

    # Reusing an accepted revision with different content must not overwrite history.
    conflicting_two = request(session_id, 2, [{"type": "document_cleared"}])
    conflict = client.post("/analysis/check", json=conflicting_two)
    assert conflict.status_code == 409
    assert conflict.json()["type"] == "/problems/revision-conflict"

    # A revision containing a valid event followed by an invalid one is all-or-nothing.
    invalid_three = request(session_id, 3, [
        add("c"),
        {"type": "stroke_removed", "strokeId": "not-present"},
    ])
    invalid = client.post("/analysis/check", json=invalid_three)
    assert invalid.status_code == 422
    assert invalid.json()["type"] == "/problems/invalid-ink-change"

    accepted, history = database_history(database_url, session_id)
    assert accepted == 2
    assert [(rev, pos) for rev, pos, _ in history] == [(1, 0), (1, 1), (2, 0)]

    revision_three = request(session_id, 3, [{"type": "document_cleared"}])
    third = client.post("/analysis/check", json=revision_three)
    assert third.status_code == 200
    assert third.json()["acceptedRevision"] == 3

    accepted, history = database_history(database_url, session_id)
    assert accepted == 3
    assert [(rev, pos) for rev, pos, _ in history] == [
        (1, 0), (1, 1), (2, 0), (3, 0),
    ]
