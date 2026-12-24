"""Exercise the CLI, including on-disk reports and process exit codes."""

import json
import os
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

SCRIPT = Path(__file__).with_name("verification.py").resolve()
JOBS = ("android", "android-runtime", "backend", "postgres", "docker")


class VerificationTests(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        self.needs = {name: {"result": "success"} for name in JOBS}

    def invoke(self, *args, **env):
        run = subprocess.run(
            [sys.executable, str(SCRIPT), *args],
            cwd=self.root, check=False, capture_output=True, text=True, encoding="utf-8",
            env={
                **os.environ,
                "PYTHONIOENCODING": "utf-8", "GITHUB_STEP_SUMMARY": "summary.md",
                "GITHUB_RUN_ID": "42", "GITHUB_RUN_ATTEMPT": "3",
                "GITHUB_EVENT_NAME": "pull_request", "GITHUB_SHA": "a" * 40,
                "TESTED_COMMIT": "a" * 40, "PR_HEAD": "b" * 40,
                "UTILITY_TESTS": "success", "CANCELLED": "false",
                "NEEDS": json.dumps(self.needs), **env,
            },
        )
        self.assertIn(run.returncode, (0, 1), run.stderr)
        path = self.root / ("verification.json" if args[0] == "gate" else "evidence/results.json")
        self.assertTrue(path.is_file(), run.stderr)
        result = json.loads(path.read_text(encoding="utf-8"))
        self.assertEqual(json.loads(run.stdout), result)
        self.assertEqual(result["status"], "passed" if run.returncode == 0 else "failed")
        self.assertIn(result["status"], (self.root / "summary.md").read_text(encoding="utf-8"))
        return result

    def test_all_required_jobs_passed(self):
        result = self.invoke("gate")
        self.assertEqual(result["status"], "passed")
        self.assertEqual(result["checks"], dict.fromkeys(JOBS, "passed"))
        self.assertEqual(result["schemaVersion"], 1)
        self.assertEqual(result["workflowRunId"], "42")
        self.assertEqual(result["workflowRunAttempt"], "3")
        self.assertEqual(result["testedCommit"], "a" * 40)
        self.assertEqual(result["pullRequestHead"], "b" * 40)

    def test_push_has_no_pr_head(self):
        result = self.invoke("gate", GITHUB_EVENT_NAME="push", PR_HEAD="")
        self.assertEqual(result["status"], "passed")
        self.assertIsNone(result["pullRequestHead"])

    def test_non_success_conclusions_block_gate(self):
        for value, expected in (
            ("failure", "failed"), ("skipped", "skipped"), ("cancelled", "cancelled"),
            ("unknown", "invalid"), (["success"], "invalid"), (None, "invalid"),
        ):
            with self.subTest(value=value):
                self.needs["android-runtime"] = {"result": value}
                result = self.invoke("gate")
                self.assertEqual(result["status"], "failed")
                self.assertEqual(result["checks"]["android-runtime"], expected)
                (self.root / "verification.json").unlink()

    def test_missing_dependency(self):
        del self.needs["postgres"]
        result = self.invoke("gate")
        self.assertEqual(result["status"], "failed")
        self.assertEqual(result["checks"]["postgres"], "missing")

    def test_invalid_or_incomplete_gate_input(self):
        for env in (
            {"NEEDS": "{"}, {"NEEDS": "null"}, {"NEEDS": '{"android": "success"}'},
            {"UTILITY_TESTS": "failure"}, {"CANCELLED": "true"}, {"TESTED_COMMIT": "c" * 40},
            {"PR_HEAD": ""}, {"GITHUB_RUN_ID": ""}, {"GITHUB_RUN_ATTEMPT": ""},
        ):
            with self.subTest(env=env):
                self.assertEqual(self.invoke("gate", **env)["status"], "failed")
                (self.root / "verification.json").unlink()

    def junit(self, *reports):
        source = self.root / "reports"
        source.mkdir()
        for i, xml in enumerate(reports):
            (source / f"TEST-{i}.xml").write_text(xml, encoding="utf-8")
        return self.invoke("junit", "reports", "evidence")

    def test_successful_reports_count_cases_once(self):
        suite = '<testsuite tests="1"><testcase name="ok"/></testsuite>'
        result = self.junit(suite, f'<testsuites tests="1">{suite}</testsuites>')
        self.assertEqual(result["status"], "passed")
        self.assertEqual(result["executed"], 2)
        self.assertEqual(result["skipped"], 0)
        self.assertEqual(len(list((self.root / "evidence").glob("*.xml"))), 2)

    def test_failed_case(self):
        result = self.junit('<testsuite><testcase name="bad"><failure/></testcase></testsuite>')
        self.assertEqual(result["status"], "failed")
        self.assertEqual(result["failures"], 1)

    def test_case_error(self):
        result = self.junit('<testsuite><testcase name="err"><error/></testcase></testsuite>')
        self.assertEqual(result["status"], "failed")
        self.assertEqual(result["errors"], 1)

    def test_unexecuted_case(self):
        result = self.junit('<testsuite><testcase name="db" status="notrun"/></testsuite>')
        self.assertEqual(result["status"], "failed")
        self.assertEqual(result["executed"], 0)
        self.assertEqual(result["skipped"], 1)

    def test_one_unexpected_skip_blocks_otherwise_green_suite(self):
        result = self.junit(
            '<testsuite><testcase name="ok"/><testcase name="db"><skipped/></testcase></testsuite>'
        )
        self.assertEqual(result["executed"], 1)
        self.assertEqual(result["status"], "failed")

    def test_missing_report(self):
        result = self.junit()
        self.assertEqual(result["status"], "failed")
        self.assertEqual(result["executed"], 0)

    def test_empty_report(self):
        self.assertEqual(self.junit("")["status"], "failed")

    def test_malformed_xml(self):
        self.assertEqual(self.junit("<testsuite>")["status"], "failed")

    def test_zero_executed(self):
        result = self.junit('<testsuite tests="0"/>')
        self.assertEqual(result["status"], "failed")
        self.assertEqual(result["executed"], 0)

    def test_inconsistent_totals_in_one_report_block_whole_run(self):
        result = self.junit(
            '<testsuite><testcase name="ok"/></testsuite>',
            '<testsuite failures="1"><testcase name="missing failure"/></testsuite>',
        )
        self.assertEqual(result["status"], "failed")
        self.assertTrue(result["problems"])


if __name__ == "__main__":
    unittest.main()
