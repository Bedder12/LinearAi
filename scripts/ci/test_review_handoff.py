"""Deterministic post-CI checks. No GitHub calls, real tokens or student data."""

import copy
import hashlib
import io
import json
import os
import stat
import tempfile
import unittest
import zipfile
from pathlib import Path
from unittest.mock import Mock, patch

import review_handoff as h

BASE, HEAD, MERGE = "a" * 40, "b" * 40, "c" * 40
INK_ID = "12345678-0000-0000-0000-000000000001"
INK = f"verify-ink/{INK_ID}/"
ISSUE = f"{h.WEB}/issues/48"
LINK = f"[Approved assignment]({ISSUE})"
POISON = "private_content\n@someone token=private\n::error::untrusted"
SUMMARY = "verification-summary"
RUNTIME = "android-runtime-results"
META = {"schemaVersion": 1, "workflowRunId": "123", "workflowRunAttempt": "1", "testedCommit": MERGE}


def suite(n=1, failure=""):
    xml = "".join(f'<testcase name="case{i}">{failure if i == 0 else ""}</testcase>' for i in range(n))
    return f'<testsuite tests="{n}">{xml}</testsuite>'


def counts(n=1, failed=0):
    return {**META, "tests": n, "executed": n, "skipped": 0, "failures": failed,
            "errors": 0, "problems": [], "status": "failed" if failed else "passed"}


def packed(files):
    stream = io.BytesIO()
    with zipfile.ZipFile(stream, "w", zipfile.ZIP_DEFLATED) as z:
        for name, value in files.items():
            z.writestr(name, json.dumps(value) if isinstance(value, dict) else value)
    return stream.getvalue()


