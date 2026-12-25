"""Run the failure collector against disposable synthetic evidence."""

import json
import os
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

SCRIPT = Path(__file__).with_name("runtime_diagnostics.py").resolve()
CLASS = "com.example.myapplication.ProbeTest"


def case(name, detail=""):
    return f'<testcase classname="{CLASS}" name="{name}">{detail}</testcase>'


class RuntimeDiagnosticsTests(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        self.device = self.root / "pixelApi35"
        self.device.mkdir()
        source = self.root / "app/src/androidTest/java/com/example/myapplication/ProbeTest.kt"
        source.parent.mkdir(parents=True)
        source.write_text(
            "package com.example.myapplication\nclass ProbeTest {\n"
            "    @Test fun alpha() {}\n    @Test\n    fun beta() {}\n}\n",
            encoding="utf-8",
        )

    def run_cli(self, xml=None, console=None, engine=None, **env):
        if xml is not None:
            (self.device / "TEST-pixelApi35.xml").write_text(xml, encoding="utf-8")
        if console is not None:
            (self.root / "gradle.log").write_text(console, encoding="utf-8")
        if engine is not None:
            (self.device / "test-result-exit-code.txt").write_text(engine, encoding="utf-8")
        run = subprocess.run(
            [sys.executable, str(SCRIPT), "pixelApi35", "gradle.log"],
            cwd=self.root, capture_output=True, text=True, env={
                **os.environ, "GITHUB_RUN_ID": "531", "GITHUB_RUN_ATTEMPT": "3",
                "GITHUB_SHA": "a" * 40, "PR_HEAD": "b" * 40,
                "GRADLE_EXIT": "1", "FULL_OUTCOME": "failure", "REPORT_OUTCOME": "failure", **env,
            },
        )
        self.assertEqual(run.returncode, 0, run.stderr)
        self.assertEqual(run.stdout + run.stderr, "")
        path = self.root / "build/verification/diagnostics/runtime-failure.json"
        self.assertEqual(list(path.parent.iterdir()), [path])
        return json.loads(path.read_text(encoding="utf-8"))

    def test_named_assertion_and_last_recorded_are_distinct(self):
        failure = case("alpha", "<failure>java.lang.AssertionError: private</failure>")
        r = self.run_cli(f'<testsuites><testsuite>{failure}{case("beta")}</testsuite></testsuites>')
        self.assertEqual(r["terminationCategory"], "assertion_failure")
        self.assertEqual(r["exceptionClass"], "java.lang.AssertionError")
        self.assertEqual(r["lastFailedCase"], CLASS + "#alpha")
        self.assertEqual(r["lastRecordedCase"], CLASS + "#beta")
        self.assertEqual((r["recordedCases"], r["failedCases"], r["skippedCases"]), (2, 1, 0))
        self.assertNotIn("private", json.dumps(r))

    def test_empty_failure_and_absent_cases_do_not_imply_a_crash(self):
        r = self.run_cli(f'<testsuite>{case("alpha", "<failure/>")}</testsuite>', engine="1")
        self.assertEqual((r["expectedCases"], r["missingCases"]), (2, 1))
        self.assertEqual((r["reportStatus"], r["terminationCategory"]), ("failed", "unknown"))
        self.assertEqual(r["instrumentationExitCode"], 1)
        self.assertIsNone(r["exceptionClass"])
        self.assertIsNone(r["lastStartedCase"])
        self.assertIsNone(r["lastFinishedCase"])

    def test_process_termination_requires_explicit_evidence(self):
        r = self.run_cli(console="INSTRUMENTATION_RESULT: shortMsg=Process crashed.\n")
        self.assertEqual(r["terminationCategory"], "process_termination")
        self.assertEqual(r["reportStatus"], "missing")
        self.assertIsNone(r["instrumentationExitCode"])

    def test_incomplete_stream_has_no_process_exit_reason(self):
        r = self.run_cli(console="Expected 2 tests, received 1\n")
        self.assertEqual(r["terminationCategory"], "incomplete_instrumentation")
        self.assertEqual(r["emulatorTransportStatus"], "unknown")
        self.assertIsNone(r["exceptionClass"])

    def test_markers_are_independent_and_ordered_by_event_time(self):
        for method, time, finished in (("alpha", "04", False), ("beta", "01", True)):
            prefix = f"12-25 01:23:{time}.123  100  101 I TestRunner: "
            text = f"{prefix}started: {method}({CLASS})\n"
            if finished:
                text += f"{prefix}finished: {method}({CLASS})\n"
            (self.device / f"logcat-{CLASS}-{method}.txt").write_text(text, encoding="utf-8")
        r = self.run_cli()
        self.assertEqual(r["lastStartedCase"], CLASS + "#alpha")
        self.assertEqual(r["lastFinishedCase"], CLASS + "#beta")
        self.assertIsNone(r["lastRecordedCase"])

    def test_early_stop_keeps_the_previous_finish_and_no_exit_reason(self):
        remaining = self.root / "app/src/androidTest/java/com/example/myapplication/RemainingTest.kt"
        remaining.write_text(
            "package com.example.myapplication\nclass RemainingTest {\n    @Test fun gamma() {}\n}\n",
            encoding="utf-8",
        )
        for method, event, second in (("alpha", "finished", "01"), ("beta", "started", "02")):
            (self.device / f"logcat-{CLASS}-{method}.txt").write_text(
                f"12-25 01:23:{second}.123  100  101 I TestRunner: {event}: {method}({CLASS})\n",
                encoding="utf-8",
            )
        xml = f'<testsuite>{case("alpha")}{case("beta", "<failure/>")}</testsuite>'
        r = self.run_cli(xml, "There were failing tests.", engine="1")
        self.assertEqual((r["expectedCases"], r["recordedCases"], r["missingCases"]), (3, 2, 1))
        for key in ("lastRecordedCase", "lastFailedCase", "lastStartedCase"):
            self.assertEqual(r[key], CLASS + "#beta")
        self.assertEqual(r["lastFinishedCase"], CLASS + "#alpha")
        self.assertEqual(r["terminationCategory"], "unknown")
        self.assertIn("processTermination", r["unavailableEvidence"])

    def test_test_runner_exception_survives_missing_xml(self):
        prefix = "12-25 01:23:04.123  100  101 E TestRunner: "
        (self.device / f"logcat-{CLASS}-beta.txt").write_text(
            f"{prefix}failed: beta({CLASS})\n"
            f"{prefix}Caused by: android.database.sqlite.SQLiteException: private\n",
            encoding="utf-8",
        )
        r = self.run_cli()
        self.assertEqual(r["lastFailedCase"], CLASS + "#beta")
        self.assertEqual(r["terminationCategory"], "sqlite_exception")
        self.assertIsNone(r["recordedCases"])
        self.assertNotIn("private", json.dumps(r))

    def test_managed_device_recorded_target_process_death(self):
        (self.device / f"logcat-{CLASS}-alpha.txt").write_text(
            "12-25 01:23:04.123  100  101 I ActivityManager: "
            "Process com.example.myapplication (pid 111) has died: fg\n",
            encoding="utf-8",
        )
        r = self.run_cli()
        self.assertEqual(r["terminationCategory"], "process_termination")
        self.assertIsNone(r["lastStartedCase"])
        self.assertNotIn("111", json.dumps(r))

    def test_unrelated_process_and_app_message_are_not_exit_evidence(self):
        (self.device / f"logcat-{CLASS}-alpha.txt").write_text(
            "12-25 01:23:04.123  100  101 I ActivityManager: Process com.other (pid 111) has died:\n"
            "12-25 01:23:04.124  100  101 E TestRunner: java.lang.AssertionError: private\n"
            "message I ActivityManager: Process com.example.myapplication (pid 111) has died:\n",
            encoding="utf-8",
        )
        r = self.run_cli(f'<testsuite>{case("alpha", "<failure/>")}</testsuite>')
        self.assertEqual(r["terminationCategory"], "unknown")
        self.assertIsNone(r["exceptionClass"])

    def test_missing_xml(self):
        r = self.run_cli()
        self.assertEqual(r["terminationCategory"], "missing_report")
        self.assertIsNone(r["recordedCases"])
        self.assertIsNone(r["missingCases"])

    def test_malformed_xml(self):
        r = self.run_cli("<testsuite><testcase")
        self.assertEqual(r["terminationCategory"], "malformed_report")
        self.assertIsNone(r["failedCases"])

    def test_xml_with_entities_is_rejected(self):
        r = self.run_cli('<!DOCTYPE testsuite [<!ENTITY x "private">]><testsuite>&x;</testsuite>')
        self.assertEqual(r["reportStatus"], "malformed")
        self.assertNotIn("private", json.dumps(r))

    def test_oversized_evidence_is_unavailable(self):
        r = self.run_cli("<testsuite/>" + " " * (2 * 1024 * 1024), engine="0" * 17)
        self.assertEqual(r["reportStatus"], "unavailable")
        self.assertIsNone(r["recordedCases"])
        self.assertIsNone(r["instrumentationExitCode"])
        self.assertEqual(r["terminationCategory"], "unknown")

    def test_empty_suite(self):
        r = self.run_cli("<testsuite/>", GRADLE_EXIT="0", FULL_OUTCOME="success")
        self.assertEqual(r["terminationCategory"], "empty_report")
        self.assertEqual(r["recordedCases"], 0)

    def test_missing_optional_evidence(self):
        r = self.run_cli(f'<testsuite>{case("alpha", "<skipped/>")}</testsuite>')
        self.assertEqual(r["skippedCases"], 1)
        self.assertEqual(r["emulatorTransportStatus"], "unknown")
        self.assertIsNone(r["instrumentationExitCode"])
        for field in ("instrumentationExitCode", "lastStartedCase", "lastFinishedCase", "gradleConsole"):
            self.assertIn(field, r["unavailableEvidence"])

    def test_workflow_identity_and_step_failure_after_gradle_success(self):
        r = self.run_cli(f'<testsuite>{case("alpha")}{case("beta")}</testsuite>',
                         engine="0\n", GRADLE_EXIT="0", REPORT_OUTCOME="success")
        self.assertEqual((r["schemaVersion"], r["device"]), (1, "pixelApi35"))
        self.assertEqual((r["workflowRunId"], r["workflowRunAttempt"]), ("531", "3"))
        self.assertEqual((r["testedCommit"], r["pullRequestHead"]), ("a" * 40, "b" * 40))
        self.assertEqual((r["gradleExitCode"], r["instrumentationExitCode"]), (0, 0))
        self.assertEqual((r["fullStepOutcome"], r["reportStatus"]), ("failure", "passed"))
        self.assertEqual(r["terminationCategory"], "unknown")

    def test_private_data_and_unrecognized_identifiers_never_leave_the_runner(self):
        secret = "PRIVATE_abcdef1234"
        (self.device / f"logcat-{CLASS}-alpha.txt").write_text(
            f"12-25 01:23:04.123  100  101 I TestRunner: started: {secret}({CLASS})\n"
            f"token={secret} /home/user/{secret}", encoding="utf-8")
        error = f'<error type="evil.{secret}">Bearer {secret} /tmp/{secret}</error>'
        r = self.run_cli(f'<testsuite>{case(secret, error)}</testsuite>', f"password={secret}",
                         engine=secret, PR_HEAD=secret, GRADLE_EXIT=secret, GITHUB_RUN_ID=secret,
                         FULL_OUTCOME=secret, UNRELATED_SECRET=secret)
        self.assertNotIn(secret, json.dumps(r))
        self.assertNotIn("/", json.dumps(r))
        for field in ("lastRecordedCase", "lastFailedCase", "lastStartedCase", "workflowRunId",
                      "exceptionClass", "pullRequestHead", "gradleExitCode", "instrumentationExitCode"):
            self.assertIsNone(r[field])

    def test_ordinary_messages_and_exit_codes_are_not_diagnoses(self):
        detail = "<failure>java.lang.IllegalStateException: SQLiteException: process crashed</failure>"
        r = self.run_cli(f'<testsuite>{case("alpha", detail)}</testsuite>',
                         "AssertionError: device offline\nExpected 2 tests, received 2", GRADLE_EXIT="137")
        self.assertEqual(r["terminationCategory"], "unknown")
        self.assertEqual(r["emulatorTransportStatus"], "unknown")

    def test_reported_sqlite_cause(self):
        detail = ("<error>example.Wrapper: failed\n"
                  "Caused by: android.database.sqlite.SQLiteDatabaseLockedException: private</error>")
        r = self.run_cli(f'<testsuite>{case("alpha", detail)}</testsuite>')
        self.assertEqual(r["terminationCategory"], "sqlite_exception")
        self.assertEqual(r["failedCases"], 1)
        self.assertNotIn("private", json.dumps(r))

    def test_explicit_transport_error(self):
        r = self.run_cli(console="adb: error: device 'emulator-5554' not found")
        self.assertEqual(r["terminationCategory"], "emulator_transport")
        self.assertEqual(r["emulatorTransportStatus"], "unavailable")
        self.assertNotIn("5554", json.dumps(r))


if __name__ == "__main__":
    unittest.main()