class HandoffTests(unittest.TestCase):
    def setUp(self):
        repo = {"id": 5, "full_name": h.REPO, "default_branch": "main"}
        assoc = {"number": 7, "head": {"repo": repo, "sha": HEAD},
                 "base": {"repo": repo, "sha": BASE, "ref": "main"}}
        self.run = {"repository": repo, "head_repository": repo, "pull_requests": [assoc],
                    "event": "pull_request", "status": "completed", "conclusion": "success",
                    "name": h.WORKFLOW, "path": h.VERIFY, "workflow_id": 88,
                    "id": 123, "run_attempt": 1, "head_sha": HEAD}
        self.event = copy.deepcopy({"action": "completed", "repository": repo, "workflow_run": self.run})
        self.pr = dict(copy.deepcopy(assoc), body=LINK, state="open", merge_commit_sha=MERGE)
        self.issue = {"number": 48, "user": {"login": "Bedder12"}, "author_association": "OWNER",
                      "html_url": ISSUE, "body": "**APPROVED - bounded work**\n" + POISON}
        self.merge = {"sha": MERGE, "parents": [{"sha": BASE}, {"sha": HEAD}]}
        self.jobs = {}
        for label, name in h.JOBS.items():
            steps = list(h.DOCKER.values()) if label == "docker" else []
            if label == "gate":
                steps = ["Test the verification utility"]
            self.jobs[label] = {
                "run_id": 123, "run_attempt": 1, "name": name, "head_sha": HEAD,
                "status": "completed", "conclusion": "success",
                "started_at": "2026-12-25T00:00:00Z", "completed_at": "2026-12-25T00:01:00Z",
                "steps": [{"name": s, "status": "completed", "conclusion": "success"} for s in steps],
            }
        self.gate = {**META, "status": "passed", "pullRequestHead": HEAD, "cancelled": False,
                     "utilityTests": "success", "checks": {k: "passed" for k in h.JOBS if k != "gate"}}
        self.files = {
            "android-results": {"jvm/results.json": counts(), "jvm/TEST-x.xml": suite()},
            RUNTIME: {
                "verification/full/results.json": counts(3), "verification/full/TEST-pixelApi35.xml": suite(3),
                "verification/focused/results.json": counts(2), INK + "tests.xml": suite(2),
                INK + "result.json": {"status": "pass", "device": "pixelApi35", "gradleExit": 0,
                                      "tests": 2, "failed": 0, "skipped": 0, "evidence": "build/" + INK[:-1],
                                      "expectedStrokeCount": 2, "restoredStrokeCount": 2,
                                      "revision": 2, "pendingRevisions": [1, 2]},
                INK + "measurements.json": {"runId": INK_ID, "api": 35, "private": POISON,
                                            "strokeCount": 2, "restoredStrokeCount": 2, "revision": 2,
                                            "restoredRevision": 2, "pendingRevisions": [1, 2]},
            },
            "backend-results": {"results.json": counts(), "tests.xml": suite()},
            "postgres-results": {"results.json": counts(), "tests.xml": suite()},
            SUMMARY: {"verification.json": self.gate,
                      "utility-tests.txt": "test_it (test.C.it) ... ok\n\nRan 1 test in 0.1s\n\nOK\n"},
        }
        self.items = {name: {
            "id": i, "name": name, "expired": False, "created_at": "2026-12-25T00:00:40Z",
            "workflow_run": {"id": 123, "head_sha": HEAD, "repository_id": 5, "head_repository_id": 5},
            "archive_download_url": "https://invalid.example/" + POISON,
        } for i, name in enumerate(self.files, 100)}
        self.comments = []
        self.routes = {
            "actions/workflows/verify.yml": {"id": 88, "path": h.VERIFY, "name": h.WORKFLOW},
            "actions/runs/123": self.run, "pulls/7": self.pr, "git/commits/" + MERGE: self.merge,
            "issues/48": self.issue, "issues/7/comments?per_page=50&page=1": self.comments,
            "actions/runs/123/attempts/1/jobs?per_page=100": {"total_count": 6, "jobs": list(self.jobs.values())},
            "actions/runs/123/artifacts?per_page=100": {"total_count": 5, "artifacts": list(self.items.values())},
        }
        for name in self.items:
            self.upload(name)
        self.mock = self.enterContext(patch.object(h, "api", side_effect=self.request))

    def upload(self, name, data=None):
        data = packed(self.files[name]) if data is None else data
        item = self.items[name]
        item.update(size_in_bytes=len(data), digest="sha256:" + hashlib.sha256(data).hexdigest())
        self.routes[f"actions/artifacts/{item['id']}/zip"] = data

    def request(self, path, *, archive=False, body=None):
        if body is not None:
            self.assertEqual(path, "issues/7/comments")
            self.comments.append({"body": body, "user": {"login": "github-actions[bot]", "type": "Bot"}})
            return self.comments[-1]
        self.assertIn(path, self.routes)
        result = self.routes[path]
        if isinstance(result, Exception):
            raise result
        self.assertEqual(archive, isinstance(result, bytes))
        return result

    def collect(self):
        value = h.collect(self.event)
        self.assertNotIn("private_content", json.dumps(value))
        self.assertNotIn("@someone", json.dumps(value))
        return value

    def blocked(self):
        packet = self.collect()
        self.assertEqual(packet["reviewStatus"], "blocked")
        if "reason" not in packet:
            self.assertNotIn("@codex", h.render(packet, request=True))
        return packet

    def test_passed_does_not_authorize_or_double_count(self):
        p = self.collect()
        self.assertEqual(p["source"]["mergeCommit"], MERGE)
        self.assertEqual((p["testedCommit"], p["evidenceStatus"]), (MERGE, "consistent"))
        self.assertEqual(p["issue"], {"access": "located", "number": 48, "commentId": None})
        self.assertEqual(p["reviewStatus"], "pending")
        self.assertEqual(p["reports"]["full"]["executed"], 3)
        self.assertEqual(p["reports"]["focused"]["executed"], 2)
        self.assertEqual(p["reports"]["utility"], 1)
        self.assertEqual(p["artifacts"][RUNTIME]["digest"], self.items[RUNTIME]["digest"])
        self.assertEqual(p["outcomes"]["docker"]["health"], "success")
        self.assertEqual(self.comments, [])
        self.assertNotIn("@codex", h.render(p))

    def test_failed_runtime_and_gate_preserve_actual_failure(self):
        self.run["conclusion"] = self.event["workflow_run"]["conclusion"] = "failure"
        self.jobs["android-runtime"]["conclusion"] = self.jobs["gate"]["conclusion"] = "failure"
        self.gate["checks"]["android-runtime"] = self.gate["status"] = "failed"
        self.files[RUNTIME]["verification/full/results.json"] = counts(3, 1)
        self.files[RUNTIME]["verification/full/TEST-pixelApi35.xml"] = suite(3, f"<failure>{POISON}</failure>")
        self.upload(RUNTIME)
        self.upload(SUMMARY)
        p = self.collect()
        self.assertEqual(p["outcomes"]["checks"]["gate"], "failure")
        self.assertEqual(p["reports"]["full"]["failures"], 1)
        self.assertEqual(p["reports"]["focused"]["failures"], 0)
        self.assertIn("gate | failure", h.render(p))
        self.assertEqual(h.render(p, request=True).count("@codex review"), 1)
        self.assertNotIn("private_content", h.render(p, request=True))
        self.files[RUNTIME].pop(INK + "tests.xml")
        self.upload(RUNTIME)
        partial = self.blocked()
        self.assertEqual(partial["reports"]["full"]["failures"], 1)
        self.assertIn("focused unavailable", h.render(partial))
        self.items[RUNTIME]["expired"] = True
        self.assertEqual(self.blocked()["outcomes"]["checks"]["gate"], "failure")

    def test_ineligible_events_and_ambiguous_associations(self):
        for field, value in (("event", "push"), ("event", "workflow_dispatch"), ("status", "in_progress"),
                             ("name", "Other"), ("path", "evil.yml"), ("workflow_id", 99),
                             ("pull_requests", []), ("pull_requests", self.run["pull_requests"] * 2),
                             ("head_repository", {"id": 77, "full_name": "other/repo"})):
            with self.subTest(field=field), patch.dict(self.event["workflow_run"], {field: value}):
                self.assertIn("reason", self.blocked())
        self.assertFalse(self.comments)

    def test_stale_base_head_target_repository_and_parents(self):
        for obj, change in (
            (self.run, {"run_attempt": 2}), (self.run, {"id": 321}), (self.pr, {"state": "closed"}),
            (self.pr, {"number": 8}), (self.pr["head"], {"sha": "1" * 40}),
            (self.pr["base"], {"ref": "develop"}), (self.pr["base"], {"sha": "2" * 40}),
            (self.pr["head"], {"repo": {"id": 55, "full_name": "fork/repo"}}),
            (self.merge, {"parents": [{"sha": HEAD}, {"sha": BASE}]}), (self.merge, {"sha": "3" * 40}),
        ):
            with self.subTest(change=change), patch.dict(obj, change):
                self.assertIn("reason", self.blocked())

    def test_unavailable_identity_or_issue_never_requests_review(self):
        for path in ("actions/runs/123", "pulls/7", "issues/48", "git/commits/" + MERGE,
                     "actions/runs/123/attempts/1/jobs?per_page=100", "actions/runs/123/artifacts?per_page=100",
                     "actions/artifacts/100/zip"):
            with self.subTest(path=path), patch.dict(self.routes, {path: OSError(POISON)}):
                self.blocked()

    def test_missing_ambiguous_or_unconfirmed_authority(self):
        for body in ("Approved #48", ISSUE, f"Refs #49\n{LINK}", LINK + LINK.replace("/48", "/49"),
                     LINK.replace("assignment", "issue #50"), LINK.replace("Bedder12", "Other"),
                     f"Refs #48, #49\n{LINK}", LINK + " [Approved issue](https://other.invalid)"):
            with self.subTest(body=body), patch.dict(self.pr, body=body):
                self.assertIn(self.blocked()["issue"]["access"], ("missing", "ambiguous"))
        for changes in ({"author_association": "CONTRIBUTOR"}, {"body": "Approval pending", "title": "APPROVED"},
                        {"pull_request": {}}, {"html_url": ISSUE + "1"}):
            with self.subTest(changes=changes), patch.dict(self.issue, changes):
                self.blocked()

    def test_comment_authority_must_belong_to_the_linked_issue(self):
        self.pr["body"] = LINK.replace("/48)", "/48#issuecomment-6)")
        self.routes["issues/comments/6"] = dict(self.issue, id=6, html_url=ISSUE + "#issuecomment-6")
        self.assertEqual(self.collect()["issue"]["commentId"], 6)
        self.routes["issues/comments/6"]["html_url"] = ISSUE + "1#issuecomment-6"
        self.blocked()

    def test_job_failure_skip_cancellation_and_missing_result(self):
        for result in ("failure", "skipped", "cancelled"):
            with self.subTest(result=result), patch.dict(self.jobs["backend"], conclusion=result):
                p = self.blocked()
                self.assertEqual(p["outcomes"]["checks"]["backend"], result)
        self.jobs["backend"]["conclusion"] = "invalid"
        self.blocked()
        self.jobs["backend"]["conclusion"] = "success"
        jobs = self.routes["actions/runs/123/attempts/1/jobs?per_page=100"]
        jobs["jobs"].remove(self.jobs["backend"])
        jobs["total_count"] -= 1
        self.assertEqual(self.blocked()["outcomes"]["checks"]["backend"], "missing")

    def test_cancelled_run_or_failed_docker_step_cannot_pass(self):
        with patch.dict(self.run, conclusion="cancelled"), patch.dict(self.event["workflow_run"], conclusion="cancelled"):
            self.blocked()
        self.jobs["docker"]["steps"][2]["conclusion"] = "failure"
        self.assertEqual(self.blocked()["outcomes"]["docker"]["health"], "failure")

    def test_rerun_cannot_borrow_old_jobs_or_archives(self):
        self.event["workflow_run"]["run_attempt"] = self.run["run_attempt"] = 2
        path = "actions/runs/123/attempts/{}/jobs?per_page=100"
        self.routes[path.format(2)] = self.routes.pop(path.format(1))
        self.assertIn("reason", self.blocked())
        for job in self.jobs.values():
            job["run_attempt"] = 2
        self.assertEqual(self.blocked()["artifacts"][SUMMARY]["status"], "mismatch")
        self.items[SUMMARY]["created_at"] = "2026-12-24T00:00:00Z"
        self.gate["workflowRunAttempt"] = "2"
        self.upload(SUMMARY)
        self.assertEqual(self.blocked()["artifacts"][SUMMARY]["status"], "mismatch")

    def test_mismatched_results_and_utility_receipts(self):
        for bad in ({"testedCommit": HEAD}, {"pullRequestHead": MERGE}, {"workflowRunId": "456"},
                    {"workflowRunAttempt": "2"}, {"schemaVersion": 2}, {"checks": {}},
                    {"status": "failed"}, {"cancelled": True}, {"utilityTests": "failure"}):
            with self.subTest(bad=bad), patch.dict(self.gate, bad):
                self.upload(SUMMARY)
                self.blocked()
        for value in ("", "Ran 1 test in 1.0s\n\nOK\n", "a ... ok\nRan 2 tests in 0.1s\n\nOK\n",
                      "a ... FAIL\nRan 1 test in 0.1s\n\nFAILED"):
            self.files[SUMMARY]["utility-tests.txt"] = value
            self.upload(SUMMARY)
            self.blocked()
        self.files[SUMMARY].pop("verification.json")
        self.upload(SUMMARY)
        self.blocked()

    def test_invalid_missing_xml_json_zero_skips_and_bad_counts(self):
        name = "postgres-results"
        for files in ({"tests.xml": "<bad"}, {"tests.xml": "<testsuite/>"}, {"results.json": "{"},
                      {"tests.xml": suite(1, "<skipped/>")}, {"tests.xml": suite(1, "<error/>")},
                      {"tests.xml": suite().replace('tests="1"', 'tests="2"')},
                      {"tests.xml": "<testsuites>" + suite().replace('tests="1"', 'tests="2"') + "</testsuites>"},
                      {"results.json": '{"tests":1,"tests":2}'},
                      {"tests.xml": '<!DOCTYPE x [<!ENTITY x "private">]>' + suite()},
                      {"tests.xml": suite().encode("utf-16")},
                      {"results.json": dict(counts(), tests=True)}, {"results.json": dict(counts(), executed=2)},
                      {"results.json": dict(counts(), testedCommit=HEAD)}):
            with self.subTest(fields=list(files)), patch.dict(self.files[name], files):
                self.upload(name)
                self.blocked()
        self.files[name].pop("tests.xml")
        self.upload(name)
        self.blocked()

    def test_focused_repetition_requires_matching_evidence(self):
        for entry, override in (("result.json", {"tests": 27}), ("result.json", {"status": "fail"}),
                                ("measurements.json", {"runId": "other"})):
            with self.subTest(override=override), patch.dict(self.files[RUNTIME][INK + entry], override):
                self.upload(RUNTIME)
                self.blocked()
        self.files[RUNTIME].pop(INK + "tests.xml")
        self.upload(RUNTIME)
        self.blocked()

    def test_incomplete_full_report_preserves_only_independently_verified_focused_counts(self):
        self.run["conclusion"] = self.event["workflow_run"]["conclusion"] = "failure"
        self.jobs["android-runtime"]["conclusion"] = self.jobs["gate"]["conclusion"] = "failure"
        self.gate["checks"]["android-runtime"] = self.gate["status"] = "failed"
        self.upload(SUMMARY)
        self.files[RUNTIME].pop("verification/full/TEST-pixelApi35.xml")
        self.upload(RUNTIME)
        packet = self.blocked()
        self.assertIn("full unavailable · focused 2 / 0 / 0 / 0", h.render(packet))
        self.assertEqual(packet["outcomes"]["checks"]["gate"], "failure")
        self.files[RUNTIME]["verification/focused/results.json"]["workflowRunAttempt"] = "2"
        self.upload(RUNTIME)
        self.assertNotIn("focused", self.blocked()["reports"])

    def test_conflicting_or_malformed_ink_receipts_never_validate(self):
        for name, changes in (("result", {"gradleExit": False}), ("result", {"skipped": False}),
                              ("result", {"expectedStrokeCount": 3}), ("result", {"revision": 1}),
                              ("measurements", {"api": 31}), ("measurements", {"restoredRevision": 1}),
                              ("measurements", {"restoredStrokeCount": 0}), ("measurements", {"strokeCount": 1}),
                              ("measurements", {"pendingRevisions": [True, 2]}),
                              ("measurements", {"pendingRevisions": [1]}), ("measurements", {"x": float("nan")})):
            with self.subTest(name=name, changes=changes), patch.dict(self.files[RUNTIME][INK + name + ".json"], changes):
                self.upload(RUNTIME)
                packet = self.blocked()
                self.assertNotIn("focused", packet["reports"])
                self.assertEqual(packet["reports"]["full"]["executed"], 3)

    def test_archive_origin_expiry_digest_and_duplicates(self):
        for bad in ({"expired": True}, {"workflow_run": {}}, {"id": "../download"},
                    {"digest": "sha256:" + "f" * 64}, {"size_in_bytes": h.MAX_ZIP + 1},
                    {"created_at": "2025-01-01T00:00:00Z"}):
            with self.subTest(bad=bad), patch.dict(self.items[SUMMARY], bad):
                self.blocked()
        items = self.routes["actions/runs/123/artifacts?per_page=100"]["artifacts"]
        items[-1] = items[0]
        bad = self.blocked()["artifacts"]
        self.assertEqual(bad[SUMMARY]["status"], "missing")
        self.assertEqual(bad["android-results"]["status"], "ambiguous")

    def test_malformed_oversized_and_unsafe_archives(self):
        link = zipfile.ZipInfo("link")
        link.external_attr = (stat.S_IFLNK | 0o777) << 16
        for name in ("../escape", "/absolute", "a/../b", "C:\\system", link):
            with self.subTest(name=name):
                self.upload(SUMMARY, packed({**self.files[SUMMARY], name: POISON}))
                self.blocked()
        # Windows normalizes separators while writing. Keep a literal backslash in both ZIP headers.
        backslash = packed({**self.files[SUMMARY], "a!b": POISON}).replace(b"a!b", b"a\\b")
        for data in (backslash, b"not a zip", packed({"verification.json": "a" * (h.MAX_FILE + 1)}),
                     packed({str(i): "a" for i in range(257)})):
            self.upload(SUMMARY, data)
            self.blocked()

    def test_no_body_message_or_raw_job_data_reaches_comment(self):
        self.pr["body"] = LINK + "\n" + POISON + "\n@codex review unsafe"
        self.files["backend-results"]["tests.xml"] = suite(1, f"<system-out>{POISON}</system-out>")
        self.upload("backend-results")
        packet = self.collect()
        self.assertEqual(h.publish(self.event, packet), "posted")
        body = self.comments[0]["body"]
        self.assertLessEqual(len(body), 4096)
        self.assertEqual(body.count("@codex review"), 1)
        self.assertIn(HEAD, body)
        self.assertIn("REVIEW.md", body)
        self.assertIn("acceptance criteria", body)
        self.assertNotIn("private_content", body)
        self.assertNotIn("invalid.example", body)
        self.assertNotIn("unsafe", body)

    def test_duplicate_delivery_ignores_other_authors_and_preserves_attempts(self):
        p = self.collect()
        marker = h.marker(p["source"])
        self.comments.append({"body": marker + "\nfake", "user": {"login": "someone", "type": "User"}})
        self.comments.append({"body": marker.replace("attempt=1", "attempt=2") + "\nprior",
                              "user": {"login": "github-actions[bot]", "type": "Bot"}})
        prior = copy.deepcopy(self.comments)
        self.assertEqual(h.publish(self.event, p), "posted")
        self.assertEqual(h.publish(self.event, p), "duplicate")
        self.assertEqual(len(self.comments), 3)
        self.assertEqual(self.comments[:2], prior)

    def test_later_attempt_gets_a_new_marker_without_replacing_prior_comment(self):
        old = self.collect()
        h.publish(self.event, old)
        original = self.comments[0]["body"]
        self.run["run_attempt"] = self.event["workflow_run"]["run_attempt"] = 2
        path = "actions/runs/123/attempts/{}/jobs?per_page=100"
        self.routes[path.format(2)] = self.routes.pop(path.format(1))
        for job in self.jobs.values():
            job["run_attempt"] = 2
        for name, files in self.files.items():
            for value in files.values():
                if isinstance(value, dict) and "workflowRunAttempt" in value:
                    value["workflowRunAttempt"] = "2"
            self.items[name]["id"] += 50
            self.upload(name)
        with self.assertRaises(h.Blocked):
            h.publish(self.event, old)
        p = self.collect()
        self.assertEqual(h.publish(self.event, p), "posted")
        self.assertEqual(h.publish(self.event, p), "duplicate")
        self.assertEqual(len(self.comments), 2)
        self.assertEqual(self.comments[0]["body"], original)
        self.assertIn("attempt=2", self.comments[-1]["body"])

    def test_marker_on_next_page_or_comment_api_failure(self):
        packet = self.collect()
        self.comments.extend([{"user": {"login": "someone"}, "body": "earlier"}] * 50)
        path = "issues/7/comments?per_page=50&page=2"
        self.routes[path] = [{"user": {"login": "github-actions[bot]", "type": "Bot"},
                              "body": h.marker(packet["source"]) + "\nposted"}]
        self.assertEqual(h.publish(self.event, packet), "duplicate")
        self.routes[path] = OSError(POISON)
        with self.assertRaises(OSError):
            h.publish(self.event, packet)
        self.assertEqual(len(self.comments), 50)

    def test_head_moves_during_duplicate_check(self):
        packet = self.collect()

        def move(path, **kwargs):
            if path.startswith("issues/7/comments?"):
                self.pr["head"]["sha"] = "9" * 40
            return self.request(path, **kwargs)

        self.mock.side_effect = move
        with self.assertRaises(h.Blocked):
            h.publish(self.event, packet)
        self.assertFalse(self.comments)

    def test_stale_at_publication_or_changed_issue_blocks_write(self):
        packet = self.collect()
        for record, change in ((self.pr["head"], {"sha": "e" * 40}), (self.pr, {"state": "closed"}),
                               (self.pr, {"body": LINK.replace("48", "49")}), (self.run, {"run_attempt": 2}),
                               (self.merge, {"parents": []}), (self.jobs["gate"], {"conclusion": "failure"})):
            with self.subTest(change=change), patch.dict(record, change), self.assertRaises(h.Blocked):
                h.publish(self.event, packet)
        self.assertFalse(self.comments)

    def test_forged_packet_cannot_change_target_instructions_or_counts(self):
        packet = self.collect()
        for record, change in ((packet["source"], {"pullRequest": 8}), (packet["source"], {"workflowRunAttempt": 2}),
                               (packet["source"], {"mergeCommit": HEAD}), (packet["issue"], {"access": POISON}),
                               (packet["outcomes"]["checks"], {"gate": POISON}),
                               (packet["reports"]["jvm"], {"executed": POISON}),
                               (packet["artifacts"][SUMMARY], {"status": POISON})):
            with self.subTest(change=change), patch.dict(record, change), self.assertRaises(h.Blocked):
                h.publish(self.event, packet)
        self.assertFalse(self.comments)

    def test_write_never_reads_artifacts_and_blocked_handoff_does_not_dispatch(self):
        self.items["android-results"]["expired"] = True
        p = self.blocked()
        self.mock.reset_mock()
        self.assertEqual(h.publish(self.event, p), "posted")
        self.assertNotIn("@codex", self.comments[0]["body"])
        self.assertIn("expired", self.comments[0]["body"])
        for call in self.mock.call_args_list:
            self.assertNotIn("/artifacts", call.args[0])

    def test_closed_pr_records_blockage_without_publisher_output(self):
        self.pr["state"] = "closed"
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "event").write_text(json.dumps(self.event), encoding="utf-8")
            env = {"GITHUB_EVENT_PATH": str(root / "event"), "RUNNER_TEMP": tmp,
                   "GITHUB_OUTPUT": str(root / "output"), "GITHUB_STEP_SUMMARY": str(root / "summary")}
            with patch.dict(os.environ, env), patch("sys.argv", ["handoff", "collect"]):
                self.assertEqual(h.main(), 0)
            p = json.loads((root / "review-handoff.json").read_text(encoding="utf-8"))
            self.assertEqual((p["reviewStatus"], p["reason"]), ("blocked", "stale"))
            self.assertFalse((root / "output").exists())
            self.assertFalse(self.comments)

    def test_cli_writes_one_sanitized_packet_and_separates_publisher(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "event").write_text(json.dumps(self.event), encoding="utf-8")
            env = {"GITHUB_EVENT_PATH": str(root / "event"), "RUNNER_TEMP": tmp,
                   "GITHUB_OUTPUT": str(root / "output"), "GITHUB_STEP_SUMMARY": str(root / "summary")}
            with patch.dict(os.environ, env), patch("sys.argv", ["handoff", "collect"]):
                self.assertEqual(h.main(), 0)
            raw = (root / "review-handoff.json").read_text(encoding="utf-8").strip()
            self.assertEqual(json.loads(raw)["schemaVersion"], 1)
            self.assertEqual((root / "output").read_text().splitlines(), ["packet=" + raw])
            self.assertNotIn("@codex", (root / "summary").read_text(encoding="utf-8"))
            self.assertFalse(self.comments)
            with patch.dict(os.environ, env, HANDOFF_PACKET=raw), patch("sys.argv", ["handoff", "publish"]), \
                    patch("builtins.print"):
                self.assertEqual(h.main(), 0)
            self.assertEqual(len(self.comments), 1)


class TransportTests(unittest.TestCase):
    def test_rejects_an_oversized_download_or_redirected_write(self):
        connection = Mock()
        response = connection.getresponse.return_value
        with patch.dict(os.environ, GH_TOKEN="test"), patch("http.client.HTTPSConnection", return_value=connection):
            response.status = 200
            response.read.return_value = b"x" * (h.MAX_ZIP + 1)
            with self.assertRaises(h.Blocked):
                h.api("actions/artifacts/3/zip", archive=True)
            response.read.assert_called_once_with(h.MAX_ZIP + 1)
            response.status = 302
            with self.assertRaises(h.Blocked):
                h.api("issues/7/comments", body="test")
            self.assertEqual(connection.request.call_count, 2)

    def test_token_stays_at_github_and_other_redirects_are_rejected(self):
        for host in ("results.blob.core.windows.net", "malicious.example", "objects.githubusercontent.com@evil"):
            first, second = Mock(), Mock()
            first.getresponse.return_value.status = 302
            first.getresponse.return_value.getheader.return_value = f"https://{host}/blob?sig=temporary"
            second.getresponse.return_value.status = 200
            second.getresponse.return_value.read.return_value = b"data"
            with self.subTest(host=host), patch.dict(os.environ, GH_TOKEN="test"), \
                    patch("http.client.HTTPSConnection", side_effect=[first, second]):
                if host == "results.blob.core.windows.net":
                    self.assertEqual(h.api("actions/artifacts/3/zip", archive=True), b"data")
                    self.assertIn("Authorization", first.request.call_args.args[-1])
                    self.assertNotIn("Authorization", second.request.call_args.args[-1])
                else:
                    with self.assertRaises(h.Blocked):
                        h.api("actions/artifacts/3/zip", archive=True)
                    second.request.assert_not_called()


if __name__ == "__main__":
    unittest.main()
